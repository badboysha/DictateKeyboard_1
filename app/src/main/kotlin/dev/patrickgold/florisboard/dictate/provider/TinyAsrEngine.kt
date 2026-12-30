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

import dev.patrickgold.florisboard.dictate.TranscriptJoin
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The loaded TinyASR pack, shared by the one-shot provider and the live session: one download,
 * one model in RAM (~100 MB), both sections. Mirrors the recognizer caches the sherpa models used:
 * process-wide, one pack at a time, freed on idle or memory pressure, never mid-decode.
 */
internal object TinyAsrEngine {

    private var key: String? = null
    private var models: Long = 0L
    private var modelId: String? = null
    private var activeUsers = 0
    private var releasePending = false

    @Volatile
    var idleUnloadMillis: Long = 0L
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "tinyasr-idle-unload").apply { isDaemon = true }
    }
    private var idleFuture: ScheduledFuture<*>? = null

    /**
     * The native models handle for the pack in [modelDir], loading it if needed. Borrowed: pair
     * every call with [endUse]. Throws [DictateApiException] with the library's own reason when
     * the pack cannot load (missing, corrupt, wrong version) — never a silent empty transcript.
     */
    @Synchronized
    fun acquire(modelDir: File, numThreads: Int): Long {
        idleFuture?.cancel(false)
        idleFuture = null
        val asr = File(modelDir, LocalTranscriptionProvider.TINY_ASR_MODEL)
        val vad = File(modelDir, LocalTranscriptionProvider.VAD)
        if (!asr.exists() || !vad.exists()) {
            throw DictateApiException(
                DictateApiException.Kind.UNKNOWN,
                "On-device model '${modelDir.name}' is not installed",
            )
        }
        val cacheKey = modelDir.absolutePath
        if (models == 0L || cacheKey != key) {
            freeNow()
            val loaded = TinyAsrNative.load(asr.absolutePath, vad.absolutePath)
            if (loaded == 0L) {
                throw DictateApiException(
                    DictateApiException.Kind.UNKNOWN,
                    "TinyASR model '${modelDir.name}' could not load: ${TinyAsrNative.lastError()}",
                )
            }
            // Two threads is where the library's own Android measurement stops gaining.
            TinyAsrNative.setThreads(loaded, numThreads.coerceIn(1, 2))
            models = loaded
            key = cacheKey
            modelId = modelDir.name
            LocalTranscriptionProvider.markResident(modelDir.name, loaded = true)
        }
        releasePending = false
        activeUsers++
        return models
    }

    @Synchronized
    fun endUse() {
        if (activeUsers > 0) activeUsers--
        if (activeUsers == 0) {
            if (releasePending) freeNow() else armIdle()
        }
    }

    /** Requests freeing the pack from RAM; deferred while a decode is in flight. */
    @Synchronized
    fun unload() {
        if (activeUsers > 0) {
            releasePending = true
            return
        }
        freeNow()
    }

    private fun freeNow() {
        idleFuture?.cancel(false)
        idleFuture = null
        if (models != 0L) TinyAsrNative.free(models)
        models = 0L
        key = null
        modelId?.let { LocalTranscriptionProvider.markResident(it, loaded = false) }
        modelId = null
        releasePending = false
    }

    private fun armIdle() {
        idleFuture?.cancel(false)
        idleFuture = null
        val delay = idleUnloadMillis
        if (delay > 0 && models != 0L) {
            idleFuture = scheduler.schedule({ unload() }, delay, TimeUnit.MILLISECONDS)
        }
    }
}

/**
 * One live TinyASR session and the transcript it has settled so far.
 *
 * The library emits JSON events per push: `partial` (open + tail words, replaces the previous
 * partial), `commit` (final words after the full-context re-decode at a pause, appended), `eou`
 * (end-of-turn probability, informational here) and, on finish with a paragraph model we do not
 * ship, `replace`. [text] is committed words plus the current partial — the whole transcript,
 * which is what the live preview wants.
 */
