/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.ime.nlp.latin

import dev.patrickgold.florisboard.dictate.HindiScriptConverter

/**
 * Hinglish — Hindi typed in Latin letters — as part of the English dictionary.
 *
 * The QWERTY subtype resolves to the English word list, and that list does not hold `kese`,
 * `skta`, `rha` or `nhi`. So those words never completed in the strip, and worse, they were
 * unknown words one edit away from common English ones: `kese` sat next to `case` with nothing
 * saying it was a word at all. The fix is not a second suggestion engine. The Hinglish list the
 * app already carries for script conversion and translation
 * ([HindiScriptConverter.hinglishWords], ~1,200 spellings including the chat short forms) is
 * merged into the English word data at load, at frequencies chosen against the bands the strip
 * already ranks by:
 *
 *  - [CORE_FREQ] for the chat short forms and the function words every Hinglish sentence uses.
 *    208 is what it takes for `skta` to reach the eight-candidate strip behind `skin`, `skills`,
 *    `sky`, `skill`, `skip`, `ski` and `skilled` — at 205 it was ninth and invisible. It stays
 *    below the personal-dictionary band (212), so a word the user added by hand still leads.
 *  - [COMMON_FREQ] for the everyday vocabulary, around the dictionary's 85th percentile.
 *  - [REST_FREQ] for the remainder, still above the silent-autocorrect floor (170) so a Hinglish
 *    word is a real word to the corrector, but below the words everybody writes in English, so an
 *    English typo keeps fixing to the English word (`teh` → `the`, never to a Hinglish neighbour).
 *
 * A word English already holds keeps whichever frequency is higher: `me`, `to`, `main` and `par`
 * are English first and stay exactly where they were, while `kal`, `hai` and `sab` — in the
 * English list only as rarities — rise to where Hinglish actually uses them.
 *
 * Merging at the word-data layer, rather than bolting a Hinglish branch onto the strip, is what
 * makes every consumer agree: prefix completion, known-word protection from autocorrect, the
 * spell checker, glide typing and next-word context all read the same map, so `kese` is a word
 * everywhere or nowhere. The Hindi (Devanagari) subtype is untouched — this only ever merges
 * into the English data, which is the dictionary QWERTY typing resolves to.
 */
object HinglishWords {

    /** Chat short forms and function words: `kese`, `skta`, `rha`, `nhi`, `hai`, `karna`. */
    const val CORE_FREQ = 208

    /** Everyday Hinglish vocabulary: `ghar`, `dost`, `baat`, `samajh`, `jaldi`. */
    const val COMMON_FREQ = 198

    /** The rest of the list. Above the autocorrect floor, below common English. */
    const val REST_FREQ = 185

    /** Every Hinglish spelling the keyboard knows, lowercase. */
    val words: Set<String>
        get() = HindiScriptConverter.hinglishWords

    fun isHinglish(word: String): Boolean = word.lowercase() in words

    /**
     * The frequency [word] counts as in the merged dictionary, or null when it is not Hinglish.
     * Pure, so the balance against English can be pinned in a test rather than argued about.
     */
    fun frequencyOf(word: String): Int? {
        val lower = word.lowercase()
        return when (lower) {
            in CORE -> CORE_FREQ
            in COMMON -> COMMON_FREQ
            in words -> REST_FREQ
            else -> null
        }
    }

    /**
     * [english] with the Hinglish list merged in. A spelling both lists hold keeps the higher
     * frequency, so no English word ever drops and no Hinglish word is buried as a rarity.
     */
    fun mergedInto(english: Map<String, Int>): Map<String, Int> {
        if (english.isEmpty()) return english
        // Insertion order is load-bearing: the ranked walk sorts by frequency alone and is
        // stable, so ties keep this order — English first, then Hinglish in list order, which
        // is what puts `skta` ahead of `skte` and `kese` ahead of `kesa` at the same band.
        val merged = LinkedHashMap<String, Int>(english.size + words.size)
        merged.putAll(english)
        for (word in words) {
            val freq = frequencyOf(word) ?: continue
            val existing = merged[word]
            if (existing == null || freq > existing) merged[word] = freq
        }
        return merged
    }

