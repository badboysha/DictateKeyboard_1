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
import kotlin.test.assertNull

/**
 * Automatic on-device: the spoken language is named among every downloaded pack's languages,
 * and that language's pack transcribes. The native hearing itself is tinylid's; what is
 * decided here is the field it chooses among and what its answer means.
 */
class LanguageDetectionTest {

    @Test
    fun `the field is every downloaded pack's languages, not the selected list`() {
        // Hindi + English + Tamil packs downloaded: ten languages can be spoken under
        // Automatic, whatever the Selected languages list says.
        val candidates = LanguageDetection.candidates(
            listOf(LocalModelCatalog.TINY_ASR_HI, LocalModelCatalog.TINY_ASR_EN, LocalModelCatalog.TINY_ASR_TA),
        )
        assertEquals(
            listOf("hi", "mr", "ur", "en", "ru", "uk", "ta", "te", "kn", "ml"),
            candidates,
        )
        // All 19 packs downloaded: all 32 languages.
        assertEquals(32, LanguageDetection.candidates(LocalModelCatalog.all).size)
        // One pack still hears its own languages apart.
        assertEquals(
            listOf("hi", "mr", "ur"),
            LanguageDetection.candidates(listOf(LocalModelCatalog.TINY_ASR_HI)),
        )
        assertEquals(emptyList(), LanguageDetection.candidates(emptyList()))
    }

    @Test
    fun `a Hindi sentence is Hindi, an English sentence is English`() {
        val candidates = LanguageDetection.candidates(
            listOf(LocalModelCatalog.TINY_ASR_HI, LocalModelCatalog.TINY_ASR_EN),
        )
        // "Kal meeting me jana hai, report bhi bhejni hai" — English words inside a Hindi
        // sentence do not make it English.
        assertEquals("hi", LanguageDetection.pick(candidates, "hi", 0.91f, fallback = "en"))
        // "Please send me the report by tomorrow morning."
        assertEquals("en", LanguageDetection.pick(candidates, "en", 0.94f, fallback = "hi"))
        // Hinglish leaning on English words is still the Hindi it was spoken as.
        assertEquals("hi", LanguageDetection.pick(candidates, "hi", 0.62f, fallback = "en"))
    }

    @Test
    fun `any downloaded language can be the answer`() {
        val candidates = LanguageDetection.candidates(
            listOf(
                LocalModelCatalog.TINY_ASR_HI, LocalModelCatalog.TINY_ASR_EN,
                LocalModelCatalog.TINY_ASR_TA, LocalModelCatalog.TINY_ASR_ES,
            ),
        )
        assertEquals("ta", LanguageDetection.pick(candidates, "ta", 0.88f, fallback = "hi"))
        assertEquals("es", LanguageDetection.pick(candidates, "es", 0.83f, fallback = "hi"))
        assertEquals("mr", LanguageDetection.pick(candidates, "mr", 0.71f, fallback = "hi"))
    }

    @Test
    fun `unsure still answers the likeliest downloaded language, never the old pack by default`() {
        val candidates = listOf("hi", "mr", "ur", "en", "ru", "uk")
        // Low probability is still tinylid's likeliest candidate; the previously selected
        // English pack does not win by standing there.
        assertEquals("hi", LanguageDetection.pick(candidates, "hi", 0.21f, fallback = "en"))
    }

    @Test
    fun `no speech to judge falls back, and an undownloaded language is never answered`() {
        val candidates = listOf("hi", "mr", "ur", "en", "ru", "uk")
        assertEquals("en", LanguageDetection.pick(candidates, null, 0f, fallback = "en"))
        assertEquals("hi", LanguageDetection.pick(candidates, null, 0f, fallback = "ta"))
        // Tamil spoken with no Tamil pack downloaded: tinylid is only offered the downloaded
        // languages, so its answer is the closest of those — never "ta" itself.
        assertEquals("hi", LanguageDetection.pick(candidates, "ta", 0.9f, fallback = "hi"))
        assertNull(LanguageDetection.pick(emptyList(), "hi", 0.9f, fallback = "hi"))
    }

    @Test
    fun `language detection is a download of its own, never a transcription pack`() {
        val lid = LocalModelCatalog.TINYLID
        assertEquals(lid, LocalModelCatalog.byId(lid.id))
        assertEquals(false, lid in LocalModelCatalog.all)
        assertEquals(false, lid.isStreaming)
        assertEquals(
            setOf(LocalTranscriptionProvider.TINYLID_MODEL, LocalTranscriptionProvider.VAD),
            lid.files.map { it.destName }.toSet(),
        )
        for (file in lid.files) {
            assertEquals(true, file.url.startsWith("https://"))
            assertEquals(true, file.sizeBytes > 0)
            assertEquals(true, file.sha256 != null)
            assertEquals(true, file.gunzip)
        }
        // Its download selects nothing and takes over nothing.
        assertNull(
            LocalModelActivation.afterDownload(
                modelId = lid.id,
                accounts = ProviderAccounts(emptyMap()),
                activeProviderId = ProviderRegistry.LOCAL.id,
                isModelInstalled = { false },
            ),
        )
    }
}
