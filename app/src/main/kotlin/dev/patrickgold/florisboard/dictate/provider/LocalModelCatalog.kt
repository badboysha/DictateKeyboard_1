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

/** Picker grouping, same sections as the translation panel. */
enum class LocalModelGroup(val displayName: String) {
    BASIC("Basic"),
    INDIAN("Indian"),
    INTERNATIONAL("International"),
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
    val group: LocalModelGroup = LocalModelGroup.INTERNATIONAL,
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
     *
     * The primary fallback is only for an unpinned language (auto-detect, where no code is handed
     * over at all). A pinned language this pack does not speak must never reach here:
     * [LocalModelActivation.alignToLanguage] selects the pack that speaks it, or stops the
     * dictation with a download message — silently reading Hindi as English is the bug that
     * alignment exists to kill.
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
 * The on-device catalog: TinyASR only, 19 packs covering the translation panel's 32 languages, each manually downloaded like every
 * model before it and each working in both the one-shot and the Live section from one install.
 *
 * Files come from Telegram's own Hugging Face repo at a pinned revision, size- and SHA-pinned here.
 */
object LocalModelCatalog {

    /** Pinned Hugging Face revision of TelegramMessenger/TinyASR the sizes/SHAs below were read from. */
    private const val HF =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models"

    private val TINY_ASR_CREDIT = ModelCredit(
        "Telegram Messenger", "Apache-2.0", "https://huggingface.co/TelegramMessenger/TinyASR",
    )

    /**
     * Silero VAD, mandatory for TinyASR load and shared by every pack. Downloaded into every pack
     * dir like the old VAD file was, so each pack works on its own.
     */
    private val VAD_FILE = LocalModelFile(
        "$HF/silero_vad.onnx.gz", LocalTranscriptionProvider.VAD, 1_936_861,
        "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
        gunzip = true,
    )

    private fun pack(
        id: String, name: String, languages: List<String>, group: LocalModelGroup,
        file: String, sizeBytes: Long, sha256: String,
    ) = LocalModelSpec(
        id = id, displayName = name, languages = languages, primaryLanguage = languages.first(),
        punctuates = true, isStreaming = true, family = LocalModelFamily.TINY_ASR, group = group,
        credit = TINY_ASR_CREDIT,
        files = listOf(
            LocalModelFile("$HF/$file.tzf.gz", LocalTranscriptionProvider.TINY_ASR_MODEL, sizeBytes, sha256, gunzip = true),
            VAD_FILE,
        ),
    )

