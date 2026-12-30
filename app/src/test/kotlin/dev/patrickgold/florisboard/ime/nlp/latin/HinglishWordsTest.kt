/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.ime.nlp.latin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Hinglish in the English dictionary: the chat spellings complete, a finished Hinglish word is
 * a known word (so autocorrect leaves `kese` alone instead of reaching for `case`), and English
 * keeps its own frequencies untouched. The bands are the whole design, so they are pinned here
 * against the bands they have to sit between — personal dictionary above, learned below,
 * silent-autocorrect floor underneath.
 */
class HinglishWordsTest {

    /** What a word the user added by hand counts as in the strip. Hinglish must stay under it. */
    private val userDictionaryBand = 212

    @Test
    fun `chat short forms are core Hinglish`() {
        for (word in listOf("kese", "skta", "rha", "nhi", "kyu", "yha", "bhi", "kr", "mt", "sb")) {
            assertEquals(HinglishWords.CORE_FREQ, HinglishWords.frequencyOf(word), word)
        }
    }

    @Test
    fun `everyday words are common, the rest of the list is still a word`() {
        assertEquals(HinglishWords.COMMON_FREQ, HinglishWords.frequencyOf("ghar"))
        assertEquals(HinglishWords.COMMON_FREQ, HinglishWords.frequencyOf("dost"))
        assertTrue(HinglishWords.words.size > 1_100, "list shrank: ${HinglishWords.words.size}")
        for (word in HinglishWords.words) {
            val freq = HinglishWords.frequencyOf(word)
            assertTrue(freq != null && freq >= HinglishWords.REST_FREQ, "$word has no band")
        }
    }

    @Test
    fun `bands sit between the personal dictionary and the autocorrect floor`() {
        assertTrue(HinglishWords.CORE_FREQ < userDictionaryBand)
        assertTrue(HinglishWords.CORE_FREQ > HinglishWords.COMMON_FREQ)
        assertTrue(HinglishWords.COMMON_FREQ > HinglishWords.REST_FREQ)
        // Above the floor, a Hinglish word counts as a real word to the corrector; below the
        // common English words, an English typo still fixes to the English word.
        assertTrue(HinglishWords.REST_FREQ > AutoCommitGate.MIN_FREQ)
    }

    @Test
    fun `merge adds Hinglish without moving any English word`() {
        val english = mapOf(
            "the" to 255, "case" to 247, "meeting" to 240, "me" to 254,
            "kal" to 158, "hai" to 185, "skin" to 233, "sketch" to 204,
        )
        val merged = HinglishWords.mergedInto(english)
        // English frequencies are untouched, including words both lists hold.
        assertEquals(255, merged["the"])
        assertEquals(247, merged["case"])
        assertEquals(240, merged["meeting"])
        assertEquals(254, merged["me"])
        // Hinglish rarities in the English list rise to their band.
        assertEquals(HinglishWords.CORE_FREQ, merged["kal"])
        assertEquals(HinglishWords.CORE_FREQ, merged["hai"])
        // New Hinglish words arrive; `skta` lands inside the eight-candidate strip for `sk`,
        // ahead of `sketch`, which is the whole reason the core band is 208 and not lower.
        assertEquals(HinglishWords.CORE_FREQ, merged["kese"])
        assertEquals(HinglishWords.CORE_FREQ, merged["skta"])
        assertTrue(merged.getValue("skta") > merged.getValue("sketch"))
        assertTrue(merged.getValue("skta") < merged.getValue("skin"))
    }

    @Test
    fun `merge keeps list order so same-band ties resolve to the chat spelling`() {
        val merged = HinglishWords.mergedInto(mapOf("the" to 255))
        val ranked = merged.entries.sortedByDescending { it.value }.map { it.key }
        val sk = ranked.filter { it.startsWith("sk") }
        assertEquals("skta", sk.first(), "sk completions: $sk")
        val kes = ranked.filter { it.startsWith("kes") }
        assertEquals("kese", kes.first(), "kes completions: $kes")
    }

    @Test
    fun `a learned word the user keeps typing outranks the list, one sighting does not`() {
        // The strip flushes learned words at or above this rank ahead of a Hinglish completion.
        // Two sightings reach it; the single sighting the faster learning now offers stays at
        // the bottom of its band, below the list, exactly as that change designed it.
        assertTrue(LatinLanguageProvider.learnedRankFor(2.0) >= 187)
        assertTrue(LatinLanguageProvider.learnedRankFor(1.0) < 187)
        assertTrue(LatinLanguageProvider.learnedRankFor(1_000.0) < userDictionaryBand)
    }

    @Test
    fun `next-word pairs cover the Hinglish sentences`() {
        assertEquals("hai", HinglishWords.continuationsAfter("jana").first())
        assertEquals("hai", HinglishWords.continuationsAfter("karna").first())
        assertTrue("meeting" in HinglishWords.continuationsAfter("kal"))
        assertTrue("hai" in HinglishWords.continuationsAfter("meeting"))
        assertTrue("matlab" in HinglishWords.continuationsAfter("kya"))
        assertTrue(HinglishWords.continuationsAfter("the").isEmpty())
        assertTrue(HinglishWords.continuationsAfter("zqxj").isEmpty())
    }

    @Test
    fun `plain English is not Hinglish`() {
        assertNull(HinglishWords.frequencyOf("hello"))
        assertNull(HinglishWords.frequencyOf("keyboard"))
        assertTrue(!HinglishWords.isHinglish("suggestion"))
    }
}
