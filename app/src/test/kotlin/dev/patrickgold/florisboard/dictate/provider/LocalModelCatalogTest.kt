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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Invariants of the on-device catalog: TinyASR only, Hindi and English packs, each in both the
 * one-shot and the Live section from one manual download.
 */
class LocalModelCatalogTest {

    @Test
    fun `only the two TinyASR packs are offered`() {
        assertEquals(listOf("tinyasr-hi", "tinyasr-en"), LocalModelCatalog.all.map { it.id })
        assertTrue(LocalModelCatalog.all.all { it.kind == LocalModelKind.TINY_ASR })
        assertTrue(LocalModelCatalog.all.all { it.isStreaming && it.punctuates })
    }

    @Test
    fun `every pack is a model plus the mandatory VAD, nothing twice`() {
        for (spec in LocalModelCatalog.all) {
            val destNames = spec.files.map { it.destName }
            assertEquals(destNames.distinct(), destNames, "${spec.id} declares a file twice")
            assertEquals(
                setOf(LocalTranscriptionProvider.TINY_ASR_MODEL, LocalTranscriptionProvider.VAD),
                destNames.toSet(),
                "${spec.id} is not the TinyASR pack shape",
            )
        }
    }

    @Test
    fun `every downloadable file is verifiable and unpacked`() {
        for (spec in LocalModelCatalog.all) {
            for (file in spec.files) {
                assertTrue(file.url.startsWith("https://"), "${spec.id} downloads over plain http")
                assertTrue(file.sizeBytes > 0, "${spec.id} has an unsized file")
                assertNotNull(file.sha256, "${spec.id} has an unverifiable file")
                assertTrue(file.gunzip, "${spec.id} would hand the library a .gz it cannot read")
            }
        }
    }

    @Test
    fun `the family stands in both sections with the same packs`() {
        val entries = LocalModelCatalog.topLevel
        assertEquals(2, entries.size)
        assertEquals(listOf(false, true), entries.map { it.isStreaming })
        for (entry in entries) {
            val family = entry as LocalModelEntry.Family
            assertEquals(LocalModelFamily.TINY_ASR, family.family)
            assertEquals(LocalModelCatalog.all, family.members)
        }
    }

    @Test
    fun `Hindi is told hi so inline English stays Latin`() {
        val hindi = LocalModelCatalog.TINY_ASR_HINDI
        assertEquals("hi", hindi.tinyAsrLanguage(null))
        assertEquals("hi", hindi.tinyAsrLanguage("hi-IN"))
        assertEquals("mr", hindi.tinyAsrLanguage("mr"))
        assertEquals("hi", hindi.tinyAsrLanguage("de"))
        assertEquals("en", LocalModelCatalog.TINY_ASR_ENGLISH.tinyAsrLanguage("fr"))
    }

    @Test
    fun `setup offers the pack that speaks the language, weak where none does`() {
        assertEquals(listOf("tinyasr-hi"), LocalModelCatalog.forSetup("hi").picks.map { it.id })
        assertEquals(listOf("tinyasr-hi"), LocalModelCatalog.forSetup("ur-PK").picks.map { it.id })
        assertEquals(listOf("tinyasr-en"), LocalModelCatalog.forSetup("en").picks.map { it.id })
        assertTrue(LocalModelCatalog.forSetup("de").weak, "German has no pack and setup must say so")
    }

    @Test
    fun `every credit also stands in the attributions the app shows`() {
        val attributions = java.io.File("src/main/assets/license/data_attributions.txt")
        assertTrue(attributions.isFile, "attributions file not found at ${attributions.absolutePath}")
        val text = attributions.readText()
        fun flatten(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val flatText = flatten(text)
        for (spec in LocalModelCatalog.all) {
            val credit = assertNotNull(spec.credit, "${spec.id} names nobody")
            assertTrue(text.contains(credit.url), "${spec.id}: ${credit.url} is not in the attributions")
            assertTrue(
                flatText.contains(flatten(credit.author)),
                "${spec.id}: the attributions do not credit '${credit.author}'",
            )
            assertTrue(
                flatText.contains(flatten(credit.license)),
                "${spec.id}: the attributions do not state the licence '${credit.license}'",
            )
        }
    }
}
