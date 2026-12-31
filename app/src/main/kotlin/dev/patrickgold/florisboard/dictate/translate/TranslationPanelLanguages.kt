/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.translate

/**
 * The languages of the Translation panel: the grid that opens from the Smartbar's Translate button
 * and translates the text already standing in the app's field (selected, or the whole field) into
 * the tapped language, in place.
 *
 * Every language works both ways, and the user picks which with the panel's Offline/Online toggle
 * ([Mode], remembered): offline is a Bergamot pack on the phone (manual download, English as the
 * pivot — Hindi text to Tamil runs Hindi→English→Tamil), online is one AI prompt on the user's own
 * provider key. The app never switches mode by itself. The two exceptions are Punjabi and Assamese:
 * Mozilla ships no model for them, so offline they say so and only online translates them.
 */
object TranslationPanelLanguages {

    enum class Category { BASIC, INDIAN, INTERNATIONAL }

    /** Which engine the panel uses; the user's toggle, remembered across panel opens. */
    enum class Mode { OFFLINE, ONLINE }

    data class PanelLanguage(
        val code: String,
        val name: String,
        val category: Category,
    ) {
        /** A Bergamot pack exists for this language (English rides in every other pack). */
        val offlinePack: Boolean
            get() = code == TranslationCatalog.ENGLISH || TranslationCatalog.language(code) != null
    }

    val languages: List<PanelLanguage> = listOf(
        // Basic first, Hindi before English: the pair this keyboard is built around, offline.
        PanelLanguage("hi", "Hindi", Category.BASIC),
        PanelLanguage("en", "English", Category.BASIC),
        PanelLanguage("bn", "Bengali", Category.INDIAN),
        PanelLanguage("gu", "Gujarati", Category.INDIAN),
        PanelLanguage("kn", "Kannada", Category.INDIAN),
        PanelLanguage("ml", "Malayalam", Category.INDIAN),
        PanelLanguage("mr", "Marathi", Category.INDIAN),
        PanelLanguage("pa", "Punjabi", Category.INDIAN),
        PanelLanguage("ta", "Tamil", Category.INDIAN),
        PanelLanguage("te", "Telugu", Category.INDIAN),
        PanelLanguage("ur", "Urdu", Category.INDIAN),
        PanelLanguage("as", "Assamese", Category.INDIAN),
        PanelLanguage("es", "Spanish", Category.INTERNATIONAL),
        PanelLanguage("fr", "French", Category.INTERNATIONAL),
        PanelLanguage("de", "German", Category.INTERNATIONAL),
        PanelLanguage("ja", "Japanese", Category.INTERNATIONAL),
        PanelLanguage("ko", "Korean", Category.INTERNATIONAL),
        PanelLanguage("ar", "Arabic", Category.INTERNATIONAL),
        PanelLanguage("ru", "Russian", Category.INTERNATIONAL),
        PanelLanguage("pt", "Portuguese", Category.INTERNATIONAL),
        PanelLanguage("it", "Italian", Category.INTERNATIONAL),
        PanelLanguage("zh", "Chinese", Category.INTERNATIONAL),
        PanelLanguage("nl", "Dutch", Category.INTERNATIONAL),
        PanelLanguage("tr", "Turkish", Category.INTERNATIONAL),
        PanelLanguage("pl", "Polish", Category.INTERNATIONAL),
        PanelLanguage("id", "Indonesian", Category.INTERNATIONAL),
        PanelLanguage("vi", "Vietnamese", Category.INTERNATIONAL),
        PanelLanguage("th", "Thai", Category.INTERNATIONAL),
        PanelLanguage("fa", "Persian", Category.INTERNATIONAL),
        PanelLanguage("uk", "Ukrainian", Category.INTERNATIONAL),
        PanelLanguage("sv", "Swedish", Category.INTERNATIONAL),
        PanelLanguage("el", "Greek", Category.INTERNATIONAL),
    )

