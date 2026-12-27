package com.example.voicenotes.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmSegmenterTest {
    @Test
    fun nearSilenceDoesNotDiscardQuietSpeechAfterAPause() {
        val pcm = FloatArray(16_000) { if (it % 50 == 0) 9f / 32768 else 0f }
        assertTrue(isNearSilence(pcm, 16_000))
        for (i in 14_000 until 15_000) pcm[i] = if (i % 2 == 0) 0.001f else -0.001f
        assertTrue(!isNearSilence(pcm, 16_000))
    }


    @Test
    fun `long audio is cut at the pause, segments stay bounded and no sample is lost`() {
        val rate = 1_000
        // 70 s of "speech" with one 300 ms pause at 22 s.
        val input = FloatArray(70 * rate) { i -> if (i in 22_000 until 22_300) 0f else if (i % 2 == 0) 0.5f else -0.5f }
        val segments = mutableListOf<FloatArray>()
        val segmenter = PcmSegmenter(minSeconds = 15, maxSeconds = 30) { pcm, sr ->
            assertEquals(rate, sr)
            segments.add(pcm)
        }
        // Feed in codec-sized chunks.
        input.toList().chunked(977).forEach { segmenter.append(it.toFloatArray(), rate) }
        segmenter.flush()

        assertTrue("first cut must land inside the pause", segments.first().size in 22_000..22_300)
        assertTrue("no segment may exceed 30 s", segments.all { it.size <= 30 * rate })
        assertArrayEquals(input, segments.reduce { acc, s -> acc + s }, 0f)
    }

    @Test
    fun `sample rate change ends the current segment`() {
        val seen = mutableListOf<Pair<Int, Int>>()
        val segmenter = PcmSegmenter { pcm, sr -> seen.add(pcm.size to sr) }
        repeat(5) { segmenter.append(FloatArray(1024) { 0.1f }, 8_000) }
        segmenter.append(FloatArray(2048) { 0.2f }, 16_000)
        segmenter.flush()

        assertEquals(listOf(5120 to 8_000, 2048 to 16_000), seen)
    }
}
