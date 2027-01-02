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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A downloaded model fills the gap when nothing can transcribe, and never takes a working setup's place. */
class LocalModelActivationTest {

    private val local = ProviderRegistry.LOCAL.id
    private val openai = ProviderRegistry.OPENAI.id
    private val batch = LocalModelCatalog.TINY_ASR_HI.id
    private val otherBatch = LocalModelCatalog.TINY_ASR_EN.id
    private val live = LocalModelCatalog.TINY_ASR_EN.id

    private fun accountsOf(vararg accounts: ProviderAccount) =
        ProviderAccounts(accounts.associateBy { it.providerId })

    private fun installed(vararg modelIds: String): (String) -> Boolean = { it in modelIds }

    private val openAiWithKey = ProviderAccount(providerId = openai, apiKey = "sk-x")
    private val groqWithKey = ProviderAccount(providerId = ProviderRegistry.GROQ.id, apiKey = "gsk_x")

    private fun afterDownload(
        modelId: String,
        accounts: ProviderAccounts = accountsOf(),
        active: String = openai,
        isInstalled: (String) -> Boolean = installed(),
        chosen: Boolean = false,
        insteadOf: String? = null,
        activeLanguage: String? = null,
    ) = LocalModelActivation.afterDownload(
        modelId, accounts, active, chosen, insteadOf, activeLanguage, isInstalled,
    )

    @Test
    fun `on a fresh install the first model is selected and transcribes`() {
        val change = assertNotNull(afterDownload(batch))
        assertTrue(change.takesOver)
        assertEquals(batch, change.accounts.getOrEmpty(local).transcriptionModel)
    }

    @Test
    fun `one pack fills both slots`() {
        val change = assertNotNull(afterDownload(live))
        assertTrue(change.takesOver)
        assertEquals(live, change.accounts.getOrEmpty(local).realtimeModel)
        assertEquals(live, change.accounts.getOrEmpty(local).transcriptionModel)
    }

    @Test
    fun `beside a provider with a key the model is selected, but does not take over`() {
        val change = assertNotNull(afterDownload(batch, accountsOf(openAiWithKey)))
        assertFalse(change.takesOver)
        assertEquals(batch, change.accounts.getOrEmpty(local).transcriptionModel)
        assertEquals(openAiWithKey, change.accounts[openai])
    }

    @Test
    fun `a keyless server of the user's own does not lose its place either`() {
        val id = ProviderAccount.newCustomId()
        val account = ProviderAccount(providerId = id, customBaseUrl = "http://192.168.1.5:8000/v1/")
        assertFalse(assertNotNull(afterDownload(batch, accountsOf(account), active = id)).takesOver)
    }

    // A stored pointer at a provider this build no longer ships (the removed in-app credit provider,
    // id "cloud") is a gap the model fills, even with its old credential still in the keyring.
    @Test
    fun `a removed provider does not keep its place`() {
        assertTrue(assertNotNull(afterDownload(batch, active = "cloud")).takesOver)
        val stale = accountsOf(ProviderAccount(providerId = "cloud", apiKey = "token"))
        assertTrue(assertNotNull(afterDownload(batch, stale, "cloud")).takesOver)
    }

    @Test
    fun `a second model does not replace the selected one`() {
        val picked = ProviderAccount(providerId = local, transcriptionModel = otherBatch)
        assertNull(afterDownload(batch, accountsOf(picked), local, installed(otherBatch)))
        assertNull(afterDownload(batch, accountsOf(picked, openAiWithKey), openai, installed(otherBatch)))
    }

    @Test
    fun `a second model chosen in the setup replaces the first one, but no working provider`() {
        val picked = ProviderAccount(providerId = local, transcriptionModel = otherBatch)
        val change = assertNotNull(
            afterDownload(batch, accountsOf(picked), local, installed(otherBatch), chosen = true),
        )
        assertEquals(batch, change.accounts.getOrEmpty(local).transcriptionModel)
        val besideOpenAi = assertNotNull(
            afterDownload(batch, accountsOf(picked, openAiWithKey), openai, installed(otherBatch), chosen = true),
        )
        assertFalse(besideOpenAi.takesOver)
        assertNull(afterDownload("smart-turn-v3", chosen = true))
    }

