package com.example.voicenotes

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.voicenotes.ui.reprocessLabelRes
import com.example.voicenotes.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteActionsBottomSheet(
    note: NoteUi,
    onDismiss: () -> Unit,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onRetry: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val displayTitle = resolveDisplayTitle(note)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = cs.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = note.formattedDate,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = cs.outlineVariant.copy(alpha = 0.5f)
            )
            SheetActionItem(
                icon = Icons.Outlined.CheckCircle,
                label = stringResource(R.string.notes_action_select),
                onClick = onSelect
            )
            SheetActionItem(
                icon = if (note.isPinned) Icons.Outlined.PushPin else Icons.Filled.PushPin,
                label = stringResource(if (note.isPinned) R.string.notes_list_unpin else R.string.notes_list_pin),
                onClick = onTogglePin
            )
            SheetActionItem(
                icon = Icons.Outlined.Edit,
                label = stringResource(R.string.notes_action_rename),
                onClick = onRename
            )
            if (note.hasExportableText) {
                SheetActionItem(
                    icon = Icons.Outlined.Share,
                    label = stringResource(R.string.notes_action_share),
                    onClick = onShare
                )
                SheetActionItem(
                    icon = Icons.Outlined.ContentCopy,
                    label = stringResource(R.string.notes_action_copy),
                    onClick = onCopy
                )
                SheetActionItem(
                    icon = Icons.Outlined.FileDownload,
                    label = stringResource(R.string.note_details_action_export_txt),
                    onClick = onExport
                )
            }
            reprocessLabelRes(note)?.let { labelRes ->
                SheetActionItem(
                    icon = Icons.Default.Refresh,
                    label = stringResource(labelRes),
                    onClick = onRetry
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = cs.outlineVariant.copy(alpha = 0.5f)
            )
            SheetActionItem(
                icon = Icons.Outlined.Delete,
                label = stringResource(R.string.notes_action_move_to_trash),
                tint = cs.error,
                onClick = onMoveToTrash
            )
        }
    }
}

@Composable
private fun SheetActionItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = tint)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}
