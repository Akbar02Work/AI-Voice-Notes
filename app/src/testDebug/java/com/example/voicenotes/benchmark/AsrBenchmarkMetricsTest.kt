package com.example.voicenotes.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AsrBenchmarkMetricsTest {
    @Test
    fun `word error rate ignores case and punctuation`() {
        assertEquals(0.0, wer("Hello, isn’t it?", "hello isn't it")!!, 0.0)
    }

    @Test
    fun `word error rate counts substitutions deletions and insertions`() {
        assertEquals(3.0 / 5.0, wer("a red bird flew away", "a blue bird quickly flew")!!, 0.0)
        assertEquals(2.0, wer("hello", "well hello there")!!, 0.0)
        assertEquals(1.0, wer("hello", "")!!, 0.0)
        assertNull(wer("", "hello"))
    }

    private fun wer(reference: String, transcript: String) =
        wordErrorRate(transcriptWords(reference), transcriptWords(transcript))
}
