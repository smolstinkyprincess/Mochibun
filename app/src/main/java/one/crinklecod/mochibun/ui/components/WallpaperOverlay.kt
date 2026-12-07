package one.crinklecod.mochibun.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import one.crinklecod.mochibun.R

/**
 * 240 × 400 native-grid transparent PNG wallpaper overlays located in drawable-nodpi.
 * Every pixel in these Docomo-inspired overlays sits on a 2×2 grid on the 480×800 AT-M120 display,
 * so decoding at native 240×400 and drawing with [FilterQuality.None] is bit-identical to 480×800
 * while cutting CPU + GPU texture RAM by 75% (~768 KB vs ~3.0 MB).
 */
val WALLPAPER_OVERLAY_DRAWABLES = intArrayOf(
    R.drawable.wallpaper_overlay_1,
    R.drawable.wallpaper_overlay_2,
    R.drawable.wallpaper_overlay_3,
    R.drawable.wallpaper_overlay_4,
)

private const val MAX_OVERLAY_WIDTH = 240
private const val MAX_OVERLAY_HEIGHT = 400

private val overlayCacheLock = Any()

@Volatile
private var cachedOverlay: Pair<Int, ImageBitmap>? = null

private val overlayTrimVersion = MutableStateFlow(0)

private fun peekCachedWallpaperOverlay(@DrawableRes overlayRes: Int): ImageBitmap? =
    cachedOverlay?.takeIf { it.first == overlayRes }?.second

private fun decodeWallpaperOverlay(context: Context, @DrawableRes overlayRes: Int): ImageBitmap? {
    peekCachedWallpaperOverlay(overlayRes)?.let { return it }
    return synchronized(overlayCacheLock) {
        peekCachedWallpaperOverlay(overlayRes)?.let { return@synchronized it }
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inScaled = false
        }
        BitmapFactory.decodeResource(context.resources, overlayRes, bounds)
        var sample = 1
        if (bounds.outWidth > MAX_OVERLAY_WIDTH || bounds.outHeight > MAX_OVERLAY_HEIGHT) {
            while (bounds.outWidth / sample > MAX_OVERLAY_WIDTH ||
                bounds.outHeight / sample > MAX_OVERLAY_HEIGHT
            ) {
                sample *= 2
            }
        }
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeResource(context.resources, overlayRes, opts)
            ?.asImageBitmap()
            ?.also { cachedOverlay = overlayRes to it }
    }
}

/**
 * Drops the cached wallpaper overlay bitmap under critical background memory pressure.
 * Reloads automatically on [Dispatchers.IO] when the launcher returns to foreground.
 */
fun clearWallpaperOverlayCache() {
    synchronized(overlayCacheLock) {
        cachedOverlay = null
    }
    overlayTrimVersion.update { it + 1 }
}

/**
 * Cycles deterministically between wallpaper overlays 1..4 based on calendar day
 * epoch (System.currentTimeMillis() / 86_400_000L % 4), ensuring consistent
 * display throughout the day and zero per-frame canvas calculations.
 */
@Composable
fun rememberWallpaperOverlayRes(): Int {
    return remember {
        val dayIndex = (System.currentTimeMillis() / 86_400_000L).toInt()
        val index = ((dayIndex % WALLPAPER_OVERLAY_DRAWABLES.size) + WALLPAPER_OVERLAY_DRAWABLES.size) % WALLPAPER_OVERLAY_DRAWABLES.size
        WALLPAPER_OVERLAY_DRAWABLES[index]
    }
}

/**
 * Static, non-interactive wallpaper overlay layer.
 * Attached without click, pointerInput, or focus modifiers so gestures and
 * D-pad physical navigation pass directly through to foreground cards and drawer.
 * FilterQuality.None nearest-neighbor rendering is strictly applied to preserve pixel art fidelity.
 */
@Composable
fun WallpaperOverlay(
    modifier: Modifier = Modifier,
    @DrawableRes overlayRes: Int = rememberWallpaperOverlayRes()
) {
    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val trimVersion by overlayTrimVersion.collectAsState()
    var isStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isStarted = true
                Lifecycle.Event.ON_STOP -> isStarted = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var bitmap by remember(overlayRes) {
        mutableStateOf(peekCachedWallpaperOverlay(overlayRes))
    }

    LaunchedEffect(overlayRes, trimVersion, isStarted) {
        val cached = peekCachedWallpaperOverlay(overlayRes)
        if (cached != null) {
            bitmap = cached
        } else if (!isStarted) {
            // Release composition reference while stopped so trimmed bitmap is reclaimed
            bitmap = null
        } else {
            bitmap = withContext(Dispatchers.IO) {
                decodeWallpaperOverlay(appContext, overlayRes)
            }
        }
    }

    val currentBitmap = bitmap ?: return
    Image(
        bitmap = currentBitmap,
        contentDescription = null,
        modifier = modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.None
    )
}
