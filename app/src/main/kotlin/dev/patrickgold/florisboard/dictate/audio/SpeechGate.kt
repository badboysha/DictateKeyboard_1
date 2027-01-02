/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.audio

import android.content.Context
import android.util.Log
import dev.patrickgold.florisboard.dictate.provider.TinyAsrNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Local voice-activity gate that answers one question before a recording is sent for transcription:
 * *does this audio actually contain speech?* (issue #93).
 *
 * Generative STT models (Whisper, Groq) hallucinate on silence — emitting "ghost text" like
 * "Thanks for watching" — which wastes API credits and dumps garbage into the user's field. Running a
 * Silero VAD locally first lets us skip the upload entirely when the recording is just silence/noise.
 *
 * This runs the same Silero VAD model through TinyASR's own runtime (exposed standalone by
 * `tools/tinyasr-vad.patch`), so no second speech engine ships in the APK. The ~640 KB
 * `silero_vad.onnx` in the APK assets lets the gate work for every provider even when no
 * on-device model is installed. As a *gate* ([hasSpeech]) it never clips the
 * audio. As an optional *trimmer* ([analyze] + [writeTrimmedWav], issue #232) it can additionally cut long
 * internal pauses out of the recording before upload — keeping every speech segment plus a short pad, and
 * only collapsing silences longer than the threshold — so a dictation with big gaps uploads (and costs)
 * less without losing a word. Trimming is opt-in and only used outside long-form mode (which has its own
 * segment-cutting).
 *
 * Fails open on purpose: if the model can't be prepared or the VAD errors, [hasSpeech] returns true (and
 * [analyze] returns null → no trim) so a genuine recording is never silently dropped or mangled by a
 * gate malfunction.
 */
object SpeechGate {

    private const val ASSET_PATH = "dictate/silero_vad.onnx"
    private const val VAD_MODEL_BYTES = 643_854L
    /** Silero v5 processes fixed 512-sample windows at 16 kHz. */
    private const val WINDOW = 512
    /** Speech probability at or over this is speech. */
    private const val THRESHOLD = 0.5f
    /** The shortest sound reported as speech. At a quarter of a second it missed a brisk "¡Hola!". */
    private const val MIN_SEGMENT_SAMPLES = 1_600
    /** Silence this long closes a segment. */
    private const val MIN_SILENCE_SAMPLES = 4_000
    /** No segment runs longer than this; long speech is cut into pieces of at most this size. */
    private const val MAX_SPEECH_SAMPLES = 20 * 16_000
    /** A quarter of a second of speech; segments start two windows before it. */
    internal const val MIN_SPEECH_SAMPLES = 4_000 + 2 * WINDOW
    private const val LOG_TAG = "DictateLatency"
    private val vadMutex = Mutex()
    private var cachedVad: TinyVad? = null

    /**
     * Creates the native VAD session while the user is still speaking so stopping a recording does not
     * have to pay model/session setup latency. Safe to call repeatedly; only one session is retained.
     */
    suspend fun prewarm(context: Context) = withContext(Dispatchers.Default) {
        val startedNanos = System.nanoTime()
        val model = ensureVadModel(context.applicationContext) ?: return@withContext
        vadMutex.withLock {
            if (cachedVad == null) cachedVad = createVad(model)
        }
        Log.i(LOG_TAG, "speechGate prewarmMs=${elapsedMillis(startedNanos)} ready=${cachedVad != null}")
    }

