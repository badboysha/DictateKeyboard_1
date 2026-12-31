/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.translate

import dev.patrickgold.florisboard.dictate.translate.TranslationModelFile.Role
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldStartWith

/**
 * The generated catalog and the routing on top of it (issue #424).
 *
 * The catalog is written by a script, so these checks are what stands between a bad run of it and a
 * download that 404s or a model Marian refuses to load.
 */
class TranslationCatalogTest : FunSpec({

    test("every language carries both directions, each with English on the other side") {
        TranslationCatalog.languages.shouldNotBeEmpty()
        for (language in TranslationCatalog.languages) {
            language.toEnglish.from shouldBe language.code
            language.toEnglish.to shouldBe TranslationCatalog.ENGLISH
            language.fromEnglish.from shouldBe TranslationCatalog.ENGLISH
            language.fromEnglish.to shouldBe language.code
        }
        TranslationCatalog.languages.map { it.code }.distinct().size shouldBe TranslationCatalog.languages.size
        TranslationCatalog.language(TranslationCatalog.ENGLISH) shouldBe null
    }

    test("every direction has what Marian needs, under a name whose extension picks the right loader") {
        for (direction in TranslationCatalog.languages.flatMap { it.directions }) {
            val roles = direction.files.map { it.role }.toSet()
            (Role.MODEL in roles) shouldBe true
            (Role.SHORTLIST in roles) shouldBe true
            // One shared vocabulary, or a source and a target one — never a mix.
            (roles == setOf(Role.MODEL, Role.SHORTLIST, Role.VOCAB) ||
                roles == setOf(Role.MODEL, Role.SHORTLIST, Role.SOURCE_VOCAB, Role.TARGET_VOCAB)) shouldBe true
            for (file in direction.files) {
                when (file.role) {
                    Role.MODEL, Role.SHORTLIST -> file.fileName shouldMatch Regex(""".+\.bin""")
                    else -> file.fileName shouldMatch Regex(""".+\.spm""")
                }
            }
        }
    }

    test("every file is pinned on Mozilla's bucket, with a size and a SHA-256 to check it against") {
        val files = TranslationCatalog.languages.flatMap { it.directions }.flatMap { it.files }
        for (file in files) {
            file.url shouldStartWith "$TRANSLATION_MODELS_BASE/models/"
            file.url.endsWith("/${file.fileName}.gz") shouldBe true
            (file.downloadBytes > 0) shouldBe true
            (file.installedBytes > file.downloadBytes) shouldBe true
            file.sha256 shouldMatch Regex("[0-9a-f]{64}")
        }
        files.map { it.url }.distinct().size shouldBe files.size
    }

    test("every panel language but Punjabi and Assamese has a pack") {
        TranslationCatalog.languages.map { it.code }.toSet() shouldBe setOf(
            "hi", "bn", "gu", "kn", "ml", "mr", "ta", "te", "ur",
            "es", "fr", "de", "ja", "ko", "ar", "ru", "pt", "it", "zh", "nl", "tr", "pl",
            "id", "vi", "th", "fa", "uk", "sv", "el",
        )
        TranslationCatalog.language("pa") shouldBe null
        TranslationCatalog.language("as") shouldBe null
    }

    test("routes pivot through English") {
        TranslationCatalog.route("hi", "hi")!!.shouldBeEmpty()
        TranslationCatalog.route("hi", "en")!!.map { it.id } shouldContainExactly listOf("hi-en")
        TranslationCatalog.route("en", "hi")!!.map { it.id } shouldContainExactly listOf("en-hi")
        // Hindi text to Tamil: two models, Hindi→English then English→Tamil.
        TranslationCatalog.route("hi", "ta")!!.map { it.id } shouldContainExactly listOf("hi-en", "en-ta")
        TranslationCatalog.route("ta", "en")!!.map { it.id } shouldContainExactly listOf("ta-en")
        TranslationCatalog.route("pa", "en") shouldBe null
        TranslationCatalog.route("en", "as") shouldBe null
    }

    test("English is never something to download") {
        TranslationCatalog.requiredLanguages("hi", "en") shouldBe setOf("hi")
        TranslationCatalog.requiredLanguages("en", "hi") shouldBe setOf("hi")
        TranslationCatalog.requiredLanguages("hi", "ta") shouldBe setOf("hi", "ta")
        TranslationCatalog.requiredLanguages("en", "ta") shouldBe setOf("ta")
    }

    test("a detected language maps onto the catalog, unpackaged languages do not") {
        TranslationCatalog.codeFor("en") shouldBe "en"
        TranslationCatalog.codeFor("en-GB") shouldBe "en"
        TranslationCatalog.codeFor("hi") shouldBe "hi"
        TranslationCatalog.codeFor("hi-Deva") shouldBe "hi"
        TranslationCatalog.codeFor("hi-IN") shouldBe "hi"
        TranslationCatalog.codeFor("de") shouldBe "de"
        TranslationCatalog.codeFor("de-DE") shouldBe "de"
        TranslationCatalog.codeFor("pa") shouldBe null
        TranslationCatalog.codeFor("as") shouldBe null
        TranslationCatalog.codeFor("xx") shouldBe null
        TranslationCatalog.codeFor("") shouldBe null
    }
})
