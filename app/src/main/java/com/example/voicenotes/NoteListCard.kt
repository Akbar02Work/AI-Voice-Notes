package com.example.voicenotes

import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.voicenotes.data.NoteCardDensity
import com.example.voicenotes.data.NoteRepository
import com.example.voicenotes.data.NoteStatus
import com.example.voicenotes.data.ProcessingStage
import com.example.voicenotes.ui.processingStageLabel
import com.example.voicenotes.ui.theme.*
import com.example.voicenotes.util.AudioDurationCache
import com.example.voicenotes.util.formatAudioDuration

@Composable
internal fun resolveDisplayTitle(note: NoteUi): String =
    if (note.status != NoteStatus.SYNCED && NoteRepository.isPlaceholderTitle(note.title)) {
        stringResource(R.string.note_default_title)
    } else {
        note.title
    }

internal fun resolveDisplayTitlePlain(context: Context, note: NoteUi): String =
    if (note.status != NoteStatus.SYNCED && NoteRepository.isPlaceholderTitle(note.title)) {
        context.getString(R.string.note_default_title)
    } else {
        note.title
    }

@Composable
private fun resolveNoteDurationText(note: NoteUi): String? {
    val durationMs = note.durationMs
    return when {
        durationMs != null && AudioDurationCache.isUnderShortDurationThreshold(durationMs) ->
            stringResource(R.string.note_duration_under_second)
        durationMs != null && durationMs > 0L -> formatAudioDuration(durationMs)
        !note.formattedDuration.isNullOrBlank() -> note.formattedDuration
        else -> null
    }
}

/**
 * Card preview while searching: the summary, or the transcript when only the transcript matches.
 * A match deep inside the text is pulled into view, because cards show only one or two lines.
 */
internal fun searchPreview(note: NoteUi, query: String): String {
    val base = note.summary.ifBlank { note.previewText }
    val q = query.trim()
    if (q.isEmpty()) return base
    return searchSnippet(base, q) ?: searchSnippet(note.rawText, q) ?: base
}

private fun searchSnippet(source: String, query: String): String? {
    val at = source.indexOf(query, ignoreCase = true)
    if (at < 0) return null

    // Prefer a whole word, but keep the hit close even inside a long URL.
    val contextStart = (at - SEARCH_CONTEXT_CHARS).coerceAtLeast(0)
    var start = (contextStart downTo maxOf(0, contextStart - 8))
        .firstOrNull { it == 0 || source[it - 1].isWhitespace() } ?: contextStart
    var end = minOf(source.length, at + query.length + SEARCH_TRAILING_CHARS)
    if (start > 0 && source[start].isLowSurrogate()) start--
    if (end < source.length && source[end].isLowSurrogate()) end++

    val snippet = source.substring(start, end).replace('\n', ' ').replace('\r', ' ').trim()
    return (if (start > 0) "…" else "") + snippet + (if (end < source.length) "…" else "")
}

internal fun highlightMatches(text: String, query: String, style: SpanStyle): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var from = 0
        while (true) {
            val at = text.indexOf(q, from, ignoreCase = true)
            if (at < 0) break
            addStyle(style, at, at + q.length)
            from = at + q.length
        }
    }
}

private const val SEARCH_CONTEXT_CHARS = 24
private const val SEARCH_TRAILING_CHARS = 100

private enum class FailureCategory { LOCAL_MODEL, CLOUD_QUOTA, CLOUD_SUBSCRIPTION, CLOUD_AUDIO_TOO_LONG, GENERIC }

