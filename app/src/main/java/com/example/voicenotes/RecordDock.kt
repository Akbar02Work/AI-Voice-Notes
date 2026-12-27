package com.example.voicenotes

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.example.voicenotes.ui.theme.*
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

private const val WAVEFORM_BAR_COUNT = 26
private val RECORD_FAB_HEIGHT = 72.dp
private val RECORD_DOCK_HEIGHT = 72.dp
private val RECORD_ACTION_BUTTON_SIZE = 52.dp

@Composable
internal fun FloatingRecordingTimerPill(
    durationMsFlow: StateFlow<Long>,
    cloud: Boolean,
    canTranscribe: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val durationMs by durationMsFlow.collectAsStateWithLifecycle()
    val formatted = remember(durationMs / 1_000L) { formatRecordingDuration(durationMs) }
    val hint = when {
        canTranscribe && durationMs < MIN_RECORDING_DURATION_MS -> stringResource(R.string.recording_minimum)
        cloud && durationMs > 30 * 60_000L -> stringResource(R.string.recording_cloud_over)
        cloud && durationMs >= 29 * 60_000L -> stringResource(R.string.recording_cloud_limit)
        else -> null
    }
    val timerDesc = stringResource(R.string.cd_recording_timer, formatted)
    val dotAlpha = if (reducedMotion) {
        1f
    } else {
        rememberInfiniteTransition(label = "rec_dot").animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "rec_dot_alpha"
        ).value
    }

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = timerDesc },
        shape = CircleShape,
        color = cs.surfaceContainerHigh,
        contentColor = cs.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = dotAlpha }
                    .clip(CircleShape)
                    .background(cs.error)
            )
            Text(
                text = formatted,
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                color = cs.onSurface,
                maxLines = 1
            )
            if (hint != null) {
                Text(hint, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
internal fun RecordDock(
    isRecording: Boolean,
    expanded: Boolean,
    amplitudeFlow: StateFlow<Float>,
    reducedMotion: Boolean,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onCancelRecording: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme

    // In the light scheme primaryContainer is a pale tint that barely reads as the main action;
    // the filled primary keeps Record the strongest element on screen. Dark keeps its deep container.
    val lightScheme = cs.surface.luminance() > 0.5f
    val idleContainer = if (lightScheme) cs.primary else cs.primaryContainer
    val idleContent = if (lightScheme) cs.onPrimary else cs.onPrimaryContainer
    val containerColor by animateColorAsState(
        targetValue = if (isRecording) cs.surfaceContainerHigh else idleContainer,
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "dock_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isRecording) cs.onSurface else idleContent,
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "dock_fg"
    )
    val tonalElevation by animateDpAsState(
        targetValue = if (isRecording) 3.dp else 2.dp,
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "dock_tonal"
    )

    val sizeSpring = remember {
        spring<IntSize>(
            dampingRatio = 0.86f,
            stiffness = 420f
        )
    }

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        shadowElevation = 6.dp
    ) {
        AnimatedContent(
            targetState = isRecording,
            contentAlignment = Alignment.Center,
            transitionSpec = {
                val enter = fadeIn(tween(durationMillis = if (reducedMotion) 0 else 180, delayMillis = if (reducedMotion) 0 else 60))
                val exit = fadeOut(tween(durationMillis = if (reducedMotion) 0 else 90))
                val sizeTransform = SizeTransform(clip = true) { _, _ ->
                    if (reducedMotion) snap() else sizeSpring
                }
                (enter togetherWith exit) using sizeTransform
            },
            label = "record_dock_morph"
        ) { recording ->
            if (recording) {
                ActiveRecordingBarContent(
                    amplitudeFlow = amplitudeFlow,
                    reducedMotion = reducedMotion,
                    onCancel = onCancelRecording,
                    onStop = onStopRecording
                )
            } else {
                IdleRecordFabContent(
                    expanded = expanded,
                    reducedMotion = reducedMotion,
                    onClick = onStartRecording
                )
            }
        }
    }
}

@Composable
private fun IdleRecordFabContent(
    expanded: Boolean,
    reducedMotion: Boolean,
    onClick: () -> Unit
) {
    val idleDesc = stringResource(R.string.cd_notes_list_fab_idle)
    val recordLabel = stringResource(R.string.notes_list_fab_record)
    Row(
        modifier = Modifier
            .height(RECORD_FAB_HEIGHT)
            .widthIn(min = RECORD_FAB_HEIGHT)
            .clickable(
                role = Role.Button,
                onClickLabel = recordLabel,
                onClick = onClick
            )
            .semantics { contentDescription = idleDesc }
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Mic,
            contentDescription = null,
            modifier = Modifier.size(28.dp)
        )
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(if (reducedMotion) 0 else 150, delayMillis = if (reducedMotion) 0 else 40)) +
                expandHorizontally(
                    animationSpec = if (reducedMotion) snap() else AIVoiceNotesMotion.snappySpring(),
                    expandFrom = Alignment.Start
                ),
            exit = fadeOut(tween(if (reducedMotion) 0 else 90)) +
                shrinkHorizontally(
                    animationSpec = if (reducedMotion) snap() else AIVoiceNotesMotion.snappySpring(),
                    shrinkTowards = Alignment.Start
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = recordLabel,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    softWrap = false
                )
                Spacer(Modifier.width(6.dp))
            }
        }
    }
}

