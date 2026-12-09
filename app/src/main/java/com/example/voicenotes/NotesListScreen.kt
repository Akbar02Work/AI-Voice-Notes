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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.voicenotes.data.NoteRepository
import com.example.voicenotes.data.NoteProcessingProgress
import com.example.voicenotes.ui.AppSnackbarHost
import com.example.voicenotes.ui.adaptiveTopBarNestedScroll
import com.example.voicenotes.ui.isCompactTopBarHeight
import com.example.voicenotes.ui.RenameNoteDialog
import com.example.voicenotes.ui.rememberNoteTextExporter
import com.example.voicenotes.ui.shareNoteText
import com.example.voicenotes.ui.launch.ReportLaunchContentReady
import com.example.voicenotes.ui.launch.isSystemReduceMotionEnabled
import com.example.voicenotes.ui.theme.*
import com.example.voicenotes.util.ErrorHandler
import java.io.File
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

private fun LazyItemScope.noteListItemAnimation(reducedMotion: Boolean): Modifier =
    if (reducedMotion) {
        Modifier
    } else {
        Modifier.animateItem(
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
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val allNotes by viewModel.notes.collectAsStateWithLifecycle()
    val filteredNotes by viewModel.filteredNotes.collectAsStateWithLifecycle()
    val trashedCount by viewModel.trashedCount.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isSearchActive by viewModel.isSearchActive.collectAsStateWithLifecycle()
    val hasLoadedNotes by viewModel.hasLoadedNotes.collectAsStateWithLifecycle()
    val noteCardDensity by viewModel.noteCardDensity.collectAsStateWithLifecycle()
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
            snackbarHostState.showSnackbar(context.getString(R.string.notes_recording_too_short), duration = SnackbarDuration.Short)
            viewModel.clearRecordingTooShortNotice()
        }
    }

    var permissionLauncherRef: ManagedActivityResultLauncher<String, Boolean>? = null
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            viewModel.startRecording(context, recordingsDir)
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
        viewModel.cancelRecording()
    }

    fun onMoveNoteToTrash(note: NoteUi) {
        viewModel.moveToTrash(note.id)
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = context.getString(R.string.notes_moved_to_trash_snackbar),
                actionLabel = context.getString(R.string.common_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.restoreFromTrash(note.id)
            }
        }
    }

    fun onMoveSelectedToTrash() {
        val movedIds = viewModel.moveSelectedToTrash()
        if (movedIds.isEmpty()) return
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val message = context.resources.getQuantityString(
                R.plurals.notes_moved_to_trash_count,
                movedIds.size,
                movedIds.size
            )
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = context.getString(R.string.common_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.restoreNotesFromTrash(movedIds)
            }
        }
    }

    fun onShareSelectedNotes() {
        if (selectedNotes.isEmpty()) return
        val combinedText = selectedNotes.joinToString(separator = "\n\n---\n\n") { item ->
            buildNoteExportText(resolveDisplayTitlePlain(context, item), item)
        }
        val subject = if (selectedNotes.size == 1) {
            resolveDisplayTitlePlain(context, selectedNotes.first())
        } else {
            context.getString(R.string.notes_list_title)
        }
        viewModel.clearSelection()
        shareNoteText(context, subject, combinedText, context.getString(R.string.notes_action_share))
    }

    sheetNote?.let { note ->
        val displayTitle = resolveDisplayTitle(note)
        val shareChooserTitle = stringResource(R.string.notes_action_share)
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
                shareNoteText(context, displayTitle, buildNoteExportText(displayTitle, note), shareChooserTitle)
            },
            onCopy = {
                sheetNote = null
                clipboard.setText(AnnotatedString(buildNoteExportText(displayTitle, note)))
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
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
                viewModel.retryNote(note)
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
        modifier = Modifier.adaptiveTopBarNestedScroll(scrollBehavior, compactHeight || isSearchActive || isSelectionMode),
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
                        canSearch = allNotes.isNotEmpty() || isSearchActive,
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
                        onTrashClick = onTrashClick,
                        onSettingsClick = onSettingsClick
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
                                    reducedMotion = reducedMotion,
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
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
                        bottom = padding.calculateBottomPadding() + spacing.extraLarge
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (pinnedNotes.isNotEmpty()) {
                        item(key = "section_pinned") {
                            NotesSectionHeader(
                                title = stringResource(R.string.notes_section_pinned),
                                count = pinnedNotes.size,
                                modifier = noteListItemAnimation(reducedMotion)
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
                                    } else {
                                        onNoteClick(note.id)
                                    }
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    sheetNote = note
                                },
                                onPlayClick = { onPlayNoteClick(note.id) },
                                onOpenSettings = onSettingsClick,
                                onMoveToTrash = { onMoveNoteToTrash(note) },
                                onPinToggle = { viewModel.togglePin(note.id, note.isPinned) },
                                onRetry = { viewModel.retryNote(note) },
                                modifier = noteListItemAnimation(reducedMotion),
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
                                    .then(noteListItemAnimation(reducedMotion))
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
                                    } else {
                                        onNoteClick(note.id)
                                    }
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    sheetNote = note
                                },
                                onPlayClick = { onPlayNoteClick(note.id) },
                                onOpenSettings = onSettingsClick,
                                onMoveToTrash = { onMoveNoteToTrash(note) },
                                onPinToggle = { viewModel.togglePin(note.id, note.isPinned) },
                                onRetry = { viewModel.retryNote(note) },
                                modifier = noteListItemAnimation(reducedMotion),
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
