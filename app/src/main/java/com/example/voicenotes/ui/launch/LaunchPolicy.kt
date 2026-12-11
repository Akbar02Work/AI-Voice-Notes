package com.example.voicenotes.ui.launch

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.unit.IntRect
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max

internal const val RevealStart = 0.18f
private val RevealExpandEasing = CubicBezierEasing(0.32f, 0f, 0.18f, 1f)

/** Retained with SettingsViewModel across configuration recreation, renewed on fresh process. */
internal class LaunchSession(val id: String = UUID.randomUUID().toString()) {
    private var claimed = false

    fun claimAnimation(): Boolean = !claimed.also { claimed = true }
    fun isFinished(completedSessionId: String?): Boolean = completedSessionId == id
}

internal enum class LaunchDestination { Loading, Welcome, Content }

internal fun launchCanReveal(
    destination: LaunchDestination,
    contentReady: Boolean,
    loadingFallbackReady: Boolean,
    motionEnabled: Boolean = true
): Boolean = when (destination) {
    LaunchDestination.Loading -> false
    LaunchDestination.Welcome -> true
    LaunchDestination.Content -> !motionEnabled || contentReady || loadingFallbackReady
}

internal fun launchOverlayVisible(
    destination: LaunchDestination,
    finished: Boolean,
    animateLaunch: Boolean
): Boolean = !finished &&
    (animateLaunch || destination == LaunchDestination.Loading || destination == LaunchDestination.Welcome)

internal fun launchDestination(
    isPreferencesLoaded: Boolean,
    isOnboardingCompleted: Boolean,
    welcomeSeen: Boolean,
    welcomeDismissed: Boolean = false,
    loadingFallbackReady: Boolean = false
): LaunchDestination = when {
    !isPreferencesLoaded -> LaunchDestination.Loading
    isOnboardingCompleted || welcomeDismissed || welcomeSeen || loadingFallbackReady -> LaunchDestination.Content
    else -> LaunchDestination.Welcome
}

/** Cover the farthest viewport corner, including platform icons not centered in the app's window. */
internal fun launchRevealScale(
    width: Float,
    height: Float,
    logoSize: Float,
    centerX: Float = width / 2f,
    centerY: Float = height / 2f
): Float = if (logoSize > 0f) {
    val radius = hypot(max(centerX, width - centerX), max(centerY, height - centerY))
    max(1f, 2f * radius * 1.05f / logoSize)
} else 1f

internal data class LaunchRevealFrame(val scale: Float, val iconAlpha: Float, val overlayAlpha: Float)

internal fun launchRevealFrame(progress: Float, targetScale: Float): LaunchRevealFrame {
    val time = progress.coerceIn(0f, 1f)
    if (time == 1f) return LaunchRevealFrame(targetScale, 0f, 0f)
    val scale = if (time < RevealStart) {
        1f - 0.06f * FastOutSlowInEasing.transform(time / RevealStart)
    } else {
        0.94f + (targetScale - 0.94f) * RevealExpandEasing.transform((time - RevealStart) / (1f - RevealStart))
    }
    return LaunchRevealFrame(
        scale = scale,
        // Dissolve the illustration smoothly before the adaptive mask expands across the screen.
        iconAlpha = 1f - smoothstep((time - RevealStart) / 0.14f),
        overlayAlpha = 1f - smoothstep((time - 0.86f) / 0.14f)
    )
}

private fun smoothstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Crop platform padding, preserving the actual visible icon's location and dimensions. */
internal fun launchIconContentBounds(width: Int, height: Int, rowBytes: Int, alpha: ByteArray): IntRect? {
    if (width <= 0 || height <= 0 || rowBytes < width || alpha.size != rowBytes * height) return null
    var left = width; var top = height; var right = -1; var bottom = -1
    for (y in 0 until height) {
        val row = y * rowBytes
        var first = 0
        while (first < width && alpha[row + first] == 0.toByte()) first++
        if (first == width) continue
        var last = width - 1
        while (last > first && alpha[row + last] == 0.toByte()) last--
        left = minOf(left, first); top = minOf(top, y); right = maxOf(right, last); bottom = y
    }
    return if (right >= left && bottom >= top) IntRect(left, top, right + 1, bottom + 1) else null
}
