package com.example.voicenotes.ai

import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface LocalAiGateway {
    suspend fun transcribe(audio: AudioInput, modelId: String?): String
    suspend fun releaseTranscriber()
    suspend fun summarizeWithLlm(text: String, modelId: String?): AiSummary?
    fun summarize(text: String): AiSummary
}

@Singleton
class LocalAiService @Inject constructor(
    private val modelManager: LocalModelManager,
    private val transcriber: SherpaOnnxTranscriber,
    private val textProcessor: LocalTextProcessor,
    private val llmSummarizer: LocalLlmSummarizer
) : LocalAiGateway {
    // Callers run on the main thread (viewModelScope): model-file checks, native model
    // release and LLM inference must not block it.
    override suspend fun transcribe(audio: AudioInput, modelId: String?): String = withContext(Dispatchers.Default) {
        TranscriptCase.normalize(transcriber.transcribe(audio.file, modelManager.resolveInstalledForProcessing(modelId)))
            .replaceFirstChar { it.titlecase() }
    }

    override suspend fun releaseTranscriber() = withContext(Dispatchers.Default) {
        transcriber.evict()
    }

    override suspend fun summarizeWithLlm(text: String, modelId: String?): AiSummary? = withContext(Dispatchers.Default) {
        summarizeWithLlmOffMain(text, modelId)
    }

    private suspend fun summarizeWithLlmOffMain(text: String, modelId: String?): AiSummary? {
        val llmFile = runCatching { modelManager.resolveInstalledForProcessing(modelId).llmModelFile }.getOrNull()
            ?: return null
        return try {
            llmSummarizer.summarize(text, llmFile)?.let(TranscriptCase::normalize)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            runCatching { Log.w(TAG, "On-device LLM summarization failed; falling back to extractive summary") }
            null
        }
    }

    override fun summarize(text: String): AiSummary = textProcessor.summarize(text)

    private companion object {
        const val TAG = "LocalAiService"
    }
}

open class LocalInferenceException(message: String, cause: Throwable? = null) : Exception(message, cause)

class NoSpeechException : LocalInferenceException("No speech was recognized")
