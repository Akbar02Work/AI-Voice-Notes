package com.example.voicenotes.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.voicenotes.NoteUi
import com.example.voicenotes.R
import com.example.voicenotes.data.NoteRepository
import com.example.voicenotes.data.NoteStatus
import com.example.voicenotes.toNoteUi
import com.example.voicenotes.ui.theme.AIVoiceNotesMotion
import com.example.voicenotes.ui.theme.AIVoiceNotesPillShape
import com.example.voicenotes.ui.theme.spacing
import com.example.voicenotes.util.AppError
import com.example.voicenotes.util.DateFormatter
import com.example.voicenotes.util.ErrorHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@HiltViewModel
class TrashViewModel @Inject constructor(
    private val repository: NoteRepository,
    private val dateFormatter: DateFormatter
) : ViewModel() {
    private val _error = MutableStateFlow<AppError?>(null)
    val error: StateFlow<AppError?> = _error.asStateFlow()

    val trashedNotes: StateFlow<List<NoteUi>> = repository.getTrashedNotes()
        .map { entities -> entities.map { it.toNoteUi(dateFormatter) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun restore(noteId: Long) = launchGuarded(AppError::UpdateFailed) {
        repository.restoreFromTrash(noteId)
    }

    fun deletePermanently(noteId: Long) = launchGuarded(AppError::DeleteFailed) {
        repository.deleteNotePermanently(noteId)
    }

    fun emptyTrash() = launchGuarded(AppError::DeleteFailed) {
        repository.emptyTrash()
    }

    fun clearError() {
        _error.value = null
    }

    private fun launchGuarded(onErr: (String?) -> AppError, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = onErr(e.message)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    onBackClick: () -> Unit,
    viewModel: TrashViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val trashedNotes by viewModel.trashedNotes.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var pendingPermanentDelete by remember { mutableStateOf<NoteUi?>(null) }
    var showEmptyTrashDialog by remember { mutableStateOf(false) }

    LaunchedEffect(error) {
        error?.let {
            snackbarHostState.showSnackbar(ErrorHandler.getLocalizedMessage(context, it), duration = SnackbarDuration.Short)
            viewModel.clearError()
        }
    }

    pendingPermanentDelete?.let { note ->
        AlertDialog(
            onDismissRequest = { pendingPermanentDelete = null },
            containerColor = cs.surfaceContainer,
            icon = { Icon(Icons.Outlined.DeleteForever, null, tint = cs.error) },
            title = { Text(stringResource(R.string.trash_delete_forever_dialog_title)) },
            text = { Text(stringResource(R.string.trash_delete_forever_dialog_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deletePermanently(note.id)
                        pendingPermanentDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = cs.error)
                ) {
                    Text(stringResource(R.string.trash_action_delete_forever))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPermanentDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showEmptyTrashDialog) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashDialog = false },
            containerColor = cs.surfaceContainer,
            icon = { Icon(Icons.Outlined.DeleteForever, null, tint = cs.error) },
            title = { Text(stringResource(R.string.trash_empty_dialog_title)) },
            text = { Text(pluralStringResource(R.plurals.details_trash_empty_count, trashedNotes.size, trashedNotes.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.emptyTrash()
                        showEmptyTrashDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = cs.error)
                ) {
                    Text(stringResource(R.string.trash_action_empty))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val compactHeight = isCompactTopBarHeight()

    Scaffold(
        modifier = Modifier.adaptiveTopBarNestedScroll(scrollBehavior, compactHeight),
        containerColor = cs.surface,
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        topBar = {
            AdaptiveCollapsingTopBar(
                title = stringResource(R.string.trash_title),
                scrollBehavior = scrollBehavior,
                onBackClick = onBackClick,
                actions = {
                    if (trashedNotes.isNotEmpty()) {
                        TextButton(
                            onClick = { showEmptyTrashDialog = true },
                            colors = ButtonDefaults.textButtonColors(contentColor = cs.error)
                        ) {
                            Text(stringResource(R.string.trash_action_empty))
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (trashedNotes.isEmpty()) {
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
                    IconBadge(
                        icon = Icons.Outlined.DeleteOutline,
                        size = 80.dp,
                        iconSize = 36.dp,
                        containerColor = cs.surfaceContainerHigh,
                        contentColor = cs.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.trash_empty_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = cs.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.trash_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + spacing.small,
                    bottom = padding.calculateBottomPadding() + spacing.extraLarge,
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(trashedNotes, key = NoteUi::id) { note ->
                    TrashedNoteCard(
                        note = note,
                        onRestore = {
                            viewModel.restore(note.id)
                            coroutineScope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    context.getString(R.string.trash_restored_snackbar),
                                    duration = SnackbarDuration.Short
                                )
                            }
                        },
                        onDeleteForever = { pendingPermanentDelete = note },
                        modifier = Modifier.animateItem(
                            AIVoiceNotesMotion.fadeTween(),
                            AIVoiceNotesMotion.snappySpring(),
                            AIVoiceNotesMotion.fadeTween()
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun TrashedNoteCard(
    note: NoteUi,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing
    val displayTitle = if (note.status != NoteStatus.SYNCED && NoteRepository.isPlaceholderTitle(note.title)) {
        stringResource(R.string.note_default_title)
    } else {
        note.title
    }
    val preview = note.summary.ifBlank { note.previewText }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = cs.surfaceContainerLow,
        contentColor = cs.onSurface,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.small)
        ) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = note.formattedDeletedDate?.let { stringResource(R.string.trash_deleted_at, it) } ?: note.formattedDate,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant
            )
            if (preview.isNotBlank() && note.status == NoteStatus.SYNCED) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = spacing.extraSmall),
                verticalArrangement = Arrangement.spacedBy(spacing.small)
            ) {
                FilledTonalButton(
                    onClick = onRestore,
                    modifier = Modifier.fillMaxWidth(),
                    shape = AIVoiceNotesPillShape
                ) {
                    Icon(Icons.Default.Restore, null, Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.trash_action_restore))
                }
                OutlinedButton(
                    onClick = onDeleteForever,
                    modifier = Modifier.fillMaxWidth(),
                    shape = AIVoiceNotesPillShape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    border = BorderStroke(1.dp, cs.outline)
                ) {
                    Icon(Icons.Outlined.DeleteForever, null, Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.trash_action_delete_forever))
                }
            }
        }
    }
}
