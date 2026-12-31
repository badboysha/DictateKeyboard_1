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

import java.io.File

/**
 * Automatic on-device: which language was spoken, decided from the recording itself.
 *
 * TinyASR is told exactly one language and never guesses, so Automatic used to be a name only —
 * the previously selected pack read the speech in its own first language, and Hindi spoken under
 * Automatic with the English pack selected typed as broken English. Now tinylid, Telegram's
 * spoken-language identification model in the same library, hears the recording first and names
 * the language; the pack speaking it then transcribes, with that language's biasing and cleanup.
 *
 * The field it chooses among is every language whose pack is downloaded — not the Selected
 * languages list. Download the Hindi, English and Tamil packs and any of Hindi, Marathi, Urdu,
 * English, Russian, Ukrainian, Tamil, Telugu, Kannada or Malayalam can be spoken under Automatic
 * and typed in its own language; download all 19 packs and all 32 languages can. A language with
 * no pack downloaded is never answered: tinylid is only offered the downloaded ones, so speech in
 * an undownloaded language lands on the closest downloaded one rather than inventing a transcript
 * in a language the phone cannot write.
 *
 * The decision is kept here, apart from the native call, so it can be tested without Android.
 */
object LanguageDetection {

    /**
     * Every language Automatic may answer with: the languages of the downloaded [packs], in
     * catalog order, each once. One downloaded pack still answers with all of its languages —
     * the Hindi pack alone hears Hindi, Marathi and Urdu apart.
     */
    fun candidates(installedPacks: List<LocalModelSpec>): List<String> =
        installedPacks.flatMap { it.languages }.distinct()

    /**
     * The language to transcribe in. [detected] is tinylid's answer among [candidates] with its
     * [probability] — the likeliest candidate is used however unsure it is, because the likeliest
     * downloaded language reading the speech beats the previously selected pack reading it in a
     * language nobody spoke. Only no answer at all (no speech to judge) falls back, to
     * [fallback] when that is itself a candidate, else the first candidate.
     */
    fun pick(
        candidates: List<String>,
        detected: String?,
        probability: Float,
        fallback: String?,
    ): String? {
        val code = detected?.substringBefore('-')?.lowercase()
        if (code != null && code in candidates) return code
        val fb = fallback?.substringBefore('-')?.lowercase()
        return if (fb != null && fb in candidates) fb else candidates.firstOrNull()
    }
}

/**
 * The loaded tinylid model, cached process-wide like the recognizer pack: ~31 MB in RAM once
 * loaded, shared by the one-shot and live paths, freed with the pack on memory pressure.
 */
internal object TinyLidEngine {

    private var key: String? = null
    private var handle: Long = 0L

    /** True when the language-detection model is downloaded under [modelsRoot]. */
    fun isInstalled(modelsRoot: File): Boolean {
        val dir = File(modelsRoot, LocalModelCatalog.TINYLID.id)
        return LocalModelCatalog.TINYLID.files.all { File(dir, it.destName).exists() }
    }

    /**
     * Which of [candidates] is spoken in [pcm] (16 kHz mono float), as code to probability, or
     * null when there is no speech to judge. Throws [DictateApiException] when the model is not
     * downloaded or cannot load — Automatic must say so, never quietly read in the old language.
     */
    @Synchronized
    fun detect(modelsRoot: File, pcm: FloatArray, candidates: List<String>): Pair<String, Float>? {
        if (pcm.isEmpty() || candidates.isEmpty()) return null
        val lid = acquire(modelsRoot)
        val answer = TinyAsrNative.lidDetect(lid, pcm, candidates.joinToString(",")) ?: return null
        val code = answer.substringBefore(' ')
        val probability = answer.substringAfter(' ', "").toFloatOrNull() ?: 0f
        return code to probability
    }

    @Synchronized
    fun unload() {
        if (handle != 0L) TinyAsrNative.lidFree(handle)
        handle = 0L
        key = null
    }

    private fun acquire(modelsRoot: File): Long {
        val dir = File(modelsRoot, LocalModelCatalog.TINYLID.id)
        val model = File(dir, LocalTranscriptionProvider.TINYLID_MODEL)
        val vad = File(dir, LocalTranscriptionProvider.VAD)
        if (!model.exists() || !vad.exists()) {
            throw DictateApiException(
                DictateApiException.Kind.MODEL_UNAVAILABLE,
                "Download ${LocalModelCatalog.TINYLID.displayName} to use Automatic on-device",
            )
        }
        val cacheKey = dir.absolutePath
        if (handle == 0L || cacheKey != key) {
            unload()
            val loaded = TinyAsrNative.lidLoad(model.absolutePath, vad.absolutePath)
            if (loaded == 0L) {
                throw DictateApiException(
                    DictateApiException.Kind.UNKNOWN,
                    "Language detection could not load: ${TinyAsrNative.lastError()}",
                )
            }
            handle = loaded
            key = cacheKey
        }
        return handle
    }
}