    fun byCategory(category: Category): List<PanelLanguage> =
        languages.filter { it.category == category }

    /** What tapping a card should do with [text], before any key/pack check. */
    enum class Action { EMPTY, SAME_LANGUAGE, OFFLINE, AI, OFFLINE_UNAVAILABLE }

    /** The route for a tap: what to do, and the language the text was read as. */
    data class Route(val action: Action, val sourceCode: String)

    /**
     * The route for [target] and the field's [text] in [mode]. The source language is read from
     * the text itself (script first, then the Hinglish/English word lists); the same language on
     * both sides is a no-op in either mode, never a garble. Offline never falls back to the key
     * and online never touches a pack — the toggle is the user's, full stop.
     */
    fun routeFor(
        target: PanelLanguage,
        text: String,
        mode: Mode,
        hinglishWords: Set<String>,
        englishWords: Set<String>,
    ): Route {
        if (text.isBlank()) return Route(Action.EMPTY, TranslationCatalog.ENGLISH)
        val source = detectSource(text, hinglishWords, englishWords)
        return when {
            source == target.code -> Route(Action.SAME_LANGUAGE, source)
            mode == Mode.ONLINE -> Route(Action.AI, source)
            !target.offlinePack || TranslationCatalog.route(source, target.code) == null ->
                Route(Action.OFFLINE_UNAVAILABLE, source)
            else -> Route(Action.OFFLINE, source)
        }
    }

    /**
     * The language [text] is read as, for routing: its script where the script names one language
     * (Bengali, Tamil, Thai, Greek…), Devanagari or mostly-Hinglish Roman as Hindi, other Roman as
     * English. Arabic script is split by its tell-tale letters (Urdu ے ھ ڑ, Persian گ چ پ ژ,
     * otherwise Arabic), Cyrillic by Ukrainian's і ї є ґ (otherwise Russian), and Marathi reads as
     * Hindi — same script, and the Hindi pack is the one on the phone.
     */
    fun detectSource(text: String, hinglishWords: Set<String>, englishWords: Set<String>): String {
        for (ch in text) {
            val code = when (ch) {
                in '\u0980'..'\u09FF' -> "bn"
                in '\u0A80'..'\u0AFF' -> "gu"
                in '\u0B80'..'\u0BFF' -> "ta"
                in '\u0C00'..'\u0C7F' -> "te"
                in '\u0C80'..'\u0CFF' -> "kn"
                in '\u0D00'..'\u0D7F' -> "ml"
                in '\u0E00'..'\u0E7F' -> "th"
                in '\u0370'..'\u03FF' -> "el"
                in '\u3040'..'\u30FF' -> "ja"
                in '\uAC00'..'\uD7AF' -> "ko"
                in '\u4E00'..'\u9FFF' -> "zh"
                else -> null
            }
            if (code != null) return code
        }
        if (text.any { it in '\u0600'..'\u06FF' }) return when {
            text.any { it in "ےھڑٹڈ" } -> "ur"
            text.any { it in "گچپژ" } -> "fa"
            else -> "ar"
        }
        if (text.any { it in '\u0400'..'\u04FF' }) {
            return if (text.any { it in "іїєґІЇЄҐ" }) "uk" else "ru"
        }
        if (looksHindi(text, hinglishWords, englishWords)) return "hi"
        // Roman script alone does not name a language: a Spanish text read as English would be
        // blocked as "already English" on the English card and garbled on every other. The
        // common Latin-script languages are told apart by their stopwords, two clear hits
        // beating English; anything else Roman is English, as before.
        val words = wordsOf(text)
        val english = englishHits(words, hinglishWords, englishWords)
        val latin = LATIN_STOPWORDS.maxByOrNull { (_, stops) -> words.count { it in stops } }
        if (latin != null) {
            val hits = words.count { it in latin.value }
            if (hits >= 2 && hits > english) return latin.key
        }
        return "en"
    }