    /**
     * Returns true if [audioFile] contains at least one speech segment (or if the check could not be run,
     * so a real recording is never dropped by a gate failure); false only when the VAD is confident there
     * is no speech at all. Decoding + VAD run on [Dispatchers.Default]; a short clip that begins with
     * speech exits as soon as the first segment closes.
     */
    suspend fun hasSpeech(context: Context, audioFile: File): Boolean = withContext(Dispatchers.Default) {
        val totalStartedNanos = System.nanoTime()
        val model = ensureVadModel(context.applicationContext) ?: return@withContext true
        val decodeStartedNanos = System.nanoTime()
        val audio = runCatching { AudioDecode.decode(audioFile) { ensureActive() } }.getOrNull()
            ?: return@withContext true
        val decodeMs = elapsedMillis(decodeStartedNanos)
        audio.use {
            if (audio.size == 0) return@withContext false
            withVad(model, audio) { vad, createMs ->
                val runStartedNanos = System.nanoTime()
                val segments = findSpeech(vad, audio) { countsAsSpeech(it) }
                val speech = countsAsSpeech(segments)
                Log.i(
                    LOG_TAG,
                    "speechGate decodeMs=$decodeMs createMs=$createMs " +
                        "runMs=${elapsedMillis(runStartedNanos)} totalMs=${elapsedMillis(totalStartedNanos)} speech=$speech",
                )
                speech
            } ?: true // fail open
        }
    }

    /**
     * Runs [block] with a VAD session for [audio], or returns null if there is none or it faulted.
     *
     * Dictations share the one kept warm for them. A long recording gets a session of its own: going through
     * hours of audio takes a while, and a dictation in the meantime would have to wait for it.
     */
    private suspend fun <T> withVad(model: File, audio: DecodedAudio, block: (vad: TinyVad, createMs: Long) -> T): T? {
        val startedNanos = System.nanoTime()
        if (audio.isLong) {
            val vad = createVad(model) ?: return null
            return try {
                block(vad, elapsedMillis(startedNanos))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { vad.release() }
            }
        }
        return vadMutex.withLock {
            val vad = cachedVad ?: createVad(model)?.also { cachedVad = it } ?: return@withLock null
            try {
                vad.reset()
                block(vad, elapsedMillis(startedNanos))
            } catch (e: CancellationException) {
                throw e // stopped by the user, not a fault of the session
            } catch (_: Throwable) {
                // A native session that faulted is not reused. The next recording gets a fresh one.
                cachedVad = null
                runCatching { vad.release() }
                null
            }
        }
    }

    /**
     * The speech in [audio], in full, or as far as it takes for [enough] to be satisfied with it.
     *
     * Segment rules mirror what the gate always ran with: a window at or over the threshold is
     * speech, a segment needs [MIN_SEGMENT_SECONDS] of it to count, [MIN_SILENCE_SECONDS] of
     * silence closes it, no segment runs past [MAX_SPEECH_SECONDS], and a segment starts two
     * windows before the speech that opened it so a word's first breath is not clipped.
     */
    private fun findSpeech(vad: TinyVad, audio: DecodedAudio, enough: (List<IntRange>) -> Boolean): List<IntRange> {
        val segments = ArrayList<IntRange>()
        var candidateStart = -1
        var speechSamples = 0
        var lastSpeechEnd = -1
        var silenceSamples = 0

        fun closeSegment() {
            if (candidateStart >= 0 && speechSamples >= MIN_SEGMENT_SAMPLES) {
                val start = (candidateStart - 2 * WINDOW).coerceAtLeast(0)
                if (lastSpeechEnd > start) segments.add(start until lastSpeechEnd)
            }
            candidateStart = -1
            speechSamples = 0
            lastSpeechEnd = -1
            silenceSamples = 0
        }

        var i = 0
        while (i < audio.size) {
            val slice = audio.slice(i, i + WINDOW)
            val window = if (slice.size == WINDOW) slice else slice.copyOf(WINDOW)
            val prob = vad.prob(window)
            if (prob < 0f) throw IllegalStateException("TinyASR VAD failed")
            if (prob >= THRESHOLD) {
                if (candidateStart < 0) candidateStart = i
                speechSamples += slice.size
                lastSpeechEnd = i + slice.size
                silenceSamples = 0
                if (lastSpeechEnd - candidateStart >= MAX_SPEECH_SAMPLES) {
                    closeSegment()
                    if (enough(segments)) return segments
                }
            } else if (candidateStart >= 0) {
                silenceSamples += slice.size
                if (silenceSamples >= MIN_SILENCE_SAMPLES) {
                    closeSegment()
                    if (enough(segments)) return segments
                }
            }
            i += slice.size
        }
        // Speech that ran up to the very end hasn't closed a segment yet: collect it.
        closeSegment()
        return segments
    }

