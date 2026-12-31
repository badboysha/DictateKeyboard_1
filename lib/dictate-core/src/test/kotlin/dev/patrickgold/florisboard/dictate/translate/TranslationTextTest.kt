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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Offline translation preparation: sentences reach the model one at a time, what must not
 * change never reaches it at all, and a keystroke re-asks only for its own sentence.
 */
class TranslationTextTest : FunSpec({

    /** An engine that upper-cases, and records every batch it was asked for. */
    class Engine {
        val asked = mutableListOf<List<String>>()
        fun translate(pieces: List<String>): List<String> {
            asked.add(pieces)
            return pieces.map { it.uppercase() }
        }
    }

    fun translatable(text: String) =
        TranslationText.pieces(text).filter { it.translate }.map { it.text }

    test("a paragraph reaches the model one sentence at a time") {
        translatable("Kal meeting hai. Report bhi bhejni hai! Tum aaoge?") shouldBe
            listOf("Kal meeting hai.", "Report bhi bhejni hai!", "Tum aaoge?")
    }

    test("abbreviations, initials and decimals end no sentence") {
        translatable("Dr. Sharma ne 3.5 lakh diye. A. Kumar bhi aaya.") shouldBe
            listOf("Dr. Sharma ne 3.5 lakh diye.", "A. Kumar bhi aaya.")
    }

    test("the Hindi danda ends a sentence") {
        translatable("कल बैठक है। रिपोर्ट भी भेजनी है।") shouldBe
            listOf("कल बैठक है।", "रिपोर्ट भी भेजनी है।")
    }

    test("links, addresses, mentions and emoji pass through exactly as typed") {
        val engine = Engine()
        val text = "Dekho https://example.com/a?b=1 aur mail karo rahul.k@example.co.in ko @rahul 😀"
        val result = ChunkTranslator().translate("hi-en", text, engine::translate)
        result shouldBe "DEKHO https://example.com/a?b=1 AUR MAIL KARO rahul.k@example.co.in KO @rahul 😀"
        engine.asked.flatten().none { it.contains("example.com") || it.contains("@") } shouldBe true
    }

    test("line breaks and blank lines stay where they are") {
        val engine = Engine()
        ChunkTranslator().translate("hi-en", "Pehli line\n\nDusri line\n", engine::translate) shouldBe
            "PEHLI LINE\n\nDUSRI LINE\n"
    }

    test("an ALL-CAPS sentence is sent in sentence case and shouted back") {
        val pieces = TranslationText.pieces("MUJHE KAL SUBAH JALDI UTHNA HAI")
        pieces.filter { it.translate }.map { it.text } shouldBe listOf("Mujhe kal subah jaldi uthna hai")
        val engine = Engine()
        // The fake engine upper-cases anyway; the restore is what is under test, so feed
        // it a lower-case answer through a wrapping engine.
        val lower = ChunkTranslator().translate("hi-en", "MUJHE KAL SUBAH JALDI UTHNA HAI") {
            it.map { piece -> piece.lowercase() }
        }
        lower shouldBe "MUJHE KAL SUBAH JALDI UTHNA HAI"
        engine.asked shouldBe emptyList()
    }

    test("spacing the tokenizer stumbles on is tidied before the model") {
        translatable("hello,world.  Ye   theek hai") shouldBe
            listOf("hello, world.", "Ye theek hai")
        translatable("Kaam ho gaya.Next kaam kal hai") shouldBe
            listOf("Kaam ho gaya.", "Next kaam kal hai")
    }

    test("a very long sentence without punctuation is cut, never truncated whole") {
        val long = (1..30).joinToString(", ") { "ye ek lamba vaakya hai jo chalta rehta hai" }
        val pieces = translatable(long)
        (pieces.size > 1) shouldBe true
        pieces.all { it.length <= 260 } shouldBe true
    }

    test("the answer's spacing and casing are tidied after the model") {
        val piece = TranslationText.Piece("Kal meeting hai.", translate = true)
        TranslationText.restore(piece, "there is a meeting tomorrow .") shouldBe
            "There is a meeting tomorrow."
        TranslationText.restore(piece, "I do n't know , really !") shouldBe "I don't know, really!"
    }

    test("a keystroke re-asks only for its own sentence") {
        val engine = Engine()
        val chunks = ChunkTranslator()
        chunks.translate("hi-en", "Pehla vaakya. Dusra", engine::translate)
        chunks.translate("hi-en", "Pehla vaakya. Dusra vaakya", engine::translate)
        engine.asked shouldBe listOf(
            listOf("Pehla vaakya.", "Dusra"),
            listOf("Dusra vaakya"),
        )
    }

    test("another language pair forgets what the last one translated") {
        val engine = Engine()
        val chunks = ChunkTranslator()
        chunks.translate("hi-en", "Kal aana", engine::translate)
        chunks.translate("hi-ta", "Kal aana", engine::translate)
        engine.asked shouldBe listOf(listOf("Kal aana"), listOf("Kal aana"))
    }

    test("plain numbers stay in their sentence for the grammar around them") {
        translatable("OTP 482913 hai, 500 rupaye bhejo") shouldBe
            listOf("OTP 482913 hai, 500 rupaye bhejo")
    }
})
