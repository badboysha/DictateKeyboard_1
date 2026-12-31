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

    // English chosen is read as English at its best: its own cleanup, never Hindi's.
    test("english cleanup fixes brands, near-miss words and punctuation") {
        HindiScriptConverter.convert(
            "Send the repot on whatsapp ,the meting is at 5 .", "en", HindiScript.ROMAN,
        ) shouldBe "Send the report on WhatsApp, the meeting is at 5."
    }

    test("english cleanup writes contractions and a lone i properly") {
        HindiScriptConverter.convert(
            "i dont know why it isnt charging", "en", HindiScript.ROMAN,
        ) shouldBe "I don't know why it isn't charging"
    }

    test("english cleanup never applies hindi corrections") {
        // "mein", "kese" and "nahin" are Roman Hindi corrections; in an English dictation
        // they are whatever the speaker said and stay exactly as they arrived.
        val english = "Mein kese nahin is how it was written"
        HindiScriptConverter.convert(english, "en", HindiScript.ROMAN) shouldBe english
    }

    test("hindi in roman script still gets the full hindi cleanup") {
        HindiScriptConverter.convert(
            "कल meeting में जाना है, report भी भेजनी है", "hi", HindiScript.ROMAN,
        ) shouldBe "Kal meeting me jana hai, report bhi bhejni hai"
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

    // Short spellings no dictionary entry covers are matched by consonant skeleton against
    // the known words and their verb forms: chlnge, khlna and hmesha are in no list here.
    test("translation input matches short spellings by consonant skeleton") {
        val cases = mapOf(
            "E kese ho skta h" to "यह कैसे हो सकता है",
            "kl hm sb chlnge" to "कल हम सब चलेंगे",
            "mujhe khlna h" to "मुझे खेलना है",
            "vo hmesha der se aata h" to "वह हमेशा देर से आता है",
            "bthna h to bth jao" to "बैठना है तो बैठा जाओ",
            "dkho vo aa rha h" to "देखो वह आ रहा है",
            "smjhaya tha na tumko" to "समझाया था ना तुमको",
            "ghr jana h abi" to "घर जाना है अभी",
            "vo kb aayega pta nhi" to "वह कब आएगा पता नहीं",
            "mujhe bht kaam h aaj" to "मुझे बहुत काम है आज",
            "vo nhi aaya to kya hoga" to "वह नहीं आया तो क्या होगा",
            "sb log aa gye h" to "सब लोग आ गये है",
            "mujhe nhi smjh aaya" to "मुझे नहीं समझ आया",
            "fir se btao yr" to "फिर से बताओ यार",
            "chlo chlte h abi" to "चलो चलते है अभी",
            "der hogyi h jldi kro" to "देर हो गयी है जल्दी करो",
            "vo bhi aayega kl" to "वह भी आएगा कल",
            "hmne khana khaya tha" to "हमने खाना खाया था",
            "tmko pta h vo kaha h" to "तुमको पता है वह कहाँ है",
            "apko kl aana h" to "आपको कल आना है",
            "vo uthnge to hm chlnge" to "वह उठेंगे तो हम चलेंगे",
            "bazaar se sabzi lana h" to "बाज़ार से सब्ज़ी लाना है",
        )
        for ((input, expected) in cases) {
            HindiScriptConverter.translationInput(input) shouldBe expected
        }
    }

    test("common infinitives the dictionary missed now convert and match short forms") {
        HindiScriptConverter.translationInput("ye setting bdlna h, bazaar se sabzi lana h") shouldBe
            "यह setting बदलना है, बाज़ार से सब्ज़ी लाना है"
        HindiScriptConverter.translationInput("mujhe paani peena h, phir sona h") shouldBe
            "मुझे पानी पीना है, फिर सोना है"
    }

    test("fuzzy matching never rewrites English, names or acronyms") {
        HindiScriptConverter.translationInput(
            "Rahul ko OTP mt bhejna, meeting kl h, phone krna h",
        ) shouldBe "Rahul को OTP मत भेजना, meeting कल है, phone करना है"
        HindiScriptConverter.translationInput(
            "garden me window kholo, office jana h",
        ) shouldBe "garden में window खोलो, office जाना है"
    }

    test("translation input sounds out Hinglish words the dictionary does not know") {
        HindiScriptConverter.translationInput("likhna samjha karo") shouldBe "लिखना समझा करो"
    }

    // Hindi dictation cleanup: the same fixes land in every script, so the words never
    // disagree between Mixed, Roman and Devanagari.
    test("roman hinglish keeps inline english english") {
        HindiScriptConverter.convert(
            "कल meeting में जाना है, report भी भेजनी है", "hi", HindiScript.ROMAN,
        ) shouldBe "Kal meeting me jana hai, report bhi bhejni hai"
        HindiScriptConverter.convert(
            "phone charge कर दो, battery low है", "hi", HindiScript.ROMAN,
        ) shouldBe "Phone charge kar do, battery low hai"
    }

    test("english heard in devanagari comes back in latin for mixed and roman") {
        val heard = "फोन चार्ज कर दो, बैटरी low है"
        HindiScriptConverter.convert(heard, "hi", HindiScript.MIXED) shouldBe
            "phone charge कर दो, battery low है"
        HindiScriptConverter.convert(heard, "hi", HindiScript.ROMAN) shouldBe
            "Phone charge kar do, battery low hai"
        // In the Devanagari script the loanwords belong in Devanagari and stay.
        HindiScriptConverter.convert(heard, "hi", HindiScript.DEVANAGARI) shouldBe heard
    }

    test("names numbers and time survive every script") {
        val heard = "राहुल को 5:30 बजे call करना है, OTP 123456 मत बताना"
        HindiScriptConverter.convert(heard, "hi", HindiScript.ROMAN) shouldBe
            "Rahul ko 5:30 baje call karna hai, OTP 123456 mat batana"
        HindiScriptConverter.convert(heard, "hi", HindiScript.MIXED) shouldBe heard
    }

    test("common hindi mishearings are fixed in every script") {
        val heard = "मै घर मे हु, नही आ सकता, करदो ये काम"
        HindiScriptConverter.convert(heard, "hi", HindiScript.MIXED) shouldBe
            "मैं घर में हूँ, नहीं आ सकता, कर दो ये काम"
        HindiScriptConverter.convert(heard, "hi", HindiScript.ROMAN) shouldBe
            "Main ghar me hoon, nahi aa sakta, kar do ye kaam"
    }

    test("near-miss english and brand names are corrected") {
        HindiScriptConverter.convert(
            "kal meting me jana hai, repot bhi bhejni hai, whatsapp par bhejo",
            "hi", HindiScript.DEVANAGARI,
        ) shouldBe "कल मीटिंग में जाना है, रिपोर्ट भी भेजनी है, WhatsApp पर भेजो"
        HindiScriptConverter.convert(
            "मेरा phone चार्ज नहीं हो रहा, batery low है, youtube बंद करो",
            "hi", HindiScript.ROMAN,
        ) shouldBe "Mera phone charge nahi ho raha, battery low hai, YouTube band karo"
    }

    // Roman Hindi is half the dictation: a transcript that arrives in Roman (the biasing
    // now seeds Roman words too) is cleaned up in Roman, and the same words land the same
    // in every script.
    test("a roman transcript stays roman, inline english stays english") {
        HindiScriptConverter.convert(
            "kal meeting me jana hai, report bhi bhejni hai", "hi", HindiScript.ROMAN,
        ) shouldBe "Kal meeting me jana hai, report bhi bhejni hai"
        HindiScriptConverter.convert(
            "phone charge kar do, battery low hai", "hi", HindiScript.ROMAN,
        ) shouldBe "Phone charge kar do, battery low hai"
    }

    test("chat short forms are written out in full, in every script") {
        HindiScriptConverter.convert("e kese ho skta hai", "hi", HindiScript.ROMAN) shouldBe
            "Ye kaise ho sakta hai"
        HindiScriptConverter.convert("e kese ho skta hai", "hi", HindiScript.MIXED) shouldBe
            "ye kaise ho sakta hai"
        HindiScriptConverter.convert("e kese ho skta hai", "hi", HindiScript.DEVANAGARI) shouldBe
            "यह कैसे हो सकता है"
    }

    test("joined roman words split and nahin settles on nahi") {
        HindiScriptConverter.convert(
            "phone charge kardo, battery low hai, mujhe nahin pata hogaya kya",
            "hi", HindiScript.ROMAN,
        ) shouldBe "Phone charge kar do, battery low hai, mujhe nahi pata ho gaya kya"
        HindiScriptConverter.convert(
            "kal kardo ye kaam", "hi", HindiScript.DEVANAGARI,
        ) shouldBe "कल कर दो यह काम"
    }

    test("punctuation spacing is tidied") {
        HindiScriptConverter.convert("क्या हाल है ? ठीक है ।", "hi", HindiScript.MIXED) shouldBe
            "क्या हाल है? ठीक है।"
        HindiScriptConverter.convert("क्या हाल है ? ठीक है ।", "hi", HindiScript.ROMAN) shouldBe
            "Kya haal hai? Theek hai."
    }

    test("punctuation and Devanagari digits survive roman") {
        HindiScriptConverter.convert("कुल ५०० रुपये, ठीक है!", "hi", HindiScript.ROMAN) shouldBe
            "Kul 500 rupaye, theek hai!"
    }
})
