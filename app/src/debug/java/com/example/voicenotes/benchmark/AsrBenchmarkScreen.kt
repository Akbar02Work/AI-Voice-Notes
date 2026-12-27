package com.example.voicenotes.benchmark

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.voicenotes.R
import com.example.voicenotes.ai.ArtifactRuntimeState
import com.example.voicenotes.ai.LocalModelInstallStatus
import com.example.voicenotes.ui.theme.spacing
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AsrBenchmarkScreen(onBackClick: () -> Unit, viewModel: AsrBenchmarkViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val downloads by viewModel.downloadStates.collectAsStateWithLifecycle()
    val playback by viewModel.playerState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val spacing = MaterialTheme.spacing
    val referenceWords = remember(state.reference) { transcriptWords(state.reference) }
    val recordingStartedAt = state.recordingStartedAt
    val duration = state.recordingDurationMillis
    val canRun = duration != null && recordingStartedAt == null && !state.finishingRecording && state.activeRun == null

    val requestMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startRecording() else viewModel.onPermissionDenied()
    }
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.stopCaptureAndPlayback()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.asr_benchmark_title)) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.asr_benchmark_back))
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.large, vertical = spacing.medium),
                verticalArrangement = Arrangement.spacedBy(spacing.large)
            ) {
                OutlinedTextField(
                    value = state.reference,
                    onValueChange = viewModel::setReference,
                    label = { Text(stringResource(R.string.asr_benchmark_reference)) },
                    supportingText = { Text(stringResource(R.string.asr_benchmark_reference_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    readOnly = recordingStartedAt != null,
                    minLines = 3,
                    maxLines = 7
                )
                Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
                    Button(
                        onClick = {
                            when {
                                recordingStartedAt != null -> viewModel.stopRecording()
                                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                                    viewModel.startRecording()
                                else -> requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        enabled = state.activeRun == null && !state.finishingRecording,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(when {
                            recordingStartedAt != null -> R.string.asr_benchmark_stop_recording
                            duration != null -> R.string.asr_benchmark_record_again
                            else -> R.string.asr_benchmark_record
                        }))
                    }
                    when {
                        recordingStartedAt != null -> RunningTime(recordingStartedAt, R.string.asr_benchmark_recording_time)
                        state.finishingRecording -> Text(stringResource(R.string.asr_benchmark_finishing_recording))
                        duration != null -> {
                            Text(stringResource(R.string.asr_benchmark_recording_length, duration / 1_000.0))
                            TextButton(onClick = viewModel::togglePlayback, enabled = canRun) {
                                Text(stringResource(if (playback.isPlaying) R.string.asr_benchmark_stop_playback else R.string.asr_benchmark_play))
                            }
                        }
                    }
                    state.recordingError?.let {
                        BenchmarkError(stringResource(when (it) {
                            RecordingError.PERMISSION -> R.string.asr_benchmark_permission_error
                            RecordingError.START -> R.string.asr_benchmark_start_error
                            RecordingError.STOP -> R.string.asr_benchmark_recording_error
                        }))
                    }
                    if (playback.error != null) BenchmarkError(stringResource(R.string.asr_benchmark_playback_error))
                }

                Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
                    if (downloads.values.any { it.canDownload }) {
                        OutlinedButton(onClick = viewModel::downloadModels, enabled = state.activeRun == null) {
                            Text(stringResource(R.string.asr_benchmark_download))
                        }
                    }
                    Text(
                        stringResource(R.string.asr_benchmark_timing_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                for (model in BenchmarkModel.entries) {
                    BenchmarkModelCard(
                        model = model,
                        download = downloads[model],
                        activeRun = state.activeRun?.takeIf { it.model == model },
                        result = state.results[model],
                        error = state.runErrors[model],
                        referenceWords = referenceWords,
                        durationMillis = duration,
                        canRun = canRun && downloads[model]?.isInstalled == true,
                        transcribe = { viewModel.transcribe(model) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BenchmarkModelCard(
    model: BenchmarkModel,
    download: ArtifactRuntimeState?,
    activeRun: BenchmarkRun?,
    result: BenchmarkResult?,
    error: String?,
    referenceWords: List<String>,
    durationMillis: Long?,
    canRun: Boolean,
    transcribe: () -> Unit
) {
    val spacing = MaterialTheme.spacing
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.small)
        ) {
            Text(stringResource(model.nameRes), style = MaterialTheme.typography.titleMedium)
            ModelDownloadStatus(download)
            if (activeRun != null) {
                RunningTime(activeRun.startedAtMillis, R.string.asr_benchmark_running)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                OutlinedButton(onClick = transcribe, enabled = canRun) {
                    Text(stringResource(if (result == null) R.string.asr_benchmark_transcribe else R.string.asr_benchmark_transcribe_again))
                }
            }
            if (error != null) BenchmarkError(stringResource(R.string.asr_benchmark_run_error, error))
            if (result != null) BenchmarkResultContent(result, referenceWords, durationMillis)
        }
    }
}

@Composable
private fun ModelDownloadStatus(state: ArtifactRuntimeState?) {
    if (state == null) return
    val context = LocalContext.current
    val size = Formatter.formatShortFileSize(context, state.artifact.downloadSizeBytes)
    val downloaded = Formatter.formatShortFileSize(context, state.downloadedBytes)
    val label = when (state.status) {
        LocalModelInstallStatus.INSTALLED -> stringResource(R.string.asr_benchmark_downloaded, size)
        LocalModelInstallStatus.NOT_INSTALLED -> stringResource(R.string.asr_benchmark_download_size, size)
        LocalModelInstallStatus.QUEUED -> stringResource(R.string.local_model_queued)
        LocalModelInstallStatus.DOWNLOADING -> stringResource(R.string.local_model_downloading, downloaded, size)
        LocalModelInstallStatus.VERIFYING -> stringResource(R.string.local_model_verifying)
        LocalModelInstallStatus.PAUSED -> stringResource(R.string.local_model_paused, downloaded, size)
        LocalModelInstallStatus.FAILED -> stringResource(R.string.local_model_failed, state.error.orEmpty())
    }
    if (state.status == LocalModelInstallStatus.FAILED) {
        BenchmarkError(label)
    } else {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (state.status == LocalModelInstallStatus.DOWNLOADING) {
        val progress = (state.downloadedBytes.toFloat() / state.artifact.downloadSizeBytes).coerceIn(0f, 1f)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun RunningTime(startedAt: Long, labelRes: Int) {
    val elapsed by produceState(initialValue = SystemClock.elapsedRealtime() - startedAt, startedAt) {
        while (true) {
            value = SystemClock.elapsedRealtime() - startedAt
            delay(100)
        }
    }
    Text(stringResource(labelRes, elapsed / 1_000.0), style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun BenchmarkResultContent(result: BenchmarkResult, referenceWords: List<String>, durationMillis: Long?) {
    val errorRate = remember(result.words, referenceWords) { wordErrorRate(referenceWords, result.words) }
    HorizontalDivider()
    Text(
        text = stringResource(R.string.asr_benchmark_finished, result.elapsedMillis / 1_000.0),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
    Text(stringResource(R.string.asr_benchmark_words, result.words.size), style = MaterialTheme.typography.bodyMedium)
    Text(
        text = stringResource(R.string.asr_benchmark_tokens, result.transcript.modelTokens),
        style = MaterialTheme.typography.bodyMedium
    )
    if (durationMillis != null && result.elapsedMillis > 0) {
        Text(
            stringResource(R.string.asr_benchmark_speed, durationMillis.toDouble() / result.elapsedMillis),
            style = MaterialTheme.typography.bodyMedium
        )
    }
    if (errorRate != null) {
        Text(stringResource(R.string.asr_benchmark_wer, errorRate * 100), style = MaterialTheme.typography.bodyMedium)
    }
    SelectionContainer {
        Text(result.transcript.text.ifBlank { stringResource(R.string.asr_benchmark_no_speech) })
    }
}

@Composable
private fun BenchmarkError(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
}
