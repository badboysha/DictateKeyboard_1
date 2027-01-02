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

import android.content.Context
import dev.patrickgold.florisboard.dictate.TranscriptJoin
import dev.patrickgold.florisboard.dictate.audio.AudioDecode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device speech-to-text, powered by Telegram's TinyASR running entirely on the phone. No audio
 * ever leaves the device. This is the one-shot half; [LocalRealtimeSession] is the live half, and
 * both read the same manually downloaded pack:
 *
 *   <filesDir>/dictate-models/<modelId>/model.tzf   (the TinyASR pack, decompressed at install)
 *                                       /vad.onnx    (Silero VAD, mandatory for TinyASR load)
 *
 * A finished recording goes through TinyASR's full-context file pass, fed in chunks and drained
 * piece by piece, so a shared hour-long recording never sits in RAM. The loaded pack is cached
 * process-wide in [TinyAsrEngine] and shared with the live session.
 */
class LocalTranscriptionProvider(
    private val modelDir: File,
    private val numThreads: Int = 2,
    /**
     * How long the whole decode may take before it counts as failed, in milliseconds; 0 means no
     * limit. Fed from the same "Request timeout" setting the cloud providers use. Enforced
     * cooperatively between chunks: a native pass cannot be interrupted, and a coroutine timeout
     * would read as "the user pressed stop" to the dictation flow.
     */
    private val timeoutMillis: Long = 0L,
    /** Marks that bind to the word in front of them, for joining drained pieces. */
    private val tighteningSymbols: String = TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS,
) : TranscriptionProvider {

    private var startedNanos: Long = 0L
    private var job: Job? = null

    private fun checkDeadline() {
        job?.ensureActive()
        if (timeoutMillis <= 0L) return
        if (System.nanoTime() - startedNanos < timeoutMillis * 1_000_000L) return
        throw DictateApiException(
            DictateApiException.Kind.TIMEOUT,
            "On-device transcription exceeded the ${timeoutMillis / 1000} s budget",
        )
    }

    override suspend fun transcribe(request: TranscriptionRequest): TranscriptionResult =
        withContext(Dispatchers.Default) {
            startedNanos = System.nanoTime()
            job = coroutineContext[Job]
            val spec = LocalModelCatalog.byId(modelDir.name)
            val missing = requiredFiles(modelDir.name).filterNot { File(modelDir, it).exists() }
            if (spec == null || missing.isNotEmpty()) {
                throw DictateApiException(
                    DictateApiException.Kind.UNKNOWN,
                    "On-device model '${modelDir.name}' is not installed" +
                        if (missing.isEmpty()) "" else " (missing ${missing.joinToString()})",
                )
            }
            // A pinned language this pack does not speak must stop here, never be read as the
            // pack's primary language — that silent swap typed Hindi speech as English. The
            // dictation paths align the pack to the language before this; this is the last gate
            // for any path that did not (a shared file, a stale pick).
            val pinned = request.language?.takeIf { it.isNotBlank() }
            if (pinned != null && !spec.speaks(pinned)) {
                val pack = LocalModelCatalog.forLanguage(pinned)
                throw DictateApiException(
                    DictateApiException.Kind.MODEL_UNAVAILABLE,
                    if (pack != null) {
                        "Download ${pack.displayName} to transcribe this language on-device"
                    } else {
                        "No on-device pack speaks this language"
                    },
                )
            }
            val decoded = try {
                AudioDecode.decode(request.audioFile) { checkDeadline() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: DictateApiException) {
                throw e
            } catch (t: Throwable) {
                throw DictateApiException(
                    DictateApiException.Kind.FORMAT_NOT_SUPPORTED,
                    "Could not decode the recorded audio for on-device transcription",
                    t,
                )
            }
            decoded.use {
                // Automatic: hear which language was spoken before choosing the pack that reads
                // it. The field is every language whose pack is downloaded — download Hindi,
                // English and Tamil and any of their ten languages can be spoken and typed in
                // its own tongue. Without the detection model this stops with a download
                // message; reading the speech in the previously selected pack's language is
                // the silent wrong-language transcript Automatic used to produce.
                var effectiveSpec = spec
                var effectiveDir = modelDir
                var detectedLanguage: String? = null
                if (pinned == null) {
                    val root = modelDir.parentFile ?: modelDir
                    val installedPacks = LocalModelCatalog.all.filter { pack ->
                        pack.files.all { File(File(root, pack.id), it.destName).exists() }
                    }
                    val candidates = LanguageDetection.candidates(installedPacks)
                    if (candidates.size > 1) {
                        val heard = TinyLidEngine.detect(
                            root,
                            decoded.slice(0, minOf(decoded.size, DETECT_SAMPLES)),
                            candidates,
                        )
                        detectedLanguage = LanguageDetection.pick(
                            candidates, heard?.first, heard?.second ?: 0f, spec.primaryLanguage,
                        )
                        val pack = LocalModelCatalog.forLanguage(detectedLanguage)
                        if (pack != null) {
                            effectiveSpec = pack
                            effectiveDir = File(root, pack.id)
                        }
                    } else {
                        detectedLanguage = candidates.firstOrNull() ?: spec.primaryLanguage
                    }
                }
                val models = TinyAsrEngine.acquire(effectiveDir, numThreads)
                try {
                    val pass = TinyAsrFilePass(
                        models,
                        effectiveSpec.tinyAsrLanguage(detectedLanguage ?: request.language),
                        request.vocabulary,
                    )
                    try {
                        val parts = StringBuilder()
                        fun drain() {
                            while (true) {
                                val piece = pass.next() ?: break
                                TranscriptJoin.appendPiece(parts, piece, tighteningSymbols)
                            }
                        }
                        var offset = 0
                        while (offset < decoded.size) {
                            checkDeadline()
                            val chunk = decoded.slice(offset, offset + CHUNK_SAMPLES)
                            pass.push(chunk)
                            offset += chunk.size
                            drain()
                        }
                        pass.finish()
                        drain()
                        // Rescue: speech the pass wrote nothing for is decoded again on its own
                        // and spliced in (official 2027-01-01). Only while the recording is
                        // short enough to hold whole; a shared hour keeps the streamed pass.
                        var text = parts.toString()
                        if (decoded.size <= RESCUE_MAX_SAMPLES) {
                            checkDeadline()
                            val lang = effectiveSpec.tinyAsrLanguage(detectedLanguage ?: request.language)
                            val rescue = TinyAsrRescue(
                                models, lang, request.vocabulary,
                                File(effectiveDir, VAD),
                            )
                            try {
                                val words = pass.words.toList()
                                val timed = words.isEmpty() || words.any { it.end > 0f }
                                if (timed) {
                                    val audio = decoded.slice(0, decoded.size)
                                    val least = if (words.isEmpty()) {
                                        TinyAsrRescue.LOST_ALL
                                    } else {
                                        TinyAsrRescue.LOST
                                    }
                                    val completed = runCatching {
                                        rescue.complete(
                                            audio, 0f, words, decoded.size / 16_000f, least,
                                        )
                                    }.getOrDefault(words)
                                    val rescued = joinTimedWords(completed)
                                    if (rescued.isNotBlank()) text = rescued
                                }
                            } finally {
                                rescue.close()
                            }
                        }
                        TranscriptionResult(
                            TranscriptJoin.tighten(text, tighteningSymbols).trim(),
                            detectedLanguage = detectedLanguage,
                        )
                    } finally {
                        pass.close()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DictateApiException) {
                    throw e
                } catch (t: Throwable) {
                    throw DictateApiException(
                        DictateApiException.Kind.UNKNOWN,
                        "On-device transcription failed",
                        t,
                    )
                } finally {
                    TinyAsrEngine.endUse()
                }
            }
        }

    /**
     * Loads the pack into RAM ahead of the stop button, so the first dictation after a pause does
     * not pay the load while the user watches a spinner. Never throws: a pack that cannot load
     * here is loaded, and reported, by the transcription as before.
     */
    suspend fun preload(language: String?) = withContext(Dispatchers.Default) {
        if (requiredFiles(modelDir.name).any { !File(modelDir, it).exists() }) return@withContext
        runCatching {
            TinyAsrEngine.acquire(modelDir, numThreads)
            TinyAsrEngine.endUse()
        }
    }

    companion object {
        /** Feed size for the file pass: one second of 16 kHz audio per push. */
        private const val CHUNK_SAMPLES = AudioDecode.TARGET_SAMPLE_RATE

        /** Rescue holds the recording whole: five minutes, the in-memory decode bound. */
        private const val RESCUE_MAX_SAMPLES = 5 * 60 * AudioDecode.TARGET_SAMPLE_RATE

        /** How much of the recording Automatic hears to name its language: tinylid's own 30 s. */
        private const val DETECT_SAMPLES = 30 * AudioDecode.TARGET_SAMPLE_RATE

        const val MODELS_SUBDIR = "dictate-models"

        /** The decompressed TinyASR pack file inside a model dir. */
        const val TINY_ASR_MODEL = "model.tzf"

        /** The decompressed tinylid model inside its own dir, for Automatic. */
        const val TINYLID_MODEL = "tinylid.bin"

        /** Silero VAD, downloaded alongside each pack; TinyASR load requires it. */
        const val VAD = "vad.onnx"

        /** Root directory that holds all installed on-device models. */
        fun modelsRoot(context: Context): File = File(context.filesDir, MODELS_SUBDIR)

        /** Directory for a single model id. */
        fun modelDir(context: Context, modelId: String): File = File(modelsRoot(context), modelId)

        /** The file names [modelId] must have on disk, from its own catalog entry. */
        private fun requiredFiles(modelId: String): List<String> =
            LocalModelCatalog.byId(modelId)?.files?.map { it.destName }?.distinct()
                ?: listOf(TINY_ASR_MODEL, VAD)

        /** True if [modelId] has all required files present on disk. */
        fun isInstalled(context: Context, modelId: String): Boolean {
            val dir = modelDir(context, modelId)
            return LocalModelCatalog.byId(modelId) != null &&
                requiredFiles(modelId).all { File(dir, it).exists() }
        }

        /**
         * Frees the cached pack from RAM now (Android memory pressure). Safe anytime: a decode in
         * flight finishes first, never freed underneath it.
         */
        fun unloadCachedModel() {
            TinyAsrEngine.unload()
            TinyLidEngine.unload()
        }

        private val resident = MutableStateFlow<Set<String>>(emptySet())

        /** The pack whose model is in RAM and ready to decode, by id. */
        val residentModels: StateFlow<Set<String>> = resident.asStateFlow()

        internal fun markResident(modelId: String, loaded: Boolean) {
            resident.update { if (loaded) it + modelId else it - modelId }
        }

        /** How long the pack may sit idle before it is unloaded; 0 disables the idle timer. */
        fun setIdleUnloadMillis(millis: Long) {
            TinyAsrEngine.idleUnloadMillis = millis
        }
    }
}
