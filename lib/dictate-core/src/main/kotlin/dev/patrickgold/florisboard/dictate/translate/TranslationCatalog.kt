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
 * One file of a translation model, as it is served (a `.gz` release asset) and as it is installed
 * (unpacked, under [fileName]).
 *
 * [fileName] keeps Mozilla's own name because Marian picks its loader by the extension — a model saved
 * as plain `model` fails with "Unknown extension for model", which is how that was learned (#424).
 */
data class TranslationModelFile(
    val role: Role,
    val fileName: String,
    val url: String,
    val downloadBytes: Long,
    val installedBytes: Long,
    val sha256: String,
) {
    enum class Role { MODEL, SHORTLIST, VOCAB, SOURCE_VOCAB, TARGET_VOCAB }
}

/** A model translating [from] → [to]. One side is always English: Mozilla trains no other pairs. */
data class TranslationDirection(
    val from: String,
    val to: String,
    val architecture: String,
    val files: List<TranslationModelFile>,
) {
    val id: String get() = "$from-$to"
    val downloadBytes: Long get() = files.sumOf { it.downloadBytes }
    val installedBytes: Long get() = files.sumOf { it.installedBytes }

    fun file(role: TranslationModelFile.Role): TranslationModelFile? = files.firstOrNull { it.role == role }
}

/**
 * A language the translator can be taught — both of its directions, because that is what the user gets
 * to choose: a language in which text can be translated *from* and *to*. Downloaded and removed as one.
 */
data class TranslationLanguage(
    val code: String,
    val toEnglish: TranslationDirection,
    val fromEnglish: TranslationDirection,
) {
    val directions: List<TranslationDirection> get() = listOf(toEnglish, fromEnglish)
    val downloadBytes: Long get() = toEnglish.downloadBytes + fromEnglish.downloadBytes
    val installedBytes: Long get() = toEnglish.installedBytes + fromEnglish.installedBytes

    /** Mozilla's code as a BCP-47 tag, for display names and for matching a detected language. */
    val languageTag: String get() = code.replace('_', '-')
}

/**
 * The on-device translator's languages (issue #424): Mozilla's Firefox Translations models, pinned
 * to Mozilla's own bucket by `tools/bergamot/prepare_models.py`, which also generates the list.
 * Every Translation-panel language with a Mozilla model in both directions is here; Punjabi and
 * Assamese have none and stay online-only.
 *
 * English is the hub. It needs no download of its own — every language's pack already carries the
 * directions to and from it — and every pair without English on one side runs through it in two steps.
 */
object TranslationCatalog {
    const val ENGLISH = "en"

    val languages: List<TranslationLanguage> get() = TRANSLATION_LANGUAGES

    fun language(code: String): TranslationLanguage? = languages.firstOrNull { it.code == code }

    /** Every code a user can pick: English plus the catalog. */
    val codes: List<String> get() = listOf(ENGLISH) + languages.map { it.code }

    /**
     * The models translating [from] → [to], in the order they run: none for the same language, one when
     * English is on either side, two through English otherwise. `null` when either side is a language
     * the catalog does not have.
     */
    fun route(from: String, to: String): List<TranslationDirection>? {
        if (from == to) return emptyList()
        return when {
            from == ENGLISH -> language(to)?.let { listOf(it.fromEnglish) }
            to == ENGLISH -> language(from)?.let { listOf(it.toEnglish) }
            else -> {
                val source = language(from) ?: return null
                val target = language(to) ?: return null
                listOf(source.toEnglish, target.fromEnglish)
            }
        }
    }

    /** The languages that have to be downloaded for [from] → [to]; English never is. */
    fun requiredLanguages(from: String, to: String): Set<String> =
        setOf(from, to) - ENGLISH

    /**
     * The catalog code for a detected or system [languageTag], or `null` when the catalog has none:
     * `hi-Deva` and `hi-IN` are Hindi, `de-DE` is German, and a language without a pack (Punjabi,
     * Assamese) is `null` — a stored or detected unpackaged language falls back instead of crashing.
     */
    fun codeFor(languageTag: String): String? {
        val language = languageTag.replace('_', '-').split('-').firstOrNull()?.lowercase() ?: return null
        if (language == ENGLISH) return ENGLISH
        return language(language)?.code
    }

}
