package one.crinklecod.mochibun.ui.components

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Result of baking a puffy white die-cut border and multi-layer soft drop shadow around a
 * sticker's pixel buffer (zero blur shaders — pure integer Euclidean dilation + offset layers).
 */
internal data class DieCutPixelResult(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
    val borderPx: Int,
    val pad: Int
)

/**
 * Generates a puffy white vinyl die-cut backing, faint outer rim, and subtle 2-layer offset drop
 * shadow around any custom sticker shape (transparent PNG cutouts or rectangular photos).
 *
 * All pixel math runs on bounded `<= 128×128` inputs once on import/load and is cached as an
 * `ImageBitmap`, keeping `FilterQuality.None` razor sharp with zero per-frame allocations or blur.
 */
object DieCutStickerProcessor {
    private const val ALPHA_THRESHOLD = 32
    private const val INF_DIST = 1_000_000

    // Neutral deep plum matching WidgetDecorations.DieCutRim so cached bitmaps survive theme changes
    private const val RIM_ARGB = 0x3A482650
    private const val SHADOW_INNER_ARGB = 0x222D1838
    private const val SHADOW_OUTER_ARGB = 0x122D1838
    private const val WHITE_ARGB = -1 // 0xFFFFFFFF

    fun bakeDieCutBitmap(source: Bitmap): Bitmap {
        val readable = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val w = readable.width.coerceAtLeast(1)
        val h = readable.height.coerceAtLeast(1)
        val srcPixels = IntArray(w * h)
        readable.getPixels(srcPixels, 0, w, 0, 0, w, h)
        if (readable !== source) readable.recycle()

        val result = bakeDieCutPixels(srcPixels, w, h)
        return Bitmap.createBitmap(
            result.pixels,
            result.width,
            result.height,
            Bitmap.Config.ARGB_8888
        ).apply {
            prepareToDraw()
        }
    }

    internal fun bakeDieCutPixels(srcPixels: IntArray, srcW: Int, srcH: Int): DieCutPixelResult {
        val w = srcW.coerceAtLeast(1)
        val h = srcH.coerceAtLeast(1)
        val maxDim = max(w, h)
        val borderPx = (maxDim * 0.10f).roundToInt().coerceIn(2, 14)
        val rimPx = if (maxDim <= 48) 1 else 2
        val shadowDx1 = if (maxDim <= 48) 1 else 2
        val shadowDy1 = if (maxDim <= 48) 1 else 3
        val shadowDx2 = if (maxDim <= 48) 1 else 3
        val shadowDy2 = if (maxDim <= 48) 2 else 5
        val pad = borderPx + max(rimPx, max(shadowDx2, shadowDy2))

        val outW = w + 2 * pad
        val outH = h + 2 * pad
        val foreground = BooleanArray(outW * outH)
        var hasAnyForeground = false

        for (y in 0 until h) {
            val outRow = (y + pad) * outW + pad
            val srcRow = y * w
            for (x in 0 until w) {
                val alpha = srcPixels[srcRow + x] ushr 24
                if (alpha >= ALPHA_THRESHOLD) {
                    foreground[outRow + x] = true
                    hasAnyForeground = true
                }
            }
        }

        val outPixels = IntArray(outW * outH)
        if (!hasAnyForeground) {
            // Completely transparent source: leave padded buffer clear
            return DieCutPixelResult(outPixels, outW, outH, borderPx, pad)
        }

        val maxRadius = borderPx + rimPx
        val distSq = computeSquaredDistances(foreground, outW, outH, maxRadius)
        val borderSq = borderPx * borderPx
        val rimSq = maxRadius * maxRadius

        for (y in 0 until outH) {
            val rowOffset = y * outW
            for (x in 0 until outW) {
                val idx = rowOffset + x
                val d2 = distSq[idx]

                var color = 0

                // Subtle 2-layer offset drop shadow (no blur)
                val sx2 = x - shadowDx2
                val sy2 = y - shadowDy2
                if (sx2 in 0 until outW && sy2 in 0 until outH && distSq[sy2 * outW + sx2] <= borderSq) {
                    color = blendOver(color, SHADOW_OUTER_ARGB)
                }
                val sx1 = x - shadowDx1
                val sy1 = y - shadowDy1
                if (sx1 in 0 until outW && sy1 in 0 until outH && distSq[sy1 * outW + sx1] <= borderSq) {
                    color = blendOver(color, SHADOW_INNER_ARGB)
                }

                // Faint vinyl rim around the white silhouette
                if (d2 <= rimSq && d2 > borderSq) {
                    color = blendOver(color, RIM_ARGB)
                }

                // Puffy solid white die-cut vinyl backing
                if (d2 <= borderSq) {
                    color = WHITE_ARGB
                }

                // Original sticker pixel composited cleanly on top
                val srcX = x - pad
                val srcY = y - pad
                if (srcX in 0 until w && srcY in 0 until h) {
                    val srcPixel = srcPixels[srcY * w + srcX]
                    if ((srcPixel ushr 24) != 0) {
                        color = blendOver(color, srcPixel)
                    }
                }

                outPixels[idx] = color
            }
        }

        return DieCutPixelResult(outPixels, outW, outH, borderPx, pad)
    }

