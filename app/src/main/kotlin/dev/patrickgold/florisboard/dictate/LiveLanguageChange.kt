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

/**
 * What a live (streaming or long-form segmented) dictation does at the stop when the dictation
 * language was changed while it was recording.
 *
 * The stream itself is bound to the language it opened with — the chip on the recording bar can
 * say EN while Hindi words keep landing in the field. The recording, though, is complete, so the
 * stop can honour the change the same way a one-shot dictation does: transcribe the whole
 * recording again in the new language and replace the preview with that, instead of committing
 * text in a language the user has already switched away from. Hindi then gets the full Hindi
 * treatment (pack, biasing, beam, script cleanup) and English the full English one, whichever
 * way the switch went.
 *
 * The one case that keeps the streamed text is a new language whose on-device pack is not
 * downloaded: there is nothing to redo it with, and taking the preview out of the field to show
 * a download message would leave the user with neither text. The text stays, and the notice
 * names the pack to download.
 */
object LiveLanguageChange {

    enum class Decision {
        /** Same language at the stop as at the start (or no recording to redo): commit as streamed. */
        KEEP,

        /** Language changed mid-recording: transcribe the whole recording in the new language. */
        REDO_IN_NEW_LANGUAGE,

        /** Language changed, but its pack is missing: keep the streamed text, say which pack. */
        KEEP_WITH_MISSING_PACK_NOTICE,
    }

    /**
     * [sessionLanguage] is the language the stream opened with, [currentLanguage] the active
     * language at the stop; null on either side is auto-detect, which is a change like any other
     * when the other side names a language. [newPackMissing] is whether the new language's
     * on-device pack is not downloaded (always false for a cloud provider, which has no pack).
     * [hasAudio] is whether the complete recording is still there to redo from.
     */
    fun decide(
        sessionLanguage: String?,
        currentLanguage: String?,
        newPackMissing: Boolean,
        hasAudio: Boolean,
    ): Decision {
        if (normalize(sessionLanguage) == normalize(currentLanguage)) return Decision.KEEP
        if (!hasAudio) return Decision.KEEP
        return if (newPackMissing) {
            Decision.KEEP_WITH_MISSING_PACK_NOTICE
        } else {
            Decision.REDO_IN_NEW_LANGUAGE
        }
    }

    /** "hi-IN" and "hi" are one spoken language; a region tag moving is not a language change. */
    private fun normalize(language: String?): String? =
        language?.substringBefore('-')?.lowercase()?.takeIf { it.isNotEmpty() }
}
