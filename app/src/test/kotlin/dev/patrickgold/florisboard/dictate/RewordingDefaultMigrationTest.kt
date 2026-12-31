/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate

import dev.patrickgold.florisboard.dictate.data.prefs.rewordingDefaultMigrationTarget
import dev.patrickgold.florisboard.dictate.provider.ProviderAccount
import dev.patrickgold.florisboard.dictate.provider.ProviderAccounts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The rewording default moved from OpenAI to Gemini. A saved OpenAI with no usable key is the old
 * default nobody chose and carries over; an OpenAI set up with a key, or any other provider, was
 * chosen and stays.
 */
class RewordingDefaultMigrationTest {

    private fun accounts(vararg account: ProviderAccount) =
        ProviderAccounts(account.associateBy { it.providerId })

    @Test
    fun `the unchosen OpenAI default moves to Gemini`() {
        // Offline transcription, a Gemini key already in the keyring, no OpenAI key anywhere.
        val keyring = accounts(ProviderAccount(providerId = "gemini", apiKey = "gemini-key"))
        assertEquals("gemini", rewordingDefaultMigrationTarget("openai", keyring, "local"))
        // No accounts at all is the same unchosen default.
        assertEquals("gemini", rewordingDefaultMigrationTarget("openai", ProviderAccounts.Empty, "local"))
    }

    @Test
    fun `an OpenAI account with its own key was chosen and stays`() {
        val keyring = accounts(ProviderAccount(providerId = "openai", apiKey = "sk-own"))
        assertNull(rewordingDefaultMigrationTarget("openai", keyring, "local"))
    }

    @Test
    fun `OpenAI transcription sharing its key with rewording stays`() {
        val keyring = accounts(ProviderAccount(providerId = "openai", apiKey = "sk-shared"))
        assertNull(rewordingDefaultMigrationTarget("openai", keyring, "openai"))
    }

    @Test
    fun `any other chosen provider stays`() {
        assertNull(rewordingDefaultMigrationTarget("gemini", ProviderAccounts.Empty, "local"))
        assertNull(rewordingDefaultMigrationTarget("groq", ProviderAccounts.Empty, "local"))
        assertNull(rewordingDefaultMigrationTarget("custom:abc", ProviderAccounts.Empty, "local"))
    }
}
