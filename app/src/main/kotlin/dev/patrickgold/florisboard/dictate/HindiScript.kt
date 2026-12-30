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
 * Only Hindi is touched: an English dictation comes back exactly as it was, whatever the
 * setting says. Auto-detect counts as Hindi when the transcript actually carries Devanagari,
 * which is how a cloud provider answering Hindi under "detect" still gets the chosen script,
 * while an English answer under "detect" is left alone.
 *
 * The conversions are deliberately conservative. Roman output follows natural Hinglish spelling
 * (में → "me", करना → "karna"), not textbook transliteration. Devanagari output converts the
 * English words it knows and can sound out safely; a word it is not sure of — a name, an
 * acronym — stays in Latin rather than coming out as wrong Devanagari.
 */
object HindiScriptConverter {

    fun convert(text: String, language: String?, script: HindiScript): String {
        if (text.isEmpty() || script == HindiScript.MIXED) return text
        val base = language?.substringBefore('-')?.lowercase()
        val hindi = base == "hi" || (base == null || base == DictateLanguages.DETECT) &&
            text.any { it in 'ऀ'..'ॿ' }
        if (!hindi) return text
        return when (script) {
            HindiScript.ROMAN -> toRoman(text)
            HindiScript.DEVANAGARI -> toDevanagari(text)
            HindiScript.MIXED -> text
        }
    }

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
    private val DEVANAGARI_WORDS = mapOf(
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
        // Hinglish as a cloud provider may write it, back to Devanagari.
        "kal" to "कल", "aaj" to "आज", "abhi" to "अभी", "me" to "में", "mein" to "में",
        "hai" to "है", "hain" to "हैं", "nahi" to "नहीं", "jana" to "जाना",
        "jaana" to "जाना", "aana" to "आना", "karna" to "करना", "hona" to "होना",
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
    )
}
