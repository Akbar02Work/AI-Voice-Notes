package com.example.voicenotes.ui

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp as lerpTextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.example.voicenotes.R
import com.example.voicenotes.ui.theme.spacing
import kotlin.math.roundToInt

@Composable
internal fun RowScope.IconLabel(icon: ImageVector, text: String, iconSize: Dp? = null) {
    Icon(icon, null, if (iconSize != null) Modifier.size(iconSize) else Modifier)
    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
    Text(text)
}

@Composable
internal fun IconBadge(
    icon: ImageVector,
    size: Dp,
    iconSize: Dp,
    containerColor: Color,
    contentColor: Color,
    shape: Shape = CircleShape
) = Surface(Modifier.size(size), shape, containerColor) {
    Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(iconSize), contentColor) }
}

@Composable
internal fun HeaderPillIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = 24.dp,
    @Suppress("UNUSED_PARAMETER") shape: Shape = CircleShape
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(48.dp),
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Icon(icon, contentDescription, Modifier.size(iconSize))
    }
}

@Composable
internal fun isCompactTopBarHeight(): Boolean = LocalConfiguration.current.screenHeightDp < 420

@OptIn(ExperimentalMaterial3Api::class)
internal fun Modifier.adaptiveTopBarNestedScroll(
    scrollBehavior: TopAppBarScrollBehavior,
    compactHeight: Boolean
): Modifier = if (compactHeight) this else this.nestedScroll(scrollBehavior.nestedScrollConnection)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdaptiveCollapsingTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    onBackClick: (() -> Unit)? = null,
    maxLines: Int = 1,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val compactHeight = configuration.screenHeightDp < 420
    val largeText = configuration.fontScale >= 1.4f

    val pinnedHeight = 64.dp
    val expandedExtraHeight = when {
        compactHeight -> 0.dp
        largeText -> if (maxLines > 1) 68.dp else 52.dp
        else -> if (maxLines > 1) 88.dp else 72.dp
    }
    val pinnedHeightPx = with(density) { pinnedHeight.roundToPx() }
    val expandedExtraPx = with(density) { expandedExtraHeight.roundToPx() }
    val horizontalMarginPx = with(density) { 16.dp.roundToPx() }
    val iconEdgeMarginPx = with(density) { 4.dp.roundToPx() }
    val navToTitleGapPx = with(density) { 8.dp.roundToPx() }
    val titleToActionsGapPx = with(density) { 8.dp.roundToPx() }
    val expandedBottomPaddingPx = with(density) { 14.dp.roundToPx() }

    SideEffect {
        val targetLimit = -expandedExtraPx.toFloat()
        if (scrollBehavior.state.heightOffsetLimit != targetLimit) {
            scrollBehavior.state.heightOffsetLimit = targetLimit
        }
    }

    val fraction = if (compactHeight || expandedExtraPx == 0) {
        1f
    } else {
        scrollBehavior.state.collapsedFraction.coerceIn(0f, 1f)
    }
    val colorFraction = FastOutLinearInEasing.transform(
        scrollBehavior.state.overlappedFraction.coerceIn(0f, 1f)
    )
    val containerColor = lerpColor(cs.surface, cs.surfaceContainer, colorFraction)

    val expandedStyle = when {
        largeText || maxLines > 1 -> MaterialTheme.typography.headlineMedium
        else -> MaterialTheme.typography.headlineLarge
    }
    val collapsedStyle = MaterialTheme.typography.titleLarge
    val titleStyle = lerpTextStyle(expandedStyle, collapsedStyle, fraction)
    val effectiveMaxLines = if (fraction > 0.65f) 1 else maxLines

    val appBarDragModifier = if (!compactHeight && !scrollBehavior.isPinned) {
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
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding(),
            content = {
                Box {
                    if (onBackClick != null) {
                        HeaderPillIconButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back_button),
                            onClick = onBackClick
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    actions()
                }
                Text(
                    text = title,
                    style = titleStyle,
                    color = cs.onSurface,
                    maxLines = effectiveMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() }
                )
            }
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val navPlaceable = measurables[0].measure(loose)
            val actionsPlaceable = measurables[1].measure(loose)

            val width = constraints.maxWidth
            val currentHeight = if (compactHeight || expandedExtraPx == 0) {
                pinnedHeightPx
            } else {
                (pinnedHeightPx + expandedExtraPx + scrollBehavior.state.heightOffset)
                    .roundToInt()
                    .coerceIn(pinnedHeightPx, pinnedHeightPx + expandedExtraPx)
            }

            // Front-load horizontal glide slightly so the title clears the back button cleanly
            val xFraction = (fraction * 1.4f).coerceIn(0f, 1f)
            val expandedStartX = horizontalMarginPx.toFloat()
            val collapsedStartX = if (navPlaceable.width > 0) {
                (iconEdgeMarginPx + navPlaceable.width + navToTitleGapPx).toFloat()
            } else {
                expandedStartX
            }
            val titleX = lerpFloat(expandedStartX, collapsedStartX, xFraction).roundToInt()

            val expandedEndX = (width - horizontalMarginPx).toFloat()
            val collapsedEndX = if (actionsPlaceable.width > 0) {
                (width - iconEdgeMarginPx - actionsPlaceable.width - titleToActionsGapPx).toFloat()
            } else {
                expandedEndX
            }
            val titleEndX = lerpFloat(expandedEndX, collapsedEndX, xFraction)
            val titleMaxWidth = (titleEndX - titleX).roundToInt().coerceAtLeast(0)

            val titlePlaceable = measurables[2].measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = titleMaxWidth,
                    minHeight = 0,
                    maxHeight = currentHeight
                )
            )

            val collapsedTitleY = ((pinnedHeightPx - titlePlaceable.height) / 2f)
            val expandedTitleY = (currentHeight - titlePlaceable.height - expandedBottomPaddingPx)
                .toFloat()
                .coerceAtLeast(collapsedTitleY)
            val titleY = lerpFloat(expandedTitleY, collapsedTitleY, fraction).roundToInt()

            layout(width, currentHeight) {
                if (navPlaceable.width > 0) {
                    navPlaceable.placeRelative(
                        x = iconEdgeMarginPx,
                        y = (pinnedHeightPx - navPlaceable.height) / 2
                    )
                }
                if (actionsPlaceable.width > 0) {
                    actionsPlaceable.placeRelative(
                        x = width - iconEdgeMarginPx - actionsPlaceable.width,
                        y = (pinnedHeightPx - actionsPlaceable.height) / 2
                    )
                }
                titlePlaceable.placeRelative(x = titleX, y = titleY)
            }
        }
    }
}

