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
 * One downloadable file of an on-device model. [destName] is the fixed name it is stored under;
 * [sizeBytes] and [sha256] are verified after download to guarantee integrity. A [gunzip] file is
 * downloaded compressed (size and checksum describe the download), verified, then decompressed to
 * [destName] — TinyASR's library reads only the uncompressed model.
 */
data class LocalModelFile(
    val url: String,
    val destName: String,
    val sizeBytes: Long,
    val sha256: String? = null,
    val gunzip: Boolean = false,
)

/** Which recognizer a model needs. Only TinyASR remains on-device. */
enum class LocalModelKind {
    /** Telegram TinyASR (Rust, INT4): live streaming session and full-context file pass in one pack. */
    TINY_ASR,
}

/** Who made a model's weights and under what terms; restates `assets/license/data_attributions.txt`. */
data class ModelCredit(val author: String, val license: String, val url: String)

/**
 * A group of variants that share a name and differ only in language, shown as one row at the top
 * level of the picker. Presentation only — every member stays in [LocalModelCatalog.all], which is
 * the authority on what is installed.
 */
enum class LocalModelFamily(val displayName: String) {
    TINY_ASR("TinyASR"),
}

/**
 * One row of the picker's first level. TinyASR works one-shot *and* live from the same downloaded
 * pack, so its family appears twice: once in the one-shot list and once under "Live (streaming)".
 * [isStreaming] says which of the two rows this is, and therefore which slot a pick lands in.
 */
sealed interface LocalModelEntry {
    val isStreaming: Boolean

    data class Single(val spec: LocalModelSpec) : LocalModelEntry {
        override val isStreaming: Boolean get() = spec.isStreaming
    }

    data class Family(
        val family: LocalModelFamily,
        val members: List<LocalModelSpec>,
        override val isStreaming: Boolean,
    ) : LocalModelEntry
}

/**
 * A selectable on-device model. [id] doubles as the install directory name and the value stored in
 * [ProviderAccount.transcriptionModel] / [ProviderAccount.realtimeModel] for the local provider —
 * the same TinyASR id fills both slots, one pack serving both sections.
 */
data class LocalModelSpec(
    val id: String,
    val displayName: String,
    /** Languages this pack transcribes, bare ISO-639-1 codes, best-supported first. */
    val languages: List<String> = emptyList(),
    /** The language code handed to TinyASR when the user has not picked one this pack speaks. */
    val primaryLanguage: String = languages.firstOrNull().orEmpty(),
    /** Whether the model writes its own punctuation and capitals. TinyASR does. */
    val punctuates: Boolean = false,
    val files: List<LocalModelFile>,
    val kind: LocalModelKind = LocalModelKind.TINY_ASR,
    /**
     * True when the model can transcribe live while the user speaks ([LocalRealtimeSession]).
     * TinyASR also transcribes a finished recording ([LocalTranscriptionProvider]), so this flag
     * no longer means "live only" — it means the live slot may hold it.
     */
    val isStreaming: Boolean = false,
    val family: LocalModelFamily? = null,
    val credit: ModelCredit? = null,
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }

    /**
     * False: TinyASR is *told* its language, exactly one per recognition, and never guesses.
     * The setup wizard makes the language it picked the active one.
     */
    val detectsLanguage: Boolean get() = false

    /** Whether [languages] has [language], a code from the app's own list. */
    fun speaks(language: String): Boolean =
        language.substringBefore('-').lowercase() in languages

    /**
     * The TinyASR language code for [language]: the user's pick when this pack speaks it, else the
     * pack's primary. Hindi stays `hi`, the code that keeps inline English words in Latin script.
     */
    fun tinyAsrLanguage(language: String?): String {
        val code = language?.substringBefore('-')?.lowercase().orEmpty()
        return if (code in languages) code else primaryLanguage
    }
}

/** What the setup wizard offers for one language; see [LocalModelCatalog.forSetup]. */
data class SetupModels(
    val picks: List<LocalModelSpec>,
    /** Nothing on-device reads this language, which the wizard says before anything is downloaded. */
    val weak: Boolean = false,
)

/**
 * The on-device catalog: TinyASR only, Hindi and English packs, each manually downloaded like every
 * model before it and each working in both the one-shot and the Live section from one install.
 *
 * Files come from Telegram's own Hugging Face repo at a pinned revision, size- and SHA-pinned here.
 */
object LocalModelCatalog {

    /** Pinned Hugging Face revision of TelegramMessenger/TinyASR the sizes/SHAs below were read from. */
    private const val HF =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models"

    /** Project-hosted mirror, still used by Smart Turn below. */
    private const val REL = "https://github.com/DevEmperor/DictateKeyboard/releases/download/whisper-models-v1"

