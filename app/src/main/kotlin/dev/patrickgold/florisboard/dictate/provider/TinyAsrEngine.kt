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
import dev.patrickgold.florisboard.dictate.audio.SpeechGate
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

/** One word the recognizer wrote, with when it was said (seconds from the recording's start). */
internal data class TimedWord(val text: String, val start: Float, val end: Float, val join: Boolean = false)

/** The timed words of one JSON word array; a bare string is a word without times. */
internal fun timedWords(words: org.json.JSONArray?): List<TimedWord> {
    if (words == null) return emptyList()
    val out = mutableListOf<TimedWord>()
    for (i in 0 until words.length()) {
        val obj = words.optJSONObject(i)
        val text = obj?.optString("text") ?: words.optString(i)
        if (text.isBlank()) continue
        out += TimedWord(
            text = text,
            start = obj?.optDouble("start", 0.0)?.toFloat() ?: 0f,
            end = obj?.optDouble("end", 0.0)?.toFloat() ?: 0f,
            join = obj?.optBoolean("join", false) ?: false,
        )
    }
    return out
}

/** Timed words as running text, joined the way every other transcript piece is. */
internal fun joinTimedWords(words: List<TimedWord>): String {
    val out = StringBuilder()
    for (word in words) {
        if (word.text.isNotBlank()) {
            TranscriptJoin.appendPiece(out, word.text, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS)
        }
    }
    return out.toString()
}

/**
 * Official's rescue (2027-01-01), in Kotlin over this fork's JNI: TinyASR sometimes stops writing
 * in the middle of a recording, and the same seconds decoded by themselves, with a little silence
 * before them, come out right. Every stretch of speech is checked against the times of the words;
 * a stretch with no word is decoded again on its own and spliced in. A dictation that loses its
 * second half is worse than one with a wrong word. If the VAD cannot run, nothing is rescued and
 * the transcript stands as it was.
 */
