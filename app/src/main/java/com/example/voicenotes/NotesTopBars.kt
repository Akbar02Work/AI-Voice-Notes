package com.example.voicenotes

import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.lerp as lerpTextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp as lerpFloat
import com.example.voicenotes.ui.AppOverflowMenu
import com.example.voicenotes.ui.AppOverflowMenuItem
import com.example.voicenotes.ui.HeaderPillIconButton
import com.example.voicenotes.ui.theme.*
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotesTopHeader(
    isSearchActive: Boolean,
    searchQuery: String,
    trashedCount: Int,
    canSelectNotes: Boolean,
    canSearch: Boolean,
    recordingLocked: Boolean = false,
    reducedMotion: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    searchFocusRequester: FocusRequester,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onSearchActionDone: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onTrashClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    var overflowExpanded by remember { mutableStateOf(false) }

    val compactHeight = configuration.screenHeightDp < 420
    val largeText = configuration.fontScale >= 1.4f
    val pinnedHeight = 64.dp
    val expandedExtraHeight = when {
        compactHeight -> 0.dp
        largeText -> 52.dp
        else -> 72.dp
    }
    val pinnedHeightPx = with(density) { pinnedHeight.roundToPx() }
    val expandedExtraPx = with(density) { expandedExtraHeight.roundToPx() }

    SideEffect {
        val targetLimit = -expandedExtraPx.toFloat()
        if (scrollBehavior.state.heightOffsetLimit != targetLimit) {
            scrollBehavior.state.heightOffsetLimit = targetLimit
        }
    }

    val searchTransition = updateTransition(targetState = isSearchActive, label = "header_search_transition")
    val searchProgress by searchTransition.animateFloat(
        transitionSpec = {
            if (reducedMotion) snap()
            else spring(dampingRatio = 0.86f, stiffness = 420f)
        },
        label = "search_expand_progress"
    ) { active -> if (active) 1f else 0f }

    val s = searchProgress.coerceIn(0f, 1f)
    val collapsedFraction = if (compactHeight || expandedExtraPx == 0) {
        1f
    } else {
        scrollBehavior.state.collapsedFraction.coerceIn(0f, 1f)
    }
    val idleHeightPx = if (compactHeight || expandedExtraPx == 0) {
        pinnedHeightPx
    } else {
        (pinnedHeightPx + expandedExtraPx + scrollBehavior.state.heightOffset)
            .roundToInt()
            .coerceIn(pinnedHeightPx, pinnedHeightPx + expandedExtraPx)
    }
    val currentHeightDp = with(density) {
        lerpFloat(idleHeightPx.toFloat(), pinnedHeightPx.toFloat(), s).toDp()
    }

    val idleColorFraction = FastOutLinearInEasing.transform(
        scrollBehavior.state.overlappedFraction.coerceIn(0f, 1f)
    )
    val idleBg = lerp(cs.surface, cs.surfaceContainer, idleColorFraction)
    val containerColor = lerp(idleBg, cs.surface, s)

    val expandedTitleStyle = if (largeText) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge
    val collapsedTitleStyle = MaterialTheme.typography.titleLarge
    val titleStyle = lerpTextStyle(expandedTitleStyle, collapsedTitleStyle, collapsedFraction)

    val appBarDragModifier = if (!compactHeight && !isSearchActive && !scrollBehavior.isPinned) {
        Modifier.draggable(
            orientation = Orientation.Vertical,
            state = rememberDraggableState { delta ->
                scrollBehavior.state.heightOffset += delta
            }
        )
    } else {
        Modifier
    }

    Surface(
        modifier = appBarDragModifier,
        color = containerColor,
        contentColor = cs.onSurface
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(currentHeightDp)
        ) {
            val buttonSize = 48.dp
            val iconEdgeMargin = 4.dp
            val horizontalMargin = 16.dp
            val topRowIconY = (pinnedHeight - buttonSize) / 2

            // Continuous collapsing title (fades and glides slightly left when search opens)
            if (s < 0.98f) {
                val titleAlpha = (1f - s * 2.2f).coerceIn(0f, 1f)
                val collapsedEndPadding = iconEdgeMargin + buttonSize * 2 + 8.dp
                val titleEndPadding = lerp(horizontalMargin, collapsedEndPadding, (collapsedFraction * 1.4f).coerceIn(0f, 1f))
                val collapsedTitleY = (pinnedHeight - 28.dp) / 2
                val expandedTitleY = (currentHeightDp - 40.dp - 14.dp).coerceAtLeast(collapsedTitleY)
                val titleY = lerp(expandedTitleY, collapsedTitleY, collapsedFraction)

                Text(
                    text = stringResource(R.string.notes_list_title),
                    style = titleStyle,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = horizontalMargin, end = titleEndPadding)
                        .offset(y = titleY)
                        .graphicsLayer {
                            alpha = titleAlpha
                            translationX = -s * 16.dp.toPx()
                        }
                        .semantics { heading() }
                )
            }

            // Left Back button (clean IconButton without background ring)
            if (s > 0.02f) {
                val backProgress = ((s - 0.14f) / 0.86f).coerceIn(0f, 1f)
                HeaderPillIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_close_search),
                    onClick = onCloseSearch,
                    enabled = isSearchActive,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = iconEdgeMargin, y = topRowIconY)
                        .graphicsLayer {
                            alpha = backProgress
                            val scale = 0.84f + 0.16f * backProgress
                            scaleX = scale
                            scaleY = scale
                        }
                )
            }

            // Right Overflow button (clean IconButton without background ring + AppOverflowMenu)
            if (s < 0.85f) {
                val moreProgress = (1f - s * 2.4f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = -iconEdgeMargin, y = topRowIconY)
                        .graphicsLayer {
                            alpha = moreProgress
                            val scale = 0.80f + 0.20f * moreProgress
                            scaleX = scale
                            scaleY = scale
                        }
                ) {
                    HeaderPillIconButton(
                        icon = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        onClick = { overflowExpanded = true },
                        enabled = !isSearchActive && !recordingLocked
                    )
                    AppOverflowMenu(
                        expanded = overflowExpanded,
                        onDismissRequest = { overflowExpanded = false }
                    ) {
                        if (canSelectNotes) {
                            AppOverflowMenuItem(
                                text = stringResource(R.string.notes_action_select),
                                icon = Icons.Outlined.CheckCircle,
                                onClick = {
                                    overflowExpanded = false
                                    onEnterSelectionMode()
                                }
                            )
                        }
                        AppOverflowMenuItem(
                            text = stringResource(R.string.trash_title),
                            icon = Icons.Outlined.Delete,
                            trailingContent = if (trashedCount > 0) {
                                {
                                    Badge(
                                        containerColor = cs.secondaryContainer,
                                        contentColor = cs.onSecondaryContainer
                                    ) {
                                        Text(if (trashedCount > 99) "99+" else trashedCount.toString())
                                    }
                                }
                            } else null,
                            onClick = {
                                overflowExpanded = false
                                onTrashClick()
                            }
                        )
                        AppOverflowMenuItem(
                            text = stringResource(R.string.settings_title),
                            icon = Icons.Outlined.Settings,
                            onClick = {
                                overflowExpanded = false
                                onSettingsClick()
                            }
                        )
                    }
                }
            }

            // Search Icon -> Expanding Search Pill (transparent bare icon at s=0, blooms and stretches left into full pill at s=1)
            if (canSearch) {
            val openLeftEdge = iconEdgeMargin + buttonSize + 4.dp
            val openPillWidth = (maxWidth - openLeftEdge - horizontalMargin).coerceAtLeast(buttonSize)
            val pillWidth = lerp(buttonSize, openPillWidth, s)
            val pillRightOffset = lerp(iconEdgeMargin + buttonSize, horizontalMargin, s)
            val pillBgAlpha = (s * 1.35f).coerceIn(0f, 1f)
            val iconStartPadding = lerp(12.dp, 14.dp, s)
            val searchDesc = stringResource(R.string.cd_search_notes)

            Surface(
                shape = CircleShape,
                color = cs.surfaceContainerHigh.copy(alpha = pillBgAlpha),
                contentColor = cs.onSurface,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = -pillRightOffset, y = topRowIconY)
                    .width(pillWidth)
                    .height(buttonSize)
                    .then(
                        if (!isSearchActive) {
                            Modifier
                                .clip(CircleShape)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = searchDesc,
                                    onClick = onOpenSearch
                                )
                                .semantics { contentDescription = searchDesc }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = iconStartPadding,
                            end = if (isSearchActive && searchQuery.isNotEmpty()) 4.dp else 12.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = lerp(cs.onSurface, cs.onSurfaceVariant, s),
                        modifier = Modifier.size(24.dp)
                    )
                    if (s > 0.22f) {
                        val fieldAlpha = ((s - 0.22f) / 0.58f).coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 10.dp)
                                .graphicsLayer { alpha = fieldAlpha },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchQueryChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester),
                                singleLine = true,
                                enabled = isSearchActive,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                                cursorBrush = SolidColor(cs.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { onSearchActionDone() }),
                                decorationBox = { innerTextField ->
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        if (searchQuery.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.notes_search_placeholder),
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        innerTextField()
                                    }
                                }
                            )
                        }
                        if (isSearchActive && searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = onClearSearch,
                                modifier = Modifier
                                    .size(40.dp)
                                    .graphicsLayer { alpha = fieldAlpha }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.cd_clear_search),
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
internal fun SelectionTopBar(
    selectedCount: Int,
    onExitSelection: () -> Unit,
    onToggleSelectAll: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer,
        contentColor = cs.onSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(64.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HeaderPillIconButton(
                icon = Icons.Default.Close,
                contentDescription = stringResource(R.string.cd_exit_selection),
                onClick = onExitSelection
            )
            Text(
                text = stringResource(R.string.notes_selection_count, selectedCount),
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
                    .semantics { heading() }
            )
            HeaderPillIconButton(
                icon = Icons.Default.SelectAll,
                contentDescription = stringResource(R.string.cd_select_all),
                onClick = onToggleSelectAll
            )
        }
    }
}