internal class TinyAsrLiveSession(models: Long, lang: String) {

    private var session: Long = TinyAsrNative.sessionNew(models, lang)
    private val committed = StringBuilder()
    private var partial: String = ""

    init {
        if (session == 0L) {
            throw DictateApiException(
                DictateApiException.Kind.UNKNOWN,
                "TinyASR live session could not start: ${TinyAsrNative.lastError()}",
            )
        }
    }

    val text: String
        get() = TranscriptJoin.join(committed.toString(), partial, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS)

    /** Feeds 16 kHz mono float audio; returns true when [text] changed. */
    fun push(pcm: FloatArray): Boolean {
        if (session == 0L || pcm.isEmpty()) return false
        return applyEvents(TinyAsrNative.sessionPush(session, pcm))
    }

    /** Flushes the open sentence (the accurate final pass) and returns the whole transcript. */
    fun finish(): String {
        if (session != 0L) applyEvents(TinyAsrNative.sessionFinish(session))
        partial = ""
        return committed.toString().trim()
    }

    fun close() {
        if (session != 0L) TinyAsrNative.sessionFree(session)
        session = 0L
    }

    private fun applyEvents(json: String): Boolean {
        if (json.isBlank()) return false
        val before = text
        val events = JSONArray(json)
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            when (event.optString("type")) {
                "partial" -> partial = joinWords(event.optJSONArray("open"), event.optJSONArray("tail"))
                "commit" -> {
                    appendWords(committed, event.optJSONArray("words"))
                    partial = ""
                }
                "replace" -> {
                    committed.setLength(0)
                    appendWords(committed, event.optJSONArray("words"))
                    partial = ""
                }
                // "eou" only reports the pause; the commit that follows carries the words.
            }
        }
        return text != before
    }

    private fun appendWords(out: StringBuilder, words: JSONArray?) {
        val piece = joinWords(words)
        if (piece.isNotBlank()) {
            TranscriptJoin.appendPiece(out, piece, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS)
        }
    }

    private fun joinWords(vararg arrays: JSONArray?): String {
        val out = StringBuilder()
        for (array in arrays) {
            if (array == null) continue
            for (i in 0 until array.length()) {
                // Words arrive as objects ({text,start,end}); a bare string is taken as-is.
                val word = array.optJSONObject(i)?.optString("text") ?: array.optString(i)
                if (word.isNotBlank()) {
                    TranscriptJoin.appendPiece(out, word, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS)
                }
            }
        }
        return out.toString()
    }
}

/**
 * The finished-recording pass: full-context decode of a whole file, drained piece by piece so an
 * hour-long recording never sits in RAM. [next] returns null when more audio is needed (or, after
 * [finish], when everything is drained).
 */
internal class TinyAsrFilePass(models: Long, lang: String) {

    private var file: Long = TinyAsrNative.fileNew(models, lang)

    init {
        if (file == 0L) {
            throw DictateApiException(
                DictateApiException.Kind.UNKNOWN,
                "TinyASR transcription could not start: ${TinyAsrNative.lastError()}",
            )
        }
    }

    fun push(pcm: FloatArray) {
        if (file != 0L && pcm.isNotEmpty()) TinyAsrNative.filePush(file, pcm)
    }

    fun finish() {
        if (file != 0L) TinyAsrNative.fileFinish(file)
    }

    /** The next settled piece of text, or null when the library needs more audio / is done. */
    fun next(): String? {
        if (file == 0L) return null
        val json = TinyAsrNative.fileNext(file) ?: return null
        val pieces = JSONArray(json)
        val out = StringBuilder()
        for (i in 0 until pieces.length()) {
            val piece = pieces.optJSONObject(i)?.optString("text").orEmpty()
            if (piece.isNotBlank()) {
                TranscriptJoin.appendPiece(out, piece, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS)
            }
        }
        return out.toString().ifBlank { null }
    }

    fun close() {
        if (file != 0L) TinyAsrNative.fileFree(file)
        file = 0L
    }
}
