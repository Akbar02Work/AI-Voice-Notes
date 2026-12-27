package com.example.voicenotes.ui.launch

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.voicenotes.R
import com.example.voicenotes.BuildConfig
import com.example.voicenotes.data.ThemeMode
import com.example.voicenotes.data.UserPreferences
import com.example.voicenotes.ui.theme.AIVoiceNotesPillShape
import com.example.voicenotes.ui.theme.AIVoiceNotesTheme
import com.example.voicenotes.ui.theme.spacing
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

private val SplashIconSize = 192.dp
private val WelcomeIconSize = 150.dp
private val WelcomeCardCornerRadius = 28.dp
private const val WelcomeSettleHoldMillis = 240L
private const val RevealSettleHoldMillis = 80L
private const val LoadingMessageDelayMillis = 1_000L
private const val ReadinessTimeoutMillis = 2_000L
private const val WelcomeContractionDurationMillis = 600
private const val WelcomeExitDurationMillis = 260
private const val ContentRevealDurationMillis = 340
private const val StatusFadeInDurationMillis = 160
private const val StatusFadeOutDurationMillis = 150
private const val WelcomeTextStart = 0.56f
private val ExitEasing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

/** Coordinates readiness between the launch overlay and its first real destination. */
internal val LocalLaunchContentReady = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun ReportLaunchContentReady(ready: Boolean) {
    val reportReady = LocalLaunchContentReady.current
    LaunchedEffect(ready, reportReady) {
        if (ready && reportReady != null) {
            withFrameNanos { }
            reportReady()
        }
    }
}

/** One launch overlay above the real destination; disposes all launch observers once complete. */
@Composable
internal fun AnimatedLaunchScreen(
    userPrefs: UserPreferences?,
    platformSplashFinished: Boolean,
    platformIcon: () -> PlatformLaunchIcon?,
    platformBackground: Color,
    launchSession: LaunchSession,
    launchDarkTheme: Boolean,
    animateLaunch: Boolean,
    onWelcomeSeen: () -> Unit,
    content: @Composable (entryVisible: Boolean) -> Unit
) {
    var completedSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var dismissedWelcomeSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val finished = launchSession.isFinished(completedSessionId)
    val dismissWelcome = dismissedWelcomeSessionId == launchSession.id
    val routeKey = userPrefs?.isOnboardingCompleted
    var contentReady by remember(routeKey) { mutableStateOf(false) }
    val reportReady = remember(routeKey) { { contentReady = true } }
    // The readiness deadline belongs to this destination; preference load time does not consume it.
    var loadingFallbackReady by remember(routeKey, dismissWelcome) { mutableStateOf(false) }
    val destination = launchDestination(
        isPreferencesLoaded = userPrefs != null,
        isOnboardingCompleted = userPrefs?.isOnboardingCompleted == true,
        welcomeSeen = userPrefs?.isLaunchWelcomeSeen == true,
        welcomeDismissed = dismissWelcome,
        loadingFallbackReady = loadingFallbackReady
    )
    val showOverlay = launchOverlayVisible(destination, finished, animateLaunch)
    val entryVisible = !showOverlay

    Box(Modifier.fillMaxSize()) {
        // Keep the destination in one stable slot so finishing launch never recreates navigation.
        if (entryVisible || destination == LaunchDestination.Content) {
            Box(
                if (entryVisible) Modifier else Modifier
                    .clearAndSetSemantics {}
                    .focusProperties { canFocus = false }
                    .focusGroup()
            ) {
                CompositionLocalProvider(
                    LocalLaunchContentReady provides if (!contentReady && !finished) reportReady else null
                ) {
                    content(entryVisible)
                }
            }
        }
        // All observers, timers, Animatables, and Canvas live only while the overlay is active.
        if (showOverlay) {
            LaunchOverlay(
                userPrefs = userPrefs,
                destination = destination,
                dismissWelcome = dismissWelcome,
                contentReady = contentReady,
                loadingFallbackReady = loadingFallbackReady,
                platformSplashFinished = platformSplashFinished,
                platformIcon = platformIcon,
                platformBackground = platformBackground,
                launchDarkTheme = launchDarkTheme,
                animateLaunch = animateLaunch,
                onLoadingFallbackReady = { loadingFallbackReady = true },
                onDismissWelcome = {
                    if (dismissedWelcomeSessionId != launchSession.id) {
                        dismissedWelcomeSessionId = launchSession.id
                        onWelcomeSeen()
                    }
                },
                onComplete = {
                    completedSessionId = launchSession.id
                    if (dismissWelcome || userPrefs?.isOnboardingCompleted == true) onWelcomeSeen()
                }
            )
        }
    }
}