@Composable
private fun ActiveRecordingBarContent(
    amplitudeFlow: StateFlow<Float>,
    reducedMotion: Boolean,
    onCancel: () -> Unit,
    onStop: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RECORD_DOCK_HEIGHT)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalIconButton(
            onClick = onCancel,
            modifier = Modifier.size(RECORD_ACTION_BUTTON_SIZE),
            shape = CircleShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = cs.surfaceContainerHighest,
                contentColor = cs.onSurfaceVariant
            )
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.cd_recording_cancel),
                modifier = Modifier.size(24.dp)
            )
        }

        RecordingWaveform(
            amplitudeFlow = amplitudeFlow,
            reducedMotion = reducedMotion,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
                .height(38.dp)
        )

        FilledIconButton(
            onClick = onStop,
            modifier = Modifier.size(RECORD_ACTION_BUTTON_SIZE),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = cs.error,
                contentColor = cs.onError
            )
        ) {
            Icon(
                imageVector = Icons.Default.Stop,
                contentDescription = stringResource(R.string.cd_notes_list_fab_recording),
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

@Composable
private fun RecordingWaveform(
    amplitudeFlow: StateFlow<Float>,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val activeBarColor = cs.primary
    val idleBarColor = cs.onSurfaceVariant.copy(alpha = 0.28f)
    val waveformDesc = stringResource(R.string.cd_recording_waveform)

    val history = remember { FloatArray(WAVEFORM_BAR_COUNT) }
    val displayed = remember { FloatArray(WAVEFORM_BAR_COUNT) }
    var drawFrame by remember { mutableIntStateOf(0) }
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(amplitudeFlow, reducedMotion) {
        amplitudeFlow.collect { sample ->
            for (i in 0 until WAVEFORM_BAR_COUNT - 1) {
                history[i] = history[i + 1]
            }
            history[WAVEFORM_BAR_COUNT - 1] = sample
            if (reducedMotion) {
                for (i in 0 until WAVEFORM_BAR_COUNT) {
                    displayed[i] = history[i]
                }
                drawFrame++
            }
        }
    }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        var lastNanos = 0L
        while (isActive) {
            withFrameNanos { frameNanos ->
                val dt = if (lastNanos == 0L) 0.016f else ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = frameNanos
                phase += dt * 3.4f
                val alpha = 1f - exp(-dt * 24f)
                for (i in 0 until WAVEFORM_BAR_COUNT) {
                    displayed[i] += (history[i] - displayed[i]) * alpha
                }
                drawFrame++
            }
        }
    }

    Canvas(
        modifier = modifier.semantics { contentDescription = waveformDesc }
    ) {
        val tick = drawFrame
        if (tick < 0) return@Canvas

        val count = WAVEFORM_BAR_COUNT
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val slotWidth = width / count
        val barWidth = (slotWidth * 0.56f).coerceIn(3.dp.toPx(), 4.dp.toPx())
        val radius = barWidth * 0.5f
        val cornerRadius = CornerRadius(radius, radius)
        val centerY = height * 0.5f
        val minBarHeight = (barWidth * 1.15f).coerceAtMost(height)
        val maxExtraHeight = (height - minBarHeight).coerceAtLeast(0f)
        val halfCount = (count - 1) * 0.5f

        for (i in 0 until count) {
            val rawLevel = displayed[i].coerceIn(0f, 1f)
            val distFromCenter = abs(i - halfCount) / halfCount
            val edgeEnvelope = 1f - 0.18f * distFromCenter * distFromCenter
            val idleRipple = if (reducedMotion) 0.08f else (0.09f + 0.035f * sin(phase + i * 0.55f))
            val effectiveLevel = (rawLevel * edgeEnvelope + idleRipple * (1f - rawLevel * 0.85f)).coerceIn(0f, 1f)
            val barHeight = minBarHeight + maxExtraHeight * effectiveLevel
            val left = i * slotWidth + (slotWidth - barWidth) * 0.5f
            val top = centerY - barHeight * 0.5f
            val colorBlend = ((rawLevel - 0.03f) / 0.28f).coerceIn(0f, 1f)
            val barColor = lerp(idleBarColor, activeBarColor, colorBlend)

            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = cornerRadius
            )
        }
    }
}
