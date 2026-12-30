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
 * A flag beside each translation language — English and Hindi only (issue #424).
 *
 * A language is not a country, so this is a choice of *which* country stands for it, made once here:
 * the country most people would picture. Where the user's own phone is set to a region of that very
 * language, that region wins — English reads 🇺🇸 on an American phone — because the flag is there
 * to say "your language", not to rule on whose it is.
 */
object TranslationFlags {
    /** Languages of a region without an emoji flag of its own, shown with their code instead. */
    val NO_FLAG: Set<String> = emptySet()

    private val COUNTRIES = mapOf(
        "en" to "GB",
        "hi" to "IN",
    )

    /**
     * The ISO country whose flag stands for [code], or `null` for a language in [NO_FLAG] (or one this
     * table does not know). [deviceLanguageTag] is the phone's own locale, e.g. `de-AT`.
     */
    fun countryFor(code: String, deviceLanguageTag: String? = null): String? {
        if (code in NO_FLAG) return null
        if (deviceLanguageTag != null && TranslationCatalog.codeFor(deviceLanguageTag) == code) {
            val region = deviceLanguageTag.replace('_', '-').split('-').drop(1)
                .firstOrNull { it.length == 2 && it.all(Char::isLetter) }
            if (region != null) return region.uppercase()
        }
        return COUNTRIES[code]
    }

    /** The emoji flag of an ISO 3166-1 alpha-2 [country]: two regional-indicator letters. */
    fun emoji(country: String): String = buildString {
        for (letter in country.uppercase()) appendCodePoint(REGIONAL_INDICATOR_A + (letter - 'A'))
    }

    private const val REGIONAL_INDICATOR_A = 0x1F1E6
}