@Composable
internal fun AppSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        val actionLabel = data.visuals.actionLabel
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            if (actionLabel == null) {
                Surface(
                    shape = CircleShape,
                    color = cs.surfaceContainerHighest,
                    contentColor = cs.onSurface,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = data.visuals.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                    )
                }
            } else {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth(),
                    shape = CircleShape,
                    color = cs.surfaceContainerHighest,
                    contentColor = cs.onSurface,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = data.visuals.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { data.performAction() },
                            colors = ButtonDefaults.textButtonColors(contentColor = cs.primary)
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppOverflowMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val expandedState = remember { MutableTransitionState(false) }
    expandedState.targetState = expanded
    if (!expandedState.currentState && !expandedState.targetState) return

    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val positionProvider = remember(density) {
        val marginPx = with(density) { 12.dp.roundToPx() }
        val verticalGapPx = with(density) { 4.dp.roundToPx() }
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val x = if (layoutDirection == LayoutDirection.Ltr) {
                    (anchorBounds.right - popupContentSize.width)
                        .coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
                } else {
                    anchorBounds.left
                        .coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
                }
                val belowY = anchorBounds.bottom + verticalGapPx
                val aboveY = anchorBounds.top - popupContentSize.height - verticalGapPx
                val y = when {
                    belowY + popupContentSize.height + marginPx <= windowSize.height -> belowY
                    aboveY >= marginPx -> aboveY
                    else -> (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                }
                return IntOffset(x, y)
            }
        }
    }

    val transition = rememberTransition(expandedState, label = "overflow_menu_transition")
    val scale by transition.animateFloat(
        transitionSpec = {
            if (false isTransitioningTo true) tween(160) else tween(110)
        },
        label = "overflow_scale"
    ) { isExpanded -> if (isExpanded) 1f else 0.9f }
    val alpha by transition.animateFloat(
        transitionSpec = {
            if (false isTransitioningTo true) tween(140) else tween(100)
        },
        label = "overflow_alpha"
    ) { isExpanded -> if (isExpanded) 1f else 0f }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true)
    ) {
        Surface(
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                transformOrigin = TransformOrigin(1f, 0f)
            },
            shape = MaterialTheme.shapes.medium,
            color = cs.surfaceContainerHigh,
            contentColor = cs.onSurface,
            tonalElevation = 3.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f))
        ) {
            Column(
                modifier = Modifier
                    .width(IntrinsicSize.Max)
                    .widthIn(min = 200.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun AppOverflowMenuItem(
    text: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val effectiveTint = if (enabled) tint else tint.copy(alpha = 0.38f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(22.dp), tint = effectiveTint)
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = effectiveTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        trailingContent?.invoke()
    }
}

@Composable
internal fun ProcessingRow(text: String, color: Color, modifier: Modifier = Modifier) = Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small)
) {
    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    Text(text, style = MaterialTheme.typography.bodyLarge, color = color)
}

internal fun formatMillis(millis: Int): String {
    val safe = millis.coerceAtLeast(0)
    val sec = (safe / 1000) % 60
    val min = (safe / 60_000) % 60
    return String(charArrayOf(('0'.code + min / 10).toChar(), ('0'.code + min % 10).toChar(), ':', ('0'.code + sec / 10).toChar(), ('0'.code + sec % 10).toChar()))
}
