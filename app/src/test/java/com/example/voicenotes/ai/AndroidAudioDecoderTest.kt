package com.example.voicenotes.ai

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import io.mockk.every
import io.mockk.mockk
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AndroidAudioDecoderTest {

    @Test
    fun `invalid float samples do not corrupt the other channel`() {
        for (buffer in listOf(ByteBuffer.allocate(16), ByteBuffer.allocateDirect(16))) {
            buffer.order(ByteOrder.LITTLE_ENDIAN)
                .putFloat(Float.NaN).putFloat(0.5f)
                .putFloat(Float.NEGATIVE_INFINITY).putFloat(0f)
                .flip()
            val samples = AndroidAudioDecoder().decodePcm(buffer, 2, AudioFormat.ENCODING_PCM_FLOAT)
            assertArrayEquals(floatArrayOf(0.25f, -0.5f), samples, 0.0001f)
        }
    }

    @Test
    fun `decoder stops polling a stalled codec before and after end of input`() {
        for (endOfInput in listOf(false, true)) {
            val codec = mockk<MediaCodec>(relaxed = true)
            val extractor = mockk<MediaExtractor>()
            every { codec.dequeueInputBuffer(any()) } returns
                if (endOfInput) 0 else MediaCodec.INFO_TRY_AGAIN_LATER
            if (endOfInput) {
                val input = ByteBuffer.allocate(16)
                every { codec.getInputBuffer(0) } returns input
                every { extractor.readSampleData(input, 0) } returns -1
            }
            var polls = 0
            every { codec.dequeueOutputBuffer(any(), any()) } answers {
                check(++polls <= 500) { "Decoder never stopped polling" }
                MediaCodec.INFO_TRY_AGAIN_LATER
            }

            assertThrows(LocalInferenceException::class.java) {
                AndroidAudioDecoder().decodeTrack(extractor, codec, mockk()) { _, _ ->
                    error("No audio was queued")
                }
            }
        }
    }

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
    fun `16 bit stereo PCM is downmixed to mono`() {
        val buffer = ByteBuffer.allocate(Short.SIZE_BYTES * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putShort(16_384)
            .putShort(0)
            .putShort(-16_384)
            .putShort(0)
            .flip() as ByteBuffer

        val samples = AndroidAudioDecoder().decodePcm(
            buffer = buffer,
            channelCount = 2,
            encoding = AudioFormat.ENCODING_PCM_16BIT
        )

        assertArrayEquals(floatArrayOf(0.25f, -0.25f), samples, 0.0001f)
    }
}
