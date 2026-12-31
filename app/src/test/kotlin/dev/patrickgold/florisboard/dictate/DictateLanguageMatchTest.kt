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

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import java.text.Collator
import java.util.Locale

/**
 * Guards [DictateLanguages.matchDevice], the lookup behind the one-time seeding of the device/system
 * dictation language on a fresh install (DictateLegacyMigrator.seedDeviceLanguageIfNeeded). The
 * device language must map to a supported code (English or Hindi) even when the system reports a
 * regional tag such as `hi-IN`, otherwise a Hindi user never gets Hindi added to their list.
 *
 * Also guards [DictateLanguages.expectedLanguages], which decides what a provider with a list-shaped
 * language field is told about a multi-language setup (issue #99).
 */
class DictateLanguageMatchTest : FunSpec({
    context("matchDevice resolves English and Hindi, regional or not") {
        withData(
            nameFn = { "${it.first} -> ${it.second}" },
            Locale("en") to "en",
            Locale("en", "US") to "en",
            Locale("en", "IN") to "en",
            Locale("hi") to "hi",
            Locale("hi", "IN") to "hi",
            Locale.forLanguageTag("hi-Latn") to "hi",
        ) { (locale, expected) ->
            DictateLanguages.matchDevice(locale)?.code shouldBe expected
        }
    }

    context("matchDevice returns null for removed languages and never returns detect") {
        withData(
            nameFn = { "locale=<${it.toLanguageTag()}>" },
            Locale("de", "DE"),
            Locale("fr", "FR"),
            Locale.forLanguageTag("zh-TW"),
            Locale.forLanguageTag("xx"),
            Locale("", ""),
        ) { locale ->
            DictateLanguages.matchDevice(locale) shouldBe null
        }
    }

    // Issue #99: providers whose language field takes a list can be told the actual set —
    // but only while nothing is pinned.
    context("expectedLanguages hands the user's selection to a provider that takes a list") {
        test("auto-detect with English and Hindi passes both, in the selected order") {
            DictateLanguages.expectedLanguages("detect", "detect,en,hi") shouldBe listOf("en", "hi")
            DictateLanguages.expectedLanguages("detect", "detect,hi,en") shouldBe listOf("hi", "en")
        }

        test("a pinned language is never widened") {
            DictateLanguages.expectedLanguages("hi", "detect,en,hi") shouldBe emptyList()
        }

        test("a single language is left to the ordinary one-language hint") {
            DictateLanguages.expectedLanguages("detect", "detect,hi") shouldBe emptyList()
        }

        test("no language at all stays free detection") {
            DictateLanguages.expectedLanguages("detect", "detect") shouldBe emptyList()
        }

        test("removed languages in a stale selection are dropped, not sent") {
            DictateLanguages.expectedLanguages("detect", "detect,de,fr") shouldBe emptyList()
            DictateLanguages.expectedLanguages("detect", "detect,de,en,hi") shouldBe listOf("en", "hi")
        }

        test("detect itself is never sent as a language") {
            DictateLanguages.expectedLanguages("detect", "detect,en,hi")
                .shouldNotContain(DictateLanguages.DETECT)
        }
    }

    // Issue #431: switching the keyboard's language can switch dictation too — but only ever to one of the
    // languages the user dictates in, never widening the list and never to "detect".
    context("forKeyboard picks the dictation language a keyboard language stands for") {
        test("a regional keyboard finds its bare language") {
            DictateLanguages.forKeyboard(Locale("en", "GB"), "detect,en,hi")?.code shouldBe "en"
            DictateLanguages.forKeyboard(Locale("hi", "IN"), "detect,en,hi")?.code shouldBe "hi"
        }

        test("a Hinglish keyboard finds Hindi") {
            DictateLanguages.forKeyboard(Locale.forLanguageTag("hi-Latn"), "en,hi")?.code shouldBe "hi"
        }

        test("a language outside the selection leaves dictation alone") {
            DictateLanguages.forKeyboard(Locale("de", "DE"), "detect,en,hi") shouldBe null
        }

        test("detect is never the answer") {
            DictateLanguages.forKeyboard(Locale("en", "US"), "detect") shouldBe null
            DictateLanguages.forKeyboard(Locale("", ""), "detect,en") shouldBe null
        }
    }

    context("sortedForDisplay keeps detect on top and loses nothing") {
        withData(
            nameFn = { "every neighbour in ${it.toLanguageTag()} collation order" },
            Locale.ENGLISH,
            Locale("hi"),
        ) { locale ->
            val collator = Collator.getInstance(locale)
            val names = DictateLanguages.sortedForDisplay(DictateLanguages.all, locale)
                .drop(1)
                .map { it.displayName(locale) }
            names.zipWithNext().forEach { (a, b) ->
                withClue("\"$a\" before \"$b\"") { collator.compare(a, b) shouldBeLessThanOrEqual 0 }
            }
        }

        test("detect stays on top, and nothing is lost or doubled") {
            val sorted = DictateLanguages.sortedForDisplay(DictateLanguages.all, Locale.ENGLISH)
            sorted.first().code shouldBe DictateLanguages.DETECT
            sorted shouldContainExactlyInAnyOrder DictateLanguages.all
            sorted.map { it.code } shouldContainExactlyInAnyOrder listOf("detect", "en", "hi")
        }
    }

    context("selectionWith: making a language active puts it among the selected") {
        test("Hindi picked anywhere joins the selection, catalog order kept") {
            DictateLanguages.selectionWith("detect,en", "hi") shouldBe "detect,en,hi"
            DictateLanguages.selectionWith("en", "hi") shouldBe "en,hi"
        }

        test("English picked anywhere joins the selection") {
            DictateLanguages.selectionWith("detect,hi", "en") shouldBe "detect,en,hi"
        }

        test("already selected stays as it is, nothing duplicated") {
            DictateLanguages.selectionWith("detect,en,hi", "hi") shouldBe "detect,en,hi"
            DictateLanguages.selectionWith("detect,en,hi", "en") shouldBe "detect,en,hi"
        }
    }

    context("forImport: the share screen's own language, until then the keyboard's (issue #461)") {
        test("nothing picked on the share screen yet: the active dictation language, as before") {
            DictateLanguages.forImport(importCode = "", activeCode = "hi") shouldBe "hi"
            DictateLanguages.forImport(importCode = "", activeCode = DictateLanguages.DETECT) shouldBe DictateLanguages.DETECT
        }

        test("a pick on the share screen wins, detect included") {
            DictateLanguages.forImport(importCode = "hi", activeCode = "en") shouldBe "hi"
            DictateLanguages.forImport(importCode = DictateLanguages.DETECT, activeCode = "en") shouldBe DictateLanguages.DETECT
        }

        test("a code the catalog no longer knows falls back to detect") {
            DictateLanguages.forImport(importCode = "de", activeCode = "en") shouldBe DictateLanguages.DETECT
            DictateLanguages.forImport(importCode = "zz", activeCode = "en") shouldBe DictateLanguages.DETECT
        }
    }
})
