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

    private var session: Long = TinyAsrNative.sessionNew(models, lang, HindiBias.beamFor(lang))
    private val committed = StringBuilder()
    private var partial: String = ""

    init {
        if (session == 0L) {
            throw DictateApiException(
                DictateApiException.Kind.UNKNOWN,
                "TinyASR live session could not start: ${TinyAsrNative.lastError()}",
            )
        }
        HindiBias.applyToSession(session, lang)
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

    private var file: Long = TinyAsrNative.fileNew(models, lang, HindiBias.beamFor(lang))

    init {
        if (file == 0L) {
            throw DictateApiException(
                DictateApiException.Kind.UNKNOWN,
                "TinyASR transcription could not start: ${TinyAsrNative.lastError()}",
            )
        }
        HindiBias.applyToFile(file, lang)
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

/**
 * Hindi dictation hears two languages at once: Hindi sentences with English words inside
 * them (meeting, report, battery, WhatsApp). The pack knows both, but without a hint the
 * English word loses to a Hindi sound-alike. The library's context biasing is that hint —
 * raw text whose words the decoder favours — so Hindi sessions and file passes are seeded
 * with the English words Hindi speech actually carries, plus everyday Hindi phrases in
 * both scripts Hindi is actually written in: Devanagari and Roman Hinglish (kal, abhi,
 * nahi, chahiye, kese, skta, wala), because the Roman script setting is where much of
 * that speech lands. One seed serves all three script settings: the recognizer's native
 * transcript is always Mixed and the script conversion happens afterwards, so the spoken
 * words being favoured are the same whichever script they are finally written in — and a
 * Roman word the decoder does emit converts back to Devanagari through the same
 * dictionary the Devanagari script already uses. The English words stay in the title,
 * favoured most; the Hindi phrases sit in the description, so neither side drowns the
 * other. English sessions get their own seed the same way, so whichever of the two languages
 * is chosen it is read at its best; other languages are untouched. Hindi and English also
 * decode with a wider beam (6 against the library default 4): the full-context pass is many
 * times faster than realtime, and the wider search is where a code-switched word survives
 * instead of being pruned early.
 */
internal object HindiBias {

    private const val TITLE =
        "WhatsApp Telegram YouTube Google Gemini Gmail Chrome Android iPhone Samsung OTP WiFi " +
            "UPI QR meeting report office phone battery charge charger screenshot password " +
            "login download upload update setting settings screen keyboard notification " +
            "calendar reminder Bluetooth headphone speaker gallery browser search delete " +
            "edit copy paste backup restore online offline internet network signal recharge " +
            "balance payment delivery account customer message video photo camera file " +
            "folder document project laptop computer mobile call time date number address " +
            "ticket hotel problem question answer result exam class teacher student news " +
            "movie song game match team player cricket football market station train " +
            "hospital doctor college school bank job business family friend party birthday"

    private const val DESCRIPTION =
        "कल meeting में जाना है report भी भेजनी है phone charge कर दो battery low है " +
            "मुझे call करना है message भेज दो office में काम है घर आ जाओ खाना खा लिया " +
            "क्या हाल है ठीक है बहुत अच्छा जल्दी करो देर हो गई है मुझे नहीं पता " +
            "वह कब आएगा तुम कहाँ हो मैं घर में हूँ अभी आता हूँ बाद में बात करते हैं"

    /**
     * The same everyday Hindi in Roman Hinglish, the way it is typed and the way the Roman
     * script setting writes it — including the short forms that spelling actually uses
     * (e, kese, skta), which the transcript cleanup then writes out in full (ye, kaise,
     * sakta). Kept to the common words and phrases: a longer list would slow the decoder's
     * favouring and start drowning the English title words.
     */
    private const val ROMAN_DESCRIPTION =
        "kal meeting me jana hai report bhi bhejni hai phone charge kar do battery low hai " +
            "mujhe call karna hai message bhej do office me kaam hai ghar aa jao khana kha liya " +
            "kya haal hai theek hai bahut accha jaldi karo der ho gayi hai mujhe nahi pata " +
            "vo kab aayega tum kahan ho main ghar me hoon abhi aata hoon baad me baat karte hain " +
            "e kese ho skta hai aaj phir chahiye bhejna batao dekho suno wala wali wale " +
            "tumhe aapko kyun kaun lekin subah shaam hoga hogi aayega jayega ruk jao chalo " +
            "bata dena kar lena ho jayega nahi hoga"

    /**
     * English gets the same treatment in its own direction: the brands and everyday words an
     * English dictation in India actually carries, plus the names and places that otherwise
     * lose to a sound-alike. Kept apart from the Hindi seed on purpose — an English session
     * favoured toward Hindi phrases would hear them where they were never said.
     */
    private const val ENGLISH_TITLE =
        "WhatsApp Telegram YouTube Google Gemini Gmail Chrome Android iPhone Samsung OTP WiFi " +
            "UPI QR India Delhi Mumbai Hindi English meeting report office phone battery charge " +
            "screenshot password login download upload update settings keyboard notification " +
            "calendar reminder Bluetooth headphone browser online offline internet payment " +
            "delivery account message video photo camera document laptop computer"

    private const val ENGLISH_DESCRIPTION =
        "Please send me the report by tomorrow morning. I will call you when I reach home. " +
            "The meeting is at five in the evening. My phone battery is low, please charge it. " +
            "I have sent the message on WhatsApp. Let me know if you need anything else. " +
            "Thank you very much, see you tomorrow. I am going to the office now."

    private fun isHindi(lang: String): Boolean =
        lang.substringBefore('-').equals("hi", ignoreCase = true)

    private fun isEnglish(lang: String): Boolean =
        lang.substringBefore('-').equals("en", ignoreCase = true)

    /**
     * Beam width for the full-context pass: wider for Hindi and English, the two languages this
     * keyboard is dictated in, library default elsewhere.
     */
    fun beamFor(lang: String): Int = if (isHindi(lang) || isEnglish(lang)) 6 else 0

    fun applyToSession(session: Long, lang: String) {
        when {
            isHindi(lang) -> TinyAsrNative.sessionSetContext(
                session, TITLE, "$DESCRIPTION $ROMAN_DESCRIPTION", 0f,
            )
            isEnglish(lang) -> TinyAsrNative.sessionSetContext(
                session, ENGLISH_TITLE, ENGLISH_DESCRIPTION, 0f,
            )
        }
    }

    fun applyToFile(file: Long, lang: String) {
        when {
            isHindi(lang) -> TinyAsrNative.fileSetContext(
                file, TITLE, "$DESCRIPTION $ROMAN_DESCRIPTION", 0f,
            )
            isEnglish(lang) -> TinyAsrNative.fileSetContext(
                file, ENGLISH_TITLE, ENGLISH_DESCRIPTION, 0f,
            )
        }
    }
}