    private val TINY_ASR_CREDIT = ModelCredit(
        "Telegram Messenger", "Apache-2.0", "https://huggingface.co/TelegramMessenger/TinyASR",
    )

    /**
     * Silero VAD, mandatory for TinyASR load and shared by both packs. Downloaded into every pack
     * dir like the old VAD file was, so either pack works on its own.
     */
    private val VAD_FILE = LocalModelFile(
        "$HF/silero_vad.onnx.gz", LocalTranscriptionProvider.VAD, 1_936_861,
        "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
        gunzip = true,
    )

    /** Hindi (inline English stays Latin), Marathi and Urdu. ~32 MB download. */
    val TINY_ASR_HINDI = LocalModelSpec(
        id = "tinyasr-hi",
        displayName = "TinyASR Hindi",
        languages = listOf("hi", "mr", "ur"),
        primaryLanguage = "hi",
        punctuates = true,
        isStreaming = true,
        family = LocalModelFamily.TINY_ASR,
        credit = TINY_ASR_CREDIT,
        files = listOf(
            LocalModelFile(
                "$HF/hi-mr-ur.tzf.gz", LocalTranscriptionProvider.TINY_ASR_MODEL, 31_845_582,
                "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed",
                gunzip = true,
            ),
            VAD_FILE,
        ),
    )

    /** English, Russian and Ukrainian. ~34 MB download. */
    val TINY_ASR_ENGLISH = LocalModelSpec(
        id = "tinyasr-en",
        displayName = "TinyASR English",
        languages = listOf("en", "ru", "uk"),
        primaryLanguage = "en",
        punctuates = true,
        isStreaming = true,
        family = LocalModelFamily.TINY_ASR,
        credit = TINY_ASR_CREDIT,
        files = listOf(
            LocalModelFile(
                "$HF/en-ru-uk.tzf.gz", LocalTranscriptionProvider.TINY_ASR_MODEL, 33_400_935,
                "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
                gunzip = true,
            ),
            VAD_FILE,
        ),
    )

    /** Install-dir id of the on-device Smart Turn v3 classifier (issue #191). */
    const val SMART_TURN_ID = "smart-turn-v3"

    /**
     * The Smart Turn v3.2 semantic turn-completion model for long-form auto-split (issue #191). Kept out
     * of [all] because it is not an STT model; downloaded on demand from the long-form settings.
     */
    val SMART_TURN = LocalModelSpec(
        id = SMART_TURN_ID,
        displayName = "Smart Turn v3",
        files = listOf(
            LocalModelFile(
                "$REL/smart-turn-v3.2-cpu.onnx", "smart-turn.onnx", 8_840_701,
                "7e7bfa1924cf89bd12ca9ba8f6d9165e3154884c377944911926ed9fda2f6bab",
            ),
        ),
    )

    /** Every on-device speech model there is: the two TinyASR packs, Hindi first. */
    val all: List<LocalModelSpec> = listOf(TINY_ASR_HINDI, TINY_ASR_ENGLISH)

    /**
     * What the setup wizard offers for [language]: the TinyASR pack that speaks it. A language no
     * pack speaks gets the English pack marked weak, so the wizard says online reads it better
     * before anything is downloaded.
     */
    fun forSetup(language: String): SetupModels {
        val code = language.lowercase().substringBefore('-').substringBefore('_')
        val pack = all.firstOrNull { code in it.languages }
        return if (pack != null) SetupModels(listOf(pack)) else SetupModels(listOf(TINY_ASR_ENGLISH), weak = true)
    }

    /**
     * The picker's first level: the TinyASR family in the one-shot list, then again under
     * "Live (streaming)" — same packs, same install, two slots.
     */
    val topLevel: List<LocalModelEntry> = listOf(
        LocalModelEntry.Family(LocalModelFamily.TINY_ASR, all, isStreaming = false),
        LocalModelEntry.Family(LocalModelFamily.TINY_ASR, all, isStreaming = true),
    )

    fun visibleTopLevel(installed: Set<String>): List<LocalModelEntry> = topLevel

    fun visibleMembers(family: LocalModelEntry.Family, installed: Set<String>): List<LocalModelSpec> =
        family.members

    fun kindOf(id: String): LocalModelKind = byId(id)?.kind ?: LocalModelKind.TINY_ASR

    fun byId(id: String): LocalModelSpec? = all.firstOrNull { it.id == id }

    /** The streaming models — both TinyASR packs stream. */
    val streaming: List<LocalModelSpec> get() = all.filter { it.isStreaming }

    /** Models that only transcribe a finished recording. None: TinyASR does both. */
    val batchOnly: List<LocalModelSpec> get() = all.filter { !it.isStreaming }

    /** True if [id] may fill the live slot. Unknown ids count as non-streaming. */
    fun isStreaming(id: String): Boolean = byId(id)?.isStreaming == true
}
