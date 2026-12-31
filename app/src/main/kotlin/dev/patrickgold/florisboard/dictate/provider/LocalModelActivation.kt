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

/**
 * What a downloaded on-device model is used for, once it has landed.
 *
 * Several hundred megabytes take minutes, so the dialog a download was started from is usually closed by
 * then, and only that dialog used to select the model. The settings went on saying "No model downloaded
 * yet" with the model on disk. A fresh install points at OpenAI without a key, so for someone who had
 * skipped the setup wizard every tap on the mic said "No API key set", too.
 *
 * Two answers, both of which only fill a gap:
 *  - the model is selected for the on-device engine when nothing usable is selected there;
 *  - the on-device engine becomes the transcription provider while no provider could transcribe at all.
 *
 * One more rule sits beside those, and it does move a working setup: the pack must speak the
 * language being dictated ([alignToLanguage]). Language and pack used to be picked separately
 * and never reconciled, so Hindi active with the English pack selected read Hindi speech as
 * English, silently. Now the downloaded pack for the active language selects itself in both
 * slots, and a pack that is not downloaded stops the dictation with a download message instead
 * of transcribing in the wrong language.
 *
 * A provider that works is never replaced. That is what #343 was narrowed for: a second model downloaded
 * months later must not move a working setup, quietly, on a screen the user may not look at again.
 *
 * Answered here rather than in the screens so the rules can be tested without Android.
 */
object LocalModelActivation {

    /** The keyring to store, and whether the on-device engine becomes the transcription provider with it. */
    data class Change(val accounts: ProviderAccounts, val takesOver: Boolean)

    /**
     * Whether [providerId] could transcribe right now: its credential is there, or it needs none, or for
     * the on-device engine one of its two models is on disk (the dictation path falls back from the
     * one-shot to the live one).
     */
    fun canTranscribe(
        accounts: ProviderAccounts,
        providerId: String,
        isModelInstalled: (String) -> Boolean,
    ): Boolean {
        if (providerId == ProviderRegistry.LOCAL.id) {
            return ProviderListing.isSetUp(ProviderRegistry.LOCAL, accounts, isModelInstalled)
        }
        val account = accounts.getOrEmpty(providerId)
        // An id no preset answers to and that is not a server of the user's own names a provider this
        // build no longer ships; a credential still stored under it must not count as set up.
        if (!account.isCustom && ProviderRegistry.byId(providerId) == null) return false
        return account.hasKey || !account.requiresCredential
    }

    /**
     * The model that reads a finished recording on the phone, [account] being the on-device one.
     *
     * It holds two picks (#233), and someone who only has the live model still records in one go: with real-time
     * off, from the floating button, from a shared file, from the watch. All of those then use the live one, rather
     * than reporting that no model is there. The one-shot pick is the answer when neither is on disk, being the
     * one an error message should name.
     */
    fun modelInUse(account: ProviderAccount, isModelInstalled: (String) -> Boolean): String {
        // A pick the catalog no longer knows (a removed model) counts as no pick at all.
        val oneShot = account.transcriptionModel
            .takeIf { it != LocalModelCatalog.TINYLID.id && LocalModelCatalog.byId(it) != null }
            ?: ProviderRegistry.LOCAL.defaultTranscriptionModel.orEmpty()
        if (oneShot.isNotBlank() && isModelInstalled(oneShot)) return oneShot
        return account.realtimeModel.takeIf { it.isNotBlank() && isModelInstalled(it) } ?: oneShot
    }

    /** How the selected pack stands against the language about to be dictated. */
    sealed interface Alignment {
        /** The pack speaking the language is downloaded and selected in both slots. */
        data class Ready(val accounts: ProviderAccounts, val modelId: String, val changed: Boolean) : Alignment

        /** The pack speaking the language is not downloaded; dictation must stop and say so. */
        data class MissingPack(val spec: LocalModelSpec, val language: String) : Alignment

        /** No pinned language (auto-detect), or none a pack speaks: the pick stands as it is. */
        data object NotApplicable : Alignment
    }

