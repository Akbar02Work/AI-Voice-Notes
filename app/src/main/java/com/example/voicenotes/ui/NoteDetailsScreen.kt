package com.example.voicenotes.ui

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.voicenotes.NoteUi
import com.example.voicenotes.R
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.buildNoteExportText
import com.example.voicenotes.data.NoteRepository
import com.example.voicenotes.data.NoteProcessingProgress
import com.example.voicenotes.data.NoteStatus
import com.example.voicenotes.data.ProcessingStage
import com.example.voicenotes.resolveDisplayTitle
import com.example.voicenotes.ui.theme.AIVoiceNotesMotion
import com.example.voicenotes.ui.theme.AIVoiceNotesPillShape
import com.example.voicenotes.ui.theme.spacing
import com.example.voicenotes.util.AppError
import com.example.voicenotes.util.AudioDurationCache
import com.example.voicenotes.util.AudioPlayer
import com.example.voicenotes.util.AudioWaveformExtractor
import com.example.voicenotes.util.ErrorHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteDetailsScreen(
    onBackClick: () -> Unit,
    onSettingsClick: () -> Unit = {},
    viewModel: NoteDetailsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val processingStages by NoteProcessingProgress.stages.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    val exportText = rememberNoteTextExporter(snackbarHostState)

    var overflowExpanded by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showTrashDialog by remember { mutableStateOf(false) }
    var showReprocessDialog by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            snackbarHostState.showSnackbar(ErrorHandler.getLocalizedMessage(context, it), duration = SnackbarDuration.Short)
            viewModel.clearError()
        }
    }
    LaunchedEffect(uiState.isDeleted) { if (uiState.isDeleted) onBackClick() }

    val note = uiState.note
    val displayTitle = note?.let { resolveDisplayTitle(it) }.orEmpty()

    fun showCopiedSnackbar(messageRes: Int) {
        // Android 13+ shows its own clipboard confirmation.
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.S_V2) return
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(context.getString(messageRes), duration = SnackbarDuration.Short)
        }
    }

    if (showReprocessDialog && note?.processingErrorCode == "CLOUD_LIMIT") {
        LaunchedEffect(note.id) {
            showReprocessDialog = false
            if (uiState.hasLocalModelSelected) viewModel.retryNoteLocally() else onSettingsClick()
        }
    } else if (showReprocessDialog) {
        ReprocessDialog(onDismiss = { showReprocessDialog = false }, onConfirm = { forceLocal ->
            showReprocessDialog = false
            when {
                !forceLocal -> viewModel.retryNote()
                uiState.hasLocalModelSelected -> viewModel.retryNoteLocally()
                else -> onSettingsClick()
            }
        })
    }
    if (showReportDialog) ReportResultDialog(onDismiss = { showReportDialog = false })

    if (showEditDialog && note != null) {
        RenameNoteDialog(
            initialTitle = if (NoteRepository.isPlaceholderTitle(note.title)) "" else note.title,
            onDismiss = { showEditDialog = false },
            onSave = { title ->
                viewModel.updateTitle(title)
                showEditDialog = false
            }
        )
    }

    if (showTrashDialog && note != null) {
        AlertDialog(
            onDismissRequest = { showTrashDialog = false },
            icon = { Icon(Icons.Outlined.DeleteOutline, null, tint = cs.error) },
            title = { Text(stringResource(R.string.note_details_trash_dialog_title)) },
            text = { Text(stringResource(R.string.note_details_trash_dialog_message, displayTitle)) },
            confirmButton = {
                Button(
                    onClick = {
                        showTrashDialog = false
                        viewModel.moveToTrash()
                    },
                    shape = AIVoiceNotesPillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.errorContainer,
                        contentColor = cs.onErrorContainer
                    )
                ) {
                    Text(stringResource(R.string.notes_action_move_to_trash))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTrashDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = cs.surfaceContainerHigh
        )
    }

    Scaffold(
        containerColor = cs.surface,
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (note?.isPinned == true) {
                            Icon(Icons.Filled.PushPin, stringResource(R.string.notes_section_pinned), Modifier.size(16.dp))
                        }
                        Text(note?.formattedDate.orEmpty(), style = MaterialTheme.typography.labelLarge)
                    }
                },
                navigationIcon = {
                    HeaderPillIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back_button),
                        onClick = onBackClick
                    )
                },
                actions = {
                    if (note != null) {
                        Box {
                            HeaderPillIconButton(
                                icon = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.cd_more_options),
                                onClick = { overflowExpanded = true }
                            )
                            // Same actions, in the same order, as the long-press sheet in the list.
                            AppOverflowMenu(
                                expanded = overflowExpanded,
                                onDismissRequest = { overflowExpanded = false }
                            ) {
                                AppOverflowMenuItem(
                                    text = stringResource(if (note.isPinned) R.string.notes_list_unpin else R.string.notes_list_pin),
                                    icon = if (note.isPinned) Icons.Outlined.PushPin else Icons.Filled.PushPin,
                                    onClick = {
                                        overflowExpanded = false
                                        viewModel.togglePin()
                                    }
                                )
                                AppOverflowMenuItem(
                                    text = stringResource(R.string.notes_action_rename),
                                    icon = Icons.Outlined.Edit,
                                    onClick = {
                                        overflowExpanded = false
                                        showEditDialog = true
                                    }
                                )
                                if (note.hasExportableText) {
                                    AppOverflowMenuItem(
                                        text = stringResource(R.string.notes_action_share),
                                        icon = Icons.Outlined.Share,
                                        onClick = {
                                            overflowExpanded = false
                                            shareNoteText(context, displayTitle, buildNoteExportText(displayTitle, note))
                                        }
                                    )
                                    AppOverflowMenuItem(
                                        text = stringResource(R.string.notes_action_copy),
                                        icon = Icons.Outlined.ContentCopy,
                                        onClick = {
                                            overflowExpanded = false
                                            if (copyNoteText(context, buildNoteExportText(displayTitle, note))) {
                                                showCopiedSnackbar(R.string.notes_copied_snackbar)
                                            }
                                        }
                                    )
                                    AppOverflowMenuItem(
                                        text = stringResource(R.string.note_details_action_export_txt),
                                        icon = Icons.Outlined.FileDownload,
                                        onClick = {
                                            overflowExpanded = false
                                            exportText(displayTitle, buildNoteExportText(displayTitle, note))
                                        }
                                    )
                                }
                                reprocessLabelRes(note)?.let { labelRes ->
                                    AppOverflowMenuItem(
                                        text = stringResource(labelRes),
                                        icon = Icons.Default.Refresh,
                                        onClick = {
                                            overflowExpanded = false
                                            showReprocessDialog = true
                                        }
                                    )
                                }
                                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                                AppOverflowMenuItem(
                                    text = stringResource(R.string.notes_action_move_to_trash),
                                    icon = Icons.Outlined.Delete,
                                    tint = cs.error,
                                    onClick = {
                                        overflowExpanded = false
                                        showTrashDialog = true
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        when {
            uiState.isLoading -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) { CircularProgressIndicator() }
            note == null -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                Text(stringResource(R.string.note_details_not_found), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
            }
            else -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.screenHorizontal, vertical = spacing.small),
                verticalArrangement = Arrangement.spacedBy(spacing.large)
            ) {
                val isProcessing = note.status == NoteStatus.PROCESSING
                val stage = processingStages[note.id]

                SelectionContainer {
                    Text(displayTitle, style = MaterialTheme.typography.headlineSmall)
                }

                // 1. Audio player ALWAYS above status/error card
                AudioPlayerCard(
                    audioPlayer = viewModel.audioPlayer,
                    waveform = uiState.waveform,
                    onPlayFromStart = viewModel::playAudio
                )

                // 2. Calm status / error card (if not SYNCED)
                if (note.status != NoteStatus.SYNCED) {
                    CalmNoteStatusSection(
                        note = note,
                        stage = stage,
                        inferenceMode = uiState.inferenceMode,
                        hasLocalModelSelected = uiState.hasLocalModelSelected,
                        onRetry = { showReprocessDialog = true },
                        onRetryLocally = viewModel::retryNoteLocally,
                        onOpenSettings = onSettingsClick
                    )
                }

                // 3. Summary and transcription stacked: the AI summary can always be checked against
                // the words that were actually said, without switching tabs.
                val summaryReady = note.hasSummary
                val transcriptionReady = note.rawText.isNotBlank()

                if (isProcessing || ((summaryReady || note.status == NoteStatus.SYNCED) && note.summary.trim() != note.rawText.trim())) {
                    NoteTextSection(
                        title = stringResource(R.string.note_details_summary),
                        icon = Icons.Outlined.AutoAwesome,
                        copyText = note.summary.trim().takeIf { summaryReady && !isProcessing },
                        copyDescription = stringResource(R.string.cd_copy_summary),
                        onCopied = { showCopiedSnackbar(R.string.note_details_summary_copied) },
                        resetKey = note.id
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = cs.secondaryContainer,
                            contentColor = cs.onSecondaryContainer
                        ) {
                            Box(Modifier.fillMaxWidth().padding(spacing.large)) {
                                if (isProcessing && stage == ProcessingStage.SUMMARIZING) {
                                    ProcessingRow(processingStageLabel(stage), cs.onSecondaryContainer)
                                } else if (isProcessing) {
                                    // The summary starts once the transcript exists; no spinner until then.
                                    Text(
                                        text = stringResource(R.string.note_details_content_pending),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = cs.onSecondaryContainer.copy(alpha = 0.72f)
                                    )
                                } else if (!summaryReady) {
                                    Text(
                                        text = stringResource(R.string.details_summary_unavailable),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = cs.onSecondaryContainer
                                    )
                                } else {
                                    SelectionContainer {
                                        Text(
                                            text = note.summary,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = cs.onSecondaryContainer
                                        )
                                    }
                                }
                            }
                        }
                        if (summaryReady && !isProcessing) {
                            Text(
                                text = stringResource(when (note.processingMode) {
                                    "LOCAL" -> R.string.details_summary_local
                                    "CLOUD" -> R.string.details_summary_cloud
                                    else -> R.string.details_summary_unknown
                                }),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                }

                if (transcriptionReady || isProcessing) {
                    NoteTextSection(
                        title = stringResource(R.string.note_details_transcription),
                        icon = Icons.AutoMirrored.Outlined.Notes,
                        copyText = note.rawText.trim().takeIf { transcriptionReady },
                        copyDescription = stringResource(R.string.cd_copy_transcription),
                        onCopied = { showCopiedSnackbar(R.string.note_details_transcription_copied) },
                        resetKey = note.id
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = cs.surfaceContainerLow,
                            contentColor = cs.onSurface,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f))
                        ) {
                            Box(Modifier.fillMaxWidth().padding(spacing.large)) {
                                when {
                                    isProcessing && !transcriptionReady ->
                                        ProcessingRow(processingStageLabel(stage), cs.onSurfaceVariant)
                                    transcriptionReady -> SelectionContainer {
                                        Text(
                                            text = note.rawText,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = cs.onSurface
                                        )
                                    }
                                    else -> Text(
                                        text = stringResource(R.string.note_details_content_pending),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = cs.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(spacing.huge))
                }
                if (transcriptionReady && !isProcessing) {
                    if (note.rawText.trim() == note.summary.trim() || !summaryReady) {
                        Text(
                            stringResource(when (note.processingMode) {
                                "LOCAL" -> R.string.transcript_local
                                "CLOUD" -> R.string.transcript_cloud
                                else -> R.string.transcript_check
                            }),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { showReportDialog = true }) {
                        Text(stringResource(R.string.details_report_result))
                    }
                }
            }
        }
    }
}

/** Section heading with an inline copy action, followed by the section body. */
@Composable
private fun NoteTextSection(
    title: String,
    icon: ImageVector,
    copyText: String?,
    copyDescription: String,
    onCopied: () -> Unit,
    resetKey: Any,
    content: @Composable ColumnScope.() -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var copied by remember(resetKey) { mutableStateOf(false) }
    var resetJob by remember(resetKey) { mutableStateOf<Job?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small)) {
        Row(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = cs.primary)
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                modifier = Modifier.weight(1f)
            )
            CopyTextButton(
                enabled = copyText != null,
                copied = copied,
                contentDescription = copyDescription,
                onClick = {
                    val text = copyText ?: return@CopyTextButton
                    if (!copyNoteText(context, text)) return@CopyTextButton
                    copied = true
                    resetJob?.cancel()
                    resetJob = scope.launch {
                        delay(1_500L)
                        copied = false
                    }
                    onCopied()
                }
            )
        }
        content()
    }
}

@Composable
private fun CopyTextButton(
    enabled: Boolean,
    copied: Boolean,
    contentDescription: String,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (copied) cs.primaryContainer else cs.surfaceContainerHigh,
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "copy_btn_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (copied) cs.onPrimaryContainer else cs.onSurface,
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "copy_btn_fg"
    )
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(40.dp),
        shape = CircleShape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = cs.surfaceContainer,
            disabledContentColor = cs.onSurfaceVariant.copy(alpha = 0.38f)
        )
    ) {
        AnimatedContent(
            targetState = copied,
            transitionSpec = {
                (fadeIn(AIVoiceNotesMotion.fadeTween()) + scaleIn(initialScale = 0.8f)) togetherWith
                    (fadeOut(AIVoiceNotesMotion.fadeTween()) + scaleOut(targetScale = 0.8f))
            },
            label = "copy_icon_state"
        ) { isCopied ->
            Icon(
                imageVector = if (isCopied) Icons.Default.Check else Icons.Outlined.ContentCopy,
                contentDescription = contentDescription,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun CalmNoteStatusSection(
    note: NoteUi,
    stage: ProcessingStage?,
    inferenceMode: InferenceMode,
    hasLocalModelSelected: Boolean,
    onRetry: () -> Unit,
    onRetryLocally: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing

    if (note.status == NoteStatus.PROCESSING) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = cs.surfaceContainer,
            contentColor = cs.onSurface,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(spacing.large),
                verticalArrangement = Arrangement.spacedBy(spacing.medium)
            ) {
                Text(
                    text = processingStageLabel(stage),
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface
                )
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = cs.primary,
                    trackColor = cs.surfaceContainerHighest
                )
            }
        }
        return
    }

    val detail = note.processingErrorDetail.trim()
    val detailLower = if (note.processingErrorCode == null) detail.lowercase() else ""
    val code = note.processingErrorCode
    val isDraft = note.status == NoteStatus.DRAFT
    val isCloudQuotaError = note.status == NoteStatus.FAILED && (
        code == "CLOUD_QUOTA" || detailLower.contains("quota") || detailLower.contains("квот")
        )
    val isCloudSubscriptionError = note.status == NoteStatus.FAILED && (
        code == "CLOUD_INACTIVE" || detailLower.contains("subscription") ||
            detailLower.contains("подписк") ||
            detailLower.contains("not connected") ||
            detailLower.contains("session expired")
        )
    val isCloudAudioTooLongError = note.status == NoteStatus.FAILED && (
        code == "CLOUD_LIMIT" || detailLower.contains("too long") ||
            detailLower.contains("too large") ||
            detailLower.contains("exceeds") ||
            detailLower.contains("слишком длин")
        )
    val isCloudProcessingRefunded = note.status == NoteStatus.FAILED && (
        code == "CLOUD_REFUNDED" || detailLower.contains("refunded") || detailLower.contains("возвращ")
        )
    val isCloudAnyError = isCloudQuotaError ||
        isCloudSubscriptionError ||
        isCloudAudioTooLongError ||
        isCloudProcessingRefunded ||
        (note.status == NoteStatus.FAILED && (code?.startsWith("CLOUD_") == true || detailLower.contains("cloud ai")))

    val isLocalModelSetupError = note.status == NoteStatus.FAILED && !isCloudAnyError && (
        code == "LOCAL_MODEL" || (code == null && inferenceMode == InferenceMode.LOCAL && !hasLocalModelSelected) ||
            detailLower.contains("local model") ||
            detailLower.contains("offline model") ||
            detailLower.contains("not installed") ||
            detailLower.contains("before using offline mode") ||
            detailLower.contains("офлайн-модел")
        )

    val showLocalFallback = isCloudAnyError || (isDraft && inferenceMode == InferenceMode.CLOUD)
    val accentColor = if (isDraft) cs.tertiary else cs.error
    val headingText = stringResource(
        if (isDraft) R.string.note_details_draft_heading else R.string.note_details_error_heading
    )
    val bodyText = when {
        code == "AUDIO_ONLY" -> stringResource(R.string.details_audio_only)
        code == "OFFLINE" -> stringResource(R.string.details_offline)
        code == "CLOUD_PENDING" -> stringResource(R.string.details_cloud_pending)
        isDraft -> stringResource(R.string.details_draft_body)
        isCloudQuotaError -> stringResource(R.string.note_details_error_body_cloud_quota)
        isCloudSubscriptionError -> stringResource(R.string.note_details_error_body_cloud_subscription)
        isCloudAudioTooLongError -> stringResource(R.string.note_details_error_body_cloud_too_long)
        isCloudProcessingRefunded -> stringResource(R.string.note_details_error_body_cloud_refunded)
        isLocalModelSetupError -> stringResource(R.string.note_details_error_body_local_setup)
        code == "CLOUD_EXPIRED" -> stringResource(R.string.details_expired)
        code == "NO_SPEECH" -> stringResource(R.string.details_no_speech)
        code == "MISSING_AUDIO" -> stringResource(R.string.details_audio_missing)
        else -> stringResource(R.string.note_details_error_body_generic)
    }
    val openSettingsAsPrimary = isLocalModelSetupError || isCloudSubscriptionError || isCloudAudioTooLongError ||
        (inferenceMode == InferenceMode.LOCAL && !hasLocalModelSelected)
    val primaryActionLabel = if (openSettingsAsPrimary) {
        stringResource(R.string.note_details_action_open_settings)
    } else {
        stringResource(R.string.note_details_action_retry_processing)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.small)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = cs.surfaceContainer,
            contentColor = cs.onSurface,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(spacing.large),
                verticalArrangement = Arrangement.spacedBy(spacing.medium)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.small)
                ) {
                    Icon(
                        imageVector = if (isDraft) Icons.Outlined.Mic else Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = headingText,
                        style = MaterialTheme.typography.titleMedium,
                        color = accentColor
                    )
                }
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant
                )
                Button(
                    onClick = if (openSettingsAsPrimary) onOpenSettings else onRetry,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = AIVoiceNotesPillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer
                    )
                ) {
                    Text(
                        text = primaryActionLabel,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                if (showLocalFallback && hasLocalModelSelected) {
                    OutlinedButton(
                        onClick = onRetryLocally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = AIVoiceNotesPillShape,
                        border = BorderStroke(1.dp, cs.outlineVariant)
                    ) {
                        Icon(Icons.Outlined.Smartphone, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                        Text(
                            text = stringResource(R.string.note_details_action_process_locally_free),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }

    }
}

@Composable
private fun AudioPlayerCard(
    audioPlayer: AudioPlayer,
    waveform: List<Float>,
    onPlayFromStart: () -> Unit
) {
    val state by audioPlayer.playerState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val seekDesc = stringResource(R.string.cd_note_seek_bar)
    val bars = remember(waveform) {
        if (waveform.isNotEmpty()) waveform else AudioWaveformExtractor.fallbackWaveform().toList()
    }

    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val playbackFraction = if (state.duration > 0) {
        (state.currentPosition.toFloat() / state.duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val activeFraction = dragFraction ?: playbackFraction
    val displayedPositionMs = if (dragFraction != null && state.duration > 0) {
        (dragFraction!! * state.duration).toInt()
    } else {
        state.currentPosition
    }

    val playedColor = cs.primary
    val unplayedColor = cs.onSurfaceVariant.copy(alpha = 0.30f)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = cs.surfaceContainer,
        contentColor = cs.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                FilledTonalIconButton(
                    enabled = state.error != AppError.AudioFileMissing,
                    onClick = {
                        when {
                            state.isPlaying || (state.isPreparing && state.playWhenReady) -> audioPlayer.pause()
                            state.error != null -> onPlayFromStart()
                            state.currentPosition in 1 until state.duration -> audioPlayer.resume()
                            else -> onPlayFromStart()
                        }
                    },
                    modifier = Modifier.size(52.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer
                    )
                ) {
                    Icon(
                        imageVector = if (state.isPlaying || (state.isPreparing && state.playWhenReady)) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (state.isPlaying || (state.isPreparing && state.playWhenReady)) R.string.cd_note_pause else R.string.cd_note_play),
                        modifier = Modifier.size(28.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .semantics {
                                contentDescription = seekDesc
                                stateDescription = "${formatMillis(displayedPositionMs)} / ${formatMillis(state.duration)}"
                                if (state.duration > 0) {
                                    progressBarRangeInfo = ProgressBarRangeInfo(activeFraction, 0f..1f)
                                    setProgress { value ->
                                        audioPlayer.seekTo((value.coerceIn(0f, 1f) * state.duration).toInt())
                                        true
                                    }
                                }
                            }
                            .pointerInput(state.duration) {
                                detectTapGestures { offset ->
                                    if (size.width > 0 && state.duration > 0) {
                                        val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                        audioPlayer.seekTo((frac * state.duration).toInt())
                                    }
                                }
                            }
                            .pointerInput(state.duration) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        if (size.width > 0 && state.duration > 0) {
                                            val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                            dragFraction = frac
                                            audioPlayer.seekTo((frac * state.duration).toInt())
                                        }
                                    },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        if (size.width > 0 && state.duration > 0) {
                                            val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                            dragFraction = frac
                                            audioPlayer.seekTo((frac * state.duration).toInt())
                                        }
                                    },
                                    onDragEnd = { dragFraction = null },
                                    onDragCancel = { dragFraction = null }
                                )
                            }
                    ) {
                        val count = bars.size
                        if (count <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
                        val slotWidth = size.width / count
                        val barWidth = (slotWidth * 0.56f).coerceIn(2.5.dp.toPx(), 4.dp.toPx())
                        val radius = barWidth * 0.5f
                        val cornerRadius = CornerRadius(radius, radius)
                        val centerY = size.height * 0.5f
                        val minBarHeight = (barWidth * 1.1f).coerceAtMost(size.height)
                        val maxExtraHeight = (size.height - minBarHeight).coerceAtLeast(0f)

                        for (i in 0 until count) {
                            val amplitude = bars[i].coerceIn(0f, 1f)
                            val barHeight = minBarHeight + maxExtraHeight * amplitude
                            val left = i * slotWidth + (slotWidth - barWidth) * 0.5f
                            val top = centerY - barHeight * 0.5f
                            val barCenterFraction = (i + 0.5f) / count
                            val color = if (activeFraction > 0f && barCenterFraction <= activeFraction) {
                                playedColor
                            } else {
                                unplayedColor
                            }
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(left, top),
                                size = Size(barWidth, barHeight),
                                cornerRadius = cornerRadius
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatMillis(displayedPositionMs),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurfaceVariant
                        )
                        val totalDurationLabel = when {
                            AudioDurationCache.isUnderShortDurationThreshold(state.duration.toLong()) ->
                                stringResource(R.string.note_duration_under_second)
                            state.duration > 0 ->
                                formatMillis((((state.duration + 500) / 1_000).coerceAtLeast(1)) * 1_000)
                            else -> formatMillis(0)
                        }
                        Text(
                            text = totalDurationLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }

            state.error?.let {
                Text(
                    text = ErrorHandler.getLocalizedMessage(context, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error
                )
            }
        }
    }
}