private fun classifyFailureDetail(detail: String): FailureCategory {
    val lower = detail.lowercase()
    return when {
        lower.contains("quota") || lower.contains("квот") -> FailureCategory.CLOUD_QUOTA
        lower.contains("subscription") ||
            lower.contains("подписк") ||
            lower.contains("not connected") ||
            lower.contains("session expired") -> FailureCategory.CLOUD_SUBSCRIPTION
        lower.contains("too long") ||
            lower.contains("too large") ||
            lower.contains("exceeds") ||
            lower.contains("слишком длин") -> FailureCategory.CLOUD_AUDIO_TOO_LONG
        lower.contains("local model") ||
            lower.contains("offline model") ||
            lower.contains("not installed") ||
            lower.contains("before using offline mode") ||
            lower.contains("офлайн-модел") -> FailureCategory.LOCAL_MODEL
        else -> FailureCategory.GENERIC
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoteListCard(
    note: NoteUi,
    onClick: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onPlayClick: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    showShortTimeOnly: Boolean = false,
    cardDensity: NoteCardDensity = NoteCardDensity.COMPACT,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    processingStage: ProcessingStage? = null,
    highlightQuery: String = ""
) {
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    val displayTitle = resolveDisplayTitle(note)
    val highlightStyle = SpanStyle(background = cs.tertiaryContainer, color = cs.onTertiaryContainer)
    val bg by animateColorAsState(
        targetValue = when {
            isSelected -> cs.primaryContainer
            note.isPinned -> cs.secondaryContainer
            else -> cs.surfaceContainer
        },
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "card_bg"
    )
    val fg by animateColorAsState(
        targetValue = when {
            isSelected -> cs.onPrimaryContainer
            note.isPinned -> cs.onSecondaryContainer
            else -> cs.onSurface
        },
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "card_fg"
    )
    val secondaryTextColor by animateColorAsState(
        targetValue = when {
            isSelected -> cs.onPrimaryContainer.copy(alpha = 0.80f)
            note.isPinned -> cs.onSecondaryContainer.copy(alpha = 0.78f)
            else -> cs.onSurfaceVariant
        },
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "card_meta"
    )
    val shape = MaterialTheme.shapes.medium
    val longClickLabel = stringResource(R.string.cd_note_more_actions)
    val baseTime = if (showShortTimeOnly && note.formattedTime.isNotBlank()) note.formattedTime else note.formattedDate
    val durationText = resolveNoteDurationText(note)
    val metaText = if (!durationText.isNullOrBlank()) "$baseTime · $durationText" else baseTime
    val textMaxLines = if (cardDensity == NoteCardDensity.DETAILED) 2 else 1

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = bg,
        contentColor = fg,
        tonalElevation = when {
            isSelected -> 2.dp
            note.isPinned -> 1.dp
            else -> 0.dp
        },
        border = if (isSelected) BorderStroke(1.5.dp, cs.primary.copy(alpha = 0.65f)) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = if (isSelectionMode) null else onLongClick,
                    onLongClickLabel = if (!isSelectionMode && onLongClick != null) longClickLabel else null
                )
                .padding(horizontal = spacing.large, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Row 1: Title
                Text(
                    text = highlightMatches(displayTitle, highlightQuery, highlightStyle),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = textMaxLines,
                    overflow = TextOverflow.Ellipsis
                )

                // Row 2: Compact state-specific preview / status line
                when (note.status) {
                    NoteStatus.SYNCED -> {
                        val preview = searchPreview(note, highlightQuery)
                        if (preview.isNotBlank()) {
                            Text(
                                text = highlightMatches(preview, highlightQuery, highlightStyle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = secondaryTextColor,
                                maxLines = textMaxLines,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    NoteStatus.PROCESSING -> {
                        val processingTint = if (isSelected) cs.onPrimaryContainer else cs.primary
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = processingTint,
                                trackColor = processingTint.copy(alpha = 0.22f)
                            )
                            Text(
                                text = processingStageLabel(processingStage),
                                style = MaterialTheme.typography.bodyMedium,
                                color = processingTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    NoteStatus.DRAFT -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudOff,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = secondaryTextColor
                            )
                            Text(
                                text = stringResource(R.string.note_status_draft_compact),
                                style = MaterialTheme.typography.bodyMedium,
                                color = secondaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    NoteStatus.FAILED -> {
                        val detail = note.processingErrorDetail.trim()
                        val category = classifyFailureDetail(detail)
                        val failureText = when (category) {
                            FailureCategory.LOCAL_MODEL -> stringResource(R.string.note_error_short_local_model)
                            FailureCategory.CLOUD_QUOTA -> stringResource(R.string.note_error_short_cloud_quota)
                            FailureCategory.CLOUD_SUBSCRIPTION -> stringResource(R.string.note_error_short_cloud_subscription)
                            FailureCategory.CLOUD_AUDIO_TOO_LONG -> stringResource(R.string.note_error_short_cloud_too_long)
                            FailureCategory.GENERIC -> detail.ifBlank { stringResource(R.string.note_status_failed) }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = cs.error
                            )
                            Text(
                                text = failureText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.error,
                                maxLines = textMaxLines,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Row 3: Compact metadata (time · duration + optional pin)
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (note.isPinned) {
                        Icon(
                            imageVector = Icons.Filled.PushPin,
                            contentDescription = stringResource(R.string.notes_section_pinned),
                            modifier = Modifier.size(14.dp),
                            tint = secondaryTextColor
                        )
                    }
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelMedium,
                        color = secondaryTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Right trailing slot: strictly vertically centered
            if (isSelectionMode) {
                val checkDesc = stringResource(
                    if (isSelected) R.string.cd_selection_checkbox_selected else R.string.cd_selection_checkbox_unselected
                )
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .semantics { contentDescription = checkDesc },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(26.dp)
                    )
                }
            } else {
                when (note.status) {
                    NoteStatus.SYNCED, NoteStatus.PROCESSING -> {
                        if (onPlayClick != null) {
                            val playDesc = stringResource(R.string.cd_note_play)
                            val playBg = if (note.isPinned) {
                                cs.onSecondaryContainer.copy(alpha = 0.14f)
                            } else {
                                cs.surfaceContainerHighest
                            }
                            val playFg = if (note.isPinned) cs.onSecondaryContainer else cs.primary
                            Surface(
                                onClick = onPlayClick,
                                shape = CircleShape,
                                color = playBg,
                                contentColor = playFg,
                                modifier = Modifier
                                    .size(46.dp)
                                    .semantics { contentDescription = playDesc }
                            ) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                    NoteStatus.DRAFT -> {
                        CompactRetryIconButton(
                            onClick = onRetry,
                            containerColor = cs.surfaceContainerHighest,
                            contentColor = cs.primary
                        )
                    }
                    NoteStatus.FAILED -> {
                        val category = classifyFailureDetail(note.processingErrorDetail.trim())
                        val showSetup = onOpenSettings != null && (
                            category == FailureCategory.LOCAL_MODEL ||
                                category == FailureCategory.CLOUD_QUOTA ||
                                category == FailureCategory.CLOUD_SUBSCRIPTION
                            )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (showSetup) {
                                TextButton(
                                    onClick = onOpenSettings!!,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 40.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.note_action_setup),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                                CompactRetryIconButton(
                                    onClick = onRetry,
                                    containerColor = cs.surfaceContainerHighest,
                                    contentColor = cs.onSurfaceVariant
                                )
                            } else {
                                CompactRetryIconButton(
                                    onClick = onRetry,
                                    containerColor = cs.surfaceContainerHighest,
                                    contentColor = cs.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactRetryIconButton(
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color
) {
    val retryDesc = stringResource(R.string.cd_retry_processing)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .size(44.dp)
            .semantics { contentDescription = retryDesc }
    ) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Icon(Icons.Default.Refresh, null, Modifier.size(22.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeableNoteCard(
    note: NoteUi,
    showShortTimeOnly: Boolean,
    cardDensity: NoteCardDensity,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPlayClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onMoveToTrash: () -> Unit,
    onPinToggle: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    processingStage: ProcessingStage? = null,
    highlightQuery: String = ""
) {
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    val latestOnTrash by rememberUpdatedState(onMoveToTrash)
    val latestOnPin by rememberUpdatedState(onPinToggle)
    val haptic = LocalHapticFeedback.current
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (isSelectionMode) return@rememberSwipeToDismissBoxState false
            when (value) {
                SwipeToDismissBoxValue.EndToStart -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    latestOnTrash()
                    true
                }
                SwipeToDismissBoxValue.StartToEnd -> {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    latestOnPin()
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        },
        positionalThreshold = { it * 0.28f }
    )
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = !isSelectionMode,
        enableDismissFromEndToStart = !isSelectionMode,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.screenHorizontal),
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val isTrash = direction == SwipeToDismissBoxValue.EndToStart
            val isPin = direction == SwipeToDismissBoxValue.StartToEnd
            val thresholdReached = direction != SwipeToDismissBoxValue.Settled && dismissState.targetValue == direction
            val bg by animateColorAsState(
                targetValue = when {
                    isTrash && thresholdReached -> cs.error
                    isTrash -> cs.errorContainer
                    isPin && thresholdReached -> cs.primary
                    isPin -> cs.primaryContainer
                    else -> Color.Transparent
                },
                animationSpec = AIVoiceNotesMotion.fadeTween(),
                label = "swipe_bg"
            )
            val fg by animateColorAsState(
                targetValue = when {
                    isTrash && thresholdReached -> cs.onError
                    isTrash -> cs.onErrorContainer
                    isPin && thresholdReached -> cs.onPrimary
                    isPin -> cs.onPrimaryContainer
                    else -> Color.Transparent
                },
                animationSpec = AIVoiceNotesMotion.fadeTween(),
                label = "swipe_fg"
            )
            val iconScale by animateFloatAsState(
                targetValue = if (thresholdReached) 1.12f else 0.96f,
                animationSpec = AIVoiceNotesMotion.snappySpring(),
                label = "swipe_scale"
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(MaterialTheme.shapes.medium)
                    .background(bg),
                contentAlignment = when {
                    isTrash -> Alignment.CenterEnd
                    isPin -> Alignment.CenterStart
                    else -> Alignment.Center
                }
            ) {
                if (isTrash || isPin) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = spacing.extraLarge)
                            .graphicsLayer { scaleX = iconScale; scaleY = iconScale },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.small)
                    ) {
                        if (isPin) {
                            Icon(
                                imageVector = if (note.isPinned) Icons.Outlined.PushPin else Icons.Filled.PushPin,
                                contentDescription = stringResource(if (note.isPinned) R.string.cd_unpin_note else R.string.cd_pin_note),
                                tint = fg
                            )
                            Text(
                                text = stringResource(if (note.isPinned) R.string.notes_list_unpin else R.string.notes_list_pin),
                                style = MaterialTheme.typography.labelLarge,
                                color = fg
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.notes_action_move_to_trash),
                                style = MaterialTheme.typography.labelLarge,
                                color = fg
                            )
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.cd_move_to_trash),
                                tint = fg
                            )
                        }
                    }
                }
            }
        }
    ) {
        NoteListCard(
            note = note,
            onClick = onClick,
            onRetry = onRetry,
            onLongClick = onLongClick,
            onPlayClick = onPlayClick,
            onOpenSettings = onOpenSettings,
            showShortTimeOnly = showShortTimeOnly,
            cardDensity = cardDensity,
            isSelectionMode = isSelectionMode,
            isSelected = isSelected,
            processingStage = processingStage,
            highlightQuery = highlightQuery
        )
    }
}

internal fun buildNoteExportText(displayTitle: String, note: NoteUi): String = buildString {
    append(displayTitle.trim())
    if (note.summary.isNotBlank() && note.status == NoteStatus.SYNCED) {
        append("\n\n")
        append(note.summary.trim())
    }
    if (note.rawText.isNotBlank()) {
        append("\n\n")
        append(note.rawText.trim())
    }
}
