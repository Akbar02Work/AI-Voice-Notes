package com.example.voicenotes.ai

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalTextProcessor @Inject constructor() {

    fun summarize(source: String): AiSummary {
        val text = normalizeWhitespace(source)
        if (text.isEmpty()) throw LocalInferenceException("Cannot summarize an empty transcript")
        val units = splitIntoUnits(text)
        val title = createTitle(text, units[0])
        val summary = if (text.length <= SHORT_TEXT_LIMIT) text else selectSummaryUnits(units).joinToString(" ").trim()
        return AiSummary(title, summary.ifBlank { text.take(SUMMARY_FALLBACK_LIMIT).trim() })
    }

    private fun normalizeWhitespace(source: String): String {
        var start = 0; var end = source.length
        while (start < end && source[start].isWhitespace()) start++
        while (end > start && source[end - 1].isWhitespace()) end--
        if (start == end) return ""
        val sb = StringBuilder(end - start)
        var inWs = false
        for (i in start until end) {
            val ch = source[i]
            if (ch.isWhitespace()) { if (!inWs) { sb.append(' '); inWs = true } }
            else { sb.append(ch); inWs = false }
        }
        return sb.toString()
    }

    internal fun createTitle(text: String, firstUnit: String, maxWords: Int = TITLE_WORDS): String {
        val words = collectTitleWords(firstUnit, true, maxWords).ifEmpty { collectTitleWords(text, false, maxWords) }
        val raw = if (words.isEmpty()) text.take(TITLE_MAX_CHARS).trim().ifBlank { "Voice note" } else words.joinToString(" ")
        val normalizedCase = if (TranscriptCase.isAllCaps(raw)) raw.lowercase() else raw
        return normalizedCase.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            .take(TITLE_MAX_CHARS).trimEnd(' ').ifBlank { "Voice note" }
    }

    private fun collectTitleWords(input: String, skipFillers: Boolean, maxWords: Int): List<String> {
        val out = ArrayList<String>(maxWords)
        forEachWord(input) { word ->
            if (!skipFillers || word.lowercase() !in FILLER_WORDS) {
                out.add(word)
                if (out.size == maxWords) return out
            }
        }
        return out
    }

    internal fun splitIntoUnits(text: String): List<String> {
        val sentences = ArrayList<String>()
        var start = 0; var i = 0; val len = text.length
        while (i < len) {
            if (text[i] in ".!?…" && i + 1 < len && text[i + 1].isWhitespace()) {
                text.substring(start, i + 1).trim().takeIf(String::isNotEmpty)?.let(sentences::add)
                var next = i + 2
                while (next < len && text[next].isWhitespace()) next++
                start = next; i = next
            } else i++
        }
        if (start < len) text.substring(start).trim().takeIf(String::isNotEmpty)?.let(sentences::add)
        if (sentences.size > 1) return sentences

        val chunks = ArrayList<String>()
        var chunkStart = -1; var words = 0; var inWord = false; var needsNorm = false
        for (idx in 0 until len) {
            val ch = text[idx]
            if (ch.isWhitespace()) {
                if (ch != ' ' || !inWord) needsNorm = true
                if (inWord) {
                    inWord = false
                    if (++words == UNIT_WORDS) {
                        val raw = text.substring(chunkStart, idx)
                        chunks.add(if (needsNorm) normalizeWhitespace(raw) else raw)
                        chunkStart = -1; words = 0; needsNorm = false
                    }
                }
            } else {
                if (chunkStart < 0) chunkStart = idx
                inWord = true
            }
        }
        if (chunks.isEmpty()) return listOf(text)
        if (chunkStart >= 0 && chunkStart < len) {
            val tail = text.substring(chunkStart)
            (if (needsNorm) normalizeWhitespace(tail) else tail.trim()).takeIf(String::isNotEmpty)?.let(chunks::add)
        }
        return chunks
    }

    private fun selectSummaryUnits(units: List<String>): List<String> {
        val n = units.size
        if (n <= SUMMARY_UNITS) return units
        val unitTokens = Array<HashSet<String>>(n) { HashSet(8) }
        val hasDigit = BooleanArray(n)
        val hasAction = BooleanArray(n)
        val frequencies = HashMap<String, Int>(n * 4)

        for (i in 0 until n) {
            val tokens = unitTokens[i]
            forEachWord(units[i]) { word ->
                if (!hasDigit[i] && word.any(Char::isDigit)) hasDigit[i] = true
                if (word.length > 2) {
                    val lower = word.lowercase()
                    if (lower !in STOP_WORDS && tokens.add(lower)) {
                        frequencies[lower] = (frequencies[lower] ?: 0) + 1
                        if (!hasAction[i] && lower in ACTION_WORDS) hasAction[i] = true
                    }
                }
            }
        }
        val invMax = 1.0 / (frequencies.values.maxOrNull()?.coerceAtLeast(1) ?: 1)
        val scores = DoubleArray(n) { i ->
            val tokens = unitTokens[i]
            var freqSum = 0.0
            for (t in tokens) freqSum += (frequencies[t] ?: 0) * invMax
            (if (tokens.isEmpty()) 0.0 else freqSum / tokens.size) +
                (if (i == 0) 0.25 else 0.0) +
                (if (hasDigit[i]) 0.15 else 0.0) +
                (if (hasAction[i]) 0.20 else 0.0)
        }
        val selected = IntArray(SUMMARY_UNITS)
        var count = 0
        for (cand in units.indices.sortedByDescending { scores[it] }) {
            val candTokens = unitTokens[cand]
            var dup = false
            for (s in 0 until count) if (jaccard(candTokens, unitTokens[selected[s]]) >= MAX_SIMILARITY) { dup = true; break }
            if (!dup) { selected[count++] = cand; if (count == SUMMARY_UNITS) break }
        }
        selected.sort(0, count)
        return List(count) { units[selected[it]] }
    }

    private inline fun forEachWord(text: String, action: (String) -> Unit) {
        var start = -1
        for (i in text.indices) {
            val ch = text[i]
            val isWordChar = ch.isLetterOrDigit() || (
                start >= 0 &&
                    (ch == '\'' || ch == '’' || ch == '-') &&
                    i + 1 < text.length &&
                    text[i + 1].isLetterOrDigit()
                )
            if (isWordChar) { if (start < 0) start = i }
            else if (start >= 0) { action(text.substring(start, i)); start = -1 }
        }
        if (start >= 0) action(text.substring(start))
    }

    private fun jaccard(first: Set<String>, second: Set<String>): Double {
        if (first.isEmpty() || second.isEmpty()) return 0.0
        val (small, large) = if (first.size <= second.size) first to second else second to first
        var hit = 0
        for (t in small) if (t in large) hit++
        return hit.toDouble() / (first.size + second.size - hit)
    }

    private companion object {
        const val TITLE_WORDS = 9; const val TITLE_MAX_CHARS = 60; const val SHORT_TEXT_LIMIT = 300
        const val SUMMARY_FALLBACK_LIMIT = 700; const val UNIT_WORDS = 24; const val SUMMARY_UNITS = 3
        const val MAX_SIMILARITY = 0.65
        val FILLER_WORDS = setOf("ну", "вот", "короче", "значит", "как", "бы", "um", "uh", "well", "like")
        val STOP_WORDS = setOf(
            "это", "как", "что", "для", "или", "она", "они", "его", "еще", "уже", "был", "была", "были", "есть",
            "так", "там", "тут", "вот", "при", "про", "под", "над", "the", "and", "that", "this", "with", "from",
            "have", "has", "was", "were", "are", "but", "not", "you", "your", "for", "about"
        )
        val ACTION_WORDS = setOf(
            "нужно", "надо", "сделать", "купить", "проверить", "обсудить", "идея", "важно",
            "must", "need", "todo", "buy", "check", "discuss", "idea", "important"
        )
    }
}
