package com.example.voicenotes.benchmark

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.voicenotes.AudioRecorder
import com.example.voicenotes.ai.ArtifactRuntimeState
import com.example.voicenotes.ai.LocalModelInstallStatus
import com.example.voicenotes.ai.LocalModelManager
import com.example.voicenotes.util.AudioDurationCache
import com.example.voicenotes.util.AudioPlayer
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class BenchmarkRun(val model: BenchmarkModel, val startedAtMillis: Long)

internal data class BenchmarkResult(val transcript: BenchmarkTranscript, val elapsedMillis: Long) {
    val words = transcriptWords(transcript.text)
}

internal enum class RecordingError { PERMISSION, START, STOP }

internal data class BenchmarkState(
    val reference: String = "On Thursday morning, Maya walked past the station to buy fresh bread. " +
        "Her train was delayed, so she called Daniel and asked him to move their meeting. " +
        "While she waited, she wrote down three ideas for the new project.",
    val recordingStartedAt: Long? = null,
    val recordingDurationMillis: Long? = null,
    val finishingRecording: Boolean = false,
    val recordingError: RecordingError? = null,
    val activeRun: BenchmarkRun? = null,
    val results: Map<BenchmarkModel, BenchmarkResult> = emptyMap(),
    val runErrors: Map<BenchmarkModel, String> = emptyMap()
)

internal val ArtifactRuntimeState.canDownload: Boolean
    get() = status in setOf(LocalModelInstallStatus.NOT_INSTALLED, LocalModelInstallStatus.FAILED, LocalModelInstallStatus.PAUSED)

@HiltViewModel
internal class AsrBenchmarkViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelManager: LocalModelManager,
    private val runner: AsrBenchmarkRunner
) : ViewModel() {
    private val recorder = AudioRecorder(context)
    private val player = AudioPlayer(context)
    private var recordedFile: File? = null
    private var pendingRecording: File? = null
    private var finalizingFile: File? = null

    private val _state = MutableStateFlow(BenchmarkState())
    val state = _state.asStateFlow()
    val playerState = player.playerState
    val downloadStates = combine(BenchmarkModel.entries.map { model -> modelManager.observeArtifact(model.artifact) }) {
        BenchmarkModel.entries.zip(it.asList()).toMap()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun downloadModels() {
        viewModelScope.launch {
            for (download in downloadStates.value.values.filter { it.canDownload }) {
                modelManager.downloadArtifact(download.artifact)
            }
        }
    }

    fun setReference(text: String) = _state.update { it.copy(reference = text) }

    fun onPermissionDenied() = _state.update { it.copy(recordingError = RecordingError.PERMISSION) }

    fun startRecording() {
        val current = _state.value
        if (current.activeRun != null || current.finishingRecording || current.recordingStartedAt != null) return
        player.release()
        try {
            val output = File.createTempFile("asr-benchmark-", ".m4a", context.cacheDir)
            pendingRecording = output
            recorder.start(output)
            _state.update { it.copy(recordingStartedAt = SystemClock.elapsedRealtime(), recordingError = null) }
        } catch (error: Exception) {
            Log.w(TAG, "Could not start benchmark recording", error)
            pendingRecording?.delete()
            pendingRecording = null
            _state.update { it.copy(recordingError = RecordingError.START) }
        }
    }

    fun stopRecording() {
        val output = pendingRecording ?: return
        val start = _state.value.recordingStartedAt ?: return
        pendingRecording = null
        _state.update { it.copy(recordingStartedAt = null, finishingRecording = true) }
        val elapsed = SystemClock.elapsedRealtime() - start
        try {
            recorder.stop()
            check(output.length() > 0) { "Empty recording" }
        } catch (error: Exception) {
            Log.w(TAG, "Could not finish benchmark recording", error)
            output.delete()
            _state.update { it.copy(finishingRecording = false, recordingError = RecordingError.STOP) }
            return
        }
        finalizingFile = output
        viewModelScope.launch {
            val duration = AudioDurationCache.resolveDurationMs(output.path) ?: elapsed.coerceAtLeast(1L)
            recordedFile?.delete()
            recordedFile = output
            finalizingFile = null
            _state.update {
                it.copy(
                    recordingDurationMillis = duration,
                    finishingRecording = false,
                    recordingError = null,
                    results = emptyMap(),
                    runErrors = emptyMap()
                )
            }
        }
    }

    fun togglePlayback() {
        val recording = recordedFile ?: return
        if (player.playerState.value.isPlaying) player.stop() else player.playFile(recording)
    }

    fun stopCaptureAndPlayback() {
        stopRecording()
        player.release()
    }

    fun transcribe(model: BenchmarkModel) {
        val file = recordedFile ?: return
        val current = _state.value
        if (current.activeRun != null || current.recordingStartedAt != null || current.finishingRecording) return
        if (downloadStates.value[model]?.isInstalled != true) return

        player.release()
        val run = BenchmarkRun(model, SystemClock.elapsedRealtime())
        _state.update {
            it.copy(activeRun = run, results = it.results - model, runErrors = it.runErrors - model)
        }
        viewModelScope.launch {
            try {
                val transcript = runner.transcribe(model, file)
                val result = BenchmarkResult(transcript, SystemClock.elapsedRealtime() - run.startedAtMillis)
                Log.i(TAG, "${model.name}: ${result.elapsedMillis} ms, ${result.words.size} words, ${transcript.modelTokens} tokens")
                _state.update { it.copy(results = it.results + (model to result)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                showRunError(model, error)
            } catch (error: LinkageError) {
                showRunError(model, error)
            } finally {
                _state.update { it.copy(activeRun = null) }
            }
        }
    }

    private fun showRunError(model: BenchmarkModel, error: Throwable) {
        Log.w(TAG, "${model.name} could not transcribe benchmark audio", error)
        val message = (error.cause?.message ?: error.message)?.takeIf(String::isNotBlank)?.take(350)
            ?: error.javaClass.simpleName
        _state.update { it.copy(runErrors = it.runErrors + (model to message)) }
    }

    override fun onCleared() {
        recorder.cancel()
        player.release()
        pendingRecording?.delete()
        finalizingFile?.delete()
        recordedFile?.delete()
    }

    private companion object {
        const val TAG = "AsrBenchmark"
    }
}
