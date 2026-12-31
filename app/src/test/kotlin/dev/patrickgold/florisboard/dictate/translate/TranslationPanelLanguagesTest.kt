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

import dev.patrickgold.florisboard.dictate.HindiScriptConverter
import dev.patrickgold.florisboard.dictate.translate.TranslationPanelLanguages.Action
import dev.patrickgold.florisboard.dictate.translate.TranslationPanelLanguages.Category
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class TranslationPanelLanguagesTest : FunSpec({

    val hinglish = HindiScriptConverter.hinglishWords
    fun language(code: String) = TranslationPanelLanguages.languages.first { it.code == code }
    fun action(code: String, text: String) =
        TranslationPanelLanguages.actionFor(language(code), text, hinglish)

    test("basic is Hindi then English, and only basic is offline") {
        TranslationPanelLanguages.byCategory(Category.BASIC).map { it.code } shouldBe
            listOf("hi", "en")
        TranslationPanelLanguages.languages.count { it.offline } shouldBe 2
    }

    test("indian and international sections hold the rest, codes unique") {
        TranslationPanelLanguages.byCategory(Category.INDIAN).map { it.code } shouldBe
            listOf("bn", "gu", "kn", "ml", "mr", "pa", "ta", "te", "ur", "as")
        TranslationPanelLanguages.byCategory(Category.INTERNATIONAL).size shouldBe 20
        TranslationPanelLanguages.languages.size shouldBe 32
        TranslationPanelLanguages.languages.map { it.code }.distinct().size shouldBe 32
    }

    test("empty field translates nothing, whatever the card") {
        action("en", "") shouldBe Action.EMPTY
        action("hi", "   ") shouldBe Action.EMPTY
        action("ta", "") shouldBe Action.EMPTY
    }

    test("hinglish text goes offline to English, english text offline to Hindi") {
        action("en", "Kya tum mujhe jaante ho") shouldBe Action.OFFLINE
        action("en", "E kese ho skta h") shouldBe Action.OFFLINE
        action("en", "क्या तुम मुझे जानते हो") shouldBe Action.OFFLINE
        action("hi", "Do you know me") shouldBe Action.OFFLINE
        action("hi", "Kal meeting hai") shouldBe Action.SAME_LANGUAGE
    }

    test("already in the tapped basic language is a no-op, not a garble") {
        action("en", "Do you know me") shouldBe Action.SAME_LANGUAGE
        action("hi", "क्या तुम मुझे जानते हो") shouldBe Action.SAME_LANGUAGE
        action("hi", "Kya tum mujhe jaante ho") shouldBe Action.SAME_LANGUAGE
    }

    test("every non-basic card is the AI route, hinglish included") {
        action("ta", "Kya tum mujhe jaante ho") shouldBe Action.AI
        action("es", "Do you know me") shouldBe Action.AI
        action("ur", "कल meeting में जाना है") shouldBe Action.AI
    }

    test("a third script never feeds the offline pair") {
        action("en", "என்னை உங்களுக்குத் தெரியுமா") shouldBe Action.AI
        action("hi", "هل تعرفني") shouldBe Action.AI
    }

    test("one hinglish word in a long english sentence is not hindi") {
        TranslationPanelLanguages.looksHindi(
            "The kal festival starts tomorrow morning", hinglish,
        ) shouldBe false
        TranslationPanelLanguages.looksHindi("kal meeting", hinglish) shouldBe true
    }

    test("the AI prompt names the target and the short hinglish it must understand") {
        val prompt = TranslationPanelLanguages.promptFor(language("ta"))
        prompt shouldContain "Tamil"
        prompt shouldContain "Hinglish"
        prompt shouldContain "only the translation"
    }
})