    /**
     * Likely next words after [previousWord] in a Hinglish sentence, best first — the pairs the
     * English bigram table cannot know (`jana hai`, `kal meeting`, `kya matlab`). A small
     * hand-written table on purpose: these are offers in the strip, never auto-committed, and a
     * learned pair from the user's own writing still outranks every one of them.
     */
    fun continuationsAfter(previousWord: String): List<String> =
        PAIRS[previousWord.lowercase()].orEmpty()

    // The words a Hinglish sentence is built from, plus the vowel-dropped chat spellings.
    // Every entry must exist in HindiScriptConverter's list — a test holds that line, because a
    // core word missing from the list would silently never complete.
    private val CORE = setOf(
        // Chat short forms.
        "kese", "kesa", "kesi", "skta", "skte", "skti", "rha", "rhi", "rhe",
        "nhi", "kyu", "yha", "vha", "wha", "jha", "kha", "kb", "kse", "kr",
        "krna", "krke", "krta", "krti", "krte", "kro", "mt", "sb", "bht",
        "btao", "smjh", "chlo", "ghr", "pta", "dst", "bhn", "ldka", "ldki",
        "thk", "shi", "glt", "glti", "bda", "bdi", "nya", "acha", "achha",
        "km", "saf", "grm", "dhup", "gav", "shehr", "dukan", "sbzi", "pese",
        "admi", "bcha", "kmra", "prana", "boht", "bhut", "thda", "jada",
        "jyada", "krenge", "rhenge", "hu", "hun", "e",
        // Function words and the verbs every sentence leans on.
        "hai", "hain", "nahi", "nahin", "karna", "jana", "jaana", "aana",
        "hona", "kya", "kyun", "kaise", "kahan", "kab", "kaun", "aur",
        "lekin", "kyunki", "kyonki", "isliye", "warna", "matlab", "bhi",
        "toh", "hi", "na", "naa", "mat", "kar", "ho", "tha", "thi",
        "raha", "rahi", "rahe", "gaya", "gayi", "gaye", "aaya", "aayi",
        "aaye", "kiya", "kiye", "diya", "liya", "hua", "hui", "hue",
        "kal", "aaj", "abhi", "ab", "phir", "pehle", "baad", "sab", "sabhi",
        "koi", "kuch", "kuchh", "har", "mein", "mujhe", "tumhe", "aapko",
        "mera", "meri", "mere", "tera", "teri", "uska", "uski", "iska",
        "iski", "ye", "yeh", "wo", "woh", "yah", "wah", "yahi", "yhi",
        "wahi", "chahiye", "sakta", "sakti", "sakte", "hoga", "hogi",
        "honge", "hota", "hoti", "hote", "main", "tum", "aap", "hum",
        "theek", "thik", "accha", "sahi", "galat", "bahut", "thoda",
        "zyada", "kam", "bilkul", "zaroor", "shayad", "bas", "sirf",
        "haan", "han", "arre", "arey", "yaar", "ji", "wala", "wali", "wale",
        "vala", "vali", "vale", "waala", "waali", "waale", "karke",
        "karta", "karti", "karte", "jata", "jati", "jate", "aata", "aati",
        "aate", "rehta", "rehti", "rehte", "banta", "banti", "samajh",
        "samjha", "samjhi", "samjhe", "pata", "bata", "batao", "bataya",
        "bhejo", "bheja", "bhej", "mila", "mili", "mile", "milna",
        "chalo", "chala", "chali", "jao", "aao", "rakho", "rakha",
        "dekho", "dekha", "suno", "suna", "bolo", "bola", "likho",
        "likha", "padho", "padha", "khelo", "khela",
    )

