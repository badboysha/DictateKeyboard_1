/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.provider

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device **live** speech-to-text: the streaming half of TinyASR, reading the same manually
 * downloaded pack as the one-shot [LocalTranscriptionProvider]. Audio is pushed in as the
 * microphone captures it; TinyASR streams greedy partial words and, at every pause, re-decodes
 * the open sentence full-context and commits the settled words — so the live text corrects
 * itself instead of only growing.
 *
 * This plugs into the very same [RealtimeSession] seam the WebSocket clients use. The whole
 * transcript so far is reported through [RealtimeCallbacks.onTranscriptReplaced], because a
 * commit can rewrite words a partial already showed; appending would duplicate them.
 *
 * **Threading.** [sendAudio] is called from the recorder's audio thread and must never block it,
 * so the PCM is only converted there and the neural network runs on a private worker thread.
 * Model loading happens on that worker too; audio captured meanwhile queues up and is decoded
 * once the pack is ready — nothing is lost, the first partial just appears a little later.
 */
class LocalRealtimeSession(
    private val modelDir: File,
    private val callbacks: RealtimeCallbacks,
    private val numThreads: Int = 2,
    /**
     * The user's pinned input language, or null for Automatic: the first seconds are heard by
     * tinylid among every downloaded pack's languages, then the pack speaking the language it
     * names streams the rest — Hindi spoken types Hindi, English spoken types English, Tamil
     * spoken types Tamil, whichever packs are on the phone.
     */
    private val language: String? = null,
    /** Told the language Automatic heard, so script conversion follows it from the first word. */
    private val onLanguageDetected: ((String) -> Unit)? = null,
    /** The user's custom words, favoured by the decoder like every other provider's vocabulary. */
    private val customWords: List<String> = emptyList(),
) : RealtimeSession {

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tinyasr-live").apply { isDaemon = true }
    }

    private var session: TinyAsrLiveSession? = null
    private var borrowed = false
    private var lastText = ""

    /**
     * Automatic before its decision: audio held back while tinylid hears enough speech to name
     * the language, replayed into the session the moment it opens so no word is lost. Worker
     * thread only, like everything else that touches the session.
     */
    private var detectPending = false
    private val detectBuffer = mutableListOf<FloatArray>()
    private var detectSamples = 0
    private var detectCandidates: List<String> = emptyList()
    private var detectFallback: String? = null

    /** Samples queued but not yet decoded; lets [sendAudio] give up when decoding falls behind. */
    private val pending = AtomicInteger(0)

    @Volatile private var ended = false
    @Volatile private var cancelled = false
    @Volatile private var failed = false

    init {
        worker.execute {
            try {
                val spec = LocalModelCatalog.byId(modelDir.name)
                    ?: throw DictateApiException(
                        DictateApiException.Kind.UNKNOWN,
                        "On-device live model '${modelDir.name}' is not installed",
                    )
                // Same last gate as the one-shot pass: a pinned language this pack does not
                // speak fails the session (the batch path then reports the missing pack)
                // instead of streaming another language's reading of the speech.
                val pinned = language?.takeIf { it.isNotBlank() }
                if (pinned != null && !spec.speaks(pinned)) {
                    val pack = LocalModelCatalog.forLanguage(pinned)
                    throw DictateApiException(
                        DictateApiException.Kind.MODEL_UNAVAILABLE,
                        if (pack != null) {
                            "Download ${pack.displayName} to dictate in this language on-device"
                        } else {
                            "No on-device pack speaks this language"
                        },
                    )
                }
                if (pinned == null) {
                    // Automatic: the field is every downloaded pack's languages. With more than
                    // one to choose among, hold the audio until tinylid has heard enough speech
                    // to name the language, then open that language's pack. The detection model
                    // missing fails the session here — the batch pass then says to download it —
                    // rather than streaming in the previously selected pack's language.
                    val root = modelDir.parentFile ?: modelDir
                    val installedPacks = LocalModelCatalog.all.filter { pack ->
                        pack.files.all { File(File(root, pack.id), it.destName).exists() }
                    }
                    detectCandidates = LanguageDetection.candidates(installedPacks)
                    detectFallback = spec.primaryLanguage
                    if (detectCandidates.size > 1) {
                        if (!TinyLidEngine.isInstalled(root)) {
                            throw DictateApiException(
                                DictateApiException.Kind.MODEL_UNAVAILABLE,
                                "Download ${LocalModelCatalog.TINYLID.displayName} " +
                                    "to use Automatic on-device",
                            )
                        }
                        detectPending = true
                        return@execute
                    }
                    val only = detectCandidates.firstOrNull() ?: spec.primaryLanguage
                    onLanguageDetected?.invoke(only)
                    val models = TinyAsrEngine.acquire(modelDir, numThreads)
                    borrowed = true
                    session = TinyAsrLiveSession(models, spec.tinyAsrLanguage(only), customWords, File(modelDir, LocalTranscriptionProvider.VAD))
                    return@execute
                }
                val models = TinyAsrEngine.acquire(modelDir, numThreads)
                borrowed = true
                session = TinyAsrLiveSession(models, spec.tinyAsrLanguage(language), customWords, File(modelDir, LocalTranscriptionProvider.VAD))
            } catch (t: Throwable) {
                fail(t)
            }
        }
    }

    override fun sendAudio(pcm16: ByteArray, len: Int) {
        if (ended || failed) return
        val samples = toFloatSamples(pcm16, len)
        if (samples.isEmpty()) return
        // Not without bound: if decoding falls behind realtime the queue would grow for the whole
        // recording. The session gives up instead, and the engine transcribes the untouched WAV
        // on stop — never a transcript with words silently missing in the middle.
        if (pending.get() >= MAX_PENDING_SAMPLES) {
            fail(IllegalStateException("on-device decoding fell behind the microphone"))
            return
        }
        pending.addAndGet(samples.size)
        try {
            worker.execute {
                pending.addAndGet(-samples.size)
                feed(samples)
            }
        } catch (t: Throwable) {
            pending.addAndGet(-samples.size) // executor already shut down (finish/cancel raced us)
        }
    }

    private fun feed(samples: FloatArray) {
        if (cancelled || failed) return
        if (detectPending) {
            // Held, not dropped: the whole buffer replays into the session once the language
            // is named, so the first words type in the right language instead of being read
            // by the wrong pack and corrected — or not — at the end.
            detectBuffer += samples
            detectSamples += samples.size
            if (detectSamples >= DETECT_SAMPLES) decideLanguage()
            return
        }
        val live = session ?: return
        try {
            if (live.push(samples)) report(live.text)
        } catch (t: Throwable) {
            fail(t)
        }
    }

    /**
     * Automatic's decision, on the worker: tinylid hears the held audio among every downloaded
     * pack's languages, the pack speaking the language it names opens, and the held audio
     * replays into it. A short recording decides at the stop with whatever was said.
     */
    private fun decideLanguage() {
        if (!detectPending) return
        detectPending = false
        val held = detectBuffer.toList()
        detectBuffer.clear()
        detectSamples = 0
        try {
            val root = modelDir.parentFile ?: modelDir
            val heard = if (held.isEmpty()) {
                null
            } else {
                val joined = FloatArray(held.sumOf { it.size })
                var offset = 0
                for (chunk in held) {
                    chunk.copyInto(joined, offset)
                    offset += chunk.size
                }
                TinyLidEngine.detect(root, joined, detectCandidates)
            }
            val language = LanguageDetection.pick(
                detectCandidates, heard?.first, heard?.second ?: 0f, detectFallback,
            ) ?: return
            val pack = LocalModelCatalog.forLanguage(language)
                ?: throw DictateApiException(
                    DictateApiException.Kind.MODEL_UNAVAILABLE,
                    "No on-device pack speaks this language",
                )
            onLanguageDetected?.invoke(language)
            val models = TinyAsrEngine.acquire(File(root, pack.id), numThreads)
            borrowed = true
            val live = TinyAsrLiveSession(models, pack.tinyAsrLanguage(language), customWords, File(File(root, pack.id), LocalTranscriptionProvider.VAD))
            session = live
            for (chunk in held) {
                if (live.push(chunk)) report(live.text)
            }
        } catch (t: Throwable) {
            fail(t)
        }
    }

    private fun report(text: String) {
        if (text == lastText) return
        lastText = text
        callbacks.onTranscriptReplaced(text)
    }

    override fun finish() {
        if (ended) return
        ended = true
        // Queued frames still decode (the executor is FIFO and only `cancelled` short-circuits
        // them), then finish flushes the open sentence through the accurate final pass.
        worker.execute {
            // A recording shorter than the detection window still gets its language named,
            // from whatever was said, before the final pass.
            if (detectPending && !failed) decideLanguage()
            val live = session
            if (live != null && !failed) {
                try {
                    report(live.finish())
                } catch (t: Throwable) {
                    failed = true
                    callbacks.onError(t)
                }
            }
            release()
            callbacks.onClosed()
        }
        worker.shutdown()
    }

    override fun cancel() {
        if (ended) return
        ended = true
        cancelled = true
        worker.execute {
            release()
            callbacks.onClosed()
        }
        worker.shutdown()
    }

    private fun fail(t: Throwable) {
        if (failed) return
        failed = true
        callbacks.onError(t)
    }

    /** Frees the per-session state and returns the shared pack. Worker thread only. */
    private fun release() {
        runCatching { session?.close() }
        session = null
        if (borrowed) {
            borrowed = false
            TinyAsrEngine.endUse()
        }
    }

    private fun toFloatSamples(pcm16: ByteArray, len: Int): FloatArray {
        val count = (len.coerceAtMost(pcm16.size)) / 2
        val out = FloatArray(count)
        var i = 0
        while (i < count) {
            val lo = pcm16[i * 2].toInt() and 0xFF
            val hi = pcm16[i * 2 + 1].toInt() // signed: carries the sign of the sample
            out[i] = ((hi shl 8) or lo) / 32768f
            i++
        }
        return out
    }

    companion object {
        /** Half a minute of audio waiting for the decoder, which a cold model load needs. */
        private const val MAX_PENDING_SAMPLES = 30 * 16_000

        /**
         * How much speech Automatic hears before naming the language live: enough words to tell
         * Hindi from English from Tamil apart, short enough that typing starts while the
         * sentence is still being spoken.
         */
        private const val DETECT_SAMPLES = 5 * 16_000 / 2
    }
}
