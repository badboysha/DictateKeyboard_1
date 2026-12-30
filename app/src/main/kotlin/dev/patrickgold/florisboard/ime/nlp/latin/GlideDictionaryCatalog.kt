/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.ime.nlp.latin

/**
 * One downloadable glide-typing dictionary: a `<lang>.json` word→frequency map used by the glide
 * classifier (issue #127, phase 2). Stored under the language code so the runtime stays layout-agnostic;
 * [sizeBytes] and [sha256] are verified after download (see [GlideDictionaryManager]).
 */
data class GlideDict(
    /** Language code matching a subtype's primary locale language, e.g. "de". */
    val lang: String,
    /** Human-readable name shown in the picker, e.g. "German · Deutsch". */
    val displayName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

/**
 * Catalog of downloadable glide-typing dictionaries, mirrored on the project's own GitHub release ([REL])
 * — same hosting pattern as the on-device Whisper models ([dev.patrickgold.florisboard.dictate.provider.LocalModelCatalog]).
 * English and German ship bundled in the APK ([ime/dict/en.json], [ime/dict/de.json]) and are always
 * available; every other language is downloaded on demand when its subtype is selected.
 *
 * Despite the name, this is not only glide typing's word list: word suggestions, autocorrect and the spell
 * checker all read the same file, and a language without one gets none of them (issue #265).
 *
 * The dictionaries are generated with `tools/glide-dict/generate.py`, mainly from the OPUS OpenSubtitles
 * frequency lists with Hunspell restoring casing and filtering corpus noise; see
 * `tools/glide-dict/ATTRIBUTION.md` for the per-language sources and licences. To (re-)host, upload the
 * generated `<lang>.json` files as assets of the release named below and paste each script-printed catalog
 * line here. Both the size and the SHA-256 are enforced on download, so a stale line fails closed.
 *
 * A changed list therefore goes up under a new name (`<lang>.v2.json`) rather than over the old one: the
 * released versions check the old checksum and would refuse the new file, leaving the language without a
 * list for everyone who adds it before updating.
 */
object GlideDictionaryCatalog {
    /** Project-hosted release holding the dictionary files. Single re-point for hosting. */
    const val REL = "https://github.com/DevEmperor/DictateKeyboard/releases/download/glide-dicts-v1"

    /**
     * The downloadable dictionaries. Populated from `generate.py` output once the files are hosted.
     * (English is intentionally absent — it is bundled in the APK.)
     */
    val all: List<GlideDict> = listOf(
        GlideDict("hi", "Hindi · हिन्दी", "$REL/hi.json", 1240633, "f2e2195b0ebb43cc60eba2373a606e38301e6f6900e56aa726bb15b5ff574cec"),
        // Re-cased with tools/glide-dict/recase.py (#476): names such as Marko and Uskrs got their capitals.
        // A new file name, so the versions that know the old checksum keep finding the old file.
        // Rebuilt for issue #451 under a new name, because released versions still check `pl.json`
        // against their own SHA-256. A device holding the old file sees its size disagree here and fetches
        // this one the next time a Polish subtype becomes active.
    )

    /** Languages whose dictionary ships inside the APK (ime/dict/<lang>.json) and needs no download. */
    val BUNDLED = setOf("en")

    fun forLang(lang: String): GlideDict? =
        all.firstOrNull { it.lang.equals(lang, ignoreCase = true) }

    /** Language codes that have a downloadable dictionary (excludes the bundled ones). */
    val downloadableLangs: Set<String> = all.map { it.lang.lowercase() }.toSet()

    /** Whether glide typing has a dictionary (bundled or downloadable) for [lang]. */
    fun isSupported(lang: String): Boolean = lang in BUNDLED || forLang(lang) != null
}
