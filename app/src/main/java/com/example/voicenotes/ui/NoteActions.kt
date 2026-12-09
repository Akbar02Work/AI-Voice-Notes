package com.example.voicenotes.ui

import android.content.Context
import android.content.Intent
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
    var value by remember {
        mutableStateOf(TextFieldValue(initialTitle, selection = TextRange(initialTitle.length)))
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
                singleLine = true,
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

internal fun shareNoteText(context: Context, subject: String, text: String, chooserTitle: String) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(shareIntent, chooserTitle)) }
}

/** Saves note text to a user-picked .txt file and reports the result in [snackbarHostState]. */
@Composable
internal fun rememberNoteTextExporter(snackbarHostState: SnackbarHostState): (title: String, text: String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingText by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingText
        pendingText = null
        if (uri == null || text == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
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
    return remember(launcher) {
        { title, text ->
            pendingText = text
            launcher.launch("${sanitizeExportFileName(title)}.txt")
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
internal fun reprocessLabelRes(status: NoteStatus): Int? = when (status) {
    NoteStatus.PROCESSING -> null
    NoteStatus.SYNCED -> R.string.note_details_action_reprocess
    NoteStatus.DRAFT, NoteStatus.FAILED -> R.string.note_action_retry
}