    /**
     * Lines the selected pack up with [language], the pinned dictation language. A downloaded
     * pack that speaks it becomes the pick in both the one-shot and the live slot — the same
     * pack serves both, so the two sections can never split across languages. A pack that is
     * not downloaded answers [Alignment.MissingPack] rather than letting another language's
     * pack read the speech. Only the on-device account's two model picks move; every other
     * account, key and setting is untouched.
     */
    fun alignToLanguage(
        accounts: ProviderAccounts,
        language: String?,
        isModelInstalled: (String) -> Boolean,
    ): Alignment {
        val spec = LocalModelCatalog.forLanguage(language) ?: return Alignment.NotApplicable
        if (!isModelInstalled(spec.id)) {
            return Alignment.MissingPack(spec, language!!.substringBefore('-').lowercase())
        }
        val account = accounts.getOrEmpty(ProviderRegistry.LOCAL.id)
        val changed = account.transcriptionModel != spec.id || account.realtimeModel != spec.id
        return Alignment.Ready(if (changed) select(accounts, spec) else accounts, spec.id, changed)
    }

    /**
     * What changes now that [modelId] has been downloaded, or null when everything stays as it is.
     * [isModelInstalled] answers for the models that were there before it.
     *
     * A one-shot and a live model are selected side by side, so each only looks at its own slot. An id that
     * is not a transcription model changes nothing: Smart Turn is downloaded the same way and transcribes
     * nothing.
     *
     * [chosen] is the setup wizard's: there the model was picked to be the one that transcribes on this phone,
     * so it takes its slot from the model before it. That has to be settled here, when it lands, because the
     * wizard no longer waits for it and is usually over by then. It still does not displace a provider that
     * works: someone who typed in a key while the download ran decided later than this.
     *
     * Except for [insteadOf], the provider that worked when the model was picked. Whoever had one and then said
     * "on my phone" meant instead of it, and it steps aside unless it has been replaced since.
     *
     * Except also for [activeLanguage]: a pack that speaks the language being dictated selects
     * itself the moment it lands, even over an installed pack for another language — that
     * mismatch is exactly what read Hindi speech as English. It still does not displace a
     * working provider; only the on-device picks move.
     */
    fun afterDownload(
        modelId: String,
        accounts: ProviderAccounts,
        activeProviderId: String,
        chosen: Boolean = false,
        insteadOf: String? = null,
        activeLanguage: String? = null,
        isModelInstalled: (String) -> Boolean,
    ): Change? {
        // Language detection transcribes nothing and fills no slot; its download changes no pick.
        if (modelId == LocalModelCatalog.TINYLID.id) return null
        val spec = LocalModelCatalog.byId(modelId) ?: return null
        val takesOver = !canTranscribe(accounts, activeProviderId, isModelInstalled) ||
            (activeProviderId == insteadOf && activeProviderId != ProviderRegistry.LOCAL.id)
        val account = accounts.getOrEmpty(ProviderRegistry.LOCAL.id)
        val speaksActive = activeLanguage != null && spec.speaks(activeLanguage)
        // TinyASR fills both slots from one pack, so either pick already naming an installed
        // model means this download changes nothing unless it was chosen, takes over, or speaks
        // the active language.
        val oneShot = account.transcriptionModel
            .ifBlank { ProviderRegistry.LOCAL.defaultTranscriptionModel.orEmpty() }
        val selected = listOf(oneShot, account.realtimeModel)
        if (!chosen && !takesOver && !speaksActive &&
            selected.any { it.isNotBlank() && isModelInstalled(it) }
        ) return null
        return Change(select(accounts, spec), takesOver)
    }

    /**
     * The dictation language choosing [spec] in the model list means: the active one while
     * this pack speaks it (Marathi stays Marathi on the Hindi pack), else the pack's primary
     * language — picking the Hindi pack while English is active makes Hindi active, instead
     * of leaving the language and the pack pointing at different tongues.
     */
    fun languageForPack(spec: LocalModelSpec, activeLanguage: String?): String =
        if (activeLanguage != null && spec.speaks(activeLanguage)) {
            activeLanguage.substringBefore('-').lowercase()
        } else {
            spec.primaryLanguage
        }

    /**
     * Makes [spec] *the* model on this phone, in both slots: the same TinyASR pack transcribes
     * one-shot and live, so leaving either slot on an older pick would split the two sections
     * across different packs for no reason.
     */
    fun select(accounts: ProviderAccounts, spec: LocalModelSpec): ProviderAccounts =
        accounts.edit(ProviderRegistry.LOCAL.id) {
            it.copy(transcriptionModel = spec.id, realtimeModel = spec.id)
        }
}
