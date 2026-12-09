package com.example.voicenotes.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.voicenotes.data.AppColor
import com.example.voicenotes.data.AppColorPreference
import com.example.voicenotes.data.DEFAULT_USE_DYNAMIC_COLOR
import com.example.voicenotes.data.ThemeMode

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFC52C5E), onPrimary = Color(0xFFFEF7E8),
    primaryContainer = Color(0xFFFBDCE6), onPrimaryContainer = Color(0xFF58142D),
    secondary = Color(0xFF76555F), onSecondary = Color(0xFFFFF9F5),
    secondaryContainer = Color(0xFFF6E2E9), onSecondaryContainer = Color(0xFF38262D),
    tertiary = Color(0xFF765A43), onTertiary = Color(0xFFFFF9F5),
    tertiaryContainer = Color(0xFFF6E4D4), onTertiaryContainer = Color(0xFF38271A),
    error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFFF9F3), onBackground = Color(0xFF24191D),
    surface = Color(0xFFFFF9F3), onSurface = Color(0xFF24191D),
    surfaceVariant = Color(0xFFF1E2E4), onSurfaceVariant = Color(0xFF4D3D43),
    outline = Color(0xFF806D74), outlineVariant = Color(0xFFD7C2C9),
    scrim = Color(0xFF000000), inverseSurface = Color(0xFF382A30),
    inverseOnSurface = Color(0xFFFBEFF2), inversePrimary = Color(0xFFFFB1C6),
    surfaceDim = Color(0xFFE7DADB), surfaceBright = Color(0xFFFFF9F3),
    surfaceContainerLowest = Color(0xFFFFFCF8), surfaceContainerLow = Color(0xFFFCF1ED),
    surfaceContainer = Color(0xFFF7ECE9), surfaceContainerHigh = Color(0xFFF2E6E4),
    surfaceContainerHighest = Color(0xFFEDE0DF), surfaceTint = Color(0xFFC52C5E)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFFB1C6), onPrimary = Color(0xFF50122B),
    primaryContainer = Color(0xFF6D2540), onPrimaryContainer = Color(0xFFFFDCE8),
    secondary = Color(0xFFDDB9C6), onSecondary = Color(0xFF412832),
    secondaryContainer = Color(0xFF573C46), onSecondaryContainer = Color(0xFFF6DBE5),
    tertiary = Color(0xFFE7BFA0), onTertiary = Color(0xFF432C1B),
    tertiaryContainer = Color(0xFF594230), onTertiaryContainer = Color(0xFFF6DFCC),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1A1217), onBackground = Color(0xFFF5E9EC),
    surface = Color(0xFF1A1217), onSurface = Color(0xFFF5E9EC),
    surfaceVariant = Color(0xFF4F3E47), onSurfaceVariant = Color(0xFFD9C2CB),
    outline = Color(0xFFA38C96), outlineVariant = Color(0xFF4F3E47),
    scrim = Color(0xFF000000), inverseSurface = Color(0xFFF5E9EC),
    inverseOnSurface = Color(0xFF382A30), inversePrimary = Color(0xFFC52C5E),
    surfaceDim = Color(0xFF1A1217), surfaceBright = Color(0xFF44353D),
    surfaceContainerLowest = Color(0xFF140D12), surfaceContainerLow = Color(0xFF21181D),
    surfaceContainer = Color(0xFF291D24), surfaceContainerHigh = Color(0xFF32252C),
    surfaceContainerHighest = Color(0xFF3C2E36), surfaceTint = Color(0xFFFFB1C6)
)

val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontWeight = FontWeight.Bold),
        displayMedium = displayMedium.copy(fontWeight = FontWeight.Bold),
        displaySmall = displaySmall.copy(fontWeight = FontWeight.SemiBold),
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.SemiBold),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(letterSpacing = 0.15.sp)
    )
}

val AIVoiceNotesShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(36.dp)
)
val AIVoiceNotesPillShape = CircleShape

@Immutable
object Spacing {
    val extraSmall = 4.dp; val small = 8.dp; val medium = 12.dp; val large = 16.dp
    val extraLarge = 24.dp; val huge = 32.dp; val enormous = 48.dp; val screenHorizontal = 16.dp
}

val MaterialTheme.spacing: Spacing @Composable @ReadOnlyComposable get() = Spacing

@Immutable
object AIVoiceNotesMotion {
    private val cachedNav = tween<Any>(300, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f))
    private val cachedFade = tween<Any>(200, easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f))
    private val cachedSnappy = spring<Any>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)

    @Suppress("UNCHECKED_CAST") fun <T> navTween() = cachedNav as TweenSpec<T>
    @Suppress("UNCHECKED_CAST") fun <T> fadeTween() = cachedFade as TweenSpec<T>
    @Suppress("UNCHECKED_CAST") fun <T> snappySpring() = cachedSnappy as SpringSpec<T>
}

val isDynamicColorSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
fun AIVoiceNotesTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = DEFAULT_USE_DYNAMIC_COLOR,
    appColor: AppColorPreference = AppColorPreference(useSystem = dynamicColor),
    applySystemBars: Boolean = true,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val blackTheme = themeMode == ThemeMode.BLACK
    val darkTheme = themeMode.isDark(systemDark)
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val colorScheme = remember(context, configuration, darkTheme, blackTheme, appColor) {
        val base = when {
            appColor.useSystem && isDynamicColorSupported ->
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            appColor.manual == AppColor.MONOCHROME -> monochromeColorScheme(darkTheme)
            appColor.manual == AppColor.CUSTOM -> seededColorScheme(Color(appColor.customArgb), darkTheme, preserveSeedTone = true)
            appColor.manual.argb != null -> seededColorScheme(Color(appColor.manual.argb), darkTheme, preserveSeedTone = false)
            darkTheme -> DarkColorScheme
            else -> LightColorScheme
        }
        if (blackTheme) base.withBlackSurface() else base
    }
    val view = LocalView.current
    if (applySystemBars && !view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(colorScheme = colorScheme, typography = AppTypography, shapes = AIVoiceNotesShapes, content = content)
}
