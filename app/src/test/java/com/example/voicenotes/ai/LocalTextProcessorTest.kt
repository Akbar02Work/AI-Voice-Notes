package com.example.voicenotes.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTextProcessorTest {
    private val processor = LocalTextProcessor()

    @Test
    fun `short transcript with more than 3 sentences stays verbatim in summary`() {
        val source = "First short note. Second quick point. Third reminder. Fourth final check."
        assertTrue(source.length <= 300)
        assertEquals(source, processor.summarize(source).summary)
    }

    @Test
    fun `title skips filler, preserves contractions, normalizes all-caps, and handles non-word input`() {
        val fillerTitle = processor.summarize("ну вот короче нужно проверить очень длинную запись перед выпуском приложения").title
        assertTrue(fillerTitle.startsWith("Нужно проверить"))
        assertTrue(fillerTitle.length <= 60)

        assertEquals("It's a test recording", processor.summarize("It's a test recording.").title)
        assertEquals("It's a test recording because", processor.summarize("IT'S A TEST RECORDING BECAUSE").title)
        assertEquals("Что-то важное по релизу", processor.summarize("что-то важное по релизу").title)

        for (nonWord in listOf("!!!", "--- ... ???", "🎤🎶", "   ...   ")) {
            val result = processor.summarize(nonWord)
            assertTrue("Title must be non-blank for '$nonWord'", result.title.isNotBlank())
            assertTrue("Title must stay <= 60 chars", result.title.length <= 60)
            assertTrue("Summary must be non-blank for '$nonWord'", result.summary.isNotBlank())
        }
    }

    @Test
    fun `long summary scores digit-action additively, deduplicates repeats, and preserves tie order`() {
        // Additive +0.15 digit + 0.20 action scoring must outrank action-only sentence
        val lead = "Neutral opening remark without numbers or actions."
        val digitAndAction = "Нужно проверить 10 задач по релизу."
        val actionOnly = "Нужно проверить задачи по релизу."
        val extras = listOf(
            "Погода сегодня спокойная и ясная над городом.",
            "Деревья в парке тихо шелестят на ветру.",
            "Река медленно течет вдоль каменной набережной.",
            "Птицы пролетают высоко над старыми крышами."
        )
        val rankedSource = (listOf(lead, extras[0], actionOnly, digitAndAction) + extras.drop(1)).joinToString(" ")
        val rankedSummary = processor.summarize(rankedSource).summary
        assertTrue("Digit + action sentence must outrank action-only sentence: $rankedSummary", rankedSummary.contains(digitAndAction))

        // Tied repeated sentences are deduplicated via Jaccard threshold and keep original order (capped at 3)
        val distinct = listOf(
            "Magnolia flowers bloom beneath the sheltered hillside.",
            "Juniper berries ripen beside the winding mountain trail.",
            "Lavender fragrance drifts across the sunny courtyard.",
            "Cypress branches lean toward the quiet riverbank.",
            "Bamboo leaves rustle above the shaded garden wall."
        )
        val repeated = distinct.flatMap { s -> listOf(s, s, s) }.joinToString(" ")
        assertEquals(distinct.take(3).joinToString(" "), processor.summarize(repeated).summary)
    }
}