    @Test
    fun `the phone picked over a working provider takes its place, unless that has changed since`() {
        fun landed(active: String) = assertNotNull(
            afterDownload(batch, accountsOf(openAiWithKey, groqWithKey), active, chosen = true, insteadOf = openai),
        )
        assertTrue(landed(active = openai).takesOver)
        assertFalse(landed(active = groqWithKey.providerId).takesOver)
    }

    @Test
    fun `a live model chosen in the setup reads everything, not just what is live`() {
        val before = accountsOf(ProviderAccount(providerId = local, transcriptionModel = batch))
        val account = assertNotNull(afterDownload(live, before, local, installed(batch), chosen = true))
            .accounts.getOrEmpty(local)
        assertEquals(live, account.realtimeModel)
        assertEquals(live, LocalModelActivation.modelInUse(account, null, specs(batch, live)))
    }

    private fun specs(vararg modelIds: String) = modelIds.map { assertNotNull(LocalModelCatalog.byId(it), it) }

    @Test
    fun `the model in use is the one-shot one, or the live one where that is all there is`() {
        val account = ProviderAccount(providerId = local, transcriptionModel = batch, realtimeModel = live)
        fun inUse(vararg installed: String) = LocalModelActivation.modelInUse(account, null, specs(*installed))
        assertEquals(batch, inUse(batch, live))
        assertEquals(live, inUse(live))
        assertEquals(batch, inUse())
        assertEquals(otherBatch, inUse(otherBatch))
        val default = ProviderRegistry.LOCAL.defaultTranscriptionModel
        assertEquals(default, LocalModelActivation.modelInUse(ProviderAccount(providerId = local), null, emptyList()))
    }

    private val german = "fastconformer-de"
    private val polish = "tinyasr-pl-cs-sk"
    private val european = "parakeet-ultra"
    private val germanPick = ProviderAccount(providerId = local, transcriptionModel = german)

    @Test
    fun `a language the picked model does not speak goes to one that does`() {
        val installed = specs(german, polish)
        assertEquals(german, LocalModelActivation.modelInUse(germanPick, "de", installed))
        assertEquals(polish, LocalModelActivation.modelInUse(germanPick, "pl", installed))
        assertEquals(german, LocalModelActivation.modelInUse(germanPick, "ja", installed))
        assertEquals(european, LocalModelActivation.modelInUse(germanPick, "fr", installed + specs(european)))
    }

    @Test
    fun `live text only comes from a model that speaks the language`() {
        val installed = specs(german, polish)
        assertEquals(polish, LocalModelActivation.liveModelInUse(germanPick, "pl", installed))
        assertNull(LocalModelActivation.liveModelInUse(germanPick, "de", installed))
        assertNull(LocalModelActivation.liveModelInUse(germanPick, null, specs(german)))
        val both = germanPick.copy(realtimeModel = "tinyasr-fr-de")
        assertEquals("tinyasr-fr-de", LocalModelActivation.liveModelInUse(both, null, specs(german, polish, "tinyasr-fr-de")))
    }

    @Test
    fun `every installed model is shown with what it does`() {
        val installed = specs(german, polish, european)
        fun role(id: String, realtime: Boolean = false) =
            LocalModelActivation.roleOf(specs(id).single(), germanPick, listOf("de", "pl"), realtime, installed)
        assertEquals(LocalModelActivation.Role(picked = true, languages = listOf("de")), role(german))
        // Ultra writes Polish with fewer mistakes than TinyASR
        assertEquals(LocalModelActivation.Role(languages = listOf("pl")), role(european))
        assertEquals(LocalModelActivation.Role(), role(polish))
        assertEquals(LocalModelActivation.Role(live = true), role(polish, realtime = true))
    }