    // Everyday vocabulary that should surface readily without outranking common English.
    private val COMMON = setOf(
        "ghar", "kaam", "naam", "baat", "saath", "sath", "dost", "bhai",
        "behen", "maa", "papa", "beta", "beti", "ladka", "ladki", "ladke",
        "aadmi", "aurat", "bachcha", "baccha", "bacha", "paani", "pani",
        "khana", "chai", "roti", "sabzi", "daal", "chawal", "paisa",
        "paise", "rupaye", "bazaar", "bazar", "dukaan", "subah", "shaam",
        "raat", "din", "jaldi", "der", "roz", "hamesha", "kabhi", "parso",
        "aajkal", "ajkal", "idhar", "udhar", "kidhar", "jidhar", "jahan",
        "wahan", "yahan", "yahaan", "wahaan", "yahin", "wahin", "kahi",
        "kahin", "bahar", "andar", "upar", "neeche", "aage", "peeche",
        "paas", "door", "bina", "liye", "par", "per", "bhaiya", "didi",
        "chacha", "mama", "mami", "nana", "nani", "dada", "dadi", "bua",
        "mausi", "shaadi", "shadi", "khel", "khelna", "gaana", "gana",
        "bolna", "sunna", "dekhna", "likhna", "padhna", "samajhna",
        "sochna", "socha", "maana", "mana", "band", "bandh", "ruko",
        "ruk", "utho", "baitho", "soya", "soyi", "jaga", "neend",
        "bhook", "bhookh", "pyaas", "pyas", "thak", "thaka", "thaki",
        "bimaar", "bimar", "dard", "bukhar", "dawai", "dava", "ilaaj",
        "ilaj", "sehat", "mushkil", "aasan", "asan", "asli", "nakli",
        "sach", "sachcha", "jhooth", "jhootha", "jhoot", "galti",
        "bhool", "bhoola", "yaad", "yad", "khushi", "khush", "dukhi",
        "dukh", "gussa", "pyaar", "pyar", "mohabbat", "nafrat",
        "zindagi", "zindgi", "duniya", "dunia", "log", "logon", "insaan",
        "insan", "gaon", "ganv", "sheher", "shahar", "doston", "sabko",
        "sabne", "sabse", "kisko", "kiske", "kisne", "kisi", "dusra",
        "doosra", "pehla", "akela", "rishta", "byah", "khol", "kholo",
        "thehro", "taakat", "takat", "kamzor", "majboot", "jeena",
        "marna", "maut", "buddha", "budha", "jawan", "jawaan",
        "ladkiyaan", "ladkiyan", "peeta", "peeti", "scene", "tension",
        "lagbhag", "takreeban", "keval", "adhik", "tez", "dhire",
        "kathin", "saaf", "ganda", "gandi", "gande", "sundar", "sundr",
        "garam", "thanda", "thandi", "thande", "garmi", "garami",
        "sardi", "baarish", "barish", "barsaat", "dhoop", "hawa", "hava",
        "aag", "aasmaan", "aasman", "mitti", "pathar", "patthar",
        "lakdi", "kamra", "dhyaan", "dhyan", "khayal", "parwah",
        "fikar", "fikr", "chinta", "ek", "teen", "chaar", "paanch",
        "chhe", "saat", "aath", "nau", "bees", "tees", "chalis",
        "pachas", "sau", "hazaar", "hazar", "lakh", "karod", "aadha",
        "aadhi", "aadhe", "pura", "poora", "puri", "poori", "poore",
        "khali", "bhara", "halka", "halki", "halke", "dusri", "dusre",
        "doosri", "doosre", "pehli", "teesra", "teesri", "chautha",
        "jo", "aayenge", "jaayenge", "jayenge", "karenge", "hongi",
        "rahenge", "milenge", "bolenge", "sunenge", "dekhenge",
        "likhenge", "padhenge", "samjhenge", "bhejenge", "rakhenge",
        "chalenge", "rukenge", "khayenge", "piyenge", "soyenge",
        "uthenge", "baithenge", "khelenge", "denge", "lenge", "dikhega",
        "dikh", "dkho", "btana", "batana", "smjho", "samjho", "smjhaya",
        "samjhaya", "sunao", "sunaao", "padh", "rakh", "mil", "bade",
        "badi", "chota", "choti", "chote", "chhota", "chhoti", "chhote",
        "naya", "nayi", "naye", "purana", "purani", "purane", "bura",
        "buri", "bure", "khoobsurat", "khubsurat",
    )

