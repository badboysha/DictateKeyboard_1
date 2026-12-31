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

import java.text.Normalizer

/**
 * Text preparation for the offline models, where most avoidable mistakes are made before the
 * model ever sees the text.
 *
 * The Bergamot models are sentence models: trained on single sentences, decoded greedily
 * (student models gain nothing from a wider beam — that is how Mozilla ships and evaluates
 * them). Feeding one a whole paragraph, an ALL-CAPS shout, a URL or an emoji asks it to do
 * work it was never trained for, and it answers by dropping or mangling pieces. So the text
 * is cut here into the pieces the model is good at:
 *
 * - one sentence at a time (abbreviations, initials and decimals are not sentence ends),
 * - a very long sentence without punctuation is cut at a comma/semicolon near its middle,
 *   so nothing runs into the decoder's length limit and gets truncated,
 * - URLs, e-mail addresses, @mentions, code-like tokens and emoji never reach the model —
 *   they pass through exactly as typed,
 * - an ALL-CAPS sentence is sent in sentence case and the answer is shouted back,
 * - spacing the model stumbles on ("hello,world", "end.Start", doubled spaces, zero-width
 *   characters, non-breaking spaces) is tidied first, and the answer's spacing before
 *   punctuation and inside contractions is tidied after.
 *
 * Line breaks stay exactly where the user put them, as before.
 */
object TranslationText {

    /** One piece of the input: [translate] pieces go to the engine, the rest pass through. */
    data class Piece(val text: String, val translate: Boolean, val allCaps: Boolean = false)

    /** [text] cut into pieces; joining the verbatim pieces and the translations restores it. */
    fun pieces(text: String): List<Piece> {
        val out = mutableListOf<Piece>()
        val lines = text.split('\n')
        lines.forEachIndexed { index, line ->
            if (index > 0) out.add(Piece("\n", translate = false))
            out.addAll(linePieces(line))
        }
        return out
    }

    /** The engine's answer for [piece], cleaned and with its casing restored. */
    fun restore(piece: Piece, translated: String): String {
        var result = translated
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\s+([,.!?;:।…%])"""), "$1")
            .replace(Regex("""(\w)\s+'(s|t|re|ve|ll|d|m)\b"""), "$1'$2")
            .replace(Regex("""\b(do|does|did|is|are|was|were|has|have|had|can|could|would|should|wo|ca)\s+n't\b"""), "$1n't")
            .trim()
        if (piece.allCaps) return result.uppercase()
        val sourceFirst = piece.text.firstOrNull { it.isLetter() }
        val resultFirst = result.firstOrNull { it.isLetter() }
        if (sourceFirst != null && sourceFirst.isUpperCase() &&
            resultFirst != null && resultFirst.isLowerCase()
        ) {
            val at = result.indexOf(resultFirst)
            result = result.substring(0, at) + resultFirst.uppercaseChar() + result.substring(at + 1)
        }
        return result
    }

    private fun linePieces(line: String): List<Piece> {
        if (line.isBlank()) return listOf(Piece(line, translate = false))
        val out = mutableListOf<Piece>()
        var last = 0
        for (match in PROTECTED.findAll(line)) {
            if (match.range.first > last) out.addAll(sentencePieces(line.substring(last, match.range.first)))
            out.add(Piece(match.value, translate = false))
            last = match.range.last + 1
        }
        if (last < line.length) out.addAll(sentencePieces(line.substring(last)))
        return out
    }

    /** A stretch with nothing protected in it: tidied, then cut into sentences. */
    private fun sentencePieces(raw: String): List<Piece> {
        val text = tidy(raw)
        if (text.isBlank()) return listOf(Piece(raw, translate = false))
        val out = mutableListOf<Piece>()
        // Leading/trailing space of the stretch is the user's layout, kept verbatim.
        val lead = text.takeWhile { it == ' ' }
        val trail = text.takeLastWhile { it == ' ' }
        if (lead.isNotEmpty()) out.add(Piece(lead, translate = false))
        val sentences = splitSentences(text.trim())
        sentences.forEachIndexed { index, sentence ->
            if (index > 0) out.add(Piece(" ", translate = false))
            for (chunk in splitLong(sentence)) {
                if (chunk.isBlank()) continue
                if (out.lastOrNull()?.translate == true) out.add(Piece(" ", translate = false))
                out.add(chunkPiece(chunk))
            }
        }
        if (trail.isNotEmpty() && trail.length < text.length) out.add(Piece(trail, translate = false))
        return out
    }

    private fun chunkPiece(chunk: String): Piece {
        val letters = chunk.filter { it.isLetter() }
        val allCaps = letters.length >= 10 && letters.count { it.isUpperCase() } * 10 >= letters.length * 9
        if (!allCaps) return Piece(chunk, translate = true)
        // Sentence case for the model: a whole shouted sentence lowercases cleanly, and
        // the answer is shouted back in restore, acronyms included.
        val lowered = chunk.lowercase()
        val first = lowered.indexOfFirst { it.isLetter() }
        val cased = if (first >= 0) {
            lowered.substring(0, first) + lowered[first].uppercaseChar() + lowered.substring(first + 1)
        } else {
            lowered
        }
        return Piece(cased, translate = true, allCaps = true)
    }