    /**
     * Exact 2D squared Euclidean distance to the nearest `true` cell in [foreground], accurate
     * up to [maxRadius] (`d2 <= maxRadius^2`).
     */
    private fun computeSquaredDistances(
        foreground: BooleanArray,
        w: Int,
        h: Int,
        maxRadius: Int
    ): IntArray {
        val g = IntArray(w * h)
        // Column-wise 1D vertical distance squared
        for (x in 0 until w) {
            var lastFgY = -1
            for (y in 0 until h) {
                val idx = y * w + x
                if (foreground[idx]) {
                    lastFgY = y
                    g[idx] = 0
                } else {
                    g[idx] = if (lastFgY >= 0) {
                        val dy = y - lastFgY
                        if (dy <= maxRadius) dy * dy else INF_DIST
                    } else {
                        INF_DIST
                    }
                }
            }
            var nextFgY = -1
            for (y in h - 1 downTo 0) {
                val idx = y * w + x
                if (foreground[idx]) {
                    nextFgY = y
                } else if (nextFgY >= 0) {
                    val dy = nextFgY - y
                    if (dy <= maxRadius) {
                        val d2 = dy * dy
                        if (d2 < g[idx]) g[idx] = d2
                    }
                }
            }
        }

        // Row-wise exact 2D min across dx in [-maxRadius, +maxRadius]
        val distSq = IntArray(w * h)
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val idx = rowOffset + x
                if (foreground[idx]) {
                    distSq[idx] = 0
                    continue
                }
                var best = g[idx]
                val xMin = max(0, x - maxRadius)
                val xMax = min(w - 1, x + maxRadius)
                for (nx in xMin..xMax) {
                    val colD2 = g[rowOffset + nx]
                    if (colD2 < INF_DIST) {
                        val dx = nx - x
                        val cand = dx * dx + colD2
                        if (cand < best) best = cand
                    }
                }
                distSq[idx] = best
            }
        }
        return distSq
    }

    /** Straight-ARGB Porter-Duff SRC_OVER. */
    private fun blendOver(dstArgb: Int, srcArgb: Int): Int {
        val srcA = srcArgb ushr 24
        if (srcA == 0) return dstArgb
        if (srcA == 255) return srcArgb
        val dstA = dstArgb ushr 24
        if (dstA == 0) return srcArgb

        val invSrcA = 255 - srcA
        val outA = srcA + (dstA * invSrcA + 127) / 255
        if (outA == 0) return 0

        val srcR = (srcArgb ushr 16) and 0xFF
        val srcG = (srcArgb ushr 8) and 0xFF
        val srcB = srcArgb and 0xFF
        val dstR = (dstArgb ushr 16) and 0xFF
        val dstG = (dstArgb ushr 8) and 0xFF
        val dstB = dstArgb and 0xFF

        val dstWeight = (dstA * invSrcA + 127) / 255
        val outR = ((srcR * srcA + dstR * dstWeight + outA / 2) / outA).coerceIn(0, 255)
        val outG = ((srcG * srcA + dstG * dstWeight + outA / 2) / outA).coerceIn(0, 255)
        val outB = ((srcB * srcA + dstB * dstWeight + outA / 2) / outA).coerceIn(0, 255)
        return (outA.coerceIn(0, 255) shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
}
