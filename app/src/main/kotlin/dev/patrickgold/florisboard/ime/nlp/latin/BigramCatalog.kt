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
 * One downloadable per-language bigram file (`<lang>_bigrams.txt`) for the autocorrect Tier 2 context
 * model: a `"w1 w2" -> count` table used to re-rank corrections by the previous word. Downloaded and
 * removed alongside the glide-typing dictionary (same trigger: adding/removing an input language), so the
 * device never holds bigram data for languages the user doesn't use.
 *
 * English ships bundled in the APK ([ime/dict/en_bigrams.txt]); every other language is downloaded on
 * demand. Data is generated from the Leipzig Corpora Collection (wortschatz-leipzig.de, CC BY) by
 * `tools/glide-dict/generate_ngrams.py`, which also writes that language's trigram table; paste the
 * script-printed catalog line here after uploading the files as assets of the release named below.
 *
 * ### 150,000 pairs, counted from sentences
 *
 * Every entry was rebuilt for issue #334: **150,000** pairs, counted from the corpus text rather than
 * from Leipzig's pre-computed `co_n.txt`, which the old 60,000-pair files came from. The larger table
 * is not cosmetic — measured, it nearly triples top-3 prediction after a word the small one had no
 * continuations for (6.8 % → 19.2 % in English) — and counting it from sentences is what makes it
 * comparable with the trigram table that backs off to it.
 *
 * Sizes run from 2.2 MB to 7.1 MB, and that spread is script rather than vocabulary: the tables all
 * hold the same number of entries, but a Georgian or Tamil character costs three UTF-8 bytes where a
 * Latin one costs one.
 *
 * ### A regenerated table gets a new file name, never a replaced asset
 *
 * Hence `de_bigrams_150k.txt` beside the older `de_bigrams.txt`. Overwriting an asset in place — which
 * is what was done when the Icelandic and Georgian *word lists* were corrected — is safe only when the
 * old file is one nobody should keep. Here it is not: a device still running the previous app version
 * holds the previous catalog, so it would download the new file, fail the byte-size check in
 * [GlideDictionaryManager] against the size it knows, throw the file away, and — since
 * `ensureDownloaded` runs on every subtype activation — do that again and again. The prune size in the
 * name comes from `generate_ngrams.py`, so this happens by itself rather than by remembering to.
 */
data class BigramDict(
    val lang: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

object BigramCatalog {
    const val REL = "https://github.com/DevEmperor/DictateKeyboard/releases/download/bigram-dicts-v1"

    /** Languages whose bigram file ships in the APK ([ime/dict/<lang>_bigrams.txt]) — never downloaded/deleted. */
    val BUNDLED = setOf("en")

    val all: List<BigramDict> = listOf(
        BigramDict("hi", "$REL/hi_bigrams_150k.txt", 4479839, "d1a6ad274c56fa5339f2c4a2b4b54b65a3d5db45e8cebc19690251cc715f6eec"),
    )

    private val byLang = all.associateBy { it.lang }

    fun forLang(lang: String): BigramDict? = byLang[LatinLanguageProvider.normalizeLang(lang)]
}