    @Test
    fun `a download does not take a language away from somebody who lets it be detected`() {
        val installed = specs(european)
        val pick = ProviderAccount(providerId = local, transcriptionModel = european)
        fun may(id: String, detecting: Boolean, account: ProviderAccount = pick, on: List<LocalModelSpec> = installed) =
            LocalModelActivation.mayReplacePick(specs(id).single(), account, listOf("de", "pl"), detecting, on)
        assertFalse(may(polish, detecting = true))
        assertTrue(may(polish, detecting = false))
        assertTrue(may("fluid-speech-pro", detecting = true))
        assertTrue(may(polish, detecting = true, on = emptyList()))
        // TinyASR's packs find the right one among them
        val tiny = ProviderAccount(providerId = local, transcriptionModel = "tinyasr-fr-de")
        assertTrue(may(polish, detecting = true, account = tiny, on = specs("tinyasr-fr-de")))
    }

    @Test
    fun `a deleted model hands its place to one that is left`() {
        val before = accountsOf(ProviderAccount(providerId = local, transcriptionModel = polish, realtimeModel = polish))
        fun after(vararg installed: String) =
            LocalModelActivation.afterDelete(before, polish, specs(*installed)).getOrEmpty(local)
        assertEquals(german, after(polish, german).transcriptionModel)
        assertEquals("", after(polish, german).realtimeModel)
        assertEquals("tinyasr-fr-de", after(german, "tinyasr-fr-de").realtimeModel)
        assertEquals("", after(polish).transcriptionModel)
        assertEquals(before, LocalModelActivation.afterDelete(before, european, specs(polish)))
    }

    @Test
    fun `a blank pick counts as the default model when that is on disk`() {
        val default = ProviderRegistry.LOCAL.defaultTranscriptionModel!!
        val other = LocalModelCatalog.all.first { it.id != default }.id
        assertNull(afterDownload(other, accountsOf(), local, installed(default)))
    }

    @Test
    fun `a second pack does not split the slots`() {
        val liveOnly = accountsOf(ProviderAccount(providerId = local, realtimeModel = live))
        assertNull(afterDownload(batch, liveOnly, local, installed(live)))
    }

    @Test
    fun `on-device with its model deleted takes the new one`() {
        val gone = accountsOf(ProviderAccount(providerId = local, transcriptionModel = otherBatch))
        val change = assertNotNull(afterDownload(batch, gone, local, installed()))
        assertEquals(batch, change.accounts.getOrEmpty(local).transcriptionModel)
    }

    @Test
    fun `a key on a provider that is not active does not count`() {
        val change = assertNotNull(afterDownload(batch, accountsOf(groqWithKey)))
        assertTrue(change.takesOver)
        assertEquals(groqWithKey, change.accounts[groqWithKey.providerId])
    }

    @Test
    fun `a download that is no transcription model changes nothing`() {
        assertNull(afterDownload("smart-turn-v3"))
    }

    // The reported bug: Hindi active, English pack selected, Hindi pack on disk — alignment
    // selects the Hindi pack in both slots instead of reading Hindi speech as English.
    @Test
    fun `hindi active with the english pack selected aligns to the downloaded hindi pack`() {
        val before = accountsOf(
            ProviderAccount(providerId = local, transcriptionModel = otherBatch, realtimeModel = otherBatch),
            openAiWithKey,
        )
        val alignment = LocalModelActivation.alignToLanguage(before, "hi", installed(batch, otherBatch))
        val ready = alignment as LocalModelActivation.Alignment.Ready
        assertTrue(ready.changed)
        assertEquals(batch, ready.modelId)
        assertEquals(batch, ready.accounts.getOrEmpty(local).transcriptionModel)
        assertEquals(batch, ready.accounts.getOrEmpty(local).realtimeModel)
        // Nothing else moves: the cloud account and its key stand as they were.
        assertEquals(openAiWithKey, ready.accounts[openai])
    }

    @Test
    fun `hindi active without the hindi pack is a missing pack, never the english one`() {
        val before = accountsOf(
            ProviderAccount(providerId = local, transcriptionModel = otherBatch, realtimeModel = otherBatch),
        )
        val alignment = LocalModelActivation.alignToLanguage(before, "hi", installed(otherBatch))
        val missing = alignment as LocalModelActivation.Alignment.MissingPack
        assertEquals(batch, missing.spec.id)
        assertEquals("hi", missing.language)
    }