    val TINY_ASR_HI = pack("tinyasr-hi", "TinyASR Hindi", listOf("hi", "mr", "ur"), LocalModelGroup.BASIC, "hi-mr-ur", 31_845_582, "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed")
    val TINY_ASR_EN = pack("tinyasr-en", "TinyASR English", listOf("en", "ru", "uk"), LocalModelGroup.BASIC, "en-ru-uk", 33_400_935, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53")
    val TINY_ASR_BN = pack("tinyasr-bn", "TinyASR Bengali", listOf("bn"), LocalModelGroup.INDIAN, "bn", 35_834_382, "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791")
    val TINY_ASR_GU = pack("tinyasr-gu", "TinyASR Gujarati", listOf("gu", "pa", "as"), LocalModelGroup.INDIAN, "gu-bn-pa-si-or-as", 38_290_793, "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d")
    val TINY_ASR_TA = pack("tinyasr-ta", "TinyASR Tamil", listOf("ta", "te", "kn", "ml"), LocalModelGroup.INDIAN, "ta-te-kn-ml", 38_749_394, "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853")
    val TINY_ASR_ES = pack("tinyasr-es", "TinyASR Spanish", listOf("es", "pt", "it"), LocalModelGroup.INTERNATIONAL, "en-es-it-pt", 32_201_841, "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20")
    val TINY_ASR_FR = pack("tinyasr-fr", "TinyASR French", listOf("fr", "de"), LocalModelGroup.INTERNATIONAL, "fr-de", 32_274_593, "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226")
    val TINY_ASR_JA = pack("tinyasr-ja", "TinyASR Japanese", listOf("ja"), LocalModelGroup.INTERNATIONAL, "ja", 38_764_152, "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7")
    val TINY_ASR_KO = pack("tinyasr-ko", "TinyASR Korean", listOf("ko"), LocalModelGroup.INTERNATIONAL, "ko", 37_771_646, "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0")
    val TINY_ASR_AR = pack("tinyasr-ar", "TinyASR Arabic", listOf("ar"), LocalModelGroup.INTERNATIONAL, "ar", 31_288_180, "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3")
    val TINY_ASR_ZH = pack("tinyasr-zh", "TinyASR Chinese", listOf("zh"), LocalModelGroup.INTERNATIONAL, "zh", 37_248_428, "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59")
    val TINY_ASR_NL = pack("tinyasr-nl", "TinyASR Dutch", listOf("nl", "sv"), LocalModelGroup.INTERNATIONAL, "nl-sv-no-da-is-af", 38_278_216, "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234")
    val TINY_ASR_TR = pack("tinyasr-tr", "TinyASR Turkish", listOf("tr"), LocalModelGroup.INTERNATIONAL, "tr-az", 31_313_496, "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78")
    val TINY_ASR_ID = pack("tinyasr-id", "TinyASR Indonesian", listOf("id"), LocalModelGroup.INTERNATIONAL, "id-ms", 31_307_736, "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac")
    val TINY_ASR_TH = pack("tinyasr-th", "TinyASR Thai", listOf("th"), LocalModelGroup.INTERNATIONAL, "th-lo", 36_804_870, "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8")
    val TINY_ASR_FA = pack("tinyasr-fa", "TinyASR Persian", listOf("fa"), LocalModelGroup.INTERNATIONAL, "fa", 35_815_690, "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f")
    val TINY_ASR_EL = pack("tinyasr-el", "TinyASR Greek", listOf("el"), LocalModelGroup.INTERNATIONAL, "el", 35_845_004, "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361")
    val TINY_ASR_PL = pack("tinyasr-pl", "TinyASR Polish", listOf("pl"), LocalModelGroup.INTERNATIONAL, "pl-cs-sk", 31_813_763, "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd")
    val TINY_ASR_VI = pack("tinyasr-vi", "TinyASR Vietnamese", listOf("vi"), LocalModelGroup.INTERNATIONAL, "vi", 36_794_068, "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe")

    /** Every on-device speech model: 19 TinyASR packs covering 32 languages, Basic first. */
    val all: List<LocalModelSpec> = listOf(
        TINY_ASR_HI, TINY_ASR_EN, TINY_ASR_BN, TINY_ASR_GU, TINY_ASR_TA, TINY_ASR_ES, TINY_ASR_FR, TINY_ASR_JA, TINY_ASR_KO, TINY_ASR_AR, TINY_ASR_ZH, TINY_ASR_NL, TINY_ASR_TR, TINY_ASR_ID, TINY_ASR_TH, TINY_ASR_FA, TINY_ASR_EL, TINY_ASR_PL, TINY_ASR_VI,
    )

    /**
     * Spoken-language identification for Automatic (tinylid, Telegram's own companion model in the
     * same library): hears the recording and names which of the downloaded packs' languages was
     * spoken, so Automatic transcribes in that language instead of the previously selected pack's.
     * Not a transcription pack — it fills no slot and is never selected as one — so it stands
     * outside [all] and is downloaded on its own row like every pack: manual, size/SHA-verified,
     * never bundled in the APK. The VAD rides along because tinylid hears only the speech Silero
     * finds, exactly as the recognizer does.
     */
    val TINYLID = LocalModelSpec(
        id = "tinylid", displayName = "Language detection (Automatic)",
        punctuates = false, isStreaming = false, family = null, group = LocalModelGroup.BASIC,
        credit = TINY_ASR_CREDIT,
        files = listOf(
            LocalModelFile(
                "$HF/tinylid.bin.gz", LocalTranscriptionProvider.TINYLID_MODEL, 3_877_996,
                "40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876",
                gunzip = true,
            ),
            VAD_FILE,
        ),
    )

    /**
     * What the setup wizard offers for [language]: the TinyASR pack that speaks it. A language no
     * pack speaks gets the English pack marked weak, so the wizard says online reads it better
     * before anything is downloaded.
     */
    fun forSetup(language: String): SetupModels {
        val pack = forLanguage(language)
        return if (pack != null) SetupModels(listOf(pack)) else SetupModels(listOf(TINY_ASR_EN), weak = true)
    }

    /** The pack that speaks [language], or null when no pack does (auto-detect included). */
    fun forLanguage(language: String?): LocalModelSpec? {
        val code = language?.lowercase()?.substringBefore('-')?.substringBefore('_').orEmpty()
        if (code.isEmpty()) return null
        return all.firstOrNull { code in it.languages }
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

    /** A pack by id, or the language-detection model — downloads and installs resolve through here. */
    fun byId(id: String): LocalModelSpec? =
        if (id == TINYLID.id) TINYLID else all.firstOrNull { it.id == id }

    /** The streaming models — every TinyASR pack streams. */
    val streaming: List<LocalModelSpec> get() = all.filter { it.isStreaming }

    /** Models that only transcribe a finished recording. None: TinyASR does both. */
    val batchOnly: List<LocalModelSpec> get() = all.filter { !it.isStreaming }

    /** True if [id] may fill the live slot. Unknown ids count as non-streaming. */
    fun isStreaming(id: String): Boolean = byId(id)?.isStreaming == true
}