internal class TinyAsrRescue(
    private val models: Long,
    private val lang: String,
    private val customWords: List<String>,
    vadFile: File,
) {
    private val vad: SpeechGate.TinyVad? = SpeechGate.TinyVad.create(vadFile)

    fun close() {
        runCatching { vad?.release() }
    }

    private fun speech(audio: FloatArray): BooleanArray? {
        val detector = vad ?: return null
        detector.reset()
        val chunks = audio.size / CHUNK
        val out = BooleanArray(chunks)
        var on = false
        val window = FloatArray(CHUNK)
        for (i in 0 until chunks) {
            audio.copyInto(window, 0, i * CHUNK, (i + 1) * CHUNK)
            val p = detector.prob(window)
            if (p < 0f) return null
            on = p > 0.5f || (on && p > 0.35f)
            out[i] = on
        }
        return out
    }

    private fun decode(audio: FloatArray, beamOverride: Int? = null): List<TimedWord> {
        val pass = TinyAsrFilePass(models, lang, customWords, beamOverride)
        try {
            pass.push(audio)
            pass.finish()
            while (pass.next() != null) {
                // Drained for its timed words.
            }
            return pass.words.toList()
        } finally {
            pass.close()
        }
    }

    /**
     * [words] with what was said between them and not written: at least [least] seconds of speech.
     * [audio] starts at [start] seconds, as the words count; only up to [until] is looked at.
     */
    fun complete(
        audio: FloatArray,
        start: Float,
        words: List<TimedWord>,
        until: Float,
        least: Float,
    ): List<TimedWord> {
        val heard = speech(audio) ?: return words
        val lost = lostStretches(heard, start, words, until, least)
        if (lost.isEmpty()) return words
        val out = words.toMutableList()
        for ((from, to) in lost) {
            val lead = (LEAD * RATE).toInt()
            val pieceAudio = cut(audio, from - start - 0.1f, to - start + 0.1f)
            val piece = FloatArray(lead + pieceAudio.size + lead)
            pieceAudio.copyInto(piece, lead)
            var found = decode(piece).toMutableList()
            if (found.isEmpty()) {
                // The two searches fail on different recordings.
                val beam = HindiBias.beamFor(lang)
                found = decode(piece, beamOverride = if (beam == 1) 0 else 1).toMutableList()
            }
            if (found.isEmpty()) continue
            val shifted = found.map { word ->
                word.copy(
                    start = (word.start + from - 0.1f - LEAD).coerceIn(from, to),
                    end = (word.end + from - 0.1f - LEAD).coerceIn(from, to),
                )
            }.toMutableList()
            val at = out.indexOfFirst { it.start >= from }.takeIf { it >= 0 } ?: out.size
            // The end of the word before it may have been heard a second time.
            if (at > 0 && sameWord(shifted.first().text, out[at - 1].text)) shifted.removeAt(0)
            out.addAll(at, shifted)
        }
        return out
    }

    companion object {
        /** Speech without a word that counts as lost. Longer than the slack in the word times. */
        const val LOST = 0.9f

        /** The same for a recording with no word at all, which may be a single "yes". */
        const val LOST_ALL = 0.2f

        private const val RATE = 16_000f
        private const val CHUNK = 512
        private const val CHUNK_SECONDS = CHUNK / RATE
        private const val LEAD = 0.3f

        /** When the sound of a word is over: never sooner than such a word can be said. */
        fun sounded(word: TimedWord): Float {
            val least = word.text.filter { it.isLetterOrDigit() }
                .sumOf { if (wide(it)) 0.16 else 0.06 }.toFloat()
            return maxOf(word.end, word.start + least)
        }

        private fun wide(c: Char): Boolean =
            c in '\u3000'..'\u30FF' || c in '\u3400'..'\u4DBF' ||
                c in '\u4E00'..'\u9FFF' || c in '\uFF00'..'\uFFEF'

        private fun sameWord(a: String, b: String): Boolean {
            fun plain(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
            return plain(a) == plain(b)
        }

        private fun cut(audio: FloatArray, from: Float, to: Float): FloatArray {
            fun at(t: Float) = (t.coerceAtLeast(0f) * RATE).toInt().coerceAtMost(audio.size)
            val a = at(from)
            val b = maxOf(at(to), a)
            return audio.copyOfRange(a, b)
        }

        private fun ends(speech: BooleanArray, from: Int, to: Int): Pair<Float, Float>? {
            var first = -1
            var last = -1
            for (i in from until to) {
                if (speech[i]) {
                    if (first < 0) first = i
                    last = i
                }
            }
            if (first < 0) return null
            return (first - from) * CHUNK_SECONDS to (last + 1 - from) * CHUNK_SECONDS
        }

        /** The stretches, from first to last speech, where no word was written. */
        internal fun lostStretches(
            speech: BooleanArray,
            start: Float,
            words: List<TimedWord>,
            until: Float,
            least: Float,
        ): List<Pair<Float, Float>> {
            val gaps = mutableListOf<Pair<Float, Float>>()
            var from = start
            for (word in words) {
                gaps += from to word.start
                from = sounded(word)
            }
            gaps += from to until
            val out = mutableListOf<Pair<Float, Float>>()
            for ((gapFrom, gapTo) in gaps) {
                fun index(t: Float) = (((t - start) / CHUNK_SECONDS).coerceAtLeast(0f).toInt())
                    .coerceAtMost(speech.size)
                val a = index(gapFrom)
                val b = index(gapTo)
                if (b <= a) continue
                val (first, last) = ends(speech, a, b) ?: continue
                val amount = (a until b).count { speech[it] } * CHUNK_SECONDS
                if (amount < least) continue
                val base = start + a * CHUNK_SECONDS
                out += (base + first) to (base + last)
            }
            return out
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
internal class TinyAsrLiveSession(
    private val models: Long,
    private val lang: String,
    private val customWords: List<String> = emptyList(),
    vadFile: File? = null,
) {

    private var session: Long = TinyAsrNative.sessionNew(models, lang, HindiBias.beamFor(lang))
    private val committed = StringBuilder()
    private var partial: String = ""

    // Rescue: the audio behind the last final word is kept, to look for words that were lost.
    private val rescue: TinyAsrRescue? = vadFile?.let { TinyAsrRescue(models, lang, customWords, it) }
    private var keptAudio = FloatArray(0)
    private var droppedSamples = 0
    private var lastCommitEnd = 0f

    init {
        if (session == 0L) {
            throw DictateApiException(
                DictateApiException.Kind.UNKNOWN,
                "TinyASR live session could not start: ${TinyAsrNative.lastError()}",
            )
        }
        HindiBias.applyToSession(session, lang, customWords)
    }

    val text: String
        get() = TranscriptJoin.join(committed.toString(), partial, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS)

    /** Feeds 16 kHz mono float audio; returns true when [text] changed. */
    fun push(pcm: FloatArray): Boolean {
        if (session == 0L || pcm.isEmpty()) return false
        if (rescue != null) keptAudio += pcm
        return applyEvents(TinyAsrNative.sessionPush(session, pcm))
    }

    /** Flushes the open sentence (the accurate final pass) and returns the whole transcript. */
    fun finish(): String {
        if (session != 0L) {
            // Whoever taps stop does it right behind the last word, and without a pause there
            // TinyASR takes the sentence for broken off and ends it in "...".
            val silence = FloatArray(6_400)
            if (rescue != null) keptAudio += silence
            applyEvents(TinyAsrNative.sessionPush(session, silence))
            applyEvents(TinyAsrNative.sessionFinish(session))
            // What was said behind the last final word, or all of it if there was none.
            val rescue = rescue
            if (rescue != null && keptAudio.isNotEmpty()) {
                val start = droppedSamples / 16_000f
                val end = (droppedSamples + keptAudio.size) / 16_000f
                val least = if (lastCommitEnd == 0f) TinyAsrRescue.LOST_ALL else TinyAsrRescue.LOST
                val rest = runCatching {
                    rescue.complete(keptAudio, start, emptyList(), end, least)
                }.getOrDefault(emptyList())
                val piece = joinTimedWords(rest)
                if (piece.isNotBlank()) {
                    TranscriptJoin.appendPiece(
                        committed, piece, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS,
                    )
                }
            }
        }
        partial = ""
        return committed.toString().trim()
    }

    fun close() {
        if (session != 0L) TinyAsrNative.sessionFree(session)
        session = 0L
        runCatching { rescue?.close() }
        keptAudio = FloatArray(0)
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
                    val words = timedWords(event.optJSONArray("words"))
                    val completed = completeCommit(words)
                    appendWords(committed, completed)
                    partial = ""
                }
                "replace" -> {
                    committed.setLength(0)
                    val words = timedWords(event.optJSONArray("words"))
                    appendWords(committed, words)
                    words.lastOrNull()?.let { lastCommitEnd = TinyAsrRescue.sounded(it) }
                    partial = ""
                }
                // "eou" only reports the pause; the commit that follows carries the words.
            }
        }
        return text != before
    }

    private fun appendWords(out: StringBuilder, words: List<TimedWord>) {
        val piece = joinTimedWords(words)
        if (piece.isNotBlank()) {
            TranscriptJoin.appendPiece(out, piece, TranscriptJoin.DEFAULT_TIGHTENING_SYMBOLS)
        }
    }

    /** A commit with its lost stretches rescued, and the kept audio trimmed behind it. */
    private fun completeCommit(words: List<TimedWord>): List<TimedWord> {
        val end = words.lastOrNull()?.let { TinyAsrRescue.sounded(it) } ?: return words
        val rescue = rescue
        val completed = if (rescue == null || keptAudio.isEmpty()) {
            words
        } else {
            runCatching {
                rescue.complete(
                    keptAudio, droppedSamples / 16_000f, words, end, TinyAsrRescue.LOST,
                )
            }.getOrDefault(words)
        }
        lastCommitEnd = end
        val keepFrom = (end * 16_000f).toInt().coerceIn(droppedSamples, droppedSamples + keptAudio.size)
        if (keepFrom > droppedSamples) {
            keptAudio = keptAudio.copyOfRange(keepFrom - droppedSamples, keptAudio.size)
            droppedSamples = keepFrom
        }
        return completed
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
internal class TinyAsrFilePass(
    models: Long,
    lang: String,
    customWords: List<String> = emptyList(),
    beamOverride: Int? = null,
) {

    private var file: Long = TinyAsrNative.fileNew(models, lang, beamOverride ?: HindiBias.beamFor(lang))

    /** Every timed word drained so far, for the rescue check against the speech. */
    val words = mutableListOf<TimedWord>()

    init {
        if (file == 0L) {
            throw DictateApiException(
                DictateApiException.Kind.UNKNOWN,
                "TinyASR transcription could not start: ${TinyAsrNative.lastError()}",
            )
        }
        HindiBias.applyToFile(file, lang, customWords)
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
        val drained = timedWords(pieces)
        words += drained
        return joinTimedWords(drained).ifBlank { null }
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

    /**
     * How strongly the user's own custom words are favoured, per letter group. Official measured
     * 2027-01-01: the library default 1.3 left names misheard, 2.0 wrote them right without
     * inventing unsaid words, 2.5 began to invent. The seed alone keeps the library default;
     * only a dictation carrying custom words runs at the stronger score, custom words first.
     */
    private const val CUSTOM_WORD_SCORE = 2.0f

    private fun contextFor(lang: String, customWords: List<String>): Triple<String, String?, Float>? {
        val custom = customWords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val seed = when {
            isHindi(lang) -> TITLE to "$DESCRIPTION $ROMAN_DESCRIPTION"
            isEnglish(lang) -> ENGLISH_TITLE to ENGLISH_DESCRIPTION
            else -> null
        }
        if (custom.isEmpty()) return seed?.let { Triple(it.first, it.second, 0f) }
        val title = (custom + listOfNotNull(seed?.first)).joinToString(" ")
        return Triple(title, seed?.second, CUSTOM_WORD_SCORE)
    }

    fun applyToSession(session: Long, lang: String, customWords: List<String> = emptyList()) {
        contextFor(lang, customWords)?.let { (title, description, score) ->
            TinyAsrNative.sessionSetContext(session, title, description, score)
        }
    }

    fun applyToFile(file: Long, lang: String, customWords: List<String> = emptyList()) {
        contextFor(lang, customWords)?.let { (title, description, score) ->
            TinyAsrNative.fileSetContext(file, title, description, score)
        }
    }
}
