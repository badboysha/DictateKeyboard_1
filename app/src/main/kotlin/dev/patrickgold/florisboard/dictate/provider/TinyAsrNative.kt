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

/**
 * JNI bridge to Telegram's TinyASR C API (`include/tinyasr.h`, library version 10), implemented in
 * `app/src/main/cpp/tinyasr_jni.cpp` against the static library `tools/build-tinyasr.sh` builds.
 *
 * Handles are native pointers as [Long]; 0 means the call failed and [lastError] says why. Returned
 * strings are the library's UTF-8 JSON, copied out in native code before the next call can
 * invalidate them. Audio is mono float32 at 16 kHz in [-1, 1]. One recognition is exactly one
 * language, named by code (`hi`, `en`, …); the library never guesses.
 */
internal object TinyAsrNative {

    init {
        System.loadLibrary("tinyasr_jni")
    }

    external fun version(): Int
    external fun lastError(): String

    /**
     * Standalone Silero VAD (the recognizer's own model/runtime, exposed by
     * `tools/tinyasr-vad.patch`): gate/split audio without loading a recognition pack.
     * [vadProb] takes exactly 512 samples at 16 kHz and answers 0..1, or -1 on failure.
     */
    external fun vadLoad(vadPath: String): Long
    external fun vadProb(vad: Long, pcm: FloatArray): Float
    external fun vadReset(vad: Long)
    external fun vadFree(vad: Long)

    /** Loads an uncompressed `.tzf` pack plus the Silero VAD `.onnx`; both are mandatory. */
    external fun load(asrPath: String, vadPath: String): Long
    external fun free(models: Long)
    external fun setThreads(models: Long, threads: Int)

    /**
     * Live streaming session: push audio, read JSON events, finish to flush the open sentence.
     * [beam] is the full-context re-decode width (0 = library default 4; streaming itself is
     * always greedy).
     */
    external fun sessionNew(models: Long, lang: String, beam: Int): Long

    /**
     * Context biasing from raw text (the library's tinyasr_session_set_context): words in
     * [title] are favoured most, then [description]; score <= 0 uses the library default.
     * Common one-piece words are filtered by the library itself.
     */
    external fun sessionSetContext(session: Long, title: String?, description: String?, score: Float)
    external fun sessionPush(session: Long, pcm: FloatArray): String
    external fun sessionFinish(session: Long): String
    external fun sessionFree(session: Long)

    /** Finished-recording pass: push chunks, drain [fileNext] until it returns null. */
    external fun fileNew(models: Long, lang: String, beam: Int): Long

    /** Context biasing for the file pass, as [sessionSetContext]. */
    external fun fileSetContext(file: Long, title: String?, description: String?, score: Float)
    external fun filePush(file: Long, pcm: FloatArray)
    external fun fileFinish(file: Long)
    external fun fileNext(file: Long): String?
    external fun fileFree(file: Long)

    /**
     * Spoken-language identification (tinylid, `include/tinylid.h`, in the same static library):
     * loads the decompressed `tinylid.bin` plus the Silero VAD it hears speech through. This is
     * what Automatic runs before recognition — the recognizer itself is always told one language.
     */
    external fun lidLoad(lidPath: String, vadPath: String): Long

    /**
     * Which of [candidates] (comma-separated codes, e.g. "hi,en,ta") is spoken in [pcm], as
     * "code probability" — the likeliest candidate even when its probability is low. Null when
     * there is no speech to judge or none of the candidates is known to the model.
     */
    external fun lidDetect(lid: Long, pcm: FloatArray, candidates: String): String?
    external fun lidFree(lid: Long)
}