    @Test
    fun `english active keeps the english pack and changes nothing`() {
        val before = accountsOf(
            ProviderAccount(providerId = local, transcriptionModel = otherBatch, realtimeModel = otherBatch),
        )
        val ready = LocalModelActivation.alignToLanguage(before, "en", installed(batch, otherBatch))
            as LocalModelActivation.Alignment.Ready
        assertFalse(ready.changed)
        assertEquals(otherBatch, ready.modelId)
        assertEquals(before, ready.accounts)
    }

    @Test
    fun `every language aligns to its own pack, and detect aligns to nothing`() {
        for (spec in LocalModelCatalog.all) {
            for (language in spec.languages) {
                val ready = LocalModelActivation.alignToLanguage(
                    accountsOf(), language, installed(spec.id),
                ) as LocalModelActivation.Alignment.Ready
                assertEquals(spec.id, ready.modelId, language)
            }
        }
        assertEquals(
            LocalModelActivation.Alignment.NotApplicable,
            LocalModelActivation.alignToLanguage(accountsOf(), "detect", installed(batch)),
        )
        assertEquals(
            LocalModelActivation.Alignment.NotApplicable,
            LocalModelActivation.alignToLanguage(accountsOf(), null, installed(batch)),
        )
    }

    @Test
    fun `the hindi pack landing while hindi is active selects itself over the english pack`() {
        val picked = accountsOf(
            ProviderAccount(providerId = local, transcriptionModel = otherBatch, realtimeModel = otherBatch),
        )
        val change = assertNotNull(
            afterDownload(
                batch, picked, local,
                isInstalled = installed(otherBatch),
                activeLanguage = "hi",
            ),
        )
        assertFalse(change.takesOver)
        assertEquals(batch, change.accounts.getOrEmpty(local).transcriptionModel)
        assertEquals(batch, change.accounts.getOrEmpty(local).realtimeModel)
        // A pack for another language still does not move a working pick.
        assertNull(
            afterDownload(
                batch, picked, local,
                isInstalled = installed(otherBatch),
                activeLanguage = "en",
            ),
        )
    }

    @Test
    fun `choosing a pack chooses its language everywhere`() {
        // Hindi pack picked while English is active: Hindi becomes the language.
        assertEquals("hi", LocalModelActivation.languageForPack(LocalModelCatalog.TINY_ASR_HI, "en"))
        // English pack picked while Hindi is active: English becomes the language.
        assertEquals("en", LocalModelActivation.languageForPack(LocalModelCatalog.TINY_ASR_EN, "hi"))
        // A language the pack already speaks stays itself: Marathi on the Hindi pack,
        // Russian on the English pack, Tamil pack's Telugu.
        assertEquals("mr", LocalModelActivation.languageForPack(LocalModelCatalog.TINY_ASR_HI, "mr"))
        assertEquals("ru", LocalModelActivation.languageForPack(LocalModelCatalog.TINY_ASR_EN, "ru"))
        assertEquals("te", LocalModelActivation.languageForPack(LocalModelCatalog.TINY_ASR_TA, "te"))
        assertEquals("ta", LocalModelActivation.languageForPack(LocalModelCatalog.TINY_ASR_TA, "hi"))
        // Auto-detect active: the pack's primary language takes over.
        assertEquals("hi", LocalModelActivation.languageForPack(LocalModelCatalog.TINY_ASR_HI, "detect"))
    }

    @Test
    fun `what can transcribe`() {
        assertFalse(LocalModelActivation.canTranscribe(accountsOf(), openai, installed()))
        assertTrue(LocalModelActivation.canTranscribe(accountsOf(openAiWithKey), openai, installed()))
        assertFalse(LocalModelActivation.canTranscribe(accountsOf(), local, installed()))
        val picked = accountsOf(ProviderAccount(providerId = local, transcriptionModel = batch))
        assertTrue(LocalModelActivation.canTranscribe(picked, local, installed(batch)))
    }
}
