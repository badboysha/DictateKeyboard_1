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
 * Which script a Hindi dictation is written in. The user speaks Hindi mixed with English
 * (Hinglish), and TinyASR's Hindi pack answers in [MIXED] natively: Hindi words in Devanagari,
 * inline English in Latin. The other two are conversions of that same transcript, applied to
 * every piece of it — live partials included — so the script never flips mid-dictation.
 */
enum class HindiScript {
    /** Everything in Devanagari, English words included: "कल मीटिंग में जाना है". */
    DEVANAGARI,

    /** As the recognizer writes it: "कल meeting में जाना है". The default. */
    MIXED,

    /** Everything in Latin letters, the way Hinglish is typed: "Kal meeting me jana hai". */
    ROMAN,
}

/**
 * Converts a Hindi transcript between the three [HindiScript]s.
 *
 * Only Hindi is script-converted: an English dictation is never converted, whatever the
 * setting says, and gets only its own conservative cleanup ([cleanupEnglish]). Auto-detect
 * counts as Hindi when the transcript actually carries Devanagari,
 * which is how a cloud provider answering Hindi under "detect" still gets the chosen script,
 * while an English answer under "detect" is left alone.
 *
 * The conversions are deliberately conservative. Roman output follows natural Hinglish spelling
 * (में → "me", करना → "karna"), not textbook transliteration. Devanagari output converts the
 * English words it knows and can sound out safely; a word it is not sure of — a name, an
 * acronym — stays in Latin rather than coming out as wrong Devanagari.
 */
object HindiScriptConverter {

    /**
     * The Roman spellings of [HINGLISH_WORDS], for the keyboard's Hinglish suggestions: the same
     * list that converts and translates is the list that completes, so the two can never drift.
     * A getter, not a property initialised here — the map is declared at the bottom of this
     * object, and reading it during initialisation is the init-order trap this file already
     * fell into once.
     */
    val hinglishWords: Set<String>
        get() = HINGLISH_WORDS.keys

    /** The known-English list, for telling an English text from a Hinglish one before translating. */
    val englishWords: Set<String>
        get() = ENGLISH_KEEP

    fun convert(text: String, language: String?, script: HindiScript): String {
        if (text.isEmpty()) return text
        val base = language?.substringBefore('-')?.lowercase()
        val hindi = base == "hi" || (base == null || base == DictateLanguages.DETECT) &&
            text.any { it in 'ऀ'..'ॿ' }
        if (!hindi) {
            // English chosen is read as English at its best: brand spellings, near-miss words
            // and punctuation spacing are tidied, and nothing Hindi-shaped ever touches it —
            // no Roman Hindi corrections, no script conversion, whatever the setting says.
            return if (base == "en") cleanupEnglish(text) else text
        }
        // Every script gets the same cleanup first — common mishearings fixed, English words
        // the recognizer wrote in Devanagari (बैटरी, चार्ज) put back in Latin for Mixed/Roman,
        // punctuation spacing tidied — so the three scripts never disagree about the words.
        val cleaned = cleanupHindi(text, script)
        return when (script) {
            HindiScript.ROMAN -> toRoman(cleaned)
            HindiScript.DEVANAGARI -> toDevanagari(cleaned)
            HindiScript.MIXED -> cleaned
        }
    }

    /**
     * Conservative fixes for what Hindi dictation actually gets wrong, applied before the
     * script conversion so Mixed, Roman and Devanagari all benefit: joined words split
     * (करदो → कर दो), missing nasal marks restored (नही → नहीं, मे → में), English loanwords
     * heard in Devanagari put back in Latin (बैटरी → battery) except in the Devanagari
     * script where they belong, near-miss English spellings corrected (meting → meeting),
     * brand names capitalised (whatsapp → WhatsApp), and punctuation spacing tidied.
     * Names, numbers, dates and unknown words are never touched.
     */
    private fun cleanupHindi(text: String, script: HindiScript): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c in 'ऀ'..'ॿ' && !c.isDigit() && c != '।' && c != '॥' -> {
                    var j = i
                    while (j < text.length && text[j] in 'ऀ'..'ॿ' && !text[j].isDigit() &&
                        text[j] != '।' && text[j] != '॥'
                    ) j++
                    val word = text.substring(i, j)
                    out.append(
                        HINDI_CORRECTIONS[word]
                            ?: if (script != HindiScript.DEVANAGARI) LOANWORD_ENGLISH[word] ?: word
                            else word,
                    )
                    i = j
                }
                c.isLetter() && c.code < 128 -> {
                    var j = i
                    while (j < text.length && text[j].isLetter() && text[j].code < 128) j++
                    val word = text.substring(i, j)
                    val tail = text.getOrNull(j)
                    out.append(
                        if (tail != null && (tail.isDigit() || tail == '\'')) word
                        else latinCorrection(word, script),
                    )
                    i = j
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        var result = out.toString()
        // A lone Roman "e" before a Hindi word is "ye" in chat spelling ("e kese ho skta
        // hai"); anywhere else it is left alone, it may be the letter itself.
        result = result.replace(
            Regex("(?i)\\be(?=\\s+(?:kaise|kya|bhi|to|hi|wala|wali|wale|hai|nahi)\\b)"),
        ) { if (it.value.first().isUpperCase()) "Ye" else "ye" }
        // A doubled function word is the recognizer stuttering, not emphasis.
        result = result.replace(Regex("(है|में|को|से|ने|का|की|के)(\\s+)\\1(?![\\p{L}])"), "$1")
        result = result.replace(
            Regex("(?i)\\b(hai|me|ko|se|ne|ka|ki|ke)(\\s+)\\1\\b"),
            "$1",
        )
        // Punctuation spacing: no space before, one space after a sentence end.
        result = result.replace(Regex("\\s+([।,.!?;:])"), "$1")
        result = result.replace(Regex("([।!?])(?=[\\p{L}])"), "$1 ")
        result = result.replace(Regex("\\.(?=[A-Zऀ-ॿ])"), ". ")
        result = result.replace(Regex("[ \\t]{2,}"), " ")
        return result
    }

