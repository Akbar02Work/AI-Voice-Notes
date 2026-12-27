package com.example.voicenotes

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

interface VoiceRecorder {
    fun start(outputFile: File)
    fun stop()
    fun cancel()
    fun maxAmplitude(): Int
    fun setOnError(listener: () -> Unit) {}
}

class AudioRecorder(private val context: Context) : VoiceRecorder {
    @Volatile private var recorder: MediaRecorder? = null
    private var errorListener: (() -> Unit)? = null

    override fun setOnError(listener: () -> Unit) { errorListener = listener }
    private var currentOutputFile: File? = null

    @Synchronized
    override fun start(outputFile: File) {
        cancel()
        val instance = createRecorder()
        try {
            configureAndStart(instance, outputFile, SAMPLE_RATE_HZ, BIT_RATE_BPS)
            recorder = instance
            currentOutputFile = outputFile
        } catch (primaryError: Exception) {
            runCatching { instance.reset() }
            runCatching { instance.release() }
            runCatching { outputFile.delete() }
            // Fallback to 44.1 kHz / 96 kbps if a device's AAC encoder rejects 16 kHz.
            val fallback = createRecorder()
            try {
                configureAndStart(fallback, outputFile, FALLBACK_SAMPLE_RATE_HZ, FALLBACK_BIT_RATE_BPS)
                recorder = fallback
                currentOutputFile = outputFile
            } catch (fallbackError: Exception) {
                runCatching { fallback.reset() }
                runCatching { fallback.release() }
                runCatching { outputFile.delete() }
                primaryError.addSuppressed(fallbackError)
                throw primaryError
            }
        }
    }

    private fun createRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

    private fun configureAndStart(
        instance: MediaRecorder,
        outputFile: File,
        sampleRateHz: Int,
        bitRateBps: Int
    ) {
        instance.apply {
            setOnErrorListener { failed, _, _ -> if (failed === recorder) errorListener?.invoke() }
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioChannels(CHANNELS_MONO)
            setAudioSamplingRate(sampleRateHz)
            setAudioEncodingBitRate(bitRateBps)
            setOutputFile(outputFile.absolutePath)
            prepare()
            start()
        }
    }

    @Synchronized
    override fun stop() {
        val current = recorder ?: return
        recorder = null
        currentOutputFile = null
        try {
            current.stop()
        } finally {
            runCatching { current.reset() }
            runCatching { current.release() }
        }
    }

    @Synchronized
    override fun cancel() {
        val current = recorder
        val outputFile = currentOutputFile
        recorder = null
        currentOutputFile = null
        if (current != null) {
            runCatching { current.stop() }
            runCatching { current.reset() }
            runCatching { current.release() }
        }
        outputFile?.let { runCatching { it.delete() } }
    }

    @Synchronized
    override fun maxAmplitude(): Int {
        val current = recorder ?: return 0
        return runCatching { current.maxAmplitude.coerceAtLeast(0) }.getOrDefault(0)
    }

    private companion object {
        const val CHANNELS_MONO = 1
        // 16 kHz mono AAC-LC matches all on-device ASR models natively without resampling.
        const val SAMPLE_RATE_HZ = 16_000
        const val BIT_RATE_BPS = 64_000
        const val FALLBACK_SAMPLE_RATE_HZ = 44_100
        const val FALLBACK_BIT_RATE_BPS = 96_000
    }
}
