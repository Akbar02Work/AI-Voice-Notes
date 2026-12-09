package com.example.voicenotes.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

internal val BrandAccentSeedColor = Color(0xFFC52C5E)

internal fun ColorScheme.withBlackSurface(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black
)

internal fun seededColorScheme(seed: Color, dark: Boolean, preserveSeedTone: Boolean): ColorScheme {
    val (hue, saturation, value) = rgbToHsv(seed.red, seed.green, seed.blue)
    val seedLightness = value * (1f - saturation / 2f)
    // Preserve the character of dark and light seeds within each theme's contrast range.
    val toneOffset = if (preserveSeedTone) (seedLightness - 0.5f) * 0.24f else 0f

    fun accent(lightness: Float) = Color.hsl(hue, saturation * 0.78f, (lightness + toneOffset).coerceIn(0f, 1f))
    fun surface(lightness: Float) = Color.hsl(hue, saturation * 0.10f, (lightness + toneOffset * 0.15f).coerceIn(0f, 1f))

    val background = surface(if (dark) 0.08f else 0.97f)
    val ink = surface(if (dark) 0.93f else 0.11f)
    val primary = accent(if (dark) 0.77f else 0.36f).contrasting(background, 4.5f)
    val primaryContainer = accent(if (dark) 0.23f else 0.90f)
    val onPrimaryContainer = accent(if (dark) 0.88f else 0.21f).contrasting(primaryContainer, 4.5f)
    val secondaryContainer = surface(if (dark) 0.22f else 0.89f)
    val secondary = accent(if (dark) 0.82f else 0.34f).contrasting(background, 4.5f)
    val onAccent = if (dark) Color.Black else Color.White
    val inverseSurface = surface(if (dark) 0.91f else 0.15f)
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = primary,
        onPrimary = onAccent.contrasting(primary, 4.5f),
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onAccent.contrasting(secondary, 4.5f),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = ink,
        tertiary = primary,
        onTertiary = onAccent.contrasting(primary, 4.5f),
        tertiaryContainer = primaryContainer,
        onTertiaryContainer = onPrimaryContainer,
        background = background,
        onBackground = ink,
        surface = background,
        onSurface = ink,
        surfaceVariant = secondaryContainer,
        onSurfaceVariant = surface(if (dark) 0.76f else 0.32f),
        inverseSurface = inverseSurface,
        inverseOnSurface = surface(if (dark) 0.15f else 0.94f),
        inversePrimary = accent(if (dark) 0.29f else 0.78f).contrasting(inverseSurface, 4.5f),
        surfaceTint = primary,
        surfaceDim = surface(if (dark) 0.07f else 0.86f),
        surfaceBright = surface(if (dark) 0.23f else 0.99f),
        surfaceContainerLowest = surface(if (dark) 0.07f else 0.985f),
        surfaceContainerLow = surface(if (dark) 0.12f else 0.955f),
        surfaceContainer = surface(if (dark) 0.16f else 0.925f),
        surfaceContainerHigh = surface(if (dark) 0.20f else 0.895f),
        surfaceContainerHighest = surface(if (dark) 0.24f else 0.87f),
        outline = surface(if (dark) 0.52f else 0.50f),
        outlineVariant = surface(if (dark) 0.33f else 0.76f),
        scrim = Color.Black
    )
}

internal fun monochromeColorScheme(dark: Boolean): ColorScheme {
    val canvas = if (dark) Color.Black else Color.White
    val ink = if (dark) Color.White else Color.Black
    val panel = if (dark) Color(0xFF0C0C0C) else Color.White
    val inset = if (dark) Color(0xFF151515) else Color(0xFFF6F6F6)
    val strongerInset = if (dark) Color(0xFF1F1F1F) else Color(0xFFEDEDED)
    val secondaryInk = if (dark) Color(0xFFD8D8D8) else Color(0xFF303030)
    val outline = if (dark) Color(0xFF838383) else Color(0xFF757575)
    val divider = if (dark) Color(0xFF353535) else Color(0xFFD5D5D5)
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = ink,
        onPrimary = canvas,
        primaryContainer = inset,
        onPrimaryContainer = ink,
        secondary = ink,
        onSecondary = canvas,
        secondaryContainer = inset,
        onSecondaryContainer = ink,
        tertiary = ink,
        onTertiary = canvas,
        tertiaryContainer = inset,
        onTertiaryContainer = ink,
        background = canvas,
        onBackground = ink,
        surface = panel,
        onSurface = ink,
        surfaceVariant = inset,
        onSurfaceVariant = secondaryInk,
        surfaceTint = Color.Transparent,
        inverseSurface = ink,
        inverseOnSurface = canvas,
        inversePrimary = canvas,
        error = ink,
        onError = canvas,
        errorContainer = inset,
        onErrorContainer = ink,
        outline = outline,
        outlineVariant = divider,
        scrim = Color.Black,
        surfaceBright = panel,
        surfaceDim = canvas,
        surfaceContainerLowest = canvas,
        surfaceContainerLow = panel,
        surfaceContainer = panel,
        surfaceContainerHigh = inset,
        surfaceContainerHighest = strongerInset
    )
}

internal fun Color.contrasting(background: Color, targetRatio: Float): Color {
    val backgroundLuminance = background.luminance()
    fun ratio(color: Color): Float {
        val foregroundLuminance = color.luminance()
        return (maxOf(foregroundLuminance, backgroundLuminance) + 0.05f) /
            (minOf(foregroundLuminance, backgroundLuminance) + 0.05f)
    }
    if (ratio(this) >= targetRatio) return this
    val endpoint = if (ratio(Color.Black) >= ratio(Color.White)) Color.Black else Color.White
    var low = 0f
    var high = 1f
    repeat(8) {
        val mid = (low + high) / 2f
        if (ratio(lerp(this, endpoint, mid)) >= targetRatio) high = mid else low = mid
    }
    return lerp(this, endpoint, high)
}

private fun rgbToHsv(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val saturation = if (max == 0f) 0f else delta / max
    return Triple(hue, saturation, max)
}
