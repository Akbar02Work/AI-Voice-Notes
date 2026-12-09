package com.example.voicenotes.ai

import java.util.Locale

/**
 * Some ASR models (e.g. the English GigaSpeech zipformer) emit text in ALL CAPS.
 * Shouting text is hard to read and leaks into LLM titles, so it is turned into
 * sentence case. Mixed-case text is returned untouched.
 */
internal object TranscriptCase {
    private val englishPronounI = Regex("""\bi\b(?=$|[\s'’.,!?;:])""")
    private val sentenceStart = Regex("""([.!?]\s+)(\p{Ll})""")

    // Unambiguous English proper nouns that caps-only ASR output loses ("may"/"march" are verbs too).
    private val englishCalendarWords = Regex(
        """\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday|january|february|april|june|july|""" +
            """august|september|october|november|december)\b"""
    )

    fun isAllCaps(text: String): Boolean {
        var upper = 0
        for (ch in text) {
            if (ch.isLowerCase()) return false
            if (ch.isUpperCase()) upper++
        }
        return upper >= MIN_UPPERCASE_LETTERS
    }

    fun normalize(text: String): String {
        if (!isAllCaps(text)) return text
        val lower = text.lowercase(Locale.ROOT)
        val withPronoun = englishCalendarWords
            .replace(englishPronounI.replace(lower, "I")) { it.value.replaceFirstChar { c -> c.titlecase(Locale.ROOT) } }
        val sentences = sentenceStart.replace(withPronoun) { it.groupValues[1] + it.groupValues[2].uppercase(Locale.ROOT) }
        val firstLetter = sentences.indexOfFirst(Char::isLetter)
        if (firstLetter < 0) return sentences
        return sentences.substring(0, firstLetter) +
            sentences[firstLetter].titlecase(Locale.ROOT) +
            sentences.substring(firstLetter + 1)
    }

    fun normalize(summary: AiSummary): AiSummary =
        summary.copy(title = normalize(summary.title), summary = normalize(summary.summary))

    private const val MIN_UPPERCASE_LETTERS = 4
}
