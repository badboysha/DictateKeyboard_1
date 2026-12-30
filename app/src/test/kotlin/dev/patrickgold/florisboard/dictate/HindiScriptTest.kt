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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class HindiScriptTest : FunSpec({

    // The recognizer's native mixed output, and the three scripts it can land in.
    val mixed = "कल meeting में जाना है"

    test("mixed is the native output, untouched") {
        HindiScriptConverter.convert(mixed, "hi", HindiScript.MIXED) shouldBe mixed
    }

    test("devanagari writes the English words in Devanagari too") {
        HindiScriptConverter.convert(mixed, "hi", HindiScript.DEVANAGARI) shouldBe
            "कल मीटिंग में जाना है"
    }

    test("roman writes the whole sentence in Latin, as Hinglish is typed") {
        HindiScriptConverter.convert(mixed, "hi", HindiScript.ROMAN) shouldBe
            "Kal meeting me jana hai"
    }

    test("roman keeps inline English and numbers as they are") {
        HindiScriptConverter.convert(
            "मुझे 5 बजे office में call करना है।", "hi", HindiScript.ROMAN,
        ) shouldBe "Mujhe 5 baje office me call karna hai."
    }

    test("roman drops the inherent vowel the way Hinglish spelling does") {
        HindiScriptConverter.convert("कमरा बंद करो", "hi", HindiScript.ROMAN) shouldBe
            "Kamra band karo"
        HindiScriptConverter.convert("लड़का स्कूल गया", "hi", HindiScript.ROMAN) shouldBe
            "Ladka school gaya"
        HindiScriptConverter.convert("किताब कहाँ है?", "hi", HindiScript.ROMAN) shouldBe
            "Kitab kahan hai?"
    }

    test("roman capitalizes each sentence and keeps names") {
        HindiScriptConverter.convert(
            "राम दिल्ली गया। वह कल आएगा।", "hi", HindiScript.ROMAN,
        ) shouldBe "Ram Delhi gaya. Wo kal aayega."
    }

    test("devanagari converts known English and leaves names and acronyms alone") {
        HindiScriptConverter.convert(
            "Rahul को phone पर message भेजो, OTP मत बताना", "hi", HindiScript.DEVANAGARI,
        ) shouldBe "Rahul को फोन पर मैसेज भेजो, OTP मत बताना"
    }

    test("devanagari turns a cloud provider's Roman Hinglish back") {
        HindiScriptConverter.convert("kal meeting me jana hai", "hi", HindiScript.DEVANAGARI) shouldBe
            "कल मीटिंग में जाना है"
    }

    test("english dictation is never touched, whatever the setting") {
        val english = "Call me when the meeting is over"
        HindiScriptConverter.convert(english, "en", HindiScript.ROMAN) shouldBe english
        HindiScriptConverter.convert(english, "en", HindiScript.DEVANAGARI) shouldBe english
    }

    test("auto-detect follows the script that actually arrived") {
        HindiScriptConverter.convert(mixed, "detect", HindiScript.ROMAN) shouldBe
            "Kal meeting me jana hai"
        HindiScriptConverter.convert("See you at 5", "detect", HindiScript.DEVANAGARI) shouldBe
            "See you at 5"
    }

    // The translate bar feeds the Hindi model Devanagari; Roman Hinglish typed into it
    // used to come back copied through untranslated.
    test("translation input turns Roman Hinglish into Devanagari") {
        HindiScriptConverter.translationInput(
            "Yha par me hindi likh rha hu English translate kyu nhi ho rha h !",
        ) shouldBe "यहाँ पर में हिंदी लिख रहा हूँ English translate क्यों नहीं हो रहा है !"
    }

    test("translation input leaves Devanagari exactly as typed") {
        val devanagari = "यहाँ पर मैं हिंदी लिख रहा हूँ, English translate क्यों नहीं हो रहा है?"
        HindiScriptConverter.translationInput(devanagari) shouldBe devanagari
    }

    test("translation input keeps inline English and names in Latin") {
        HindiScriptConverter.translationInput(
            "Kal meeting me Rahul ko phone karna hai, OTP mat bhejna",
        ) shouldBe "कल meeting में Rahul को phone करना है, OTP मत भेजना"
    }

    // Chat spelling drops vowels and shortens words to their skeleton (e, kese, skta, mt, sb).
    // Sounded out as-is those reached the model as garbage and translated as garbage.
    test("translation input understands chat spelling") {
        HindiScriptConverter.translationInput("E kese ho skta h") shouldBe
            "यह कैसे हो सकता है"
        HindiScriptConverter.translationInput("e bhi nhi kr skta, mt kro yr") shouldBe
            "यह भी नहीं कर सकता, मत करो यार"
        HindiScriptConverter.translationInput("kl sb yhi aayenge, vhi btao jo shi h") shouldBe
            "कल सब यही आएंगे, वही बताओ जो सही है"
        HindiScriptConverter.translationInput("mujhe nhi pta vo kb aayega, bht der hogyi h") shouldBe
            "मुझे नहीं पता वह कब आएगा, बहुत देर हो गयी है"
    }

    test("translation input keeps names, acronyms and inline English in chat spelling") {
        HindiScriptConverter.translationInput(
            "Rahul ko OTP mt bhejna, meeting kl h",
        ) shouldBe "Rahul को OTP मत भेजना, meeting कल है"
    }

    test("translation input sounds out Hinglish words the dictionary does not know") {
        HindiScriptConverter.translationInput("likhna samjha karo") shouldBe "लिखना समझा करो"
    }

    test("punctuation and Devanagari digits survive roman") {
        HindiScriptConverter.convert("कुल ५०० रुपये, ठीक है!", "hi", HindiScript.ROMAN) shouldBe
            "Kul 500 rupaye, theek hai!"
    }
})