@Composable
internal fun SelectionActionBar(
    selectedCount: Int,
    allSelectedPinned: Boolean,
    onPinToggle: () -> Unit,
    onShare: () -> Unit,
    onMoveToTrash: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing
    val hasSelection = selectedCount > 0

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.small,
                bottom = spacing.large
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = cs.surfaceContainerHigh,
            contentColor = cs.onSurface,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SelectionActionPillButton(
                    icon = if (allSelectedPinned) Icons.Outlined.PushPin else Icons.Filled.PushPin,
                    label = stringResource(if (allSelectedPinned) R.string.notes_list_unpin else R.string.notes_list_pin),
                    enabled = hasSelection,
                    tint = cs.onSurface,
                    onClick = onPinToggle
                )
                SelectionActionPillButton(
                    icon = Icons.Outlined.Share,
                    label = stringResource(R.string.notes_action_share),
                    enabled = hasSelection,
                    tint = cs.onSurface,
                    onClick = onShare
                )
                SelectionActionPillButton(
                    icon = Icons.Outlined.Delete,
                    label = stringResource(R.string.notes_action_move_to_trash),
                    enabled = hasSelection,
                    tint = cs.error,
                    onClick = onMoveToTrash
                )
            }
        }
    }
}

@Composable
private fun SelectionActionPillButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    val effectiveTint = if (enabled) tint else tint.copy(alpha = 0.38f)
    Column(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .widthIn(min = 80.dp)
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = effectiveTint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = effectiveTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