    /**
     * Conservative fixes for an English transcript, the mirror of [cleanupHindi]: brand names
     * in their real spelling (whatsapp → WhatsApp, otp → OTP), near-miss words corrected
     * (meting → meeting), a lone "i" capitalised, contractions written with their apostrophe,
     * and punctuation spacing tidied. Names, numbers and unknown words are never touched, and
     * no Hindi correction runs here — an English sentence keeps every word it arrived with.
     */
    private fun cleanupEnglish(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isLetter() && c.code < 128) {
                var j = i
                while (j < text.length && text[j].isLetter() && text[j].code < 128) j++
                val word = text.substring(i, j)
                val tail = text.getOrNull(j)
                out.append(
                    if (tail != null && (tail.isDigit() || tail == '\'')) {
                        word
                    } else {
                        englishCorrection(word)
                    },
                )
                i = j
            } else {
                out.append(c)
                i++
            }
        }
        var result = out.toString()
        result = result.replace(Regex("\\s+([,.!?;:])"), "$1")
        result = result.replace(Regex("([,;:])(?=[A-Za-z])"), "$1 ")
        result = result.replace(Regex("([!?])(?=[\\p{L}])"), "$1 ")
        result = result.replace(Regex("\\.(?=[A-Z])"), ". ")
        result = result.replace(Regex("[ \\t]{2,}"), " ")
        return result
    }

    /** One word in an English transcript, corrected only when the fix is unambiguous. */
    private fun englishCorrection(word: String): String {
        val lower = word.lowercase()
        BRAND_WORDS[lower]?.let { return it }
        if (lower == "i") return "I"
        val fixed = ENGLISH_CORRECTIONS[lower] ?: return word
        return if (word.first().isUpperCase()) {
            fixed.replaceFirstChar { it.uppercase() }
        } else {
            fixed
        }
    }

    /** One Latin word in a Hindi transcript, corrected only when the fix is unambiguous. */
    private fun latinCorrection(word: String, script: HindiScript): String {
        val lower = word.lowercase()
        // In the Devanagari script hindi/english/india convert like any other word;
        // brand names stay Latin in every script.
        if (script != HindiScript.DEVANAGARI || lower !in setOf("hindi", "english", "india")) {
            BRAND_WORDS[lower]?.let { return it }
        }
        // Roman Hindi first: a joined or chat-spelled Hindi word (kardo, kese, nahin) is
        // written out the way natural Hinglish writes it (kar do, kaise, nahi) in every
        // script — the Devanagari conversion then takes it from there. English words are
        // not in that list, so inline English stays English.
        val fixed = ROMAN_HINDI_CORRECTIONS[lower] ?: ENGLISH_CORRECTIONS[lower] ?: return word
        return if (word.first().isUpperCase()) {
            fixed.replaceFirstChar { it.uppercase() }
        } else {
            fixed
        }
    }

    /**
     * Roman Hindi as the recognizer lands on it, and the natural Hinglish spelling: joined
     * words split (kardo → kar do, hogaya → ho gaya), chat short forms written out
     * (kese → kaise, skta → sakta, nhi → nahi), and nahin/mein settled on the spellings
     * the Roman conversion itself produces (nahi, me), so a sentence reads the same
     * whether the recognizer wrote it in Devanagari or in Roman.
     */
    private val ROMAN_HINDI_CORRECTIONS = mapOf(
        "nahin" to "nahi", "nhi" to "nahi", "mein" to "me",
        "kese" to "kaise", "skta" to "sakta", "skte" to "sakte", "skti" to "sakti",
        "kardo" to "kar do", "batado" to "bata do", "bhejdo" to "bhej do",
        "dedo" to "de do", "rakhdo" to "rakh do", "kholdo" to "khol do",
        "boldo" to "bol do", "karlo" to "kar lo", "sunlo" to "sun lo",
        "dekhlo" to "dekh lo", "matkaro" to "mat karo",
        "hogaya" to "ho gaya", "hogyi" to "ho gayi", "hogayi" to "ho gayi",
        "aagaya" to "aa gaya", "aagyi" to "aa gayi", "milgaya" to "mil gaya",
        "samajhgaya" to "samajh gaya", "patanahi" to "pata nahi",
        "kyahua" to "kya hua", "kaiseho" to "kaise ho",
        "theekhai" to "theek hai", "acchahai" to "accha hai",
        "saathme" to "saath me", "baadme" to "baad me", "gharme" to "ghar me",
        "abhibhi" to "abhi bhi", "aajbhi" to "aaj bhi", "kalbhi" to "kal bhi",
        "bandkardo" to "band kar do", "chalukardo" to "chalu kar do",
    )

    /** Devanagari spellings the recognizer commonly lands on, and their correct forms. */
    private val HINDI_CORRECTIONS = mapOf(
        "नही" to "नहीं", "क्यो" to "क्यों", "हु" to "हूँ", "हू" to "हूँ",
        "मै" to "मैं", "मे" to "में", "बहूत" to "बहुत", "बोहोत" to "बहुत",
        "ठिक" to "ठीक", "जलद्दी" to "जल्दी", "धिरे" to "धीरे",
        "करदो" to "कर दो", "बतादो" to "बता दो", "भेजदो" to "भेज दो",
        "लेदो" to "ले दो", "देदो" to "दे दो", "रखदो" to "रख दो",
        "खोलदो" to "खोल दो", "बोलदो" to "बोल दो", "करलो" to "कर लो",
        "सुनलो" to "सुन लो", "देखलो" to "देख लो", "मतकरो" to "मत करो",
        "होगया" to "हो गया", "होगयी" to "हो गयी", "होगई" to "हो गई",
        "आगया" to "आ गया", "आगयी" to "आ गयी", "मिलगया" to "मिल गया",
        "समझगया" to "समझ गया", "पतानही" to "पता नहीं", "क्याहुआ" to "क्या हुआ",
        "कैसेहो" to "कैसे हो", "ठीकहै" to "ठीक है", "अच्छाहै" to "अच्छा है",
        "साथमे" to "साथ में", "बादमे" to "बाद में", "घरमे" to "घर में",
        "अभीभी" to "अभी भी", "आजभी" to "आज भी", "कलभी" to "कल भी",
        "बंदकरदो" to "बंद कर दो", "चालूकरदो" to "चालू कर दो",
    )

    /**
     * English loanwords the Hindi recognizer writes in Devanagari. In Mixed and Roman output
     * they go back to Latin, the way the recognizer itself writes inline English; in the
     * Devanagari script they stay as they are. Words that are also Hindi (बस, लो, टी) are
     * deliberately absent — guessing those would break real Hindi.
     */
    private val LOANWORD_ENGLISH = mapOf(
        "बैटरी" to "battery", "चार्ज" to "charge", "चार्जर" to "charger",
        "स्क्रीनशॉट" to "screenshot", "पासवर्ड" to "password", "लॉगिन" to "login",
        "डाउनलोड" to "download", "अपलोड" to "upload", "अपडेट" to "update",
        "सेटिंग" to "setting", "सेटिंग्स" to "settings", "कीबोर्ड" to "keyboard",
        "व्हाट्सएप" to "WhatsApp", "वाट्सएप" to "WhatsApp", "टेलीग्राम" to "Telegram",
        "यूट्यूब" to "YouTube", "गूगल" to "Google", "जेमिनी" to "Gemini",
        "ओटीपी" to "OTP", "वाईफाई" to "WiFi", "इंटरनेट" to "internet",
        "नेटवर्क" to "network", "सिग्नल" to "signal", "रिचार्ज" to "recharge",
        "बैलेंस" to "balance", "ऑफर" to "offer", "डिस्काउंट" to "discount",
        "पार्सल" to "parcel", "कूरियर" to "courier", "ऐप" to "app",
        "वेबसाइट" to "website", "ईमेल" to "email", "लैपटॉप" to "laptop",
        "कंप्यूटर" to "computer", "मीटिंग" to "meeting", "ऑफिस" to "office",
        "रिपोर्ट" to "report", "प्रोजेक्ट" to "project", "फोन" to "phone",
        "मोबाइल" to "mobile", "मैसेज" to "message", "कॉल" to "call",
        "वीडियो" to "video", "फोटो" to "photo", "कैमरा" to "camera",
        "फाइल" to "file", "फोल्डर" to "folder", "डॉक्यूमेंट" to "document",
        "पेमेंट" to "payment", "ऑर्डर" to "order", "डिलीवरी" to "delivery",
        "अकाउंट" to "account", "कस्टमर" to "customer", "टिकट" to "ticket",
        "होटल" to "hotel", "प्रॉब्लम" to "problem", "क्वेश्चन" to "question",
        "आंसर" to "answer", "रिजल्ट" to "result", "रिज़ल्ट" to "result",
        "एग्जाम" to "exam", "एग्ज़ाम" to "exam", "क्लास" to "class",
        "टीचर" to "teacher", "स्टूडेंट" to "student", "न्यूज" to "news",
        "न्यूज़" to "news", "मूवी" to "movie", "सॉन्ग" to "song",
        "गेम" to "game", "मैच" to "match", "टीम" to "team", "प्लेयर" to "player",
        "क्रिकेट" to "cricket", "फुटबॉल" to "football", "टाइम" to "time",
        "डेट" to "date", "नंबर" to "number", "एड्रेस" to "address",
        "सिटी" to "city", "रोड" to "road", "शॉप" to "shop", "स्टोर" to "store",
        "फ्री" to "free", "बिजी" to "busy", "बिज़ी" to "busy", "रेडी" to "ready",
        "सॉरी" to "sorry", "प्लीज" to "please", "प्लीज़" to "please",
        "थैंक्स" to "thanks", "हेलो" to "hello", "गुड" to "good", "न्यू" to "new",
        "ओल्ड" to "old", "हॉट" to "hot", "कोल्ड" to "cold", "फास्ट" to "fast",
        "स्लो" to "slow", "स्टार्ट" to "start", "स्टॉप" to "stop",
        "ओपन" to "open", "क्लोज" to "close", "क्लोज़" to "close",
        "सेंड" to "send", "चेक" to "check", "वेट" to "wait", "हेल्प" to "help",
        "लैंग्वेज" to "language", "इंग्लिश" to "English", "स्कूल" to "school",
        "कॉलेज" to "college", "हॉस्पिटल" to "hospital", "डॉक्टर" to "doctor",
        "मार्केट" to "market", "स्टेशन" to "station", "ट्रेन" to "train",
        "कार" to "car", "बाइक" to "bike", "बैंक" to "bank", "जॉब" to "job",
        "बिजनेस" to "business", "बिज़नेस" to "business", "प्राइस" to "price",
        "फैमिली" to "family", "फ्रेंड" to "friend", "पार्टी" to "party",
        "बर्थडे" to "birthday", "हॉलिडे" to "holiday", "रूम" to "room",
        "टेबल" to "table", "चेयर" to "chair", "डोर" to "door",
        "विंडो" to "window", "लाइट" to "light", "फैन" to "fan",
        "कॉफी" to "coffee", "मॉर्निंग" to "morning", "ईवनिंग" to "evening",
        "नाइट" to "night", "टुडे" to "today", "टुमारो" to "tomorrow",
        "वीक" to "week", "मंथ" to "month", "ईयर" to "year",
        "स्मार्टफोन" to "smartphone", "हेडफोन" to "headphone",
        "ईयरफोन" to "earphone", "ब्लूटूथ" to "Bluetooth", "स्पीकर" to "speaker",
        "माइक" to "mic", "गैलरी" to "gallery", "नोटिफिकेशन" to "notification",
        "अलार्म" to "alarm", "कैलेंडर" to "calendar", "रिमाइंडर" to "reminder",
        "नोट" to "note", "लिस्ट" to "list", "ग्रुप" to "group",
        "चैनल" to "channel", "सब्सक्राइब" to "subscribe", "लाइक" to "like",
        "शेयर" to "share", "कमेंट" to "comment", "पोस्ट" to "post",
        "स्टोरी" to "story", "रील" to "reel", "लाइव" to "live",
        "सर्वर" to "server", "क्लाउड" to "cloud", "बैकअप" to "backup",
        "रिस्टोर" to "restore", "डिलीट" to "delete", "एडिट" to "edit",
        "सेव" to "save", "कॉपी" to "copy", "पेस्ट" to "paste",
        "सर्च" to "search", "ब्राउज़र" to "browser", "टैब" to "tab",
        "लिंक" to "link", "कोड" to "code", "क्यूआर" to "QR",
        "यूपीआई" to "UPI", "जीमेल" to "Gmail", "क्रोम" to "Chrome",
        "एंड्रॉयड" to "Android", "आईफोन" to "iPhone", "सैमसंग" to "Samsung",
        "डेटा" to "data", "स्क्रीन" to "screen", "बटन" to "button",
    )

    /** Names and acronyms in their real spelling, whatever case they were heard in. */
    private val BRAND_WORDS = mapOf(
        "whatsapp" to "WhatsApp", "youtube" to "YouTube", "google" to "Google",
        "telegram" to "Telegram", "gemini" to "Gemini", "gmail" to "Gmail",
        "chrome" to "Chrome", "android" to "Android", "iphone" to "iPhone",
        "samsung" to "Samsung", "otp" to "OTP", "wifi" to "WiFi",
        "upi" to "UPI", "qr" to "QR", "ai" to "AI", "sim" to "SIM",
        "tv" to "TV", "hindi" to "Hindi", "english" to "English",
        "india" to "India", "bluetooth" to "Bluetooth",
    )

    /** Near-miss English spellings in a Hindi transcript, and the word that was meant. */
    private val ENGLISH_CORRECTIONS = mapOf(
        "meting" to "meeting", "meetting" to "meeting", "ofice" to "office",
        "offise" to "office", "fone" to "phone", "phon" to "phone",
        "mesage" to "message", "batery" to "battery", "battrey" to "battery",
        "batri" to "battery", "charj" to "charge", "charg" to "charge",
        "chargar" to "charger", "repot" to "report", "reprort" to "report",
        "projct" to "project", "watsapp" to "WhatsApp", "whatsap" to "WhatsApp",
        "whtsapp" to "WhatsApp", "yutube" to "YouTube", "youtub" to "YouTube",
        "gugal" to "Google", "googal" to "Google", "telegrm" to "Telegram",
        "gemni" to "Gemini", "internat" to "internet", "intenet" to "internet",
        "dawnload" to "download", "downlod" to "download", "uplod" to "upload",
        "updat" to "update", "seting" to "setting", "screan" to "screen",
        "scren" to "screen", "keybord" to "keyboard", "languege" to "language",
        "languge" to "language", "notifcation" to "notification",
        "calender" to "calendar", "remider" to "reminder",
        "passward" to "password", "pasword" to "password", "logn" to "login",
        "screnshot" to "screenshot", "vedio" to "video", "camra" to "camera",
        "gallary" to "gallery", "blutooth" to "Bluetooth",
        "hedphone" to "headphone", "spekar" to "speaker", "brouser" to "browser",
        "serch" to "search", "delet" to "delete", "eddit" to "edit",
        "copi" to "copy", "bakup" to "backup", "restor" to "restore",
        "onlin" to "online", "ofline" to "offline", "mobail" to "mobile",
        "computar" to "computer", "leptop" to "laptop",
        "hospitel" to "hospital", "docter" to "doctor", "markit" to "market",
        "stasion" to "station", "tickit" to "ticket", "hotle" to "hotel",
        "problam" to "problem", "quesion" to "question", "anser" to "answer",
        "reslt" to "result", "techer" to "teacher", "studnt" to "student",
        "cricekt" to "cricket", "footbal" to "football", "adres" to "address",
        "numbr" to "number", "custmer" to "customer", "paymnt" to "payment",
        "delivry" to "delivery", "acount" to "account", "balence" to "balance",
        "rechage" to "recharge", "netwrk" to "network", "signel" to "signal",
        "discout" to "discount", "parsal" to "parcel", "curier" to "courier",
        "loww" to "low", "charing" to "charging", "battri" to "battery",
        // Contractions heard without their apostrophe. Only the ones that are not also a
        // plain word of their own — "lets", "wont" as a noun and the like stay untouched.
        "dont" to "don't", "cant" to "can't", "isnt" to "isn't", "didnt" to "didn't",
        "doesnt" to "doesn't", "couldnt" to "couldn't", "shouldnt" to "shouldn't",
        "wouldnt" to "wouldn't", "havent" to "haven't", "hasnt" to "hasn't",
        "wasnt" to "wasn't", "werent" to "weren't", "im" to "I'm", "ive" to "I've",
    )

    /**
     * Hindi source text prepared for the Bergamot Hindi→English model, which is trained on
     * Devanagari Hindi: Roman Hinglish fed to it as-is is out of vocabulary and comes back
     * copied through untranslated. Latin Hinglish words become Devanagari here, Devanagari
     * already present is untouched, and known English words stay Latin — the model copies
     * those through, which is what an inline English word should do.
     */
    fun translationInput(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isLetter() && c.code < 128) {
                var j = i
                while (j < text.length && text[j].isLetter() && text[j].code < 128) j++
                val tail = text.getOrNull(j)
                val word = text.substring(i, j)
                out.append(
                    if (tail != null && (tail.isDigit() || tail == '\'')) word
                    else translationWord(word),
                )
                i = j
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun translationWord(word: String): String {
        val lower = word.lowercase()
        HINGLISH_WORDS[lower]?.let { return it }
        if (lower in ENGLISH_KEEP) return word
        if (word.length < 3) return word
        if (word.any { it.isUpperCase() }) return word // a name we do not know
        // Chat spelling drops vowels (skta, krta, smjha) in ways no fixed dictionary can list
        // every form of. Match the consonant skeleton against the words already known here
        // before sounding the short form out, which is what fed the model garbage.
        fuzzyShortWord(lower)?.let { return it }
        return romanHindiDevanagari(lower) ?: word
    }

    /**
     * A short/chat spelling matched to the Hindi word it stands for by consonant skeleton:
     * "skta" → सकता, "chlnge" → चलेंगे, "hmesha" → हमेशा. The candidate list is built from
     * the dictionaries already in this file plus the verb forms they imply (लिखना → लिखता,
     * लिखेगी, लिखेंगे…), so no new asset ships and the APK does not grow.
     *
     * Conservative by design: only a word that actually looks shortened is matched (vowels
     * dropped), the consonants must line up exactly, a vowel the user did type must agree
     * with the candidate's — the final vowel most of all, since it carries gender/number —
     * and a weak best match is refused, leaving the word to be sounded out as before.
     * English words reach here only when [ENGLISH_KEEP] does not know them, and their
     * skeletons do not line up with a Hindi word (meeting, phone, garden match nothing).
     */
    private fun fuzzyShortWord(word: String): String? {
        val (initial, slots) = consonantSlots(word)
        if (slots.size < 2) return null
        val typedVowels = initial.length + slots.sumOf { it.second.length }
        // A fully spelled word sounds out correctly on its own; only shortened ones match.
        if (word.length >= 4 && typedVowels * 2 > slots.size + 2) return null
        var best: Pair<Double, String>? = null
        val seen = mutableSetOf<String>()
        for (skeleton in skeletonVariants(word)) {
            for ((order, candidate, devanagari) in SKELETON_INDEX[skeleton].orEmpty()) {
                if (candidate == word || !seen.add(candidate)) continue
                val (candidateInitial, candidateSlots) = consonantSlots(candidate)
                var score = 0.0
                var rejected = false
                if (candidateSlots.size == slots.size) {
                    when {
                        initial.isNotEmpty() && candidateInitial.isEmpty() -> rejected = true
                        initial.isNotEmpty() -> score += vowelAgreement(initial, candidateInitial)
                        candidateInitial.isNotEmpty() -> score -= 1.5
                    }
                    if (!rejected) {
                        for (index in slots.indices) {
                            val typed = slots[index].second
                            val full = candidateSlots[index].second
                            if (typed.isEmpty()) {
                                // A dropped vowel is usually the inherent "a".
                                score += if (full == "a") 0.6 else if (full.isEmpty()) 0.4 else 0.2
                            } else {
                                var agreement = vowelAgreement(typed, full)
                                if (index == slots.lastIndex && typed != full && agreement < 2) {
                                    agreement -= 2 // final vowel carries gender/number
                                }
                                if (agreement <= -3) {
                                    rejected = true
                                    break
                                }
                                score += agreement
                            }
                        }
                    }
                } else {
                    // Same raw skeleton, different digraph reading (bhn = b+h+n, not bh+n):
                    // only the final vowel can be checked slot-free.
                    if (word.last() in "aeiou" && candidate.last() != word.last()) score -= 1.0
                    score += 0.5
                }
                if (rejected) continue
                val candidateVowels = candidateInitial.length +
                    candidateSlots.sumOf { it.second.length }
                score += candidateVowels * 0.7 // prefer the fuller spelling
                if (candidateVowels * 2 < candidateSlots.size) score -= 1.5 // itself short-spelled
                score -= order * 0.0005 // earlier in the dictionary = more common
                if (best == null || score > best.first) best = score to devanagari
            }
        }
        return best?.takeIf { it.first >= 0.5 }?.second
    }

    /** How well a typed vowel agrees with the full spelling's: exact, chat-equivalent, or no. */
    private fun vowelAgreement(typed: String, full: String): Double = when {
        typed == full -> 2.0
        // The equivalences chat spelling actually uses: e for ai (kese), o for au, i for ee…
        (typed to full) in setOf(
            "a" to "aa", "e" to "ai", "e" to "ee", "i" to "ee",
            "o" to "au", "o" to "oo", "u" to "oo", "a" to "e",
        ) -> 1.0
        else -> -3.0
    }

    /**
     * A Roman word as its initial vowel plus (consonant, vowel-after-it) slots, digraphs
     * (kh, chh, sh…) as one consonant and doubled consonants collapsed.
     */
    private fun consonantSlots(word: String): Pair<String, List<Pair<Char, String>>> {
        var w = word.lowercase().replace('v', 'w').replace('z', 'j').replace('q', 'k')
        for ((digraph, single) in DIGRAPH_SINGLES) w = w.replace(digraph, single.toString())
        var i = 0
        val initial = StringBuilder()
        while (i < w.length && w[i] in "aeiou") initial.append(w[i++])
        val slots = mutableListOf<Pair<Char, String>>()
        while (i < w.length) {
            val consonant = w[i++]
            val vowel = StringBuilder()
            while (i < w.length && w[i] in "aeiou") vowel.append(w[i++])
            val last = slots.lastOrNull()
            if (last != null && last.first == consonant && last.second.isEmpty()) {
                slots[slots.lastIndex] = consonant to vowel.toString()
            } else {
                slots += consonant to vowel.toString()
            }
        }
        return initial.toString() to slots
    }

    private val DIGRAPH_SINGLES = listOf(
        "chh" to 'C', "kh" to 'K', "gh" to 'G', "ch" to 'c', "jh" to 'J',
        "th" to 'T', "dh" to 'D', "bh" to 'B', "sh" to 'S', "ph" to 'f',
    )

    /**
     * The skeletons a word can be filed under: digraphs merged (bh as one consonant) and
     * raw (b+h as two), since chat spelling writes both readings the same way.
     */
    private fun skeletonVariants(word: String): Set<String> {
        val merged = consonantSlots(word).second.joinToString("") { it.first.toString() }
        val raw = word.lowercase().replace('v', 'w').replace('z', 'j').replace('q', 'k')
            .filter { it !in "aeiou" }
            .fold(StringBuilder()) { acc, c ->
                if (acc.isEmpty() || acc.last() != c) acc.append(c)
                acc
            }.toString()
        return setOf(merged, raw)
    }

    /**
     * Skeleton → (dictionary order, Roman form, Devanagari) for every known Hindi word and
     * the verb forms the known -na verbs imply. Built once, lazily, from data already here.
     */
    private val SKELETON_INDEX by lazy {
        val candidates = LinkedHashMap<String, String>()
        for ((roman, devanagari) in HINGLISH_WORDS) {
            if (' ' !in devanagari) candidates.putIfAbsent(roman, devanagari)
        }
        for ((devanagari, roman) in ROMAN_OVERRIDES) {
            candidates.putIfAbsent(roman.lowercase(), devanagari)
        }
        val verbSuffixes = listOf(
            "ta" to "ता", "ti" to "ती", "te" to "ते", "ya" to "या", "yi" to "यी",
            "ye" to "ये", "ega" to "ेगा", "egi" to "ेगी", "enge" to "ेंगे",
            "na" to "ना", "ni" to "नी", "ne" to "ने", "o" to "ो",
        )
        for ((roman, devanagari) in candidates.entries.toList()) {
            if (roman.endsWith("na") && devanagari.endsWith("ना") && roman.length > 3) {
                for ((romanSuffix, devanagariSuffix) in verbSuffixes) {
                    candidates.putIfAbsent(
                        roman.dropLast(2) + romanSuffix,
                        devanagari.dropLast(2) + devanagariSuffix,
                    )
                }
            }
        }
        // Pronoun + postposition, typed as one short word: hmne, tmko, apse.
        val pronouns = mapOf(
            "hum" to "हम", "tum" to "तुम", "aap" to "आप", "main" to "मैं",
        )
        val postpositions = mapOf(
            "ne" to "ने", "ko" to "को", "se" to "से", "mein" to "में", "par" to "पर",
        )
        for ((pronoun, pronounDevanagari) in pronouns) {
            for ((postposition, postpositionDevanagari) in postpositions) {
                candidates.putIfAbsent(
                    pronoun + postposition,
                    pronounDevanagari + postpositionDevanagari,
                )
            }
        }
        val index = mutableMapOf<String, MutableList<Triple<Int, String, String>>>()
        candidates.entries.forEachIndexed { order, (roman, devanagari) ->
            for (skeleton in skeletonVariants(roman)) {
                if (skeleton.length >= 2) {
                    index.getOrPut(skeleton) { mutableListOf() } += Triple(order, roman, devanagari)
                }
            }
        }
        index
    }

    /**
     * Sounds a lowercase Roman Hinglish word out in Devanagari by Hindi spelling rules —
     * "likhna" → लिखना, "samjha" → समझा — or null when a letter has no safe reading.
     * Only reached for words neither dictionary knows.
     */
    private fun romanHindiDevanagari(word: String): String? {
        data class Token(val consonant: String?, val matra: String?, val independent: String?)
        val tokens = mutableListOf<Token>()
        var i = 0
        while (i < word.length) {
            val rest = word.substring(i)
            val digraph = HINDI_DIGRAPHS.firstOrNull { rest.startsWith(it.first) }
            val vowel = HINDI_VOWELS.keys.firstOrNull { rest.startsWith(it) }
            when {
                digraph != null -> {
                    tokens += Token(digraph.second, null, null)
                    i += digraph.first.length
                }
                vowel != null -> {
                    val (matra, independent) = HINDI_VOWELS.getValue(vowel)
                    tokens += Token(null, matra, independent)
                    i += vowel.length
                }
                word[i] in HINDI_CONSONANTS -> {
                    tokens += Token(HINDI_CONSONANTS.getValue(word[i]), null, null)
                    i++
                }
                else -> return null
            }
        }
        if (tokens.none { it.consonant != null }) return null
        val out = StringBuilder()
        tokens.forEachIndexed { index, token ->
            val next = tokens.getOrNull(index + 1)
            when {
                token.consonant != null -> {
                    out.append(token.consonant)
                    // A halant only where Hindi spelling really joins the cluster: a doubled
                    // consonant (अच्छा), before य/व (क्या), an s-cluster (सस्ता), or a cluster
                    // closing the word (दोस्त). Elsewhere the inherent vowel stands, as in
                    // लिखना and करना.
                    val joined = next?.consonant != null && (
                        next.consonant == token.consonant ||
                            next.consonant in setOf("य", "व") ||
                            token.consonant == "स" ||
                            index + 2 >= tokens.size
                        )
                    if (joined) out.append('्')
                }
                token.matra != null -> {
                    val prev = tokens.getOrNull(index - 1)
                    if (prev?.consonant != null) out.append(token.matra)
                    else out.append(token.independent)
                }
            }
        }
        return out.toString()
    }

    private val HINDI_DIGRAPHS = listOf(
        "chh" to "छ", "kh" to "ख", "gh" to "घ", "ch" to "च", "jh" to "झ",
        "th" to "थ", "dh" to "ध", "ph" to "फ", "bh" to "भ", "sh" to "श",
    )

    private val HINDI_VOWELS = mapOf(
        "aa" to ("ा" to "आ"), "ee" to ("ी" to "ई"), "oo" to ("ू" to "ऊ"),
        "ai" to ("ै" to "ऐ"), "au" to ("ौ" to "औ"), "ei" to ("े" to "ए"),
        "a" to ("" to "अ"), "e" to ("े" to "ए"), "i" to ("ि" to "इ"),
        "o" to ("ो" to "ओ"), "u" to ("ु" to "उ"),
    )

    private val HINDI_CONSONANTS = mapOf(
        'b' to "ब", 'c' to "क", 'd' to "द", 'f' to "फ", 'g' to "ग", 'h' to "ह",
        'j' to "ज", 'k' to "क", 'l' to "ल", 'm' to "म", 'n' to "न", 'p' to "प",
        'q' to "क़", 'r' to "र", 's' to "स", 't' to "त", 'v' to "व", 'w' to "व",
        'x' to "क्स", 'y' to "य", 'z' to "ज़",
    )

    /**
     * English words that stay Latin in a Hindi sentence sent to the translator, including the
     * small function words — a Hindi sentence carrying them is code-switched, and the model
     * copying them through beats a garbled transliteration of them.
     */
    private val ENGLISH_KEEP = setOf(
        "the", "a", "an", "is", "are", "was", "were", "be", "been", "i", "you", "he", "she",
        "it", "we", "they", "my", "your", "his", "her", "our", "their", "this", "that",
        "these", "those", "and", "or", "but", "if", "then", "so", "because", "with", "without",
        "for", "from", "of", "in", "on", "at", "by", "about", "after", "before", "when",
        "where", "why", "how", "what", "who", "which", "can", "could", "will", "would",
        "should", "do", "does", "did", "have", "has", "had", "not", "no", "yes", "very",
        "much", "more", "most", "other", "some", "any", "all", "each", "there", "here",
        "meeting", "office", "phone", "mobile", "computer", "laptop", "school", "college",
        "hospital", "doctor", "market", "station", "train", "bus", "car", "bike", "internet",
        "online", "offline", "video", "photo", "camera", "file", "folder", "document",
        "report", "project", "bank", "payment", "order", "delivery", "message", "time",
        "call", "work", "job", "business", "money", "account", "price", "rate", "customer",
        "family", "friend", "party", "birthday", "holiday", "ticket", "hotel", "room",
        "table", "chair", "door", "window", "light", "fan", "water", "food", "tea", "coffee",
        "milk", "sugar", "problem", "question", "answer", "result", "exam", "class", "teacher",
        "student", "book", "pen", "paper", "news", "movie", "song", "game", "match", "team",
        "player", "cricket", "football", "morning", "evening", "night", "today", "tomorrow",
        "yesterday", "week", "month", "year", "day", "date", "number", "address", "city",
        "village", "road", "bridge", "shop", "store", "free", "busy", "ready", "happy",
        "sorry", "please", "thanks", "welcome", "hello", "good", "bad", "new", "old", "big",
        "small", "hot", "cold", "fast", "slow", "start", "stop", "open", "close", "send",
        "check", "wait", "help", "need", "want", "like", "love", "know", "think", "see",
        "go", "come", "take", "give", "make", "application", "app", "website", "email",
        "password", "login", "download", "upload", "update", "setting", "settings", "screen",
        "button", "keyboard", "language", "english", "india", "translate", "translation",
        "text", "word", "words", "write", "writing", "read", "speak", "speaking", "type",
        "typing", "voice", "audio", "image", "picture", "name", "people", "person", "man",
        "woman", "child", "children", "thing", "things", "way", "world", "life", "hand",
        "part", "place", "case", "point", "government", "system", "program", "group",
        "garden", "kitchen", "bedroom", "bathroom", "balcony", "terrace", "parking",
        "traffic", "signal", "recharge", "balance", "offer", "discount", "parcel",
        "courier", "charger", "battery", "network", "data", "wifi", "sim", "plan",
    )

    // --- Roman ---------------------------------------------------------------------------------

    private fun toRoman(text: String): String {
        val out = StringBuilder()
        var i = 0
        var sentenceStart = true
        while (i < text.length) {
            val c = text[i]
            when {
                c in 'ऀ'..'ॿ' && !c.isDigit() && c != '।' && c != '॥' -> {
                    var j = i
                    while (j < text.length && text[j] in 'ऀ'..'ॿ' && !text[j].isDigit() &&
                        text[j] != '।' && text[j] != '॥'
                    ) j++
                    val word = romanWord(text.substring(i, j))
                    out.append(if (sentenceStart) word.replaceFirstChar { it.uppercase() } else word)
                    sentenceStart = false
                    i = j
                }
                c.isLetter() && c.code < 128 -> {
                    var j = i
                    while (j < text.length && text[j].isLetter() && text[j].code < 128) j++
                    val word = text.substring(i, j)
                    // A Roman word opening a sentence is capitalised like a converted one;
                    // a word carrying its own capitals (WhatsApp, OTP, iPhone) is left as
                    // it arrived.
                    out.append(
                        if (sentenceStart && word.all { it.isLowerCase() }) {
                            word.replaceFirstChar { it.uppercase() }
                        } else {
                            word
                        },
                    )
                    sentenceStart = false
                    i = j
                }
                c in '०'..'९' -> {
                    out.append('0' + (c - '०'))
                    sentenceStart = false
                    i++
                }
                c == '।' || c == '॥' -> {
                    out.append('.')
                    sentenceStart = true
                    i++
                }
                else -> {
                    out.append(c)
                    if (c in ".!?") sentenceStart = true
                    else if (!c.isWhitespace()) sentenceStart = false
                    i++
                }
            }
        }
        return out.toString()
    }

    /** One Devanagari word in natural Roman Hinglish. */
    private fun romanWord(word: String): String {
        ROMAN_OVERRIDES[word]?.let { return it }
        val syllables = parseSyllables(word)
        if (syllables.isEmpty()) return word
        // Schwa deletion, the way Hinglish is actually written: the inherent "a" drops at the
        // end of a word (कल → kal) and before a full vowel mid-word (करना → karna, कमरा → kamra),
        // but stays where dropping it would break the word (नगर → nagar, समझ → samajh).
        for (index in syllables.indices) {
            val s = syllables[index]
            if (!s.inherent) continue
            val last = index == syllables.lastIndex
            val nextFull = syllables.getOrNull(index + 1)?.let { !it.inherent } == true
            if (syllables.size > 1 && (last || (index > 0 && nextFull))) {
                s.vowel = ""
            }
        }
        val out = StringBuilder()
        syllables.forEachIndexed { index, s ->
            out.append(s.onset)
            var vowel = s.vowel
            // Long vowels shorten away from the first syllable, as typed: जाना → jana, किताब → kitab,
            // but काम → kaam and ठीक → theek keep theirs.
            if (index > 0) {
                vowel = when (vowel) {
                    "aa" -> "a"
                    "ee" -> "i"
                    "oo" -> "u"
                    else -> vowel
                }
            }
            out.append(vowel)
            out.append(s.nasal)
        }
        return out.toString()
    }

    private class Syllable(val onset: String, var vowel: String, val inherent: Boolean, var nasal: String = "")

    private fun parseSyllables(word: String): List<Syllable> {
        val syllables = mutableListOf<Syllable>()
        var i = 0
        while (i < word.length) {
            val c = word[i]
            when {
                c in INDEPENDENT_VOWELS -> {
                    syllables += Syllable("", INDEPENDENT_VOWELS.getValue(c), inherent = false)
                    i++
                }
                c in CONSONANTS || (c in NUKTA_CONSONANTS) -> {
                    // A consonant cluster joined by halant is one onset: क्ष, त्र, कर्म's र्म.
                    val onset = StringBuilder()
                    var j = i
                    while (j < word.length) {
                        val base = word[j]
                        val withNukta = j + 1 < word.length && word[j + 1] == '़'
                        onset.append(
                            when {
                                withNukta && base in NUKTA_BASE -> NUKTA_BASE.getValue(base)
                                base in CONSONANTS -> CONSONANTS.getValue(base)
                                else -> break
                            },
                        )
                        j += if (withNukta) 2 else 1
                        if (j < word.length && word[j] == '्') {
                            // Halant: the cluster goes on, unless the word ends here (a bare
                            // consonant, as in a name cut short) — then this syllable has no vowel.
                            if (j + 1 >= word.length) {
                                j++
                                syllables += Syllable(onset.toString(), "", inherent = false)
                                return syllables
                            }
                            j++
                            continue
                        }
                        break
                    }
                    val matra = word.getOrNull(j)
                    val vowel: String
                    val inherent: Boolean
                    when {
                        matra != null && matra in MATRAS -> {
                            vowel = MATRAS.getValue(matra)
                            inherent = false
                            j++
                        }
                        else -> {
                            vowel = "a"
                            inherent = true
                        }
                    }
                    // ज्ञ is said "gy", not "jny": ज्ञान → gyan.
                    val onsetText = onset.toString().replace("jny", "gy")
                    syllables += Syllable(onsetText, vowel, inherent)
                    i = j
                }
                c == 'ं' || c == 'ँ' -> {
                    // Anusvara/chandrabindu rides on the syllable in front of it: हिंदी, हैं, कहाँ.
                    syllables.lastOrNull()?.nasal = "n"
                    i++
                }
                c == 'ः' -> {
                    syllables.lastOrNull()?.let { it.nasal += "h" }
                    i++
                }
                c == 'ऽ' -> i++ // avagraha: silent in Hinglish spelling
                else -> i++
            }
        }
        return syllables
    }

    private val INDEPENDENT_VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
        'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o",
    )

    private val MATRAS = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo", 'ृ' to "ri",
        'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o",
    )

    private val CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh",
        'ष' to "sh", 'स' to "s", 'ह' to "h",
    )

    private val NUKTA_CONSONANTS = setOf('ड', 'ढ')
    private val NUKTA_BASE = mapOf(
        'क' to "q", 'ख' to "kh", 'ग' to "g", 'ज' to "z", 'ड' to "d", 'ढ' to "dh", 'फ' to "f",
    )

    /** Words whose natural Hinglish spelling the rules above would miss. */
    private val ROMAN_OVERRIDES = mapOf(
        "में" to "me", "मैं" to "main", "है" to "hai", "हैं" to "hain", "नहीं" to "nahi",
        "कहाँ" to "kahan", "यहाँ" to "yahan", "वहाँ" to "wahan", "जहाँ" to "jahan",
        "हिंदी" to "Hindi", "हिन्दी" to "Hindi", "अंग्रेज़ी" to "angrezi", "अंग्रेजी" to "angrezi",
        "यह" to "ye", "वह" to "wo", "ये" to "ye", "वे" to "wo",
        "मुझे" to "mujhe", "तुम्हें" to "tumhe", "उसे" to "use", "इसे" to "ise",
        "किसे" to "kise", "जिसे" to "jise", "कैसे" to "kaise", "ऐसे" to "aise",
        "वैसे" to "vaise", "जैसे" to "jaise", "पैसे" to "paise", "चाहिए" to "chahiye",
        "माँ" to "maa", "गाँव" to "gaon", "हाँ" to "haan", "क्यूँ" to "kyun", "क्यों" to "kyun",
        "क्योंकि" to "kyunki", "लेकिन" to "lekin", "अच्छा" to "accha", "बच्चा" to "baccha",
        "सच्चा" to "saccha", "बचपन" to "bachpan", "समझ" to "samajh", "कुछ" to "kuch",
        "बहुत" to "bahut", "ज़्यादा" to "zyada", "ज्यादा" to "zyada", "थोड़ा" to "thoda",
        "बड़ा" to "bada", "छोटा" to "chhota", "लड़का" to "ladka", "लड़की" to "ladki",
        "लड़के" to "ladke", "पढ़ना" to "padhna", "पढ़ाई" to "padhai", "दोस्त" to "dost",
        "मीटिंग" to "meeting", "ऑफिस" to "office", "फोन" to "phone", "मोबाइल" to "mobile",
        "कंप्यूटर" to "computer", "स्कूल" to "school", "कॉलेज" to "college",
        "हॉस्पिटल" to "hospital", "डॉक्टर" to "doctor", "मार्केट" to "market",
        "स्टेशन" to "station", "ट्रेन" to "train", "बस" to "bus", "कार" to "car",
        "इंटरनेट" to "internet", "ऑनलाइन" to "online", "वीडियो" to "video",
        "फोटो" to "photo", "कैमरा" to "camera", "फाइल" to "file", "रिपोर्ट" to "report",
        "प्रोजेक्ट" to "project", "बैंक" to "bank", "पेमेंट" to "payment",
        "ऑर्डर" to "order", "मैसेज" to "message", "टाइम" to "time", "काम" to "kaam",
        "दिल्ली" to "Delhi", "मुंबई" to "Mumbai", "भारत" to "Bharat", "इंडिया" to "India",
        "पंजाब" to "Punjab", "गुजरात" to "Gujarat", "राजस्थान" to "Rajasthan",
        "उत्तर" to "uttar", "प्रदेश" to "pradesh", "मध्य" to "madhya",
        "क्या" to "kya", "कौन" to "kaun", "कब" to "kab", "कहाँ" to "kahan",
        "अभी" to "abhi", "आज" to "aaj", "कल" to "kal", "परसों" to "parson",
        "सुबह" to "subah", "शाम" to "shaam", "रात" to "raat", "दिन" to "din",
        "ठीक" to "theek", "सही" to "sahi", "गलत" to "galat", "जल्दी" to "jaldi",
        "धीरे" to "dheere", "साथ" to "saath", "बाद" to "baad", "पहले" to "pehle",
        "फिर" to "phir", "अब" to "ab", "जब" to "jab", "तब" to "tab", "सब" to "sab",
        "और" to "aur", "या" to "ya", "तो" to "to", "भी" to "bhi", "ही" to "hi",
        "न" to "na", "मत" to "mat", "कर" to "kar", "हो" to "ho", "था" to "tha",
        "थी" to "thi", "थे" to "the", "होगा" to "hoga", "होगी" to "hogi",
        "रहा" to "raha", "रही" to "rahi", "रहे" to "rahe", "गया" to "gaya",
        "गयी" to "gayi", "गई" to "gayi", "आया" to "aaya", "आयी" to "aayi",
        "किया" to "kiya", "दिया" to "diya", "लिया" to "liya", "हुआ" to "hua",
        "हुई" to "hui", "चला" to "chala", "मिला" to "mila", "बोला" to "bola",
        "देखा" to "dekha", "सुना" to "suna", "सोचा" to "socha", "समझा" to "samjha",
        "ज्ञान" to "gyan", "क्षमा" to "kshama", "श्री" to "shri", "कृपा" to "kripa",
        "कृष्ण" to "Krishna", "राम" to "Ram", "शिव" to "Shiv", "देवी" to "Devi",
        "भगवान" to "Bhagwan", "मंदिर" to "mandir", "मस्जिद" to "masjid",
        "घर" to "ghar", "बाहर" to "bahar", "अंदर" to "andar", "ऊपर" to "upar",
        "नीचे" to "neeche", "आगे" to "aage", "पीछे" to "peeche", "पास" to "paas",
        "दूर" to "door", "जाना" to "jana", "खाना" to "khana", "होना" to "hona",
        "देना" to "dena", "लेना" to "lena", "कहना" to "kehna", "रहना" to "rehna",
        "आएगा" to "aayega", "जाएगा" to "jayega", "खाएगा" to "khayega",
        "आएगी" to "aayegi", "जाएगी" to "jayegi", "रुपये" to "rupaye",
        "रुपया" to "rupaya", "पैसा" to "paisa", "वहाँ" to "wahan",
    )

    // --- Devanagari ----------------------------------------------------------------------------

    private fun toDevanagari(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isLetter() && c.code < 128) {
                var j = i
                while (j < text.length && text[j].isLetter() && text[j].code < 128) j++
                // A word carrying digits or an apostrophe (iPhone15, don't) is not sounded out.
                val tail = text.getOrNull(j)
                val word = text.substring(i, j)
                out.append(
                    if (tail != null && (tail.isDigit() || tail == '\'')) word
                    else devanagariWord(word),
                )
                i = j
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    /**
     * One Latin word in Devanagari, or the word itself when converting it would be a guess:
     * names (capitalized, unknown), acronyms, and very short words stay Latin.
     */
    private fun devanagariWord(word: String): String {
        val lower = word.lowercase()
        DEVANAGARI_WORDS[lower]?.let { return it }
        if (word.length < 3) return word
        if (word.any { it.isUpperCase() }) return word // a name or acronym we do not know
        return phoneticDevanagari(lower) ?: word
    }

    /**
     * Sounds a lowercase English word out in Devanagari, or null when a letter combination has
     * no safe reading. Only reached for words the dictionary does not know.
     */
    private fun phoneticDevanagari(word: String): String? {
        // Phoneme tokens: consonants carry their Devanagari base, vowels their matra/independent
        // pair. Rendering joins a consonant to the vowel after it, halants a consonant before
        // another consonant, and leaves a final consonant bare, as Hindi spelling does.
        data class Token(val consonant: String?, val matra: String?, val independent: String?)
        val tokens = mutableListOf<Token>()
        var i = 0
        val w = if (word.length > 2 && word.endsWith('e') && word[word.length - 2] !in "aeiou") {
            word.dropLast(1) // silent final e: phone, time (the dictionary has the common ones)
        } else {
            word
        }
        while (i < w.length) {
            val rest = w.substring(i)
            val digraph = DIGRAPHS.firstOrNull { rest.startsWith(it.first) }
            when {
                digraph != null -> {
                    tokens += Token(digraph.second, null, null)
                    i += digraph.first.length
                }
                VOWEL_TEAMS.keys.any { rest.startsWith(it) } -> {
                    val team = VOWEL_TEAMS.keys.first { rest.startsWith(it) }
                    val (matra, independent) = VOWEL_TEAMS.getValue(team)
                    tokens += Token(null, matra, independent)
                    i += team.length
                }
                w[i] in "aeiou" -> {
                    val (matra, independent) = SINGLE_VOWELS.getValue(w[i])
                    tokens += Token(null, matra, independent)
                    i++
                }
                w[i] in LATIN_CONSONANTS -> {
                    // A doubled consonant is one sound with a halant in front of it, handled by
                    // the renderer seeing two consonant tokens in a row.
                    tokens += Token(LATIN_CONSONANTS.getValue(w[i]), null, null)
                    i++
                }
                else -> return null
            }
        }
        if (tokens.none { it.consonant != null }) return null
        val out = StringBuilder()
        tokens.forEachIndexed { index, token ->
            val next = tokens.getOrNull(index + 1)
            when {
                token.consonant != null -> {
                    out.append(token.consonant)
                    if (next?.consonant != null) out.append('्')
                    // Before a vowel the matra (added by that token) completes the syllable;
                    // word-finally the bare consonant is the spelling.
                }
                token.matra != null -> {
                    val prev = tokens.getOrNull(index - 1)
                    if (prev?.consonant != null) out.append(token.matra)
                    else out.append(token.independent)
                }
            }
        }
        return out.toString()
    }

    private val DIGRAPHS = listOf(
        "tion" to "शन", "sion" to "शन", "ture" to "चर", "dge" to "ज",
        "sh" to "श", "ch" to "च", "th" to "थ", "ph" to "फ", "ck" to "क",
        "ng" to "ंग", "qu" to "क्व", "wh" to "व", "gh" to "ग", "kh" to "ख",
    )

    private val VOWEL_TEAMS = mapOf(
        "ee" to ("ी" to "ई"), "ea" to ("ी" to "ई"), "oo" to ("ू" to "ऊ"),
        "ou" to ("ाउ" to "आउ"), "ow" to ("ो" to "ओ"), "ai" to ("े" to "ए"),
        "ay" to ("े" to "ए"), "ey" to ("े" to "ए"), "oa" to ("ो" to "ओ"),
        "ie" to ("ी" to "ई"), "ue" to ("ू" to "ऊ"), "au" to ("ॉ" to "ऑ"),
        "aw" to ("ॉ" to "ऑ"), "oi" to ("ॉइ" to "ऑइ"), "oy" to ("ॉइ" to "ऑइ"),
    )

    private val SINGLE_VOWELS = mapOf(
        'a' to ("" to "अ"), 'e' to ("े" to "ए"), 'i' to ("ि" to "इ"),
        'o' to ("ो" to "ओ"), 'u' to ("ु" to "उ"),
    )

    private val LATIN_CONSONANTS = mapOf(
        'b' to "ब", 'c' to "क", 'd' to "ड", 'f' to "फ", 'g' to "ग", 'h' to "ह",
        'j' to "ज", 'k' to "क", 'l' to "ल", 'm' to "म", 'n' to "न", 'p' to "प",
        'q' to "क", 'r' to "र", 's' to "स", 't' to "ट", 'v' to "व", 'w' to "व",
        'x' to "क्स", 'y' to "य", 'z' to "ज़",
    )

    /**
     * English words as Hindi actually writes them, plus the Hinglish words a cloud provider may
     * answer in Latin — those convert back to their Devanagari spelling.
     */
    private val DEVANAGARI_WORDS by lazy { mapOf(
        "meeting" to "मीटिंग", "office" to "ऑफिस", "phone" to "फोन", "mobile" to "मोबाइल",
        "computer" to "कंप्यूटर", "laptop" to "लैपटॉप", "school" to "स्कूल",
        "college" to "कॉलेज", "hospital" to "हॉस्पिटल", "doctor" to "डॉक्टर",
        "market" to "मार्केट", "station" to "स्टेशन", "train" to "ट्रेन", "bus" to "बस",
        "car" to "कार", "bike" to "बाइक", "internet" to "इंटरनेट", "online" to "ऑनलाइन",
        "offline" to "ऑफलाइन", "video" to "वीडियो", "photo" to "फोटो", "camera" to "कैमरा",
        "file" to "फाइल", "folder" to "फोल्डर", "document" to "डॉक्यूमेंट",
        "report" to "रिपोर्ट", "project" to "प्रोजेक्ट", "bank" to "बैंक",
        "payment" to "पेमेंट", "order" to "ऑर्डर", "delivery" to "डिलीवरी",
        "message" to "मैसेज", "time" to "टाइम", "call" to "कॉल", "work" to "वर्क",
        "job" to "जॉब", "business" to "बिज़नेस", "money" to "मनी", "account" to "अकाउंट",
        "price" to "प्राइस", "rate" to "रेट", "customer" to "कस्टमर", "family" to "फैमिली",
        "friend" to "फ्रेंड", "party" to "पार्टी", "birthday" to "बर्थडे",
        "holiday" to "हॉलिडे", "ticket" to "टिकट", "hotel" to "होटल", "room" to "रूम",
        "table" to "टेबल", "chair" to "चेयर", "door" to "डोर", "window" to "विंडो",
        "light" to "लाइट", "fan" to "फैन", "water" to "वॉटर", "food" to "फूड",
        "tea" to "टी", "coffee" to "कॉफी", "milk" to "मिल्क", "sugar" to "शुगर",
        "problem" to "प्रॉब्लम", "question" to "क्वेश्चन", "answer" to "आंसर",
        "result" to "रिज़ल्ट", "exam" to "एग्ज़ाम", "class" to "क्लास",
        "teacher" to "टीचर", "student" to "स्टूडेंट", "book" to "बुक", "pen" to "पेन",
        "paper" to "पेपर", "news" to "न्यूज़", "movie" to "मूवी", "song" to "सॉन्ग",
        "game" to "गेम", "match" to "मैच", "team" to "टीम", "player" to "प्लेयर",
        "cricket" to "क्रिकेट", "football" to "फुटबॉल", "morning" to "मॉर्निंग",
        "evening" to "ईवनिंग", "night" to "नाइट", "today" to "टुडे",
        "tomorrow" to "टुमारो", "yesterday" to "यस्टरडे", "week" to "वीक",
        "month" to "मंथ", "year" to "ईयर", "day" to "डे", "date" to "डेट",
        "number" to "नंबर", "address" to "अड्रेस", "city" to "सिटी", "village" to "विलेज",
        "road" to "रोड", "bridge" to "ब्रिज", "shop" to "शॉप", "store" to "स्टोर",
        "free" to "फ्री", "busy" to "बिज़ी", "ready" to "रेडी",
        "happy" to "हैप्पी", "sorry" to "सॉरी", "please" to "प्लीज़", "thanks" to "थैंक्स",
        "welcome" to "वेलकम", "hello" to "हेलो", "good" to "गुड", "bad" to "बैड",
        "new" to "न्यू", "old" to "ओल्ड", "big" to "बिग", "small" to "स्मॉल",
        "hot" to "हॉट", "cold" to "कोल्ड", "fast" to "फास्ट", "slow" to "स्लो",
        "start" to "स्टार्ट", "stop" to "स्टॉप", "open" to "ओपन", "close" to "क्लोज़",
        "send" to "सेंड", "check" to "चेक", "wait" to "वेट", "help" to "हेल्प",
        "need" to "नीड", "want" to "वांट", "like" to "लाइक", "love" to "लव",
        "know" to "नो", "think" to "थिंक", "see" to "सी", "go" to "गो",
        "come" to "कम", "take" to "टेक", "give" to "गिव", "make" to "मेक",
        "application" to "एप्लिकेशन", "app" to "ऐप", "website" to "वेबसाइट",
        "email" to "ईमेल", "password" to "पासवर्ड", "login" to "लॉगिन",
        "download" to "डाउनलोड", "upload" to "अपलोड", "update" to "अपडेट",
        "setting" to "सेटिंग", "settings" to "सेटिंग्स", "screen" to "स्क्रीन",
        "button" to "बटन", "keyboard" to "कीबोर्ड", "language" to "लैंग्वेज",
        "hindi" to "हिंदी", "english" to "इंग्लिश", "india" to "इंडिया",
    ) + HINGLISH_WORDS }

    /**
     * Hinglish words as they are typed in Latin letters, back to their Devanagari spelling —
     * the common words and the abbreviations chat spelling actually uses (rha, nhi, kyu, h).
     * Shared by the Devanagari script conversion and by [translationInput].
     */
    private val HINGLISH_WORDS = mapOf(
        "kal" to "कल", "aaj" to "आज", "abhi" to "अभी", "me" to "में", "mein" to "में",
        "hai" to "है", "hain" to "हैं", "nahi" to "नहीं", "jana" to "जाना",
        "jaana" to "जाना", "aana" to "आना", "karna" to "करना", "hona" to "होना",
        "badalna" to "बदलना", "lana" to "लाना", "dena" to "देना", "lena" to "लेना",
        "peena" to "पीना", "sona" to "सोना", "bulana" to "बुलाना", "rokna" to "रोकना",
        "kholna" to "खोलना", "chalana" to "चलाना", "dhundhna" to "ढूंढना",
        "karni" to "करनी", "honi" to "होनी",
        "kya" to "क्या", "kyun" to "क्यों", "kaise" to "कैसे", "kahan" to "कहाँ",
        "kab" to "कब", "kaun" to "कौन", "aur" to "और", "lekin" to "लेकिन",
        "bahut" to "बहुत", "thoda" to "थोड़ा", "accha" to "अच्छा", "theek" to "ठीक",
        "sahi" to "सही", "galat" to "गलत", "jaldi" to "जल्दी", "subah" to "सुबह",
        "shaam" to "शाम", "raat" to "रात", "din" to "दिन", "ghar" to "घर",
        "kaam" to "काम", "naam" to "नाम", "baat" to "बात", "saath" to "साथ",
        "baad" to "बाद", "pehle" to "पहले", "phir" to "फिर", "ab" to "अब",
        "sab" to "सब", "bhi" to "भी", "to" to "तो", "hi" to "ही", "na" to "ना",
        "mat" to "मत", "kar" to "कर", "ho" to "हो", "tha" to "था", "thi" to "थी",
        "raha" to "रहा", "rahi" to "रही", "gaya" to "गया", "aaya" to "आया",
        "kiya" to "किया", "diya" to "दिया", "liya" to "लिया", "hua" to "हुआ",
        "dost" to "दोस्त", "bhai" to "भाई", "behen" to "बहन", "maa" to "माँ",
        "papa" to "पापा", "beta" to "बेटा", "beti" to "बेटी", "ladka" to "लड़का",
        "ladki" to "लड़की", "aadmi" to "आदमी", "aurat" to "औरत", "bachcha" to "बच्चा",
        "baccha" to "बच्चा", "paani" to "पानी", "pani" to "पानी", "khana" to "खाना",
        "chai" to "चाय", "roti" to "रोटी", "sabzi" to "सब्ज़ी", "daal" to "दाल",
        "chawal" to "चावल", "paisa" to "पैसा", "paise" to "पैसे", "rupaye" to "रुपये",
        "bazaar" to "बाज़ार", "bazar" to "बाज़ार", "dukaan" to "दुकान",
        "mujhe" to "मुझे", "tumhe" to "तुम्हें", "use" to "उसे", "ise" to "इसे",
        "main" to "मैं", "tum" to "तुम", "aap" to "आप", "hum" to "हम",
        "mera" to "मेरा", "tera" to "तेरा", "uska" to "उसका", "iska" to "इसका",
        "ye" to "यह", "wo" to "वह", "yah" to "यह", "wah" to "वह",
        "chahiye" to "चाहिए", "sakte" to "सकते", "sakta" to "सकता",
        "bolna" to "बोलना", "sunna" to "सुनना", "dekhna" to "देखना",
        "likhna" to "लिखना", "padhna" to "पढ़ना", "samajh" to "समझ",
        "samajhna" to "समझना", "bol" to "बोल", "sun" to "सुन", "dekh" to "देख",
        "yha" to "यहाँ", "yahan" to "यहाँ", "vha" to "वहाँ", "wahan" to "वहाँ",
        "kha" to "कहाँ", "kahan" to "कहाँ", "kb" to "कब", "kse" to "कैसे",
        "kyu" to "क्यों", "kyun" to "क्यों", "kyunki" to "क्योंकि", "kyonki" to "क्योंकि",
        "nhi" to "नहीं", "nahi" to "नहीं", "nahin" to "नहीं", "h" to "है",
        "hu" to "हूँ", "hun" to "हूँ", "hoon" to "हूँ", "rha" to "रहा",
        "rhi" to "रही", "rhe" to "रहे", "raha" to "रहा", "rahi" to "रही",
        "rahe" to "रहे", "likh" to "लिख", "likha" to "लिखा", "likhi" to "लिखी",
        "par" to "पर", "per" to "पर", "liye" to "लिए", "liyeh" to "लिए",
        "kr" to "कर", "krna" to "करना", "krke" to "करके", "karke" to "करके",
        "krta" to "करता", "krti" to "करती", "krte" to "करते", "karta" to "करता",
        "karti" to "करती", "karte" to "करते", "kro" to "करो", "karo" to "करो",
        "btao" to "बताओ", "batao" to "बताओ", "btaya" to "बताया", "bataya" to "बताया",
        "smjh" to "समझ", "samjha" to "समझा", "samjhi" to "समझी", "samjhe" to "समझे",
        "chlo" to "चलो", "chalo" to "चलो", "chla" to "चला", "chali" to "चली",
        "ghr" to "घर", "bahar" to "बाहर", "andar" to "अंदर", "upar" to "ऊपर",
        "neeche" to "नीचे", "aage" to "आगे", "peeche" to "पीछे", "paas" to "पास",
        "door" to "दूर", "idhar" to "इधर", "udhar" to "उधर", "jha" to "जहाँ",
        "jahan" to "जहाँ", "wha" to "वहाँ", "yhi" to "यही", "wahi" to "वही",
        "yahi" to "यही", "koi" to "कोई", "kuch" to "कुछ", "kuchh" to "कुछ",
        "sb" to "सब", "sabhi" to "सभी", "har" to "हर", "hr" to "हर",
        "dusra" to "दूसरा", "doosra" to "दूसरा", "pehla" to "पहला", "akela" to "अकेला",
        "sath" to "साथ", "saath" to "साथ", "bina" to "बिना", "wala" to "वाला",
        "wali" to "वाली", "wale" to "वाले", "vala" to "वाला", "vali" to "वाली",
        "vale" to "वाले", "bhaiya" to "भैया", "didi" to "दीदी", "chacha" to "चाचा",
        "mama" to "मामा", "mami" to "मामी", "nana" to "नाना", "nani" to "नानी",
        "dada" to "दादा", "dadi" to "दादी", "bua" to "बुआ", "mausi" to "मौसी",
        "rishta" to "रिश्ता", "shaadi" to "शादी", "shadi" to "शादी", "byah" to "ब्याह",
        "khel" to "खेल", "khelna" to "खेलना", "gaana" to "गाना", "gana" to "गाना",
        "sunna" to "सुनना", "suna" to "सुना", "suni" to "सुनी", "dekha" to "देखा",
        "dekhi" to "देखी", "dekhe" to "देखे", "bola" to "बोला", "boli" to "बोली",
        "bole" to "बोले", "socha" to "सोचा", "sochna" to "सोचना", "maana" to "माना",
        "mana" to "मना", "mila" to "मिला", "mili" to "मिली", "mile" to "मिले",
        "milna" to "मिलना", "aayi" to "आयी", "aaye" to "आये", "gayi" to "गयी",
        "gaye" to "गये", "jao" to "जाओ", "aao" to "आओ", "lao" to "लाओ",
        "do" to "दो", "lo" to "लो", "rakho" to "रखो", "rakha" to "रखा",
        "rakhi" to "रखी", "bhejo" to "भेजो", "bheja" to "भेजा", "bheji" to "भेजी",
        "bhej" to "भेज", "khol" to "खोल", "kholo" to "खोलो", "band" to "बंद",
        "bandh" to "बाँध", "ruko" to "रुको", "ruk" to "रुक", "thehro" to "ठहरो",
        "utho" to "उठो", "baitho" to "बैठो", "so" to "सो", "soya" to "सोया",
        "soyi" to "सोयी", "jaga" to "जगा", "neend" to "नींद", "bhook" to "भूख",
        "bhookh" to "भूख", "pyaas" to "प्यास", "pyas" to "प्यास", "thak" to "थक",
        "thaka" to "थका", "thaki" to "थकी", "bimaar" to "बीमार", "bimar" to "बीमार",
        "dard" to "दर्द", "bukhar" to "बुखार", "dawai" to "दवाई", "dava" to "दवा",
        "ilaaj" to "इलाज", "ilaj" to "इलाज", "sehat" to "सेहत", "taakat" to "ताकत",
        "takat" to "ताकत", "kamzor" to "कमज़ोर", "majboot" to "मज़बूत",
        "mushkil" to "मुश्किल", "aasan" to "आसान", "asan" to "आसान", "asli" to "असली",
        "nakli" to "नकली", "sach" to "सच", "sachcha" to "सच्चा", "jhooth" to "झूठ",
        "jhootha" to "झूठा", "jhoot" to "झूठ", "galti" to "गलती", "bhool" to "भूल",
        "bhoola" to "भूला", "yaad" to "याद", "yad" to "याद", "khushi" to "खुशी",
        "khush" to "खुश", "dukhi" to "दुखी", "dukh" to "दुख", "gussa" to "गुस्सा",
        "pyaar" to "प्यार", "pyar" to "प्यार", "mohabbat" to "मोहब्बत", "nafrat" to "नफरत",
        "zindagi" to "ज़िंदगी", "zindgi" to "ज़िंदगी", "maut" to "मौत", "jeena" to "जीना",
        "marna" to "मरना", "duniya" to "दुनिया", "dunia" to "दुनिया", "log" to "लोग",
        "aadmi" to "आदमी", "insaan" to "इंसान", "insan" to "इंसान", "bacha" to "बच्चा",
        "buddha" to "बूढ़ा", "budha" to "बूढ़ा", "jawan" to "जवान", "jawaan" to "जवान",
        "ladke" to "लड़के", "ladkiyaan" to "लड़कियाँ", "ladkiyan" to "लड़कियाँ",
        "gaon" to "गाँव", "ganv" to "गाँव", "sheher" to "शहर", "shahar" to "शहर",
        "gali" to "गली", "mohalla" to "मोहल्ला", "sadak" to "सड़क", "sarak" to "सड़क",
        "rasta" to "रास्ता", "raasta" to "रास्ता", "manzil" to "मंज़िल", "safar" to "सफ़र",
        "musafir" to "मुसाफ़िर", "gaadi" to "गाड़ी", "gadi" to "गाड़ी", "cycle" to "साइकिल",
        "scooter" to "स्कूटर", "truck" to "ट्रक", "jahaz" to "जहाज़", "hawai" to "हवाई",
        "adda" to "अड्डा", "dhaba" to "ढाबा", "hotel" to "होटल", "mandir" to "मंदिर",
        "masjid" to "मस्जिद", "girja" to "गिरजा", "school" to "स्कूल",
        "waqt" to "वक़्त", "vakt" to "वक़्त", "samay" to "समय", "der" to "देर",
        "deri" to "देरी", "jldi" to "जल्दी", "turant" to "तुरंत", "foran" to "फ़ौरन",
        "aksar" to "अक्सर", "kabhi" to "कभी", "kabhi-kabhi" to "कभी-कभी",
        "hamesha" to "हमेशा", "hmesa" to "हमेशा", "roz" to "रोज़", "roj" to "रोज़",
        "hafta" to "हफ़्ता", "mahina" to "महीना", "saal" to "साल", "sal" to "साल",
        "ghanta" to "घंटा", "ghante" to "घंटे", "minute" to "मिनट", "second" to "सेकंड",
        "paisa" to "पैसा", "paise" to "पैसे", "rupaya" to "रुपया", "rupaye" to "रुपये",
        "rupya" to "रुपया", "daam" to "दाम", "keemat" to "कीमत", "kimat" to "कीमत",
        "sasta" to "सस्ता", "mehnga" to "महंगा", "mahanga" to "महंगा", "muft" to "मुफ़्त",
        "udhaar" to "उधार", "karz" to "कर्ज़", "byaj" to "ब्याज",
        "naukri" to "नौकरी", "naukari" to "नौकरी", "mazdoor" to "मज़दूर",
        "kisan" to "किसान", "kisaan" to "किसान", "kheti" to "खेती", "fasal" to "फ़सल",
        "zameen" to "ज़मीन", "jameen" to "ज़मीन", "khet" to "खेत", "bagh" to "बाग़",
        "baag" to "बाग़", "ped" to "पेड़", "phool" to "फूल",
        "ful" to "फूल", "patti" to "पत्ती", "patta" to "पत्ता", "phal" to "फल",
        "fal" to "फल", "aam" to "आम", "kela" to "केला", "seb" to "सेब",
        "angoor" to "अंगूर", "tarbooz" to "तरबूज़", "aalu" to "आलू", "alu" to "आलू",
        "pyaaz" to "प्याज़", "pyaz" to "प्याज़", "tamatar" to "टमाटर", "mirch" to "मिर्च",
        "haldi" to "हल्दी", "namak" to "नमक", "cheeni" to "चीनी", "chini" to "चीनी",
        "doodh" to "दूध", "dudh" to "दूध", "dahi" to "दही", "ghee" to "घी",
        "makkhan" to "मक्खन", "anda" to "अंडा", "ande" to "अंडे", "machli" to "मछली",
        "machhli" to "मछली", "murgi" to "मुर्गी", "bakra" to "बकरा", "bakri" to "बकरी",
        "kutta" to "कुत्ता", "kutte" to "कुत्ते", "billi" to "बिल्ली", "gaay" to "गाय",
        "gay" to "गाय", "bhains" to "भैंस", "ghoda" to "घोड़ा", "ghode" to "घोड़े",
        "bandar" to "बंदर", "sher" to "शेर", "hathi" to "हाथी", "haathi" to "हाथी",
        "sap" to "साँप", "saanp" to "साँप", "chidiya" to "चिड़िया", "chidya" to "चिड़िया",
        "ko" to "को", "se" to "से", "ne" to "ने", "ka" to "का", "ki" to "की",
        "ke" to "के", "tak" to "तक", "hindi" to "हिंदी", "bhejna" to "भेजना",
        "bhejne" to "भेजने", "karne" to "करने", "hone" to "होने", "jaane" to "जाने",
        "jane" to "जाने", "aane" to "आने", "ane" to "आने", "dene" to "देने",
        "lene" to "लेने", "kehna" to "कहना", "rehna" to "रहना", "milne" to "मिलने",
        "dekhne" to "देखने", "sunne" to "सुनने", "bolne" to "बोलने",
        "padhne" to "पढ़ने", "likhne" to "लिखने", "samajhne" to "समझने",
        "chahte" to "चाहते", "chahta" to "चाहता", "chahti" to "चाहती",
        "lagta" to "लगता", "lagti" to "लगती", "lagte" to "लगते", "laga" to "लगा",
        "lagi" to "लगी", "lage" to "लगे", "padta" to "पड़ता", "padti" to "पड़ती",
        "sakti" to "सकती", "saka" to "सका", "saki" to "सकी", "sake" to "सके",
        "hoga" to "होगा", "hogi" to "होगी", "hoge" to "होगे", "honge" to "होंगे",
        "karega" to "करेगा", "karegi" to "करेगी", "jayega" to "जाएगा",
        "jayegi" to "जाएगी", "aayega" to "आएगा", "aayegi" to "आएगी",
        "milega" to "मिलेगा", "milegi" to "मिलेगी", "dega" to "देगा",
        "degi" to "देगी", "lega" to "लेगा", "legi" to "लेगी", "bolega" to "बोलेगा",
        "sunega" to "सुनेगा", "dekhega" to "देखेगा", "likhega" to "लिखेगा",
        // Chat spelling, the way Hinglish is actually typed: vowels dropped (skta, krta, bht),
        // words shortened to their skeleton (mt, sb, kl), and the one-letter words (e, h).
        // Without these the translator is fed sounded-out garbage — "E kese ho skta h" went
        // to the model as "E केसे हो स्कत है" and came back as "E is how it is squid".
        "e" to "यह", "yeh" to "यह", "vo" to "वह", "voh" to "वह", "woh" to "वह",
        "vhi" to "वही", "whi" to "वही", "usi" to "उसी", "isi" to "इसी",
        "unhi" to "उन्हीं", "inhi" to "इन्हीं", "usko" to "उसको", "isko" to "इसको",
        "unko" to "उनको", "inko" to "इनको", "usse" to "उससे", "isse" to "इससे",
        "unhe" to "उन्हें", "inhe" to "इन्हें", "uski" to "उसकी", "iski" to "इसकी",
        "unke" to "उनके", "inke" to "इनके", "usme" to "उसमें", "isme" to "इसमें",
        "unme" to "उनमें", "inme" to "इनमें", "ispe" to "इस पर", "uspe" to "उस पर",
        "kese" to "कैसे", "kesa" to "कैसा", "kesi" to "कैसी", "kaisa" to "कैसा",
        "kaisi" to "कैसी", "esa" to "ऐसा", "esi" to "ऐसी", "ese" to "ऐसे",
        "aisa" to "ऐसा", "aisi" to "ऐसी", "aise" to "ऐसे", "vesa" to "वैसा",
        "vese" to "वैसे", "vaisa" to "वैसा", "vaise" to "वैसे", "jesa" to "जैसा",
        "jese" to "जैसे", "jaisa" to "जैसा", "jaise" to "जैसे", "kyo" to "क्यों",
        "kyon" to "क्यों", "kitna" to "कितना", "kitni" to "कितनी", "kitne" to "कितने",
        "ktna" to "कितना", "ktni" to "कितनी", "ktne" to "कितने", "itna" to "इतना",
        "itni" to "इतनी", "itne" to "इतने", "utna" to "उतना", "utni" to "उतनी",
        "utne" to "उतने", "jitna" to "जितना", "jitni" to "जितनी", "jitne" to "जितने",
        "konsa" to "कौन सा", "konsi" to "कौन सी", "konse" to "कौन से",
        "kaunsa" to "कौन सा", "kaunsi" to "कौन सी", "kaunse" to "कौन से",
        "kidhar" to "किधर", "kidhr" to "किधर", "kisko" to "किसको", "kisne" to "किसने",
        "kiska" to "किसका", "kiski" to "किसकी", "kiske" to "किसके", "kisme" to "किसमें",
        "kisse" to "किससे", "kisi" to "किसी", "kch" to "कुछ",
        "mai" to "मैं", "tm" to "तुम", "hm" to "हम", "mko" to "मुझको",
        "mjhe" to "मुझे", "mujhko" to "मुझको", "tjhe" to "तुझे", "tujhe" to "तुझे",
        "tujhko" to "तुझको", "hame" to "हमें", "hume" to "हमें", "humein" to "हमें",
        "hamein" to "हमें", "tumko" to "तुमको", "aapko" to "आपको", "apko" to "आपको",
        "mra" to "मेरा", "mri" to "मेरी", "mre" to "मेरे", "meri" to "मेरी",
        "mere" to "मेरे", "teri" to "तेरी", "tere" to "तेरे", "hamara" to "हमारा",
        "hamari" to "हमारी", "hamare" to "हमारे", "hmara" to "हमारा",
        "tumhara" to "तुम्हारा", "tumhari" to "तुम्हारी", "tumhare" to "तुम्हारे",
        "tmhara" to "तुम्हारा", "aapka" to "आपका", "apka" to "आपका",
        "aapki" to "आपकी", "aapke" to "आपके",
        "skta" to "सकता", "skte" to "सकते", "skti" to "सकती", "skega" to "सकेगा",
        "skegi" to "सकेगी", "sakega" to "सकेगा", "sakegi" to "सकेगी",
        "payega" to "पाएगा", "payegi" to "पाएगी", "paega" to "पाएगा",
        "chahie" to "चाहिए", "chaiye" to "चाहिए", "padega" to "पड़ेगा",
        "pdega" to "पड़ेगा", "padegi" to "पड़ेगी", "pdegi" to "पड़ेगी",
        "padenge" to "पड़ेंगे", "hga" to "होगा", "hgi" to "होगी",
        "rahega" to "रहेगा", "rahegi" to "रहेगी", "rhega" to "रहेगा",
        "rhegi" to "रहेगी", "rahunga" to "रहूँगा", "rahungi" to "रहूँगी",
        "rhunga" to "रहूँगा", "hota" to "होता", "hoti" to "होती", "hote" to "होते",
        "hta" to "होता", "hti" to "होती", "hte" to "होते", "honi" to "होनी",
        "ni" to "नहीं", "mt" to "मत", "kbhi" to "कभी", "ha" to "हाँ",
        "han" to "हाँ", "haan" to "हाँ", "ji" to "जी", "are" to "अरे",
        "arre" to "अरे", "oye" to "ओए", "yr" to "यार", "yaar" to "यार",
        "yar" to "यार", "bs" to "बस", "bas" to "बस", "sirf" to "सिर्फ़",
        "srf" to "सिर्फ़", "fir" to "फिर", "lkn" to "लेकिन", "mgr" to "मगर",
        "magar" to "मगर", "kyoki" to "क्योंकि", "isliye" to "इसलिए",
        "islie" to "इसलिए", "isiliye" to "इसलिए", "tabhi" to "तभी", "tbhi" to "तभी",
        "toh" to "तो", "naa" to "ना", "hee" to "ही", "bilkul" to "बिल्कुल",
        "blkul" to "बिल्कुल", "pakka" to "पक्का", "pkka" to "पक्का",
        "zaroor" to "ज़रूर", "jarur" to "ज़रूर", "zaroori" to "ज़रूरी",
        "jaruri" to "ज़रूरी", "zaroorat" to "ज़रूरत", "jarurat" to "ज़रूरत",
        "shayad" to "शायद", "shayd" to "शायद", "lagbhag" to "लगभग",
        "karib" to "क़रीब", "qareeb" to "क़रीब", "nazdeek" to "नज़दीक",
        "aj" to "आज", "kl" to "कल", "prso" to "परसों", "parson" to "परसों",
        "parso" to "परसों", "aajkal" to "आजकल", "ajkal" to "आजकल",
        "rozana" to "रोज़ाना", "rojana" to "रोज़ाना", "subh" to "सुबह",
        "savera" to "सवेरा", "sham" to "शाम", "rat" to "रात", "dopahar" to "दोपहर",
        "dophar" to "दोपहर", "abi" to "अभी", "tb" to "तब", "jb" to "जब",
        "phle" to "पहले", "badme" to "बाद में", "baadme" to "बाद में",
        "ekdam" to "एकदम", "ekdum" to "एकदम", "idhr" to "इधर", "udhr" to "उधर",
        "upr" to "ऊपर", "niche" to "नीचे", "piche" to "पीछे", "pas" to "पास",
        "dur" to "दूर", "andr" to "अंदर", "bahr" to "बाहर", "beech" to "बीच",
        "bich" to "बीच", "samne" to "सामने", "saamne" to "सामने",
        "taraf" to "तरफ़", "tarf" to "तरफ़", "walo" to "वालों", "valo" to "वालों",
        "gya" to "गया", "gyi" to "गयी", "gye" to "गये", "aya" to "आया",
        "ayi" to "आयी", "aye" to "आये", "kia" to "किया", "hue" to "हुए",
        "huye" to "हुए", "hogya" to "हो गया", "hogyi" to "हो गयी",
        "hogye" to "हो गये", "krlo" to "कर लो", "krliya" to "कर लिया",
        "krdo" to "कर दो", "bhejdo" to "भेज दो", "dedo" to "दे दो",
        "ledo" to "ले लो", "aajao" to "आ जाओ", "aja" to "आजा", "aaja" to "आजा",
        "jaao" to "जाओ", "ja" to "जा", "aa" to "आ", "de" to "दे", "le" to "ले",
        "jata" to "जाता", "jati" to "जाती", "jate" to "जाते", "jaata" to "जाता",
        "jaati" to "जाती", "jaate" to "जाते", "aata" to "आता", "aati" to "आती",
        "aate" to "आते", "ata" to "आता", "ati" to "आती", "chale" to "चले",
        "chalta" to "चलता", "chlta" to "चलता", "chalti" to "चलती",
        "chalte" to "चलते", "chalna" to "चलना", "chlna" to "चलना",
        "chli" to "चली", "chle" to "चले", "chal" to "चल", "chalega" to "चलेगा",
        "chlega" to "चलेगा", "chalegi" to "चलेगी", "ruka" to "रुका",
        "ruki" to "रुकी", "ruke" to "रुके", "rukta" to "रुकता", "rukti" to "रुकती",
        "rukte" to "रुकते", "rukna" to "रुकना", "rukega" to "रुकेगा",
        "rukegi" to "रुकेगी", "bolta" to "बोलता", "blta" to "बोलता",
        "bolti" to "बोलती", "bolte" to "बोलते", "sunta" to "सुनता",
        "snta" to "सुनता", "sunti" to "सुनती", "sunte" to "सुनते",
        "dekhta" to "देखता", "dkhta" to "देखता", "dekhti" to "देखती",
        "dekhte" to "देखते", "dkha" to "देखा", "likhta" to "लिखता",
        "lkhta" to "लिखता", "likhti" to "लिखती", "likhte" to "लिखते",
        "lkha" to "लिखा", "padhta" to "पढ़ता", "pdhta" to "पढ़ता",
        "padhti" to "पढ़ती", "padhte" to "पढ़ते", "padha" to "पढ़ा",
        "pdha" to "पढ़ा", "padhi" to "पढ़ी", "padhe" to "पढ़े",
        "samjhta" to "समझता", "smjhta" to "समझता", "samjhti" to "समझती",
        "samjhte" to "समझते", "smjha" to "समझा", "milta" to "मिलता",
        "mlta" to "मिलता", "milti" to "मिलती", "milte" to "मिलते",
        "rakhta" to "रखता", "rkhta" to "रखता", "rakhti" to "रखती",
        "rakhte" to "रखते", "rkha" to "रखा", "rkhi" to "रखी",
        "bhejta" to "भेजता", "bhjta" to "भेजता", "bhejti" to "भेजती",
        "bhejte" to "भेजते", "bhja" to "भेजा", "bhji" to "भेजी",
        "khata" to "खाता", "khati" to "खाती", "khate" to "खाते",
        "khaya" to "खाया", "khayi" to "खायी", "khaye" to "खाये",
        "pita" to "पीता", "piti" to "पीती", "pite" to "पीते", "piya" to "पिया",
        "piyi" to "पीयी", "piye" to "पीये", "sota" to "सोता", "soti" to "सोती",
        "sote" to "सोते", "soye" to "सोये", "uthta" to "उठता", "uthti" to "उठती",
        "uthte" to "उठते", "utha" to "उठा", "uthi" to "उठी", "uthe" to "उठे",
        "uth" to "उठ", "uthna" to "उठना", "uthaya" to "उठाया",
        "baithta" to "बैठता", "baithti" to "बैठती", "baithte" to "बैठते",
        "baitha" to "बैठा", "baithi" to "बैठी", "baithe" to "बैठे",
        "betha" to "बैठा", "bethi" to "बैठी", "bethe" to "बैठे",
        "baith" to "बैठ", "baithna" to "बैठना", "beth" to "बैठ", "betho" to "बैठो",
        "hasa" to "हँसा", "hasi" to "हँसी", "hase" to "हँसे", "hasna" to "हँसना",
        "hansna" to "हँसना", "roya" to "रोया", "royi" to "रोयी", "roye" to "रोये",
        "rona" to "रोना", "gir" to "गिर", "gira" to "गिरा", "giri" to "गिरी",
        "gire" to "गिरे", "girna" to "गिरना", "girta" to "गिरता",
        "lgta" to "लगता", "lgti" to "लगती", "lgte" to "लगते", "lgi" to "लगी",
        "lge" to "लगे", "pdta" to "पड़ता", "pdti" to "पड़ती", "pdte" to "पड़ते",
        "pada" to "पड़ा", "padi" to "पड़ी", "pade" to "पड़े",
        "krni" to "करनी", "jaani" to "जानी", "jani" to "जानी", "aani" to "आनी",
        "deni" to "देनी", "leni" to "लेनी", "kehni" to "कहनी", "rehni" to "रहनी",
        "milni" to "मिलनी", "dekhni" to "देखनी", "sunni" to "सुननी",
        "bolni" to "बोलनी", "padhni" to "पढ़नी", "likhni" to "लिखनी",
        "samajhni" to "समझनी", "bhejni" to "भेजनी", "rakhni" to "रखनी",
        "jna" to "जाना", "lkhna" to "लिखना", "pdhna" to "पढ़ना",
        "dkhna" to "देखना", "smjhna" to "समझना", "bhjna" to "भेजना",
        "rkhna" to "रखना", "mlna" to "मिलना", "krega" to "करेगा",
        "kregi" to "करेगी", "jyega" to "जाएगा", "jyegi" to "जाएगी",
        "ayega" to "आएगा", "ayegi" to "आएगी", "mlega" to "मिलेगा",
        "mlegi" to "मिलेगी", "blega" to "बोलेगा", "blegi" to "बोलेगी",
        "dkhega" to "देखेगा", "lkhega" to "लिखेगा", "pdhega" to "पढ़ेगा",
        "smjhega" to "समझेगा", "bhjega" to "भेजेगा", "rkhega" to "रखेगा",
        "khayega" to "खाएगा", "piyega" to "पिएगा", "soyega" to "सोएगा",
        "uthega" to "उठेगा", "baithega" to "बैठेगा", "khelega" to "खेलेगा",
        "samjhega" to "समझेगा", "bhejega" to "भेजेगा", "rakhega" to "रखेगा",
        "karunga" to "करूँगा", "krunga" to "करूँगा", "karungi" to "करूँगी",
        "jaunga" to "जाऊँगा", "jaungi" to "जाऊँगी", "aaunga" to "आऊँगा",
        "aaungi" to "आऊँगी", "aunga" to "आऊँगा", "aungi" to "आऊँगी",
        "bologe" to "बोलोगे", "sunoge" to "सुनोगे", "dekhoge" to "देखोगे",
        "jaoge" to "जाओगे", "aaoge" to "आओगे", "karoge" to "करोगे",
        "kroge" to "करोगे", "karogi" to "करोगी", "jaogi" to "जाओगी",
        "dikhao" to "दिखाओ", "dikha" to "दिखा", "dikhaya" to "दिखाया",
        "dikhega" to "दिखेगा", "dikh" to "दिख", "dkho" to "देखो",
        "bata" to "बता", "bta" to "बता",
        "btana" to "बताना", "batana" to "बताना", "smjho" to "समझो",
        "samjho" to "समझो", "smjhaya" to "समझाया", "samjhaya" to "समझाया",
        "suno" to "सुनो", "sunao" to "सुनाओ", "sunaao" to "सुनाओ",
        "bolo" to "बोलो", "padh" to "पढ़", "rakh" to "रख", "mil" to "मिल",
        "bda" to "बड़ा", "bdi" to "बड़ी", "bade" to "बड़े", "badi" to "बड़ी",
        "chota" to "छोटा", "choti" to "छोटी", "chote" to "छोटे",
        "chhota" to "छोटा", "chhoti" to "छोटी", "chhote" to "छोटे",
        "nya" to "नया", "naya" to "नया", "nayi" to "नयी", "naye" to "नये",
        "purana" to "पुराना", "purani" to "पुरानी", "purane" to "पुराने",
        "prana" to "पुराना", "acha" to "अच्छा", "achha" to "अच्छा",
        "acchi" to "अच्छी", "achhi" to "अच्छी", "bura" to "बुरा",
        "buri" to "बुरी", "bure" to "बुरे", "shi" to "सही", "glt" to "गलत",
        "thik" to "ठीक", "thk" to "ठीक", "bht" to "बहुत", "boht" to "बहुत",
        "bhut" to "बहुत", "zyada" to "ज़्यादा", "jyada" to "ज़्यादा",
        "jada" to "ज़्यादा", "thda" to "थोड़ा", "km" to "कम", "kam" to "कम",
        "adhik" to "अधिक", "tez" to "तेज़", "dhire" to "धीरे",
        "kathin" to "कठिन", "saf" to "साफ़", "saaf" to "साफ़",
        "ganda" to "गंदा", "gandi" to "गंदी", "gande" to "गंदे",
        "sundar" to "सुंदर", "sundr" to "सुंदर", "khoobsurat" to "ख़ूबसूरत",
        "khubsurat" to "ख़ूबसूरत", "garam" to "गरम", "grm" to "गरम",
        "thanda" to "ठंडा", "thandi" to "ठंडी", "thande" to "ठंडे",
        "garami" to "गरमी", "garmi" to "गरमी", "sardi" to "सर्दी",
        "baarish" to "बारिश", "barish" to "बारिश", "barsaat" to "बरसात",
        "dhoop" to "धूप", "dhup" to "धूप", "hawa" to "हवा", "hava" to "हवा",
        "aag" to "आग", "aasmaan" to "आसमान", "aasman" to "आसमान",
        "mitti" to "मिट्टी", "pathar" to "पत्थर", "patthar" to "पत्थर",
        "lakdi" to "लकड़ी", "kmra" to "कमरा", "kamra" to "कमरा",
        "dst" to "दोस्त", "bhn" to "बहन", "bcha" to "बच्चा",
        "ldka" to "लड़का", "ldki" to "लड़की", "ldke" to "लड़के",
        "admi" to "आदमी", "pese" to "पैसे", "rupay" to "रुपये",
        "sbzi" to "सब्ज़ी", "dukan" to "दुकान", "shehr" to "शहर",
        "gav" to "गाँव", "dhyaan" to "ध्यान", "dhyan" to "ध्यान",
        "khayal" to "ख़याल", "parwah" to "परवाह", "fikar" to "फ़िक्र",
        "fikr" to "फ़िक्र", "chinta" to "चिंता", "glti" to "गलती",
        "ek" to "एक", "teen" to "तीन", "chaar" to "चार", "paanch" to "पाँच",
        "chhe" to "छह", "saat" to "सात", "aath" to "आठ", "nau" to "नौ",
        "bees" to "बीस", "tees" to "तीस", "chalis" to "चालीस",
        "pachas" to "पचास", "sau" to "सौ", "hazaar" to "हज़ार",
        "hazar" to "हज़ार", "lakh" to "लाख", "karod" to "करोड़",
        "aadha" to "आधा", "aadhi" to "आधी", "aadhe" to "आधे",
        "pura" to "पूरा", "poora" to "पूरा", "puri" to "पूरी",
        "poori" to "पूरी", "poore" to "पूरे", "khali" to "खाली",
        "bhara" to "भरा", "halka" to "हल्का", "halki" to "हल्की",
        "halke" to "हल्के", "dusri" to "दूसरी", "dusre" to "दूसरे",
        "doosri" to "दूसरी", "doosre" to "दूसरे", "pehli" to "पहली",
        "teesra" to "तीसरा", "teesri" to "तीसरी", "chautha" to "चौथा",
        "jo" to "जो", "pta" to "पता", "pata" to "पता", "aayenge" to "आएंगे",
        "jaayenge" to "जाएंगे", "jayenge" to "जाएंगे", "karenge" to "करेंगे",
        "krenge" to "करेंगे", "hongi" to "होंगी", "rahenge" to "रहेंगे",
        "rhenge" to "रहेंगे", "milenge" to "मिलेंगे", "bolenge" to "बोलेंगे",
        "sunenge" to "सुनेंगे", "dekhenge" to "देखेंगे", "likhenge" to "लिखेंगे",
        "padhenge" to "पढ़ेंगे", "samjhenge" to "समझेंगे", "bhejenge" to "भेजेंगे",
        "rakhenge" to "रखेंगे", "chalenge" to "चलेंगे", "rukenge" to "रुकेंगे",
        "khayenge" to "खाएंगे", "piyenge" to "पिएंगे", "soyenge" to "सोएंगे",
        "uthenge" to "उठेंगे", "baithenge" to "बैठेंगे", "khelenge" to "खेलेंगे",
        "denge" to "देंगे", "lenge" to "लेंगे", "sakte" to "सकते",
        "matlab" to "मतलब", "warna" to "वरना", "kiye" to "किये",
        "peeta" to "पीता", "peeti" to "पीती", "rehta" to "रहता",
        "rehti" to "रहती", "rehte" to "रहते", "banta" to "बनता",
        "banti" to "बनती", "arey" to "अरे", "doston" to "दोस्तों",
        "logon" to "लोगों", "sabko" to "सबको", "sabne" to "सबने",
        "sabse" to "सबसे", "kahi" to "कहीं", "kahin" to "कहीं",
        "jidhar" to "जिधर", "wahin" to "वहीं", "yahin" to "यहीं",
        "wahaan" to "वहाँ", "yahaan" to "यहाँ", "takreeban" to "तक़रीबन",
        "keval" to "केवल", "waala" to "वाला", "waali" to "वाली",
        "waale" to "वाले", "scene" to "सीन", "tension" to "टेंशन",
        "chala" to "चला", "dekho" to "देखो", "hui" to "हुई",
        "khela" to "खेला", "khelo" to "खेलो", "likho" to "लिखो",
        "padho" to "पढ़ो", "bhar" to "भर", "dikkat" to "दिक्कत",
        "kaha" to "कहा", "piyo" to "पियो",
    )
}
