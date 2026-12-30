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
 * One downloadable per-language trigram file (`<lang>_trigrams.txt`) — the second word of context for
 * next-word prediction (issue #334). Same `"w1 w2 w3" -> count` shape as the bigram tables, downloaded
 * and removed alongside them, and read through the same [NgramIndex].
 *
 * ### Why a separate tier rather than simply more bigrams
 *
 * Measured on held-out text in two languages: after a function word — "the", "to", "of", which is
 * where 46 % of all predictions are asked for — **five times as many bigram rows are worth exactly
 * nothing**, 20.4 % → 20.4 % top-3 in English and 15.9 % → 15.9 % in German. Those pairs are all in
 * the table already; the only thing that adds information there is a second word of context, which
 * buys 4.6 pp (en) and 3.5 pp (de). The converse also holds: after a rare word this tier is worth
 * almost nothing and only more bigram rows help. The two are complements, and shipping either alone
 * leaves half the gap open — which is why the bigram tables grew to 150k in the same change.
 *
 * 100k entries rather than the 250k the issue suggests, because the gain saturates early: 50k already
 * buys 4.0 of the 5.3 points available after a function word, 100k buys 4.6, and the last 0.7 costs
 * two and a half times the bytes — bytes that are worth more spent on bigram rows.
 *
 * **Nothing here reaches the corrector.** These tables only ever add candidates to the strip, which the
 * user has to tap; the context term in `bigramContextScore` still sees one word. Re-ranking a *silent*
 * replacement on corpus context was measured to mangle 2.4–9.2 % of correctly typed words, and the
 * harness that would have to clear a deeper model has no running text in it at all.
 *
 * Data is generated from the Leipzig Corpora Collection (wortschatz-leipzig.de, CC BY) by
 * `tools/glide-dict/generate_ngrams.py`; paste the script-printed catalog line here after uploading the
 * files as assets of the release named below.
 */
data class TrigramDict(
    val lang: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

object TrigramCatalog {
    const val REL = "https://github.com/DevEmperor/DictateKeyboard/releases/download/trigram-dicts-v1"

    /**
     * Languages whose trigram file ships in the APK ([ime/dict/<lang>_trigrams.txt]) — never
     * downloaded, never deleted.
     *
     * English, so the keyboard is whole the moment it is installed: its word list and both context
     * tables are all in the APK, and someone who types English on a fresh phone with no connection
     * gets the finished engine rather than a version of it that improves later. It costs 1.8 MB of
     * download size once, against 1.8 MB fetched by nearly every user anyway.
     */
    val BUNDLED = setOf("en")

    /**
     * Every downloadable language; English is absent because it is bundled, see [BUNDLED]. A language
     * missing from both simply has no second word of context: [NgramIndex.EMPTY] answers nothing, the
     * prediction falls back to the bigram table, and the keyboard behaves exactly as it did before this
     * existed — which is what made it safe to add these one pipeline run at a time.
     *
     * Tamil's table is the one short one (66,149 entries rather than 100,000): its corpus is Wikipedia
     * and the language is agglutinative, so fewer triples reach the minimum count. The floor is doing
     * its job there — the alternative is 34,000 rows of phrases seen twice.
     */
    val all: List<TrigramDict> = listOf(
        TrigramDict("hi", "$REL/hi_trigrams_100k.txt", 3900216, "c42d1a4092e1d14e180c64e6a36f59fa0984620b97718489a4ea8f511b4e36dd"),
    )

    private val byLang = all.associateBy { it.lang }

    fun forLang(lang: String): TrigramDict? = byLang[LatinLanguageProvider.normalizeLang(lang)]
}
