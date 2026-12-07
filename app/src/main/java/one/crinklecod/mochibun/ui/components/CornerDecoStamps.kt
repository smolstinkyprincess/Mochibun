package one.crinklecod.mochibun.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import one.crinklecod.mochibun.data.prefs.CornerDecoStamp
import one.crinklecod.mochibun.data.prefs.PreferencesManager

private const val STAMP_GRID_SIZE = 16

private val cachedStampBitmaps = arrayOfNulls<ImageBitmap?>(CornerDecoStamp.entries.size)

private val RIBBON_BOW_GRID = arrayOf(
    "................",
    "..OOO......OOO..",
    ".OPLLO....OLLPO.",
    "OPLLLPO..OPLLLPO",
    "OPPPPPOOOOPPPPPO",
    "OPPPPOPLLPOPPPPO",
    ".OODPOPPPPOPDOO.",
    "..OOO.OOOO.OOO..",
    "...OOPL..LPOO...",
    "..OPLPO..OPLPO..",
    ".OPLPO....OPLPO.",
    ".OPDO......ODPO.",
    "..OO........OO..",
    "................",
    "................",
    "................"
)

private val STRAWBERRY_GRID = arrayOf(
    ".......OO.......",
    ".....OOGGOO.....",
    "....OGGGGGGO....",
    "...OOGGGGGGOO...",
    "..OORRRRRRRROO..",
    ".OORWWRRRRRRRRO.",
    ".ORRWRRSRRRRSDO.",
    ".ORRRRRRRRRRRDO.",
    ".ORSRRRRSRRRRDO.",
    "..ORRRRRRRRRDO..",
    "..OORSRRRSRDOO..",
    "...ORRRRRRRDO...",
    "....OORRRDOO....",
    ".....OODDOO.....",
    ".......OO.......",
    "................"
)

private val PIXEL_HEART_GRID = arrayOf(
    "................",
    "..OOOO....OOOO..",
    ".OPLLPO..OPPPPO.",
    "OPWLLLPPOOPPPPPO",
    "OPLLLPPPPPPPPPDO",
    "OPPPPPPPPPPPPPDO",
    "OPPPPPPPPPPPPPDO",
    ".OPPPPPPPPPPPDO.",
    "..OPPPPPPPPPDO..",
    "...OPPPPPPPDO...",
    "....OPPPPPDO....",
    ".....OPPPDO.....",
    "......OPDO......",
    ".......OO.......",
    "................",
    "................"
)

private val STAR_CLUSTER_GRID = arrayOf(
    "...........O....",
    "..........OYO...",
    ".........OYCYO..",
    "....O.....OYO...",
    "...OYO.....O....",
    "..OYCYO.........",
    "OOYCCCYOO.......",
    ".OYYCYYO.....O..",
    "..OYYYO.....OVO.",
    "..OYOYO....OVWVO",
    ".OYO.OYO....OVO.",
    ".OO...OO.....O..",
    "................",
    "................",
    "................",
    "................"
)

private fun pixelColorForChar(ch: Char): Int = when (ch) {
    'O' -> 0xFF5B2C5D.toInt() // deep plum outline
    'W' -> 0xFFFFFDF8.toInt() // crisp highlight
    'P' -> 0xFFFF85B3.toInt() // pastel rose pink
    'L' -> 0xFFFFC4DC.toInt() // blush highlight
    'D' -> 0xFFE04E86.toInt() // berry shade
    'R' -> 0xFFFF577F.toInt() // strawberry berry red
    'S' -> 0xFFFFF3D6.toInt() // cream strawberry seed
    'G' -> 0xFF6CCB85.toInt() // mint leaf calyx
    'Y' -> 0xFFFFDF6B.toInt() // pastel butter gold
    'C' -> 0xFFFFF8C9.toInt() // pale star gleam
    'V' -> 0xFFD6A8FF.toInt() // pastel lavender twinkle
    else -> 0x00000000
}

/**
 * Pure 16x16 ARGB pixel renderer for [stamp], or null for [CornerDecoStamp.NONE].
 * Kept allocation-light and deterministic so unit tests can inspect stamp pixels directly.
 */
internal fun renderCornerDecoPixels(stamp: CornerDecoStamp): IntArray? {
    val grid = when (stamp) {
        CornerDecoStamp.NONE -> return null
        CornerDecoStamp.RIBBON_BOW -> RIBBON_BOW_GRID
        CornerDecoStamp.STRAWBERRY -> STRAWBERRY_GRID
        CornerDecoStamp.PIXEL_HEART -> PIXEL_HEART_GRID
        CornerDecoStamp.STAR_CLUSTER -> STAR_CLUSTER_GRID
    }
    val pixels = IntArray(STAMP_GRID_SIZE * STAMP_GRID_SIZE)
    for (y in 0 until STAMP_GRID_SIZE) {
        val row = grid[y]
        for (x in 0 until STAMP_GRID_SIZE) {
            pixels[y * STAMP_GRID_SIZE + x] = pixelColorForChar(row[x])
        }
    }
    return pixels
}

private fun getCornerDecoStampBitmap(stamp: CornerDecoStamp): ImageBitmap? {
    if (stamp == CornerDecoStamp.NONE) return null
    val idx = stamp.ordinal
    cachedStampBitmaps[idx]?.let { return it }
    val pixels = renderCornerDecoPixels(stamp) ?: return null
    val bitmap = Bitmap.createBitmap(STAMP_GRID_SIZE, STAMP_GRID_SIZE, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, STAMP_GRID_SIZE, 0, 0, STAMP_GRID_SIZE, STAMP_GRID_SIZE)
    return bitmap.asImageBitmap().also { cachedStampBitmaps[idx] = it }
}

/** Releases cached corner deco stamp bitmaps on critical memory trim; rebuilt lazily on demand. */
fun clearCornerDecoStampCache() {
    for (i in cachedStampBitmaps.indices) {
        cachedStampBitmaps[i] = null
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
    size: Dp = 18.dp
) {
    if (stamp == CornerDecoStamp.NONE) return
    val bitmap = remember(stamp) { getCornerDecoStampBitmap(stamp) } ?: return
    Image(
        bitmap = bitmap,
        contentDescription = stamp.label,
        filterQuality = FilterQuality.None,
        modifier = modifier
            .size(size)
            .graphicsLayer { clip = false }
    )
}
