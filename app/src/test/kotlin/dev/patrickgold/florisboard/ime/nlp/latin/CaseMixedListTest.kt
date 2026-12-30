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

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The English `en_case_mixed.txt` list (#476, #480): the words a dictation opening mid-sentence keeps the
 * provider's capital on, because they are a name or a common word about equally often, or because the word
 * list writes a name small. Hindi/Hinglish/English only, so English is the one list shipped.
 */
class CaseMixedListTest {

    private val dir = listOf(File("app/src/main/assets/ime/dict"), File("src/main/assets/ime/dict")).first { it.isDirectory }

    private fun list(lang: String): Set<String> =
        File(dir, "${lang}_case_mixed.txt").readLines().filter { it.isNotBlank() }.toSet()

    @Test
    fun `every entry is one lowercase word, so the keyboard's lookup finds it`() {
        val files = dir.listFiles { f -> f.name.endsWith("_case_mixed.txt") }!!.sortedBy { it.name }
        assertEquals(1, files.size, files.joinToString { it.name })
        for (file in files) {
            val bad = file.readLines().filter { it.isNotBlank() && (it != it.lowercase() || it.any(Char::isWhitespace)) }
            assertTrue(bad.isEmpty(), "${file.name}: $bad")
        }
    }

}
