package com.example.voicenotes.ai

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject

class AndroidAudioDecoder @Inject constructor() {

    /** The samples are valid only during onPcmChunk. Copy them if they need to be retained. */
    fun decode(audioFile: File, onPcmChunk: (samples: FloatArray, sampleRate: Int) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(audioFile.absolutePath)
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw LocalInferenceException("The recording has no audio track")
            extractor.selectTrack(trackIndex)
            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: throw LocalInferenceException("Unknown recording format")
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()
            decodeTrack(extractor, codec, inputFormat, onPcmChunk)
        } catch (error: LocalInferenceException) {
            throw error
        } catch (error: CancellationException) {
            // Coroutine cancellation from the chunk callback must stay a cancellation, not a decode failure.
            throw error
        } catch (error: Exception) {
            throw LocalInferenceException("Unable to decode the recording for offline transcription", error)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    internal fun decodeTrack(
        extractor: MediaExtractor,
        codec: MediaCodec,
        inputFormat: MediaFormat,
        onPcmChunk: (FloatArray, Int) -> Unit
    ) {
        val info = MediaCodec.BufferInfo()
        var inputEnded = false
        var outputEnded = false
        var outputFormat = inputFormat
        var idleDrains = 0
        var pcm: FloatArray? = null

        while (!outputEnded) {
            if (Thread.currentThread().isInterrupted) {
                throw LocalInferenceException("Audio decoding interrupted", InterruptedException())
            }
            var queuedAudio = false
            if (!inputEnded) {
                val inputIndex = codec.dequeueInputBuffer(0)
                if (inputIndex >= 0) {
                    idleDrains = 0
                    val inputBuffer = codec.getInputBuffer(inputIndex) ?: throw LocalInferenceException("Audio decoder input is unavailable")
                    val sampleSize = extractor.readSampleData(inputBuffer, 0)
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                        extractor.advance()
                        queuedAudio = true
                    }
                }
            }
            when (val outputIndex = codec.dequeueOutputBuffer(info, if (queuedAudio) 0L else CODEC_TIMEOUT_US)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { outputFormat = codec.outputFormat; idleDrains = 0 }
                MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    // A stalled codec may stop accepting input before we can queue end-of-stream.
                    if (!queuedAudio && ++idleDrains >= MAX_IDLE_DRAINS) {
                        throw LocalInferenceException("Audio decoder timed out before the output stream ended")
                    }
                }
                else -> if (outputIndex >= 0) {
                    idleDrains = 0
                    if (info.size > 0) {
                        val outBuf = codec.getOutputBuffer(outputIndex) ?: throw LocalInferenceException("Audio decoder output is unavailable")
                        outBuf.clear()
                        outBuf.position(info.offset).limit(info.offset + info.size)
                        val sr = outputFormat.intValue(MediaFormat.KEY_SAMPLE_RATE, DEFAULT_SAMPLE_RATE)
                        val ch = outputFormat.intValue(MediaFormat.KEY_CHANNEL_COUNT, 1)
                        val enc = outputFormat.intValue(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        pcm = decodePcm(outBuf, ch, enc, pcm)
                        onPcmChunk(pcm, sr)
                    }
                    outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                }
            }
        }
    }

    internal fun decodePcm(
        buffer: ByteBuffer,
        channelCount: Int,
        encoding: Int,
        reuse: FloatArray? = null
    ): FloatArray {
        require(channelCount > 0)
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val sampleBytes = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> Float.SIZE_BYTES
            AudioFormat.ENCODING_PCM_16BIT -> Short.SIZE_BYTES
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> throw LocalInferenceException("Unsupported PCM encoding: $encoding")
        }
        val totalSamples = buffer.remaining() / sampleBytes
        val frames = totalSamples / channelCount
        val pos = buffer.position()
        val out = reuse?.takeIf { it.size == frames } ?: FloatArray(frames)
        if (buffer.hasArray()) {
            val arr = buffer.array()
            var bi = buffer.arrayOffset() + pos
            when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> decodeFrames(out, channelCount) {
                    val s = ((arr[bi].toInt() and 0xff) or (arr[bi + 1].toInt() shl 8)).toShort()
                    bi += 2; s / 32768f
                }
                AudioFormat.ENCODING_PCM_8BIT -> decodeFrames(out, channelCount) { ((arr[bi++].toInt() and 0xff) - 128) / 128f }
                else -> decodeFrames(out, channelCount) {
                    val bits = (arr[bi].toInt() and 0xff) or ((arr[bi + 1].toInt() and 0xff) shl 8) or
                        ((arr[bi + 2].toInt() and 0xff) shl 16) or (arr[bi + 3].toInt() shl 24)
                    bi += 4; Float.fromBits(bits).clampPcm()
                }
            }
        } else {
            when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> decodeFrames(out, channelCount) { buffer.short / 32768f }
                AudioFormat.ENCODING_PCM_8BIT -> decodeFrames(out, channelCount) { ((buffer.get().toInt() and 0xff) - 128) / 128f }
                else -> decodeFrames(out, channelCount) { buffer.float.clampPcm() }
            }
        }
        buffer.position(pos + totalSamples * sampleBytes)
        return out
    }

    private fun Float.clampPcm(): Float = if (isNaN()) 0f else coerceIn(-1f, 1f)

    private inline fun decodeFrames(out: FloatArray, channelCount: Int, nextSample: () -> Float) {
        if (channelCount == 1) {
            for (f in out.indices) out[f] = nextSample()
        } else {
            for (f in out.indices) {
                var sum = 0f
                for (c in 0 until channelCount) sum += nextSample()
                out[f] = sum / channelCount
            }
        }
    }

    private fun MediaFormat.intValue(key: String, fallback: Int): Int = if (containsKey(key)) getInteger(key) else fallback

    private companion object {
        const val CODEC_TIMEOUT_US = 10_000L
        const val DEFAULT_SAMPLE_RATE = 16_000
        const val MAX_IDLE_DRAINS = 200
    }
}
