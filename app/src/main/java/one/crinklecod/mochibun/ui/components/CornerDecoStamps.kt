package one.crinklecod.mochibun.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import one.crinklecod.mochibun.R
import one.crinklecod.mochibun.data.prefs.CornerDecoStamp
import one.crinklecod.mochibun.data.prefs.PreferencesManager

private val stampCacheLock = Any()
private val cachedStampBitmaps = arrayOfNulls<ImageBitmap?>(CornerDecoStamp.entries.size)

@DrawableRes
internal fun cornerDecoDrawableRes(stamp: CornerDecoStamp): Int? = when (stamp) {
    CornerDecoStamp.NONE -> null
    CornerDecoStamp.BOW -> R.drawable.bow_stamp
    CornerDecoStamp.CANDY -> R.drawable.candy
    CornerDecoStamp.FLOWER -> R.drawable.flower
    CornerDecoStamp.MILK -> R.drawable.milk
}

internal fun isLeftCornerAlignment(corner: Alignment): Boolean =
    corner == Alignment.TopStart || corner == Alignment.BottomStart

/**
 * Asymmetric stamps (`CANDY`, `MILK`) are drawn for `TopEnd` (right corner) and mirror
 * horizontally on `TopStart` / `BottomStart` so they angle naturally toward the card center.
 */
internal fun shouldMirrorCornerDecoStamp(
    stamp: CornerDecoStamp,
    corner: Alignment = Alignment.TopEnd
): Boolean = isLeftCornerAlignment(corner) &&
    (stamp == CornerDecoStamp.CANDY || stamp == CornerDecoStamp.MILK)

private fun getCornerDecoStampBitmap(
    context: Context,
    stamp: CornerDecoStamp
): ImageBitmap? {
    val resId = cornerDecoDrawableRes(stamp) ?: return null
    val idx = stamp.ordinal
    cachedStampBitmaps[idx]?.let { return it }
    return synchronized(stampCacheLock) {
        cachedStampBitmaps[idx]?.let { return it }
        val opts = BitmapFactory.Options().apply {
            inScaled = false
        }
        val decoded = BitmapFactory.decodeResource(
            context.applicationContext.resources,
            resId,
            opts
        ) ?: return null
        decoded.asImageBitmap().also { cachedStampBitmaps[idx] = it }
    }
}

/** Releases cached corner deco stamp bitmaps on critical memory trim; rebuilt lazily on demand. */
fun clearCornerDecoStampCache() {
    synchronized(stampCacheLock) {
        for (i in cachedStampBitmaps.indices) {
            cachedStampBitmaps[i] = null
        }
    }
}

@Composable
fun rememberCornerDecoStamp(): CornerDecoStamp {
    val stamp by PreferencesManager.cornerDecoStamp.collectAsState()
    return stamp
}

/**
 * Crisp pixel-art purikura corner deco stamp rendered with [FilterQuality.None]
 * and `clip = false` so corner placement never clips at card or dialog bounds.
 */
@Composable
fun CornerDecoStampBadge(
    stamp: CornerDecoStamp,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    corner: Alignment = Alignment.TopEnd
) {
    if (stamp == CornerDecoStamp.NONE) return
    val appContext = LocalContext.current.applicationContext
    val bitmap = remember(appContext, stamp) {
        getCornerDecoStampBitmap(appContext, stamp)
    } ?: return
    val mirrorX = shouldMirrorCornerDecoStamp(stamp, corner)
    Image(
        bitmap = bitmap,
        contentDescription = stamp.label,
        filterQuality = FilterQuality.None,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                clip = false
                scaleX = if (mirrorX) -1f else 1f
            }
    )
}
