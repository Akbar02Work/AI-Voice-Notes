package com.example.voicenotes.benchmark

import android.content.Context
import com.example.voicenotes.ai.AndroidAudioDecoder
import com.example.voicenotes.ai.LocalModelManager
import com.example.voicenotes.ai.PcmSegmenter
import com.example.voicenotes.ai.buildOfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class BenchmarkTranscript(val text: String, val modelTokens: Int)

internal class AsrBenchmarkRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioDecoder: AndroidAudioDecoder
) {
    suspend fun transcribe(model: BenchmarkModel, recording: File): BenchmarkTranscript =
        withContext(Dispatchers.Default) {
            val artifact = model.artifact
            val directory = LocalModelManager.installedDirectory(context, artifact)
            check(LocalModelManager.isArtifactInstalled(artifact, directory)) { "Install the model first" }
            when (model) {
                BenchmarkModel.PARAKEET -> recognizeParakeet(recording, directory)
            }
        }

    private suspend fun recognizeParakeet(recording: File, directory: File): BenchmarkTranscript {
        val jobContext = coroutineContext
        val config = buildOfflineRecognizerConfig(
            asrArtifact = BenchmarkModel.PARAKEET.artifact,
            asrDirectory = directory,
            numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        )
        val recognizer = OfflineRecognizer(config = config)
        try {
            val parts = mutableListOf<String>()
            var tokens = 0
            val segmenter = PcmSegmenter { samples, rate ->
                jobContext.ensureActive()
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(samples, rate)
                    recognizer.decode(stream)
                    val result = recognizer.getResult(stream)
                    parts.add(result.text.trim())
                    tokens += result.tokens.size
                } finally {
                    stream.release()
                }
            }
            audioDecoder.decode(recording) { samples, rate ->
                jobContext.ensureActive()
                segmenter.append(samples, rate)
            }
            segmenter.flush()
            return BenchmarkTranscript(joinTranscript(parts), tokens)
        } finally {
            recognizer.release()
        }
    }

    private fun joinTranscript(parts: List<String>): String = parts.filter(String::isNotEmpty).joinToString(" ")
}