    /**
     * The result of a full VAD pass over a recording (issue #232): the decoded [audio] and the sample ranges
     * that contain speech ([segments], each `start until endExclusive`). Unlike [hasSpeech] this does not
     * early-exit — it collects every segment so the caller can both decide "is there speech?" ([hasSpeech])
     * and reconstruct a silence-trimmed clip ([writeTrimmedWav]). To be closed once the audio is done with.
     */
    internal class SpeechAnalysis(
        val audio: DecodedAudio,
        val segments: List<IntRange>,
    ) : Closeable {
        val hasSpeech: Boolean get() = countsAsSpeech(segments)

        override fun close() = audio.close()
    }

    /**
     * Whether [segments] are more than a click or a cough. The VAD reports everything from [MIN_SEGMENT_SECONDS]
     * on, so that trimming does not throw a short word away with the pause around it: a "Yes." said on its own,
     * or the "Hello!" the setup asks people to read. But a recording needs one stretch as long as the gate has
     * always asked for, or a tap on the table would be uploaded and come back as ghost text.
     */
    internal fun countsAsSpeech(segments: List<IntRange>): Boolean =
        segments.any { it.last - it.first + 1 >= MIN_SPEECH_SAMPLES }

    /**
     * Runs the local VAD over [audioFile] and returns its speech segments (issue #232), or null if the
     * check could not run (model unavailable, decode failure, or a native fault) — in which case the
     * caller should treat the audio as speech and leave it untrimmed. A successfully-analysed but
     * speechless clip returns an [SpeechAnalysis] with no segments. Runs on [Dispatchers.Default].
     */
    internal suspend fun analyze(context: Context, audioFile: File): SpeechAnalysis? = withContext(Dispatchers.Default) {
        val totalStartedNanos = System.nanoTime()
        val model = ensureVadModel(context.applicationContext) ?: return@withContext null
        val audio = runCatching { AudioDecode.decode(audioFile) { ensureActive() } }.getOrElse { error ->
            if (error is CancellationException) throw error
            Log.w(LOG_TAG, "speechGate decode failed: $error")
            return@withContext null
        }
        var analysis: SpeechAnalysis? = null
        try {
            val segments = if (audio.size == 0) {
                emptyList()
            } else {
                withVad(model, audio) { vad, _ ->
                    findSpeech(vad, audio) {
                        ensureActive()
                        false
                    }
                } ?: return@withContext null
            }
            Log.i(
                LOG_TAG,
                "speechGate analyze segments=${segments.size} totalMs=${elapsedMillis(totalStartedNanos)}",
            )
            analysis = SpeechAnalysis(audio, segments)
            analysis
        } finally {
            if (analysis == null) audio.close()
        }
    }