    /** Spacing and invisible characters tidied; wording and punctuation untouched. */
    private fun tidy(text: String): String {
        var result = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace(Regex("""[\u200B-\u200D\uFEFF]"""), "")
            .replace('\u00A0', ' ')
            .replace(Regex("""[ \t]+"""), " ")
        // "hello,world" and "end.Start" read as one unknown word to the tokenizer.
        result = result.replace(Regex("""([,;:!?])(?=\p{L})"""), "$1 ")
        result = result.replace(Regex("""(\p{Ll}{2,}\.)(?=\p{Lu})"""), "$1 ")
        return result
    }

    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "approx", "dept",
        "fig", "no", "vol", "pp", "e.g", "i.e", "a.m", "p.m", "u.s", "u.k",
    )

    /** Sentences of [text]; a full stop after an abbreviation or an initial ends nothing. */
    private fun splitSentences(text: String): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c in ".!?।…") {
                // The run of end punctuation and any closing quote/bracket belongs to the sentence.
                var end = i + 1
                while (end < text.length && text[end] in ".!?।…\"'”’)]") end++
                val next = text.getOrNull(end)
                val after = text.getOrNull(end + 1)
                val boundary = when {
                    end >= text.length -> true
                    next != ' ' -> false
                    c == '.' && isAbbreviation(text, i) -> false
                    // A new sentence starts with a capital, a digit or an opening quote;
                    // a lowercase continuation is the same sentence breathing.
                    after != null && (after.isUpperCase() || after.isDigit() || after in "\"'“‘(") -> true
                    c in "!?।" -> true
                    else -> false
                }
                if (boundary) {
                    out.add(text.substring(start, end).trim())
                    start = end
                    while (start < text.length && text[start] == ' ') start++
                    i = start
                    continue
                }
                i = end
            } else {
                i++
            }
        }
        if (start < text.length) out.add(text.substring(start).trim())
        return out.filter { it.isNotEmpty() }
    }

    private fun isAbbreviation(text: String, dot: Int): Boolean {
        var start = dot
        while (start > 0 && (text[start - 1].isLetter() || text[start - 1] == '.')) start--
        val word = text.substring(start, dot).lowercase()
        // "Dr." and a lone initial "A." before a name end no sentence.
        return word in ABBREVIATIONS || word.length == 1
    }

    /**
     * A sentence longer than the decoder comfortably holds, cut at the comma/semicolon/dash
     * nearest its middle, recursively. Only very long sentences are cut: a fragment translates
     * worse than a sentence, but a truncated sentence loses its end entirely.
     */
    private fun splitLong(sentence: String): List<String> {
        if (sentence.length <= MAX_CHUNK_CHARS) return listOf(sentence)
        val middle = sentence.length / 2
        var best = -1
        for (i in sentence.indices) {
            if (sentence[i] in ",;:—–" && i in 40 until sentence.length - 40) {
                if (best < 0 || kotlin.math.abs(i - middle) < kotlin.math.abs(best - middle)) best = i
            }
        }
        if (best < 0) return listOf(sentence)
        val left = sentence.substring(0, best + 1).trim()
        val right = sentence.substring(best + 1).trim()
        return splitLong(left) + splitLong(right)
    }

    /** ~45 words: past this a sentence risks the decoder's 128-token break. */
    private const val MAX_CHUNK_CHARS = 260

    /**
     * What must come back exactly as typed: links, addresses, mentions, code-like tokens
     * (letters and digits mixed, as in an order id) and emoji. Plain numbers stay in their
     * sentence — the model copies them well and needs them for the grammar around them.
     */
    private val PROTECTED = Regex(
        """https?://\S+|www\.\S+""" +
            """|[\w.+-]+@[\w-]+(?:\.[\w-]+)+""" +
            """|(?<!\w)@[A-Za-z0-9_]{2,}""" +
            """|(?<!\w)(?=[A-Za-z0-9-]*\d)(?=[A-Za-z0-9-]*[A-Za-z])[A-Za-z0-9]+(?:-[A-Za-z0-9]+)+(?!\w)""" +
            """|[\uD83C-\uD83E][\uDC00-\uDFFF](?:\uFE0F|[\uD83C-\uD83E][\uDC00-\uDFFF]|\u200D[\uD83C-\uD83E][\uDC00-\uDFFF])*""" +
            """|[\u2600-\u27BF]\uFE0F?""",
    )
}

/**
 * Translates a text piece by piece ([TranslationText]), each piece only once.
 *
 * The translate bar asks again after every keystroke with the whole text while only the
 * sentence being typed has changed; pieces already translated are remembered, so a keystroke
 * costs one sentence's translation, not the paragraph's. The same batching serves the panel:
 * every sentence of the field goes to the engine in one call, and on a pivot route the
 * intermediate English is already sentence-clean for the second model.
 */
class ChunkTranslator(private val capacity: Int = DEFAULT_CAPACITY) {
    private val known = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > capacity
    }

    private var route: String? = null

    /**
     * [text] translated on [route] (any key naming the language pair and its models).
     * [engine] gets the pieces not translated before, in order and each once, and returns
     * their translations in the same order.
     */
    fun translate(route: String, text: String, engine: (List<String>) -> List<String>): String {
        if (route != this.route) {
            known.clear()
            this.route = route
        }
        val pieces = TranslationText.pieces(text)
        val wanted = pieces.filter { it.translate }.map { it.text }.distinct()
        val translations = HashMap<String, String>()
        for (piece in wanted) known[piece]?.let { translations[piece] = it }
        val missing = wanted.filter { it !in translations }
        if (missing.isNotEmpty()) {
            val translated = engine(missing)
            require(translated.size == missing.size) {
                "engine answered ${translated.size} of ${missing.size} pieces"
            }
            missing.zip(translated).forEach { (piece, translation) ->
                translations[piece] = translation
                known[piece] = translation
            }
        }
        return pieces.joinToString("") { piece ->
            if (!piece.translate) piece.text
            else TranslationText.restore(piece, translations.getValue(piece.text))
        }
    }

    private companion object {
        const val DEFAULT_CAPACITY = 128
    }
}