    // Next-word pairs. Keys are the previous word as typed (folded lowercase); values are the
    // continuations in the order they should reach the strip. English nouns that live inside
    // Hinglish sentences (meeting, call, phone) are keys too — after them the Hinglish
    // continuation is the useful offer, and the English table still fills the rest of the strip.
    private val PAIRS: Map<String, List<String>> = mapOf(
        "kal" to listOf("meeting", "jana", "aana", "subah", "shaam", "baat"),
        "aaj" to listOf("hai", "nahi", "abhi", "subah", "shaam", "raat", "meeting"),
        "parso" to listOf("jana", "aana", "meeting", "hai"),
        "jana" to listOf("hai", "hoga", "padega", "chahiye"),
        "jaana" to listOf("hai", "hoga", "padega"),
        "aana" to listOf("hai", "hoga", "padega", "chahiye"),
        "karna" to listOf("hai", "hoga", "padega", "chahiye"),
        "krna" to listOf("hai", "hoga", "padega"),
        "hona" to listOf("hai", "chahiye", "tha"),
        "hai" to listOf("kya", "na", "toh", "bhi", "nahi"),
        "h" to listOf("kya", "na", "toh", "bhi"),
        "nahi" to listOf("hai", "hoga", "pata", "samjha", "karna", "jana"),
        "nhi" to listOf("hai", "hoga", "pata", "samjha", "karna"),
        "kya" to listOf("hai", "hua", "matlab", "baat", "karna", "scene"),
        "matlab" to listOf("hai", "kya", "samjha", "nahi"),
        "kaise" to listOf("hai", "ho", "hoga", "karna"),
        "kese" to listOf("hai", "ho", "hoga", "karna"),
        "kyu" to listOf("nahi", "hai", "hua", "gaya"),
        "kyun" to listOf("nahi", "hai", "hua", "gaya"),
        "kab" to listOf("hai", "aayega", "hoga", "jana"),
        "kahan" to listOf("hai", "ho", "jana", "gaya"),
        "yha" to listOf("hai", "aa", "aao", "par", "mein"),
        "yahan" to listOf("hai", "aa", "aao", "par", "mein"),
        "vha" to listOf("hai", "jana", "par", "mein"),
        "wahan" to listOf("hai", "jana", "par", "mein"),
        "bhai" to listOf("sun", "dekh", "bata", "kya", "kaise"),
        "dost" to listOf("hai", "mera", "ke", "ko"),
        "ghar" to listOf("jana", "aa", "par", "mein", "hai"),
        "kaam" to listOf("hai", "karna", "ho", "gaya", "kya"),
        "baat" to listOf("hai", "karna", "sun", "bata", "kya"),
        "abhi" to listOf("aata", "aati", "karna", "jana", "nahi", "hai"),
        "phir" to listOf("kya", "kab", "milte", "baat", "aana"),
        "theek" to listOf("hai", "tha", "hoga"),
        "thik" to listOf("hai", "tha", "hoga"),
        "accha" to listOf("hai", "tha", "laga", "sun"),
        "acha" to listOf("hai", "tha", "laga", "sun"),
        "bahut" to listOf("accha", "bura", "zyada", "kam", "der", "mushkil"),
        "bht" to listOf("accha", "zyada", "kam", "der"),
        "thoda" to listOf("aur", "kam", "zyada", "ruk"),
        "samajh" to listOf("gaya", "gayi", "aaya", "nahi", "mein"),
        "smjh" to listOf("gaya", "aaya", "nhi"),
        "pata" to listOf("hai", "nahi", "chala", "karo"),
        "pta" to listOf("hai", "nhi", "chala"),
        "chahiye" to listOf("kya", "bas", "abhi"),
        "hoga" to listOf("kya", "nahi", "kal", "abhi"),
        "hota" to listOf("hai", "tha", "nahi"),
        "raha" to listOf("hai", "tha"),
        "rha" to listOf("hai", "tha"),
        "rahi" to listOf("hai", "thi"),
        "rhi" to listOf("hai", "thi"),
        "gaya" to listOf("tha", "kya", "hai"),
        "aaya" to listOf("tha", "kya", "hai"),
        "sb" to listOf("theek", "hai", "log", "kuch"),
        "sab" to listOf("theek", "hai", "log", "kuch"),
        "kr" to listOf("do", "diya", "lena", "dena", "rha"),
        "mt" to listOf("kar", "karo", "jana", "bhej", "bol"),
        "mat" to listOf("kar", "karo", "jana", "bhej", "bol"),
        "bhi" to listOf("hai", "nahi", "karna", "jana"),
        "toh" to listOf("hai", "kya", "phir", "ab"),
        "aur" to listOf("kya", "bata", "sun", "ek", "bhi"),
        "lekin" to listOf("kya", "abhi", "nahi", "phir"),
        "kyunki" to listOf("wo", "ye", "abhi", "kal"),
        "isliye" to listOf("bola", "kaha", "nahi", "abhi"),
        "warna" to listOf("dikkat", "problem", "nahi", "late"),
        "mujhe" to listOf("chahiye", "bata", "batao", "nahi", "pata", "samajh"),
        "tumhe" to listOf("chahiye", "pata", "bata"),
        "aapko" to listOf("chahiye", "pata", "bata"),
        "mera" to listOf("hai", "tha", "kaam", "ghar", "dost", "bhai", "naam", "phone"),
        "meri" to listOf("hai", "baat", "thi"),
        "uska" to listOf("hai", "kaam", "ghar", "naam"),
        "ye" to listOf("hai", "kya", "wala", "wali", "toh", "bhi", "nahi"),
        "wo" to listOf("hai", "wala", "wali", "toh", "bhi", "nahi", "gaya"),
        "woh" to listOf("hai", "wala", "wali", "toh", "bhi", "nahi"),
        "log" to listOf("kya", "hai", "bhi"),
        "subah" to listOf("uthna", "jana", "aana", "jaldi", "se"),
        "shaam" to listOf("ko", "tak", "mein", "aana"),
        "raat" to listOf("ko", "bhar", "mein", "ho"),
        "jaldi" to listOf("aa", "aao", "kar", "karo", "chalo", "hai"),
        "der" to listOf("ho", "hai", "se", "tak"),
        "khana" to listOf("khaya", "hai", "kha", "bana"),
        "chai" to listOf("pi", "piyo", "bana", "hai"),
        "paise" to listOf("hai", "nahi", "chahiye", "do", "bhejo"),
        "pese" to listOf("hai", "nhi", "chahiye", "bhejo"),
        "meeting" to listOf("hai", "mein", "kal", "aaj", "ke"),
        "call" to listOf("kar", "karo", "karna", "hai", "aaya"),
        "phone" to listOf("kar", "karo", "hai", "par", "mein"),
        "office" to listOf("jana", "mein", "hai", "kal", "aaj"),
        "school" to listOf("jana", "mein", "hai", "kal"),
        "time" to listOf("hai", "nahi", "par", "ho", "gaya"),
        "scene" to listOf("hai", "kya", "bana"),
        "tension" to listOf("hai", "nahi", "mat", "mt"),
    )
}