    /**
     * Writes a silence-trimmed copy of the analysed audio to [outFile] and returns it (issue #232), or null
     * if there was nothing worth trimming (in which case the caller keeps the untouched original, so a clip
     * without long pauses is never needlessly re-encoded down to 16 kHz). Every speech segment is kept in
     * full; a silence gap longer than [maxSilenceMs] is collapsed to [keepSilenceMs] (split as a short pad
     * on each side of the cut), while shorter, natural pauses are left intact. Output is 16 kHz mono PCM16.
     */
    internal suspend fun writeTrimmedWav(
        analysis: SpeechAnalysis,
        outFile: File,
        maxSilenceMs: Int,
        keepSilenceMs: Int,
    ): File? = withContext(Dispatchers.Default) {
        val total = analysis.audio.size
        val sr = AudioDecode.TARGET_SAMPLE_RATE
        if (analysis.segments.isEmpty() || total == 0) return@withContext null
        val maxSilence = (maxSilenceMs.toLong() * sr / 1000L).toInt()
        val keepSilence = (keepSilenceMs.toLong() * sr / 1000L).toInt()
        val pad = keepSilence / 2
        // Kept ranges as [startInclusive, endExclusive]; contiguous entries are fine (written back to back).
        val kept = ArrayList<IntArray>()
        fun keep(startIncl: Int, endExcl: Int) {
            val s = startIncl.coerceIn(0, total)
            val e = endExcl.coerceIn(0, total)
            if (e > s) kept.add(intArrayOf(s, e))
        }
        var cursor = 0
        for (seg in analysis.segments) {
            val segStart = seg.first
            val segEnd = seg.last + 1 // range is inclusive; convert back to exclusive end
            val gap = segStart - cursor
            if (gap > maxSilence) {
                keep(cursor, cursor + pad)         // short tail after the previous speech
                keep(segStart - pad, segStart)     // short lead-in before the next speech
            } else {
                keep(cursor, segStart)             // natural pause: keep it
            }
            keep(segStart, segEnd)                 // the speech itself, always in full
            cursor = maxOf(cursor, segEnd)
        }
        val trailing = total - cursor
        if (trailing > maxSilence) keep(cursor, cursor + pad) else keep(cursor, total)

        val keptCount = kept.sumOf { it[1] - it[0] }
        val removed = total - keptCount
        // Not worth re-encoding (and downsampling to 16 kHz) if we'd barely shave anything off.
        if (removed < (MIN_TRIM_MS.toLong() * sr / 1000L).toInt()) return@withContext null

        if (!AudioWav.write(analysis.audio, outFile, kept)) return@withContext null
        Log.i(
            LOG_TAG,
            "speechGate trim removedMs=${removed * 1000L / sr} keptMs=${keptCount * 1000L / sr}",
        )
        outFile
    }

    /** Below this much removed silence, trimming isn't worth the re-encode (issue #232). */
    private const val MIN_TRIM_MS = 500

    /** A detector of its own for a running recording, which the caller releases; null if there is none to be had. */
    internal fun createVad(context: Context, threads: Int): TinyVad? =
        ensureVadModel(context.applicationContext)?.let { createVad(it) }

    private fun createVad(model: File): TinyVad? = TinyVad.create(model)

    private fun elapsedMillis(startedNanos: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)

    /** The fixed Silero window size (samples), reused by the live splitter (issue #170). */
    internal const val VAD_WINDOW = WINDOW

    /**
     * Extracts the bundled Silero VAD model to a stable file path (the native loader needs a
     * filesystem path, not an asset stream) and returns it, or null if extraction fails. Copied once; re-copied only if the
     * on-disk size doesn't match the expected model. Internal so the live splitter ([LiveSpeechSplitter])
     * can reuse the same bundled model.
     */
    internal fun ensureVadModel(appContext: Context): File? {
        val dest = File(File(appContext.filesDir, "vad").apply { mkdirs() }, "silero_vad.onnx")
        if (dest.isFile && dest.length() == VAD_MODEL_BYTES) return dest
        return runCatching {
            val tmp = File(dest.parentFile, "silero_vad.onnx.tmp")
            appContext.assets.open(ASSET_PATH).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            dest.delete()
            check(tmp.renameTo(dest)) { "could not move VAD model into place" }
            dest
        }.getOrNull()
    }

    /**
     * One standalone TinyASR VAD session: the recognizer's own Silero model and runtime, loaded
     * without a recognition pack. Not thread-safe; [SpeechGate] serialises its shared session
     * and gives long recordings one of their own, exactly as it did with the previous runtime.
     */
    internal class TinyVad private constructor(private var handle: Long) {

        /** Speech probability of one 512-sample window, or -1 when the native call failed. */
        fun prob(window: FloatArray): Float =
            if (handle == 0L) -1f else TinyAsrNative.vadProb(handle, window)

        fun reset() {
            if (handle != 0L) TinyAsrNative.vadReset(handle)
        }

        fun release() {
            if (handle != 0L) TinyAsrNative.vadFree(handle)
            handle = 0L
        }

        companion object {
            fun create(model: File): TinyVad? = runCatching {
                val handle = TinyAsrNative.vadLoad(model.absolutePath)
                if (handle == 0L) null else TinyVad(handle)
            }.getOrNull()
        }
    }
}
