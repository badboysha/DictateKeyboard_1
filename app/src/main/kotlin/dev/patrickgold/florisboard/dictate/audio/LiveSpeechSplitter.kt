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
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Long-form auto-split (issue #170): TinyASR's own Silero VAD watches the microphone feed, and a
 * pause of [pauseThresholdMs] after speech cuts the segment so it can be transcribed in the
 * background while recording continues. The same VAD model and runtime the on-device recognizer
 * uses — no second speech engine ships for this.
 *
 * A cut is placed in the pause, not at the moment it is decided. The verdict can arrive after the
 * speaker went on, because the VAD only reports speech once 0.25 s of it are in, and a cut at that
 * moment split the next word in two: "Please... Please meet me", or a lost "I" (2026-11-04). So
 * [onPause] is told the sample at which to cut, counted like [RecordingController]'s capture, and
 * the recorder hands everything after it to the next segment.
 *
 * @param pauseThresholdMs how long a pause must last (after speech) before a cut is fired.
 * @param onPause invoked (on the worker thread) when a qualifying pause is detected, with the cut
 *   position as a sample count since the recording started; must be cheap and thread-safe (e.g.
 *   it hands off to a coroutine).
 */
class LiveSpeechSplitter(
    context: Context,
    private val pauseThresholdMs: Int,
    private val onPause: (cutAtSample: Long) -> Unit,
) {
    private val appContext = context.applicationContext
    private val queue = LinkedBlockingQueue<Event>()
    @Volatile private var running = false
    private var worker: Thread? = null

    fun start() {
        if (running) return
        running = true
        worker = Thread({ loop() }, "dictate-vad-split").also {
            it.isDaemon = true
            it.start()
        }
    }

    /** Called on the capture thread: copies the frame and hands it to the worker. Must stay non-blocking. */
    fun feed(pcm16: ByteArray, len: Int) {
        if (running) queue.offer(Event.Audio(pcm16ToShorts(pcm16, len)))
    }

    /** After a cut (manual or auto), require fresh speech before the next auto-cut can fire. */
    fun notifyCut() {
        queue.offer(Event.Reset)
    }

    fun release() {
        running = false
        worker?.interrupt()
        worker = null
        queue.clear()
    }

    private fun loop() {
        val model = SpeechGate.ensureVadModel(appContext) ?: return
        val vad = SpeechGate.TinyVad.create(model) ?: return

        val window = FloatArray(SpeechGate.VAD_WINDOW)
        var filled = 0
        // Samples taken in since the recording started: the same count as the recorder's, so a cut
        // position computed here means the same moment in its file.
        var processed = 0L
        val windowMs = SpeechGate.VAD_WINDOW * 1000 / AudioDecode.TARGET_SAMPLE_RATE
        val fallbackWindows = ((pauseThresholdMs + windowMs - 1) / windowMs).coerceAtLeast(1)

        // Speech is only "detected" once 0.25 s of it are in, and stays detected through the
        // first 0.25 s of silence after it — the hangover [cutPosition] counts back with.
        var hadSpeech = false
        var speechWindows = 0
        var silentWindows = 0

        fun resetDetector() {
            filled = 0
            hadSpeech = false
            speechWindows = 0
            silentWindows = 0
            vad.reset()
        }

        try {
            while (running) {
                val event = try {
                    queue.poll(200, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue
                if (event is Event.Reset) {
                    resetDetector()
                    continue
                }
                val chunk = (event as Event.Audio).samples
                var idx = 0
                while (idx < chunk.size) {
                    val take = minOf(SpeechGate.VAD_WINDOW - filled, chunk.size - idx)
                    var k = 0
                    while (k < take) {
                        window[filled + k] = chunk[idx + k] / 32768f
                        k++
                    }
                    filled += take
                    idx += take
                    processed += take
                    if (filled < SpeechGate.VAD_WINDOW) continue
                    filled = 0
                    val prob = vad.prob(window)
                    if (prob < 0f) return // native VAD faulted; manual cutting still works
                    if (prob >= THRESHOLD) {
                        speechWindows++
                        if (speechWindows * SpeechGate.VAD_WINDOW >= MIN_SPEECH_SAMPLES) {
                            hadSpeech = true
                            silentWindows = 0
                        }
                    } else if (hadSpeech) {
                        speechWindows = 0
                        silentWindows++
                        // The first quarter second of silence is the VAD's hangover, not yet
                        // counted as silence — [cutPosition] counts back through it.
                        val countedSilent = silentWindows - VAD_MIN_SILENCE_SAMPLES / SpeechGate.VAD_WINDOW
                        if (countedSilent >= fallbackWindows) {
                            val cutAt = cutPosition(processed, countedSilent)
                            resetDetector()
                            runCatching { onPause(cutAt) }
                        }
                    } else {
                        speechWindows = 0
                    }
                }
            }
        } catch (_: Throwable) {
            // Fail silent — manual cutting still works.
        } finally {
            vad.release()
        }
    }

    private sealed interface Event {
        data class Audio(val samples: ShortArray) : Event
        data object Reset : Event
    }

    internal companion object {
        /** Speech probability at or over this is speech. */
        const val THRESHOLD = 0.5f

        /** Speech shorter than this never opens a segment. */
        const val MIN_SPEECH_SAMPLES = AudioDecode.TARGET_SAMPLE_RATE / 4

        /** The VAD's silence hangover in samples: it reports silence only after this much of it. */
        const val VAD_MIN_SILENCE_SAMPLES = AudioDecode.TARGET_SAMPLE_RATE / 4

        /**
         * Where to cut, as a sample count since the recording started, when the VAD has been
         * silent for [silentWindows] windows up to [processed]. The VAD turned silent
         * [silentWindows] windows ago, and it does so a quarter of a second after the speech
         * actually stopped; the only stretch known to be silence is that quarter second, so the
         * cut goes into its middle — an eighth of a second clear of the last word and of
         * anything said after it. Nothing earlier than the start of the recording.
         */
        fun cutPosition(processed: Long, silentWindows: Int): Long =
            (processed - silentWindows.toLong() * SpeechGate.VAD_WINDOW - VAD_MIN_SILENCE_SAMPLES / 2)
                .coerceAtLeast(0L)
    }
}

/** A copy of the first [len] bytes of little-endian PCM16 as samples; the recorder reuses its buffer. */
internal fun pcm16ToShorts(pcm16: ByteArray, len: Int): ShortArray = ShortArray(len / 2) {
    ((pcm16[2 * it].toInt() and 0xff) or (pcm16[2 * it + 1].toInt() shl 8)).toShort()
}
