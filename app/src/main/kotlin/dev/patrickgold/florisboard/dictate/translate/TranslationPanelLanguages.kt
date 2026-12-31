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
 * Only [Category.BASIC] runs on the phone: Hindi ⇄ English through the Bergamot pack, no internet
 * and no key, exactly like the translate bar. Every other language is a name on a card and nothing
 * more — the translation is one AI prompt on the user's own provider key, so there is no pack to
 * download, no credit and no server of ours in between.
 */
object TranslationPanelLanguages {

    enum class Category { BASIC, INDIAN, INTERNATIONAL }

    data class PanelLanguage(
        val code: String,
        val name: String,
        val category: Category,
    ) {
        /** On-device (Bergamot Hindi ⇄ English); everything else needs the user's AI key. */
        val offline: Boolean get() = category == Category.BASIC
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
    enum class Action { EMPTY, SAME_LANGUAGE, OFFLINE, AI }

    /**
     * The route for [target] and the field's [text]: nothing to translate, already in the target
     * language (only the offline pair can be told apart this cheaply), the on-device pair, or the
     * user's AI key. [hinglishWords] is the keyboard's own Roman-Hindi list, so short chat
     * spellings count as Hindi here exactly as they do everywhere else.
     */
    fun actionFor(
        target: PanelLanguage,
        text: String,
        hinglishWords: Set<String>,
        englishWords: Set<String>,
    ): Action = when {
        text.isBlank() -> Action.EMPTY
        !target.offline -> Action.AI
        // A third script (Tamil, Arabic, Cyrillic…) is neither side of the offline pair; feeding
        // it to the Hindi⇄English model would only garble it, so even a Basic card goes to the key.
        text.any { it.isLetter() && it.code >= 128 && it !in 'ऀ'..'ॿ' } -> Action.AI
        target.code == "en" && !looksHindi(text, hinglishWords, englishWords) -> Action.SAME_LANGUAGE
        target.code == "hi" && looksHindi(text, hinglishWords, englishWords) -> Action.SAME_LANGUAGE
        else -> Action.OFFLINE
    }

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
