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

import dev.patrickgold.florisboard.dictate.LiveLanguageChange.Decision
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class LiveLanguageChangeTest : FunSpec({

    test("same language at the stop commits as streamed") {
        LiveLanguageChange.decide("hi", "hi", newPackMissing = false, hasAudio = true) shouldBe
            Decision.KEEP
        LiveLanguageChange.decide("en", "en", newPackMissing = false, hasAudio = true) shouldBe
            Decision.KEEP
        LiveLanguageChange.decide(null, null, newPackMissing = false, hasAudio = true) shouldBe
            Decision.KEEP
    }

    test("hindi switched to english mid-recording redoes the whole recording in english") {
        LiveLanguageChange.decide("hi", "en", newPackMissing = false, hasAudio = true) shouldBe
            Decision.REDO_IN_NEW_LANGUAGE
    }

    test("english switched to hindi mid-recording redoes the whole recording in hindi") {
        LiveLanguageChange.decide("en", "hi", newPackMissing = false, hasAudio = true) shouldBe
            Decision.REDO_IN_NEW_LANGUAGE
    }

    test("a missing pack for the new language keeps the streamed text with the notice") {
        LiveLanguageChange.decide("en", "hi", newPackMissing = true, hasAudio = true) shouldBe
            Decision.KEEP_WITH_MISSING_PACK_NOTICE
        LiveLanguageChange.decide("hi", "en", newPackMissing = true, hasAudio = true) shouldBe
            Decision.KEEP_WITH_MISSING_PACK_NOTICE
    }

    test("auto-detect on either side is a change like any other") {
        LiveLanguageChange.decide(null, "hi", newPackMissing = false, hasAudio = true) shouldBe
            Decision.REDO_IN_NEW_LANGUAGE
        LiveLanguageChange.decide("hi", null, newPackMissing = false, hasAudio = true) shouldBe
            Decision.REDO_IN_NEW_LANGUAGE
    }

    test("a region tag moving is not a language change") {
        LiveLanguageChange.decide("hi-IN", "hi", newPackMissing = false, hasAudio = true) shouldBe
            Decision.KEEP
        LiveLanguageChange.decide("en", "en-GB", newPackMissing = false, hasAudio = true) shouldBe
            Decision.KEEP
    }

    test("without the recording there is nothing to redo from") {
        LiveLanguageChange.decide("hi", "en", newPackMissing = false, hasAudio = false) shouldBe
            Decision.KEEP
        LiveLanguageChange.decide("en", "hi", newPackMissing = true, hasAudio = false) shouldBe
            Decision.KEEP
    }
})
