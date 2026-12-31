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
    /** The user's pinned input language, or null for auto-detect (the pack's primary then). */
    private val language: String? = null,
) : RealtimeSession {

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tinyasr-live").apply { isDaemon = true }
    }

    private var session: TinyAsrLiveSession? = null
    private var borrowed = false
    private var lastText = ""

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
                val models = TinyAsrEngine.acquire(modelDir, numThreads)
                borrowed = true
                session = TinyAsrLiveSession(models, spec.tinyAsrLanguage(language))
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
        val live = session ?: return
        if (cancelled || failed) return
        try {
            if (live.push(samples)) report(live.text)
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
    }
}
