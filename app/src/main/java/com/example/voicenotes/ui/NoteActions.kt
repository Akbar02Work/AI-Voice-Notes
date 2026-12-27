package com.example.voicenotes.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.layout.fillMaxWidth
import com.example.voicenotes.R
import com.example.voicenotes.NoteUi
import com.example.voicenotes.data.NoteStatus
import com.example.voicenotes.data.ProcessingStage
import com.example.voicenotes.ui.theme.AIVoiceNotesPillShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One rename dialog for the list and the details screen: focused on open, Enter saves. */
@Composable
internal fun RenameNoteDialog(
    initialTitle: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialTitle, selection = TextRange(0)))
    }
    val focusRequester = remember { FocusRequester() }
    val canSave = value.text.isNotBlank()
    val save = { if (canSave) onSave(value.text.trim()) }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Edit, null) },
        title = { Text(stringResource(R.string.edit_title_dialog_title)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(stringResource(R.string.edit_title_dialog_label)) },
                minLines = 2,
                maxLines = 3,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
            )
        },
        confirmButton = {
            Button(onClick = save, enabled = canSave, shape = AIVoiceNotesPillShape) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    )
}

// Keep Android IPC small even when a chooser or clipboard makes multiple copies of the text.
internal const val MAX_SHARED_CHARS = 100_000

private inline fun Context.transferText(text: String, error: Int, block: () -> Unit): Boolean {
    val message = when {
        text.length > MAX_SHARED_CHARS -> R.string.note_text_too_long
        runCatching(block).isFailure -> error
        else -> return true
    }
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    return false
}

internal fun copyNoteText(context: Context, text: String): Boolean =
    context.transferText(text, R.string.note_copy_failed) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(null, text))
    }

internal fun shareNoteText(context: Context, subject: String, text: String): Boolean =
    context.transferText(text, R.string.note_share_failed) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject.take(256))
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.notes_action_share)))
    }

// Survive rotations while the picker is open without writing whole transcripts to saved state.
internal class NoteExportViewModel : ViewModel() {
    var pendingText: String? = null
}

/** Saves note text to a user-picked .txt file and reports the result in [snackbarHostState]. */
@Composable
internal fun rememberNoteTextExporter(snackbarHostState: SnackbarHostState): (title: String, text: String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val export = viewModel<NoteExportViewModel>()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = export.pendingText
        export.pendingText = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(text)
                    context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(text) }
                        ?: error("Output stream unavailable")
                }
            }
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = context.getString(
                    if (result.isSuccess) R.string.note_details_exported_snackbar else R.string.note_details_export_failed
                ),
                duration = SnackbarDuration.Short
            )
        }
    }
    return remember(launcher, export, context) {
        { title, text ->
            export.pendingText = text
            try {
                launcher.launch("${sanitizeExportFileName(title)}.txt")
            } catch (_: RuntimeException) {
                export.pendingText = null
                Toast.makeText(context, R.string.note_details_export_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}

internal fun sanitizeExportFileName(rawTitle: String): String {
    val cleaned = rawTitle.trim()
        .replace(Regex("[\\\\/:*?\"<>|\\n\\r]+"), "_")
        .take(64)
        .trim('_', '.', ' ')
    return cleaned.ifEmpty { "voice_note" }
}

/** Label of a PROCESSING note: which step runs now, or that it waits for the one in progress. */
@Composable
internal fun processingStageLabel(stage: ProcessingStage?): String = stringResource(
    when (stage) {
        null -> R.string.note_status_queued
        ProcessingStage.TRANSCRIBING -> R.string.note_status_transcribing
        ProcessingStage.SUMMARIZING -> R.string.note_status_summarizing
    }
)

/** Retry for notes that never finished, reprocess for finished ones; nothing while processing. */
internal fun reprocessLabelRes(note: NoteUi): Int? = when (note.status) {
    NoteStatus.PROCESSING -> null
    NoteStatus.SYNCED -> R.string.note_details_action_reprocess
    NoteStatus.DRAFT -> if (note.processingErrorCode == "AUDIO_ONLY") R.string.process_recording else R.string.note_action_retry
    NoteStatus.FAILED -> R.string.note_action_retry
}
