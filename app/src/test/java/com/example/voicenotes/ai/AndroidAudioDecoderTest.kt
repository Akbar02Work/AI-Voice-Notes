package com.example.voicenotes.ai

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidAudioDecoderTest {

    private val decoder = AndroidAudioDecoder()

    @Test
    fun `input progress resets the timeout between two short stalls`() {
        val codec = mockk<MediaCodec>(relaxed = true)
        val extractor = mockk<MediaExtractor>()
        val input = ByteBuffer.allocate(16)
        var polls = 0
        every { codec.dequeueInputBuffer(any()) } answers {
            if (polls == 150) 0 else MediaCodec.INFO_TRY_AGAIN_LATER
        }
        every { codec.getInputBuffer(0) } returns input
        every { extractor.readSampleData(input, 0) } returns -1
        every { codec.dequeueOutputBuffer(any(), any()) } answers {
            if (++polls < 300) {
                MediaCodec.INFO_TRY_AGAIN_LATER
            } else {
                firstArg<MediaCodec.BufferInfo>().flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM
                0
            }
        }

        AndroidAudioDecoder().decodeTrack(extractor, codec, mockk()) { _, _ ->
            error("No audio was queued")
        }
    }

    @Test
    fun `decodePcm converts 8-bit 16-bit and float PCM across heap and direct buffers and ignores incomplete trailing bytes`() {
        for (direct in listOf(false, true)) {
            fun bufOf(bytes: ByteArray, offset: Int = 0, limit: Int = bytes.size): ByteBuffer =
                (if (direct) ByteBuffer.allocateDirect(bytes.size) else ByteBuffer.allocate(bytes.size))
                    .put(bytes)
                    .apply { position(offset); limit(limit) }

            // 16-bit stereo downmix with non-zero offset and 1 trailing incomplete byte
            val pcm16 = ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN)
                .put(0x7F.toByte()) // prefix junk before offset
                .putShort(16_384).putShort(0)       // frame 0 -> 0.25f
                .putShort(-16_384).putShort(0)      // frame 1 -> -0.25f
                .put(0x55.toByte())                 // trailing incomplete byte
                .put(0x11.toByte())                 // past limit
                .array()
            val b16 = bufOf(pcm16, offset = 1, limit = 10)
            assertArrayEquals("16-bit direct=$direct", floatArrayOf(0.25f, -0.25f), decoder.decodePcm(b16, 2, AudioFormat.ENCODING_PCM_16BIT), 0.0001f)
            assertEquals(9, b16.position())
            assertEquals(10, b16.limit())

            // 8-bit unsigned stereo (0 -> -1.0f, 128 -> 0.0f, 192 -> 0.5f) with 1 trailing unpaired channel sample
            val pcm8 = byteArrayOf(0, 128.toByte(), 192.toByte(), 128.toByte(), 255.toByte())
            val b8 = bufOf(pcm8)
            assertArrayEquals("8-bit direct=$direct", floatArrayOf(-0.5f, 0.25f), decoder.decodePcm(b8, 2, AudioFormat.ENCODING_PCM_8BIT), 0.0001f)
            assertEquals(5, b8.position())

            // 32-bit float mono with 2 trailing incomplete bytes
            val pcmFloat = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
                .putFloat(0.5f).putFloat(-0.75f).putShort(0).array()
            val bf = bufOf(pcmFloat)
            assertArrayEquals("float direct=$direct", floatArrayOf(0.5f, -0.75f), decoder.decodePcm(bf, 1, AudioFormat.ENCODING_PCM_FLOAT), 0.0001f)
            assertEquals(8, bf.position())
        }
    }

    @Test
    fun `decodePcm clamps out-of-range and infinite floats without producing NaN during downmix`() {
        val specials = floatArrayOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -100f, 100f, -1f, 0f, Float.NaN, 0.5f)
        for (direct in listOf(false, true)) {
            val buf = (if (direct) ByteBuffer.allocateDirect(specials.size * 4) else ByteBuffer.allocate(specials.size * 4))
                .order(ByteOrder.LITTLE_ENDIAN)
            specials.forEach(buf::putFloat)
            buf.flip()

            for (channels in listOf(1, 2, 4)) {
                val decoded = decoder.decodePcm(buf.duplicate(), channels, AudioFormat.ENCODING_PCM_FLOAT)
                if (channels == 2) assertEquals(0.25f, decoded.last(), 0.0001f)
                for (sample in decoded) {
                    assertFalse("PCM output must not be NaN (direct=$direct)", sample.isNaN())
                    assertFalse("PCM output must not be Inf (direct=$direct)", sample.isInfinite())
                    assertTrue("PCM output must be in [-1, 1], got $sample (direct=$direct)", sample in -1f..1f)
                }
            }
        }
    }

    @Test
    fun `decodeTrack reuses equal size chunks and emits only valid samples for the last chunk`() {
        val codec = mockk<MediaCodec>(relaxed = true)
        val format = mockk<MediaFormat>()
        every { format.containsKey(any()) } returns false
        every { codec.dequeueInputBuffer(0) } returns MediaCodec.INFO_TRY_AGAIN_LATER
        val output = ByteBuffer.allocateDirect(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(123).putShort(8192).putShort(16384)
            putShort(-8192).putShort(-16384).putShort(4096)
        }
        every { codec.getOutputBuffer(0) } returns output
        var index = 0
        every { codec.dequeueOutputBuffer(any(), any()) } answers {
            val info = firstArg<MediaCodec.BufferInfo>()
            info.offset = 2 + index * 4
            info.size = if (index == 2) 2 else 4
            info.flags = if (index == 2) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
            index++
            0
        }

        val segments = mutableListOf<FloatArray>()
        val segmenter = PcmSegmenter { samples, _ -> segments += samples }
        var first: FloatArray? = null
        decoder.decodeTrack(mockk(), codec, format) { samples, rate ->
            if (index == 1) first = samples
            if (index == 2) assertSame(first, samples)
            segmenter.append(samples, rate)
        }
        segmenter.flush()
        assertArrayEquals(floatArrayOf(0.25f, 0.5f, -0.25f, -0.5f, 0.125f), segments.single(), 0f)
    }

    @Test
    fun `decodeTrack applies output format changes resets stale buffer bounds and throws on interrupt`() {
        val extractor = mockk<MediaExtractor>()
        val codec = mockk<MediaCodec>()
        val inFmt = mockk<MediaFormat>()
        val outFmt = mockk<MediaFormat>()

        val inputBuf = ByteBuffer.allocate(16)
        val outBuf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(16_384); putShort(16_384)
            position(4); limit(4) // stale bounds prior to decodeTrack resetting offset/limit
        }
        every { codec.dequeueInputBuffer(any()) } returnsMany listOf(0, 0, -1)
        every { codec.getInputBuffer(0) } returns inputBuf
        every { extractor.readSampleData(inputBuf, 0) } returnsMany listOf(4, -1)
        every { extractor.sampleTime } returns 0L
        every { extractor.advance() } returns true
        every { codec.queueInputBuffer(any(), any(), any(), any(), any()) } just Runs

        var outCalls = 0
        every { codec.dequeueOutputBuffer(any(), any()) } answers {
            val info = firstArg<MediaCodec.BufferInfo>()
            when (outCalls++) {
                0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED
                1 -> {
                    info.offset = 0; info.size = 4; info.flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    0
                }
                else -> MediaCodec.INFO_TRY_AGAIN_LATER
            }
        }
        every { codec.outputFormat } returns outFmt
        every { outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) } returns true
        every { outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) } returns 44_100
        every { outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) } returns true
        every { outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) } returns 2
        every { outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING) } returns true
        every { outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) } returns AudioFormat.ENCODING_PCM_16BIT
        every { codec.getOutputBuffer(0) } returns outBuf
        every { codec.releaseOutputBuffer(0, false) } just Runs

        val chunks = mutableListOf<Pair<FloatArray, Int>>()
        decoder.decodeTrack(extractor, codec, inFmt) { samples, sr -> chunks += samples to sr }
        assertEquals(1, chunks.size)
        assertEquals(44_100, chunks[0].second)
        assertArrayEquals(floatArrayOf(0.5f), chunks[0].first, 0.001f)

        try {
            Thread.currentThread().interrupt()
            val err = runCatching { decoder.decodeTrack(extractor, codec, inFmt) { _, _ -> } }.exceptionOrNull()
            assertTrue("Expected LocalInferenceException on interrupt, got $err", err is LocalInferenceException)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `decodeTrack times out when the codec stalls before accepting input`() {
        val codec = mockk<MediaCodec>()
        every { codec.dequeueInputBuffer(0) } returns MediaCodec.INFO_TRY_AGAIN_LATER
        var polls = 0
        every { codec.dequeueOutputBuffer(any(), any()) } answers {
            check(++polls <= 500) { "Decoder never stopped polling" }
            MediaCodec.INFO_TRY_AGAIN_LATER
        }

        val error = runCatching {
            decoder.decodeTrack(mockk(), codec, mockk()) { _, _ -> error("No audio was queued") }
        }.exceptionOrNull()

        assertTrue("Expected a decoder timeout, got $error", error is LocalInferenceException)
    }

    @Test
    fun `decodeTrack rejects partial PCM when output never signals end of stream`() {
        val extractor = mockk<MediaExtractor>()
        val codec = mockk<MediaCodec>()
        val format = mockk<MediaFormat>()
        val input = ByteBuffer.allocate(16)
        every { codec.dequeueInputBuffer(0) } returns 0
        every { codec.getInputBuffer(0) } returns input
        every { extractor.readSampleData(input, 0) } returnsMany listOf(2, -1)
        every { extractor.sampleTime } returns 0L
        every { extractor.advance() } returns true
        every { codec.queueInputBuffer(any(), any(), any(), any(), any()) } just Runs
        every { format.containsKey(any()) } returns false
        every { codec.getOutputBuffer(0) } returns ByteBuffer.wrap(byteArrayOf(0, 64))
        every { codec.releaseOutputBuffer(0, false) } just Runs
        var polls = 0
        every { codec.dequeueOutputBuffer(any(), any()) } answers {
            if (polls++ == 0) {
                val info = firstArg<MediaCodec.BufferInfo>()
                info.offset = 0; info.size = 2; info.flags = 0
                0
            } else {
                MediaCodec.INFO_TRY_AGAIN_LATER
            }
        }

        val samples = mutableListOf<Float>()
        val error = runCatching {
            decoder.decodeTrack(extractor, codec, format) { chunk, _ -> samples.addAll(chunk.toList()) }
        }.exceptionOrNull()

        assertEquals(listOf(0.5f), samples)
        assertTrue("Partial audio must fail, got $error", error is LocalInferenceException)
    }
}
