package com.example.voicenotes

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.data.NoteRepository
import com.example.voicenotes.data.NoteProcessingProgress
import com.example.voicenotes.ui.AppSnackbarHost
import com.example.voicenotes.ui.adaptiveTopBarNestedScroll
import com.example.voicenotes.ui.isCompactTopBarHeight
import com.example.voicenotes.ui.RenameNoteDialog
import com.example.voicenotes.ui.ReprocessDialog
import com.example.voicenotes.ui.rememberNoteTextExporter
import com.example.voicenotes.ui.MAX_SHARED_CHARS
import com.example.voicenotes.ui.copyNoteText
import com.example.voicenotes.ui.shareNoteText
import com.example.voicenotes.ui.launch.ReportLaunchContentReady
import com.example.voicenotes.ui.launch.isSystemReduceMotionEnabled
import com.example.voicenotes.ui.theme.*
import com.example.voicenotes.util.ErrorHandler
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { context.isSystemReduceMotionEnabled() }
}

private enum class NotesBottomBarMode { HIDDEN, RECORD, SELECTION }

@Composable
private fun NotesSectionHeader(
    title: String,
    count: Int,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = pluralStringResource(R.plurals.notes_group_count, count, count),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant.copy(alpha = 0.8f),
            maxLines = 1
        )
    }
}

private data class SharePreview(val subject: String, val text: String, val count: Int, val selected: Int)

