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
import dev.patrickgold.florisboard.dictate.translate.TranslationPanelLanguages.Mode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class TranslationPanelLanguagesTest : FunSpec({

    val hinglish = HindiScriptConverter.hinglishWords
    val english = HindiScriptConverter.englishWords
    fun language(code: String) = TranslationPanelLanguages.languages.first { it.code == code }
    fun route(code: String, text: String, mode: Mode = Mode.OFFLINE) =
        TranslationPanelLanguages.routeFor(language(code), text, mode, hinglish, english)
    fun action(code: String, text: String, mode: Mode = Mode.OFFLINE) = route(code, text, mode).action

    test("basic is Hindi then English, and all but Punjabi/Assamese have an offline pack") {
        TranslationPanelLanguages.byCategory(Category.BASIC).map { it.code } shouldBe
            listOf("hi", "en")
        TranslationPanelLanguages.languages.filter { !it.offlinePack }.map { it.code } shouldBe
            listOf("pa", "as")
        TranslationPanelLanguages.languages.count { it.offlinePack } shouldBe 30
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

    test("offline mode runs every packaged language on the phone, through English") {
        // Hindi/Hinglish source to Tamil: hi→en→ta chain, never the key.
        route("ta", "Kya tum mujhe jaante ho") shouldBe
            TranslationPanelLanguages.Route(Action.OFFLINE, "hi")
        route("ta", "Do you know me") shouldBe
            TranslationPanelLanguages.Route(Action.OFFLINE, "en")
        route("es", "Do you know me") shouldBe
            TranslationPanelLanguages.Route(Action.OFFLINE, "en")
        // A Tamil text to English is read as Tamil and routed ta→en, not garbled as Hindi.
        route("en", "என்னை உங்களுக்குத் தெரியுமா") shouldBe
            TranslationPanelLanguages.Route(Action.OFFLINE, "ta")
        route("hi", "هل تعرفني") shouldBe
            TranslationPanelLanguages.Route(Action.OFFLINE, "ar")
        route("ta", "என்னை உங்களுக்குத் தெரியுமா") shouldBe
            TranslationPanelLanguages.Route(Action.SAME_LANGUAGE, "ta")
    }

    test("online mode runs every language on the key, Hindi and English included") {
        action("ta", "Kya tum mujhe jaante ho", Mode.ONLINE) shouldBe Action.AI
        action("en", "Kya tum mujhe jaante ho", Mode.ONLINE) shouldBe Action.AI
        action("hi", "Do you know me", Mode.ONLINE) shouldBe Action.AI
        action("pa", "Do you know me", Mode.ONLINE) shouldBe Action.AI
        // Same language is still a no-op online, never a paid garble.
        action("en", "Do you know me", Mode.ONLINE) shouldBe Action.SAME_LANGUAGE
    }

    test("Punjabi and Assamese have no offline pack and say so, never silently online") {
        action("pa", "Do you know me") shouldBe Action.OFFLINE_UNAVAILABLE
        action("as", "Kya tum mujhe jaante ho") shouldBe Action.OFFLINE_UNAVAILABLE
    }

    test("script tells the source apart where Roman cannot") {
        TranslationPanelLanguages.detectSource("আপনি কি আমাকে চেনেন", hinglish, english) shouldBe "bn"
        TranslationPanelLanguages.detectSource("Ви мене знаєте", hinglish, english) shouldBe "uk"
        TranslationPanelLanguages.detectSource("Вы меня знаете", hinglish, english) shouldBe "ru"
        TranslationPanelLanguages.detectSource("کیا آپ مجھے جانتے ہیں", hinglish, english) shouldBe "ur"
        // Roman Spanish is Spanish, not English: it routes es→en offline and is a no-op on Spanish.
        route("en", "¿Me conoces? Esto es para ti") shouldBe
            TranslationPanelLanguages.Route(Action.OFFLINE, "es")
        action("es", "¿Me conoces? Esto es para ti") shouldBe Action.SAME_LANGUAGE
        TranslationPanelLanguages.detectSource("آیا گفتگو می‌کنی", hinglish, english) shouldBe "fa"
    }

    test("one hinglish word in a long english sentence is not hindi") {
        TranslationPanelLanguages.looksHindi(
            "The kal festival starts tomorrow morning", hinglish, english,
        ) shouldBe false
        TranslationPanelLanguages.looksHindi("kal meeting", hinglish, english) shouldBe true
    }

    // The phone garble: a long English text tapped on the English card was read as Hinglish
    // ("to … me … to" cleared the old two-hit bar), converted to Devanagari and translated
    // back as "Varong … Faeture … Shitch … kompeletya". It must be a same-language no-op on
    // the panel and a write-through on the bar, never a translation.
    val longEnglish = "Am I doing something wrong, or does Bare Browser not have this " +
        "feature? Because if I set it as shown in the image, when I switch to another app " +
        "or minimise it, it closes completely without me having to remove it from the " +
        "recent apps list. In other browsers, the tabs close if I remove the app from " +
        "the recent apps list."

    test("a long english text is already english, not hinglish") {
        action("en", longEnglish) shouldBe Action.SAME_LANGUAGE
        action("hi", longEnglish) shouldBe Action.OFFLINE
        TranslationPanelLanguages.looksHindi(longEnglish, hinglish, english) shouldBe false
        TranslationPanelLanguages.clearlyEnglish(longEnglish, hinglish, english) shouldBe true
    }

    test("hinglish and mixed text still read as hindi") {
        action("en", "Kal meeting me jana hai, report bhi bhejni hai") shouldBe Action.OFFLINE
        action("en", "E kese ho skta h") shouldBe Action.OFFLINE
        TranslationPanelLanguages.clearlyEnglish(
            "Kal meeting me jana hai", hinglish, english,
        ) shouldBe false
        TranslationPanelLanguages.clearlyEnglish(
            "कल meeting में जाना है", hinglish, english,
        ) shouldBe false
    }

    test("the AI prompt names the target and the short hinglish it must understand") {
        val prompt = TranslationPanelLanguages.promptFor(language("ta"))
        prompt shouldContain "Tamil"
        prompt shouldContain "Hinglish"
        prompt shouldContain "only the translation"
    }
})