@Composable
private fun LaunchOverlay(
    userPrefs: UserPreferences?,
    destination: LaunchDestination,
    dismissWelcome: Boolean,
    contentReady: Boolean,
    loadingFallbackReady: Boolean,
    platformSplashFinished: Boolean,
    platformIcon: () -> PlatformLaunchIcon?,
    platformBackground: Color,
    launchDarkTheme: Boolean,
    animateLaunch: Boolean,
    onLoadingFallbackReady: () -> Unit,
    onDismissWelcome: () -> Unit,
    onComplete: () -> Unit
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val active = lifecycleState == Lifecycle.State.RESUMED
    val reduceMotion = rememberSystemReduceMotion()
    var iconBounds by remember { mutableStateOf<Rect?>(null) }
    var launchHoldElapsed by remember { mutableStateOf(false) }
    var showLoadingMessage by remember { mutableStateOf(false) }
    val contraction = remember { Animatable(0f) }
    val reveal = remember { Animatable(0f) }
    val welcomeAlpha = remember { Animatable(1f) }
    val latestOnComplete by rememberUpdatedState(onComplete)
    val latestOnFallback by rememberUpdatedState(onLoadingFallbackReady)
    val skipMotion = reduceMotion || !animateLaunch
    val routeKey = userPrefs?.isOnboardingCompleted
    val waitingAtWelcome = destination == LaunchDestination.Welcome
    val showWelcome = waitingAtWelcome || (dismissWelcome && userPrefs?.isOnboardingCompleted == false)
    val contracted by remember { derivedStateOf { contraction.value == 1f } }
    val revealStarted by remember { derivedStateOf { reveal.value > 0f } }
    val showLaunchStatus = showLoadingMessage && !showWelcome && !revealStarted && !contentReady
    val welcomeSettled = contracted || (skipMotion && platformSplashFinished)
    val welcomeInteractive = platformSplashFinished && active && waitingAtWelcome && welcomeSettled
    val ready = platformSplashFinished &&
        (skipMotion || launchHoldElapsed) &&
        launchCanReveal(destination, contentReady, loadingFallbackReady, motionEnabled = !skipMotion) &&
        (!waitingAtWelcome || skipMotion || iconBounds != null)

    // Use a shorter beat on repeat launches so returning to notes feels instant, while keeping
    // the full settle beat for the first-run welcome contraction.
    val holdMillis = if (waitingAtWelcome) WelcomeSettleHoldMillis else RevealSettleHoldMillis
    LaunchedEffect(lifecycle, platformSplashFinished, skipMotion, destination) {
        if (skipMotion) {
            launchHoldElapsed = true
        } else if (platformSplashFinished && destination != LaunchDestination.Loading && !launchHoldElapsed) {
            lifecycle.afterForegroundDelay(holdMillis) { launchHoldElapsed = true }
        }
    }

    LaunchedEffect(lifecycle, platformSplashFinished) {
        if (platformSplashFinished && !showLoadingMessage) {
            lifecycle.afterForegroundDelay(LoadingMessageDelayMillis) { showLoadingMessage = true }
        }
    }

    val awaitingDestination = !waitingAtWelcome && userPrefs != null && !contentReady && !loadingFallbackReady
    LaunchedEffect(lifecycle, platformSplashFinished, awaitingDestination, routeKey, dismissWelcome) {
        if (platformSplashFinished && awaitingDestination) {
            lifecycle.afterForegroundDelay(ReadinessTimeoutMillis) { latestOnFallback() }
        }
    }

    LaunchedEffect(lifecycle, ready, routeKey, destination, skipMotion) {
        if (!ready) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            when (destination) {
                LaunchDestination.Welcome -> if (skipMotion) contraction.snapTo(1f) else {
                    contraction.animateTo(
                        1f,
                        tween((WelcomeContractionDurationMillis * (1f - contraction.value)).toInt(), easing = LinearEasing)
                    )
                }
                LaunchDestination.Content -> {
                    if (!skipMotion) {
                        withFrameNanos { }
                        if (showWelcome) {
                            welcomeAlpha.animateTo(0f, tween(WelcomeExitDurationMillis, easing = ExitEasing))
                        } else {
                            reveal.animateTo(
                                1f,
                                tween((ContentRevealDurationMillis * (1f - reveal.value)).toInt(), easing = LinearEasing)
                            )
                        }
                    }
                    latestOnComplete()
                }
                LaunchDestination.Loading -> Unit
            }
        }
    }

    // Block touches through the transparent cutout until the transition completes.
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    )
    // Follow the phone theme to match the system splash seamlessly.
    AIVoiceNotesTheme(
        themeMode = if (launchDarkTheme) ThemeMode.DARK else ThemeMode.LIGHT,
        dynamicColor = false,
        applySystemBars = false
    ) {
        val context = LocalContext.current
        val density = LocalDensity.current.density
        val logoSizePx = remember(density) {
            (SplashIconSize.value * density).roundToInt().coerceIn(256, LAUNCH_LOGO_BITMAP_SIZE_PX)
        }
        val logo = remember(context, logoSizePx) { renderLaunchLogoBitmap(context, logoSizePx) }
        val fallbackMask = remember { platformLaunchMask() }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val a = welcomeAlpha.value
                alpha = a
                if (a < 1f) {
                    val scale = 0.96f + 0.04f * a
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - a) * -16.dp.toPx()
                }
            }
        ) {
            if (showWelcome) {
                LaunchWelcomeContent(
                    background = platformBackground,
                    progress = contraction.asState(),
                    settled = welcomeSettled,
                    interactive = welcomeInteractive,
                    onContinue = onDismissWelcome
                ) {
                    val iconModifier = Modifier.width(WelcomeIconSize).aspectRatio(1f)
                    if (welcomeSettled) {
                        Canvas(iconModifier) {
                            drawLaunchLogo(logo, Rect(Offset.Zero, size), platformIcon()?.mask ?: fallbackMask)
                        }
                    } else {
                        Spacer(
                            iconModifier.onGloballyPositioned {
                                val next = Rect(it.positionInWindow(), Size(it.size.width.toFloat(), it.size.height.toFloat()))
                                if (iconBounds != next) iconBounds = next
                            }
                        )
                    }
                }
            }
            if (!showWelcome || !welcomeSettled) {
                LaunchArtwork(
                    welcome = showWelcome,
                    contraction = contraction.asState(),
                    reveal = reveal.asState(),
                    iconBounds = { iconBounds },
                    platformIcon = platformIcon,
                    background = platformBackground,
                    logo = logo,
                    fallbackMask = fallbackMask
                )
            }
            AnimatedVisibility(
                visible = showLaunchStatus,
                modifier = Modifier.align(Alignment.Center).padding(top = 216.dp),
                enter = fadeIn(tween(if (reduceMotion) 0 else StatusFadeInDurationMillis)),
                exit = fadeOut(tween(if (reduceMotion) 0 else StatusFadeOutDurationMillis))
            ) {
                Text(
                    text = stringResource(R.string.launch_loading_status),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
    }
    // Back leaves the standalone welcome normally; covered content cannot navigate while masked.
    BackHandler(enabled = destination == LaunchDestination.Content) {}
}

private suspend fun Lifecycle.afterForegroundDelay(millis: Long, action: () -> Unit) {
    var remaining = millis
    var elapsed = false
    repeatOnLifecycle(Lifecycle.State.RESUMED) {
        if (elapsed) return@repeatOnLifecycle
        val startedAt = SystemClock.uptimeMillis()
        try {
            delay(remaining)
            elapsed = true
            action()
        } finally {
            remaining = (remaining - (SystemClock.uptimeMillis() - startedAt)).coerceAtLeast(0L)
        }
    }
}

@Composable
private fun LaunchWelcomeContent(
    background: Color,
    progress: State<Float>,
    settled: Boolean,
    interactive: Boolean,
    onContinue: () -> Unit,
    icon: @Composable () -> Unit
) {
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxSize().background(background).safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        val revealModifier = (if (interactive) Modifier else Modifier.clearAndSetSemantics {}).graphicsLayer {
            val textProgress = if (settled) 1f else {
                FastOutSlowInEasing.transform(((progress.value - WelcomeTextStart) / (1f - WelcomeTextStart)).coerceIn(0f, 1f))
            }
            alpha = textProgress
            translationY = (1f - textProgress) * 24.dp.toPx()
        }
        // Icon and copy stay optically centred; the call to action sits in the thumb zone at the bottom.
        Column(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState(), enabled = interactive)
                .heightIn(min = maxHeight)
                .padding(start = spacing.extraLarge, end = spacing.extraLarge, top = spacing.huge, bottom = spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))
            icon()
            Spacer(Modifier.height(spacing.huge))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.medium),
                modifier = revealModifier
            ) {
                Text(stringResource(R.string.launch_welcome_title), style = MaterialTheme.typography.headlineMedium, color = cs.onBackground, textAlign = TextAlign.Center)
                Text(stringResource(if (BuildConfig.CLOUD_API_BASE_URL.isBlank()) R.string.launch_welcome_subtitle_local else R.string.launch_welcome_subtitle), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.weight(1f).heightIn(min = spacing.huge))
            Button(
                onClick = onContinue,
                enabled = interactive,
                shape = AIVoiceNotesPillShape,
                modifier = revealModifier.fillMaxWidth().height(56.dp)
            ) {
                Text(stringResource(R.string.launch_welcome_continue), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun LaunchArtwork(
    welcome: Boolean,
    contraction: State<Float>,
    reveal: State<Float>,
    iconBounds: () -> Rect?,
    platformIcon: () -> PlatformLaunchIcon?,
    background: Color,
    logo: ImageBitmap,
    fallbackMask: Path
) {
    var canvasOrigin by remember { mutableStateOf(Offset.Zero) }
    Canvas(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin ->
                val next = origin.positionInWindow()
                if (canvasOrigin != next) canvasOrigin = next
            }
            .graphicsLayer {
                if (!welcome) {
                    val progress = reveal.value
                    // Pre-warm the offscreen buffer on reveal frame 1 instead of mid-expansion at RevealStart.
                    compositingStrategy = if (progress > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    alpha = launchRevealFrame(progress, 1f).overlayAlpha
                }
            }
    ) {
        val currentPlatformIcon = platformIcon()
        val mask = currentPlatformIcon?.mask ?: fallbackMask
        val baseLogo = minOf(SplashIconSize.toPx(), size.minDimension)
        val start = currentPlatformIcon?.bounds?.translate(-canvasOrigin) ?: Rect(
            center.x - baseLogo / 2f, center.y - baseLogo / 2f,
            center.x + baseLogo / 2f, center.y + baseLogo / 2f
        )
        val target = iconBounds()?.translate(-canvasOrigin)
        if (welcome && target != null) {
            val contractionValue = contraction.value
            val progress = FastOutSlowInEasing.transform(contractionValue)
            val push = sin(contractionValue * Math.PI).toFloat() * 12.dp.toPx()
            val backdropAlpha = ((WelcomeTextStart - contractionValue) / 0.24f).coerceIn(0f, 1f)
            val rect = Rect(
                target.left * progress, target.top * progress,
                size.width + (target.right - size.width) * progress,
                size.height + (target.bottom - size.height) * progress
            )
            drawRoundRect(background.copy(alpha = backdropAlpha), rect.topLeft, rect.size, CornerRadius(WelcomeCardCornerRadius.toPx() * progress))
            val imageRect = Rect(
                start.left + (target.left - start.left) * progress,
                start.top + (target.top - start.top) * progress + push,
                start.right + (target.right - start.right) * progress,
                start.bottom + (target.bottom - start.bottom) * progress + push
            )
            drawLaunchLogo(logo, imageRect, mask)
        } else {
            drawRect(background)
            val revealValue = reveal.value
            val targetScale = launchRevealScale(size.width, size.height, minOf(start.width, start.height), start.center.x, start.center.y)
            val frame = launchRevealFrame(revealValue, targetScale)
            val halfW = start.width * frame.scale / 2f
            val halfH = start.height * frame.scale / 2f
            val imageRect = Rect(start.center.x - halfW, start.center.y - halfH, start.center.x + halfW, start.center.y + halfH)
            if (revealValue > RevealStart) drawLaunchMask(mask, imageRect)
            drawLaunchLogo(logo, imageRect, mask, alpha = frame.iconAlpha)
        }
    }
}

internal fun DrawScope.drawLaunchLogo(logo: ImageBitmap, rect: Rect, mask: Path, alpha: Float = 1f) {
    if (alpha <= 0f || rect.width <= 0f || rect.height <= 0f) return
    withIconCoordinates(rect) {
        clipPath(mask) {
            withTransform({ scale(1f / logo.width, 1f / logo.height, pivot = Offset.Zero) }) {
                drawImage(logo, alpha = alpha, filterQuality = FilterQuality.Medium)
            }
        }
    }
}

internal fun DrawScope.drawLaunchMask(mask: Path, rect: Rect) {
    withIconCoordinates(rect) { drawPath(mask, Color.Black, blendMode = BlendMode.DstOut) }
}

private fun DrawScope.withIconCoordinates(rect: Rect, draw: DrawScope.() -> Unit) {
    withTransform({
        translate(rect.left, rect.top)
        scale(rect.width, rect.height, pivot = Offset.Zero)
    }) { draw() }
}
