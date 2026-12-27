package com.example.voicenotes.ui.launch

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import androidx.core.graphics.createBitmap
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Path as AndroidPath
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.window.SplashScreenView
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.splashscreen.SplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.voicenotes.R
import java.nio.ByteBuffer

internal const val LAUNCH_LOGO_BITMAP_SIZE_PX = 768

/** Actual platform splash geometry; Compose always draws crisp original artwork, never a screenshot. */
internal data class PlatformLaunchIcon(val bounds: Rect, val mask: Path)

internal class PlatformSplashState(val animateLaunch: Boolean) {
    var rootContentReady = false
    var finished by mutableStateOf(!animateLaunch)
        internal set
    var icon by mutableStateOf<PlatformLaunchIcon?>(null)
        internal set
}

/** Wires AndroidX SplashScreen handoff to Compose and guarantees listener cleanup on destroy. */
internal fun ComponentActivity.bindAnimatedSplash(
    splashScreen: SplashScreen,
    launchSession: LaunchSession,
    onApi31To32SplashRemoved: () -> Unit
): PlatformSplashState {
    val state = PlatformSplashState(animateLaunch = launchSession.claimAnimation())
    splashScreen.setKeepOnScreenCondition { !state.rootContentReady }

    val stopPreparing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && state.animateLaunch) {
        (window.decorView as? ViewGroup)?.let { decor ->
            preparePlatformLaunchSurface(decor) { state.icon = it }
        }
    } else null

    if (stopPreparing != null) {
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) stopPreparing()
        })
    }

    splashScreen.setOnExitAnimationListener { provider ->
        stopPreparing?.invoke()
        val wasPending = !state.finished
        try {
            if (wasPending && state.icon == null) {
                state.icon = capturePlatformLaunchIcon(provider.iconView)
            }
        } catch (error: RuntimeException) {
            Log.w("VoiceNotesLaunch", "Could not measure platform splash icon", error)
        } finally {
            // Remove the copied splash immediately without waiting for another Compose frame.
            provider.remove()
            if (Build.VERSION.SDK_INT in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2) {
                // The API 31-32 compat library reapplies the XML theme's bar flags on removal.
                onApi31To32SplashRemoved()
            }
            state.finished = true
        }
    }
    return state
}

internal fun capturePlatformLaunchIcon(view: View): PlatformLaunchIcon? {
    if (view.width <= 0 || view.height <= 0) return null
    val loc = IntArray(2).also { view.getLocationInWindow(it) }
    val mask = platformLaunchMask()
    if (view is SurfaceView) {
        // SystemUI owns pixels on this surface; the view itself is the full mask viewport.
        return PlatformLaunchIcon(
            Rect(loc[0].toFloat(), loc[1].toFloat(), (loc[0] + view.width).toFloat(), (loc[1] + view.height).toFloat()),
            mask
        )
    }
    val bitmap = createBitmap(view.width, view.height, Bitmap.Config.ALPHA_8)
    val crop = try {
        view.draw(Canvas(bitmap))
        val pixels = ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(pixels)
        launchIconContentBounds(bitmap.width, bitmap.height, bitmap.rowBytes, pixels.array())
    } finally {
        bitmap.recycle()
    } ?: return null
    return PlatformLaunchIcon(
        Rect((loc[0] + crop.left).toFloat(), (loc[1] + crop.top).toFloat(), (loc[0] + crop.right).toFloat(), (loc[1] + crop.bottom).toFloat()),
        mask
    )
}

@RequiresApi(Build.VERSION_CODES.S)
internal fun preparePlatformLaunchSurface(decor: ViewGroup, onIcon: (PlatformLaunchIcon) -> Unit): () -> Unit {
    val listener = object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            for (index in 0 until decor.childCount) {
                val splash = decor.getChildAt(index) as? SplashScreenView ?: continue
                val surface = splash.iconView as? SurfaceView ?: continue
                val icon = capturePlatformLaunchIcon(surface) ?: continue
                onIcon(icon)
                // Let Compose fill the background from the copied view's first draw to avoid blank frames.
                splash.background = null
                decor.viewTreeObserver.removeOnPreDrawListener(this)
                break
            }
            return true
        }
    }
    decor.viewTreeObserver.addOnPreDrawListener(listener)
    return { if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnPreDrawListener(listener) }
}

internal fun platformLaunchMask(): Path =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) Path().apply { addOval(Rect(0f, 0f, 1f, 1f)) }
    else adaptiveIconMask()

@RequiresApi(Build.VERSION_CODES.S)
private fun adaptiveIconMask(): Path {
    val adaptive = AdaptiveIconDrawable(ColorDrawable(), ColorDrawable()).apply { setBounds(0, 0, 1000, 1000) }
    return AndroidPath(adaptive.iconMask).apply {
        transform(Matrix().apply { setScale(0.001f, 0.001f) })
    }.asComposePath()
}

/** Renders the shared launch drawable once into an ImageBitmap for crisp, group-alpha Compose drawing. */
internal fun renderLaunchLogoBitmap(context: Context, sizePx: Int = LAUNCH_LOGO_BITMAP_SIZE_PX): ImageBitmap {
    val drawable = checkNotNull(AppCompatResources.getDrawable(context, R.drawable.voice_notes_launch_logo))
    val bitmap = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(Canvas(bitmap))
    return bitmap.asImageBitmap()
}

internal fun Context.isSystemReduceMotionEnabled(): Boolean = readSystemReduceMotion(contentResolver)

@Composable
internal fun rememberSystemReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val view = LocalView.current
    var reduceMotion by remember(resolver) { mutableStateOf(readSystemReduceMotion(resolver)) }
    DisposableEffect(resolver, view) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { reduceMotion = readSystemReduceMotion(resolver) }
        }
        val registered = runCatching {
            resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        }.isSuccess
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) reduceMotion = readSystemReduceMotion(resolver)
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        reduceMotion = readSystemReduceMotion(resolver)
        onDispose {
            if (registered) resolver.unregisterContentObserver(observer)
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
        }
    }
    return reduceMotion
}

private fun readSystemReduceMotion(resolver: ContentResolver): Boolean = runCatching {
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)