    private val LATIN_STOPWORDS: Map<String, Set<String>> = mapOf(
        "es" to setOf("el", "la", "los", "las", "una", "que", "por", "para", "con", "esto"),
        "fr" to setOf("le", "les", "des", "une", "est", "je", "tu", "vous", "avec", "pour"),
        "de" to setOf("der", "die", "das", "und", "ist", "ich", "nicht", "ein", "eine", "mit"),
        "pt" to setOf("os", "as", "um", "uma", "que", "para", "com", "voce", "isso"),
        "it" to setOf("il", "lo", "gli", "una", "che", "per", "con", "sono", "questo"),
        "nl" to setOf("het", "een", "van", "ik", "niet", "dat", "met", "voor"),
        "id" to setOf("yang", "dan", "saya", "tidak", "ini", "untuk", "dengan"),
        "sv" to setOf("och", "det", "jag", "inte", "att", "med", "som"),
        "tr" to setOf("bir", "ve", "ben", "sen", "icin", "degil", "bu"),
        "pl" to setOf("nie", "sie", "jak", "czy", "jest", "dla", "tego"),
    )

    /**
     * Spellings that are ordinary words in both languages ("to" is तो and the English "to", "me"
     * is में and the English "me"). They prove nothing either way and are counted for neither
     * side — counting them as Hindi is what fed a 62-word English text to the Hindi→English
     * model as Hinglish, because "to … me … to" alone cleared the old two-hit bar.
     */
    private val AMBIGUOUS = setOf("to", "me", "hi", "na", "do", "so", "us", "is", "in", "a")

    private fun wordsOf(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }

    private fun hindiHits(words: List<String>, hinglishWords: Set<String>, englishWords: Set<String>) =
        words.count { it in hinglishWords && it !in englishWords && it !in AMBIGUOUS }

    private fun englishHits(words: List<String>, hinglishWords: Set<String>, englishWords: Set<String>) =
        words.count { it in englishWords && it !in hinglishWords && it !in AMBIGUOUS }

    /**
     * Whether [text] reads as Hindi: Devanagari anywhere, or its Roman words are mostly known
     * Hinglish. Both lists are counted and compared — an absolute hit count is not enough, since
     * a long English sentence collects a few Hinglish-looking spellings by chance. One known word
     * in a long English sentence ("the kal festival") is not Hindi; one in a two-word message
     * ("kal meeting") is.
     */
    fun looksHindi(text: String, hinglishWords: Set<String>, englishWords: Set<String>): Boolean {
        if (text.any { it in 'ऀ'..'ॿ' }) return true
        val words = wordsOf(text)
        if (words.isEmpty()) return false
        val hindi = hindiHits(words, hinglishWords, englishWords)
        if (hindi == 0) return false
        val english = englishHits(words, hinglishWords, englishWords)
        return hindi * 2 >= words.size || hindi > english
    }

    /**
     * Whether [text] is clearly English, strongly enough that a Hindi→English route must leave it
     * exactly as it stands instead of converting and translating it into garble. The translate bar
     * uses this when its source was picked (or persisted) as Hindi but English was typed into it.
     */
    fun clearlyEnglish(text: String, hinglishWords: Set<String>, englishWords: Set<String>): Boolean {
        if (text.any { it in 'ऀ'..'ॿ' }) return false
        val words = wordsOf(text)
        val english = englishHits(words, hinglishWords, englishWords)
        return english >= 2 && english > hindiHits(words, hinglishWords, englishWords) * 2
    }

    /** The AI instruction for [target]: short Hinglish understood, only the translation back. */
    fun promptFor(target: PanelLanguage): String =
        "Translate the text into ${target.name}. The text may be Hindi, Hinglish (Hindi written " +
            "in Roman letters, including short chat spellings like \"kese\", \"skta\", \"nhi\"), " +
            "English, or a mix of them — understand it as written. Reply with only the " +
            "translation in ${target.name}: no explanation, no quotes, no extra lines."
}