private fun Modifier.noteListItemAnimation(scope: LazyItemScope, reducedMotion: Boolean): Modifier =
    if (reducedMotion) {
        this
    } else with(scope) {
        this@noteListItemAnimation.animateItem(
            fadeInSpec = AIVoiceNotesMotion.fadeTween(),
            placementSpec = AIVoiceNotesMotion.snappySpring(),
            fadeOutSpec = AIVoiceNotesMotion.fadeTween()
        )
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesListScreen(
    viewModel: NotesViewModel,
    recordingsDir: File,
    onNoteClick: (Long) -> Unit,
    onPlayNoteClick: (Long) -> Unit = onNoteClick,
    onSettingsClick: () -> Unit = {},
    onTrashClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val library by viewModel.library.collectAsStateWithLifecycle()
    val allNotes = library?.all.orEmpty()
    val filteredNotes = library?.filtered.orEmpty()
    val trashedCount by viewModel.trashedCount.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isSearchActive by viewModel.isSearchActive.collectAsStateWithLifecycle()
    val hasLoadedNotes = library != null
    val noteCardDensity by viewModel.noteCardDensity.collectAsStateWithLifecycle()
    val recordingPreferences by viewModel.recordingPreferences.collectAsStateWithLifecycle()
    val useCloud = recordingPreferences?.effectiveInferenceMode == InferenceMode.CLOUD
    val canTranscribe = useCloud || !recordingPreferences?.selectedLocalModelId.isNullOrBlank()
    val isSelectionMode by viewModel.isSelectionMode.collectAsStateWithLifecycle()
    val selectedNoteIds by viewModel.selectedNoteIds.collectAsStateWithLifecycle()
    val processingStages by NoteProcessingProgress.stages.collectAsStateWithLifecycle()
    ReportLaunchContentReady(hasLoadedNotes)

    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    val compactHeight = isCompactTopBarHeight()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val exportNoteText = rememberNoteTextExporter(snackbarHostState)
    val coroutineScope = rememberCoroutineScope()
    var permissionSnackbarJob by remember { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 40 } }

    var pendingSearchFocus by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    var sheetNote by remember { mutableStateOf<NoteUi?>(null) }
    var renamingNote by remember { mutableStateOf<NoteUi?>(null) }
    var reprocessingNote by remember { mutableStateOf<NoteUi?>(null) }
    var confirmCancel by remember { mutableStateOf(false) }
    var sharePreview by remember { mutableStateOf<SharePreview?>(null) }
    val recordingLocked = uiState.isRecording || uiState.isRecordingBusy
    val lifecycleOwner = LocalLifecycleOwner.current
    var startOnResume by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && startOnResume) {
                startOnResume = false
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    viewModel.startRecording(context, recordingsDir)
                }
            }
            if (event == Lifecycle.Event.ON_STOP && context.findActivity()?.isChangingConfigurations != true) {
                startOnResume = false
                confirmCancel = false
                viewModel.stopRecording(interrupted = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(enabled = recordingLocked) { }

    if (confirmCancel && uiState.isRecording) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(stringResource(R.string.recording_cancel_title)) },
            text = { Text(stringResource(R.string.recording_cancel_message)) },
            confirmButton = { TextButton(onClick = { confirmCancel = false; viewModel.cancelRecording() }) { Text(stringResource(R.string.recording_cancel_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text(stringResource(R.string.recording_continue)) } }
        )
    }
    sharePreview?.let { (subject, content, count, selected) ->
        val export = content.length > MAX_SHARED_CHARS
        val title = if (export) stringResource(R.string.notes_export_selection)
            else pluralStringResource(R.plurals.recording_share_title, count, count)
        val body = when {
            export -> stringResource(R.string.notes_export_explanation)
            content.length > 4_000 -> content.take(4_000) + "…\n\n" + stringResource(R.string.notes_share_preview_short)
            else -> content
        }
        val preview = if (count < selected) {
            stringResource(R.string.notes_export_count, count, selected) + "\n\n" + body
        } else body
        AlertDialog(
            onDismissRequest = { sharePreview = null },
            title = { Text(title) },
            text = { Text(preview, modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = {
                sharePreview = null
                if (export) exportNoteText(subject, content)
                else if (shareNoteText(context, subject, content)) viewModel.clearSelection()
            }) { Text(stringResource(if (export) R.string.note_details_action_export_txt else R.string.notes_action_share)) } },
            dismissButton = { TextButton(onClick = { sharePreview = null }) { Text(stringResource(R.string.recording_share_cancel)) } }
        )
    }
    reprocessingNote?.let { note ->
        if (note.processingErrorCode == "CLOUD_LIMIT") {
            LaunchedEffect(note.id) {
                reprocessingNote = null
                if (recordingPreferences?.selectedLocalModelId.isNullOrBlank()) onSettingsClick()
                else viewModel.retryNote(note, forceLocal = true)
            }
        } else ReprocessDialog(onDismiss = { reprocessingNote = null }, onConfirm = { forceLocal ->
            reprocessingNote = null
            if (forceLocal && recordingPreferences?.selectedLocalModelId.isNullOrBlank()) onSettingsClick()
            else viewModel.retryNote(note, forceLocal)
        })
    }

    val pinnedNotes = remember(filteredNotes) { filteredNotes.filter { it.isPinned } }
    val dayGroups = remember(filteredNotes) { groupNotesByDay(filteredNotes.filter { !it.isPinned }) }
    val visibleNoteIds = remember(filteredNotes) { filteredNotes.map(NoteUi::id) }
    val selectedNotes = remember(allNotes, selectedNoteIds) {
        if (selectedNoteIds.isEmpty()) emptyList() else allNotes.filter { it.id in selectedNoteIds }
    }
    val allSelectedPinned = remember(selectedNotes) {
        selectedNotes.isNotEmpty() && selectedNotes.all { it.isPinned }
    }

    fun closeSearch() {
        pendingSearchFocus = false
        viewModel.closeSearch()
        keyboard?.hide()
    }

    BackHandler(enabled = isSearchActive && !isSelectionMode) {
        closeSearch()
    }

    BackHandler(enabled = isSelectionMode) {
        viewModel.clearSelection()
    }

    LaunchedEffect(pendingSearchFocus) {
        if (pendingSearchFocus) {
            delay(if (reducedMotion) 0L else 180L)
            runCatching { searchFocusRequester.requestFocus() }
            keyboard?.show()
            pendingSearchFocus = false
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            snackbarHostState.showSnackbar(ErrorHandler.getLocalizedMessage(context, it), duration = SnackbarDuration.Long)
            viewModel.clearError()
        }
    }
    LaunchedEffect(uiState.recordingTooShortNotice) {
        if (uiState.recordingTooShortNotice) {
            val message = if (canTranscribe) R.string.notes_recording_too_short else R.string.note_details_draft_heading
            snackbarHostState.showSnackbar(context.getString(message), duration = SnackbarDuration.Short)
            viewModel.clearRecordingTooShortNotice()
        }
    }

    var permissionLauncherRef: ManagedActivityResultLauncher<String, Boolean>? = null
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            // Permission results can arrive between onStart and onResume.
            when (lifecycleOwner.lifecycle.currentState) {
                Lifecycle.State.RESUMED -> viewModel.startRecording(context, recordingsDir)
                Lifecycle.State.STARTED -> startOnResume = true
                else -> Unit
            }
        } else if (permissionSnackbarJob?.isActive != true) {
            permissionSnackbarJob = coroutineScope.launch {
                if (snackbarHostState.currentSnackbarData != null) return@launch

                // While the system can still ask, offer to ask again; after a permanent denial the
                // only way forward is the app's system settings page. Never a dead end.
                val activity = context.findActivity()
                val canAskAgain = activity != null &&
                    ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                val result = snackbarHostState.showSnackbar(
                    message = context.getString(R.string.error_recording_permission),
                    actionLabel = context.getString(
                        if (canAskAgain) R.string.notes_permission_allow_action else R.string.notes_permission_settings_action
                    ),
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) {
                    if (canAskAgain) {
                        permissionLauncherRef?.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        val settingsIntent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(settingsIntent) }
                    }
                }
            }
        }
    }

    permissionLauncherRef = permissionLauncher

    fun onStartRecordClick() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.startRecording(context, recordingsDir)
        } else if (permissionSnackbarJob?.isActive != true) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun onStopRecordClick() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        viewModel.stopRecording()
    }

    fun onCancelRecordClick() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        confirmCancel = true
    }

    fun showUndoTrash(ids: List<Long>) {
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val message = if (ids.size == 1) context.getString(R.string.notes_moved_to_trash_snackbar)
            else context.resources.getQuantityString(R.plurals.notes_moved_to_trash_count, ids.size, ids.size)
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = context.getString(R.string.common_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.restoreNotesFromTrash(ids)
        }
    }

    fun onMoveNoteToTrash(note: NoteUi) {
        viewModel.moveToTrash(note.id) { showUndoTrash(listOf(note.id)) }
    }

    fun onMoveSelectedToTrash() {
        viewModel.moveSelectedToTrash(::showUndoTrash)
    }

    fun onShareSelectedNotes() {
        val selection = selectedNotes
        val withText = selection.filter { it.hasExportableText }
        if (withText.isEmpty()) {
            coroutineScope.launch { snackbarHostState.showSnackbar(context.getString(R.string.no_text_to_share)) }
            return
        }
        coroutineScope.launch {
            val combinedText = withContext(Dispatchers.Default) {
                withText.joinToString(separator = "\n\n---\n\n") { item ->
                    buildNoteExportText(resolveDisplayTitlePlain(context, item), item)
                }
            }
            val subject = withText.singleOrNull()?.let { resolveDisplayTitlePlain(context, it) }
                ?: context.getString(R.string.notes_list_title)
            sharePreview = SharePreview(subject, combinedText, withText.size, selection.size)
        }
    }

    sheetNote?.let { note ->
        val displayTitle = resolveDisplayTitle(note)
        NoteActionsBottomSheet(
            note = note,
            onDismiss = { sheetNote = null },
            onSelect = {
                sheetNote = null
                viewModel.enterSelectionMode(note.id)
            },
            onTogglePin = {
                sheetNote = null
                viewModel.togglePin(note.id, note.isPinned)
            },
            onRename = {
                sheetNote = null
                renamingNote = note
            },
            onShare = {
                sheetNote = null
                shareNoteText(context, displayTitle, buildNoteExportText(displayTitle, note))
            },
            onCopy = {
                sheetNote = null
                if (copyNoteText(context, buildNoteExportText(displayTitle, note)) &&
                    Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                    coroutineScope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            context.getString(R.string.notes_copied_snackbar),
                            duration = SnackbarDuration.Short
                        )
                    }
                }
            },
            onExport = {
                sheetNote = null
                exportNoteText(displayTitle, buildNoteExportText(displayTitle, note))
            },
            onRetry = {
                sheetNote = null
                reprocessingNote = note
            },
            onMoveToTrash = {
                sheetNote = null
                onMoveNoteToTrash(note)
            }
        )
    }

    renamingNote?.let { note ->
        RenameNoteDialog(
            initialTitle = if (NoteRepository.isPlaceholderTitle(note.title)) "" else note.title,
            onDismiss = { renamingNote = null },
            onSave = { title ->
                viewModel.renameNote(note.id, title)
                renamingNote = null
            }
        )
    }

    val bottomBarMode = when {
        uiState.isRecording -> NotesBottomBarMode.RECORD
        isSelectionMode -> NotesBottomBarMode.SELECTION
        isSearchActive -> NotesBottomBarMode.HIDDEN
        else -> NotesBottomBarMode.RECORD
    }

    Scaffold(
        modifier = Modifier.imePadding().adaptiveTopBarNestedScroll(scrollBehavior, compactHeight || isSearchActive || isSelectionMode),
        containerColor = cs.surface,
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        topBar = {
            AnimatedContent(
                targetState = isSelectionMode,
                transitionSpec = {
                    fadeIn(tween(if (reducedMotion) 0 else 150)) togetherWith
                        fadeOut(tween(if (reducedMotion) 0 else 110))
                },
                label = "notes_top_bar_mode"
            ) { selecting ->
                if (selecting) {
                    SelectionTopBar(
                        selectedCount = selectedNoteIds.size,
                        onExitSelection = viewModel::clearSelection,
                        onToggleSelectAll = { viewModel.selectAllVisible(visibleNoteIds) }
                    )
                } else {
                    NotesTopHeader(
                        isSearchActive = isSearchActive,
                        searchQuery = searchQuery,
                        trashedCount = trashedCount,
                        canSelectNotes = allNotes.isNotEmpty() && !uiState.isRecording,
                        canSearch = !recordingLocked && (allNotes.isNotEmpty() || isSearchActive),
                        recordingLocked = recordingLocked,
                        reducedMotion = reducedMotion,
                        scrollBehavior = scrollBehavior,
                        searchFocusRequester = searchFocusRequester,
                        onOpenSearch = {
                            pendingSearchFocus = true
                            viewModel.openSearch()
                        },
                        onCloseSearch = ::closeSearch,
                        onSearchQueryChange = viewModel::updateSearchQuery,
                        onClearSearch = viewModel::clearSearch,
                        onSearchActionDone = { keyboard?.hide() },
                        onEnterSelectionMode = { viewModel.enterSelectionMode() },
                        onTrashClick = { if (!recordingLocked) onTrashClick() },
                        onSettingsClick = { if (!recordingLocked) onSettingsClick() }
                    )
                }
            }
        },
        bottomBar = {
            AnimatedContent(
                targetState = bottomBarMode,
                transitionSpec = {
                    val enter = fadeIn(tween(if (reducedMotion) 0 else 180)) +
                        slideInVertically(
                            animationSpec = if (reducedMotion) snap() else AIVoiceNotesMotion.snappySpring(),
                            initialOffsetY = { it / 2 }
                        )
                    val exit = fadeOut(tween(if (reducedMotion) 0 else 120)) +
                        slideOutVertically(
                            animationSpec = tween(if (reducedMotion) 0 else 130),
                            targetOffsetY = { it / 2 }
                        )
                    enter togetherWith exit
                },
                label = "notes_bottom_bar_mode"
            ) { mode ->
                when (mode) {
                    NotesBottomBarMode.HIDDEN -> {
                        Spacer(Modifier.fillMaxWidth().height(0.dp))
                    }
                    NotesBottomBarMode.SELECTION -> {
                        SelectionActionBar(
                            selectedCount = selectedNoteIds.size,
                            allSelectedPinned = allSelectedPinned,
                            onPinToggle = viewModel::pinSelected,
                            onShare = ::onShareSelectedNotes,
                            onMoveToTrash = ::onMoveSelectedToTrash
                        )
                    }
                    NotesBottomBarMode.RECORD -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(
                                    start = spacing.screenHorizontal,
                                    end = spacing.screenHorizontal,
                                    top = spacing.small,
                                    bottom = spacing.large
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AnimatedVisibility(
                                visible = uiState.isRecording,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                                enter = fadeIn(tween(if (reducedMotion) 0 else 180, delayMillis = if (reducedMotion) 0 else 40)) +
                                    slideInVertically(
                                        animationSpec = if (reducedMotion) snap() else AIVoiceNotesMotion.snappySpring(),
                                        initialOffsetY = { it / 2 }
                                    ) +
                                    scaleIn(
                                        animationSpec = if (reducedMotion) snap() else AIVoiceNotesMotion.snappySpring(),
                                        initialScale = 0.88f
                                    ),
                                exit = fadeOut(tween(if (reducedMotion) 0 else 110)) +
                                    slideOutVertically(
                                        animationSpec = tween(if (reducedMotion) 0 else 110),
                                        targetOffsetY = { it / 2 }
                                    ) +
                                    scaleOut(targetScale = 0.9f)
                            ) {
                                FloatingRecordingTimerPill(
                                    durationMsFlow = viewModel.recordingDurationMs,
                                    cloud = useCloud,
                                    canTranscribe = canTranscribe,
                                    reducedMotion = reducedMotion,
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
                            }

                            recordingPreferences?.let { prefs ->
                                val label = when {
                                    prefs.effectiveInferenceMode == InferenceMode.CLOUD -> R.string.recording_mode_cloud
                                    prefs.selectedLocalModelId.isNullOrBlank() -> R.string.recording_mode_audio_only
                                    else -> R.string.recording_mode_local
                                }
                                Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                            }
                            RecordDock(
                                isRecording = uiState.isRecording,
                                expanded = fabExpanded,
                                amplitudeFlow = viewModel.recordingAmplitude,
                                reducedMotion = reducedMotion,
                                onStartRecording = ::onStartRecordClick,
                                onStopRecording = ::onStopRecordClick,
                                onCancelRecording = ::onCancelRecordClick
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        when {
            !hasLoadedNotes -> {
                Box(Modifier.padding(padding).fillMaxSize())
            }
            allNotes.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize()
                        .padding(horizontal = spacing.enormous),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.large)
                    ) {
                        // Decorative only: the Record button in the bottom dock is the single control,
                        // so idle and recording never show two buttons for the same action.
                        val recording = uiState.isRecording
                        Surface(
                            shape = CircleShape,
                            color = if (recording) cs.errorContainer else cs.surfaceContainerHigh,
                            contentColor = if (recording) cs.onErrorContainer else cs.primary
                        ) {
                            Box(Modifier.size(96.dp), Alignment.Center) {
                                Icon(
                                    imageVector = if (recording) Icons.Default.GraphicEq else Icons.Outlined.Mic,
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            }
                        }
                        Text(
                            text = stringResource(if (recording) R.string.notes_list_recording_title else R.string.notes_list_empty_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = cs.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(if (recording) R.string.notes_list_recording_subtitle else R.string.notes_list_empty_subtitle),
                            style = MaterialTheme.typography.bodyLarge,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            filteredNotes.isEmpty() && searchQuery.isNotBlank() -> {
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize()
                        .padding(horizontal = spacing.enormous),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.medium)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SearchOff,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = cs.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.notes_search_empty_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = cs.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.notes_search_empty_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        FilledTonalButton(
                            onClick = viewModel::clearSearch,
                            shape = AIVoiceNotesPillShape
                        ) {
                            Text(stringResource(R.string.notes_search_reset))
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding() + spacing.small,
                        bottom = spacing.large
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())
                ) {
                    if (pinnedNotes.isNotEmpty()) {
                        item(key = "section_pinned") {
                            NotesSectionHeader(
                                title = stringResource(R.string.notes_section_pinned),
                                count = pinnedNotes.size,
                                modifier = Modifier.noteListItemAnimation(this, reducedMotion || isSearchActive)
                            )
                        }
                        items(pinnedNotes, key = NoteUi::id) { note ->
                            val isSelected = note.id in selectedNoteIds
                            SwipeableNoteCard(
                                note = note,
                                showShortTimeOnly = false,
                                cardDensity = noteCardDensity,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isSelectionMode) {
                                        viewModel.toggleNoteSelection(note.id)
                                    } else if (!recordingLocked) {
                                        onNoteClick(note.id)
                                    }
                                },
                                onLongClick = {
                                    if (!recordingLocked) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        sheetNote = note
                                    }
                                },
                                onPlayClick = { if (!recordingLocked) onPlayNoteClick(note.id) },
                                onOpenSettings = { if (!recordingLocked) onSettingsClick() },
                                onMoveToTrash = { if (!recordingLocked) onMoveNoteToTrash(note) },
                                onPinToggle = { if (!recordingLocked) viewModel.togglePin(note.id, note.isPinned) },
                                onRetry = { if (!recordingLocked) reprocessingNote = note },
                                modifier = Modifier.noteListItemAnimation(this, reducedMotion || isSearchActive),
                                processingStage = processingStages[note.id],
                                highlightQuery = searchQuery
                            )
                        }
                    }

                    dayGroups.forEachIndexed { groupIndex, group ->
                        val topExtraPadding = if (pinnedNotes.isNotEmpty() || groupIndex > 0) spacing.small else 0.dp
                        item(key = "section_day_${group.dayEpoch}") {
                            NotesSectionHeader(
                                title = group.header.ifBlank { stringResource(R.string.notes_section_all) },
                                count = group.notes.size,
                                modifier = Modifier
                                    .padding(top = topExtraPadding)
                                    .noteListItemAnimation(this, reducedMotion || isSearchActive)
                            )
                        }
                        items(group.notes, key = NoteUi::id) { note ->
                            val isSelected = note.id in selectedNoteIds
                            SwipeableNoteCard(
                                note = note,
                                showShortTimeOnly = true,
                                cardDensity = noteCardDensity,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isSelectionMode) {
                                        viewModel.toggleNoteSelection(note.id)
                                    } else if (!recordingLocked) {
                                        onNoteClick(note.id)
                                    }
                                },
                                onLongClick = {
                                    if (!recordingLocked) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        sheetNote = note
                                    }
                                },
                                onPlayClick = { if (!recordingLocked) onPlayNoteClick(note.id) },
                                onOpenSettings = { if (!recordingLocked) onSettingsClick() },
                                onMoveToTrash = { if (!recordingLocked) onMoveNoteToTrash(note) },
                                onPinToggle = { if (!recordingLocked) viewModel.togglePin(note.id, note.isPinned) },
                                onRetry = { if (!recordingLocked) reprocessingNote = note },
                                modifier = Modifier.noteListItemAnimation(this, reducedMotion || isSearchActive),
                                processingStage = processingStages[note.id],
                                highlightQuery = searchQuery
                            )
                        }
                    }
                }
            }
        }
    }
}
