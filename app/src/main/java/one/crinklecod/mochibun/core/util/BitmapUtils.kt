package one.crinklecod.mochibun.core.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.SoftReference

fun drawableToBitmap(
    drawable: Drawable,
    targetSizePx: Int = 96,
    prepareToDraw: Boolean = false
): Bitmap {
    val intrinsicWidth = drawable.intrinsicWidth.coerceAtLeast(1)
    val intrinsicHeight = drawable.intrinsicHeight.coerceAtLeast(1)

    val width: Int
    val height: Int
    if (intrinsicWidth > targetSizePx || intrinsicHeight > targetSizePx) {
        if (intrinsicWidth >= intrinsicHeight) {
            width = targetSizePx
            height = (intrinsicHeight * targetSizePx) / intrinsicWidth
        } else {
            height = targetSizePx
            width = (intrinsicWidth * targetSizePx) / intrinsicHeight
        }
    } else {
        width = intrinsicWidth
        height = intrinsicHeight
    }

    val bitmap = Bitmap.createBitmap(
        width.coerceAtLeast(1),
        height.coerceAtLeast(1),
        Bitmap.Config.ARGB_8888
    )
    val canvas = Canvas(bitmap)

    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    if (prepareToDraw) {
        bitmap.prepareToDraw()
    }

    return bitmap
}

private const val MAX_COMPACT_SCRATCH_PIXELS = 256 * 256
private val compactScratchPixels = ThreadLocal<SoftReference<IntArray>?>()

/**
 * Re-encodes a fully opaque icon as RGB_565, halving its pixel memory. Icons with any transparency
 * (adaptive-icon corners, most icon pack art) keep ARGB_8888, so nothing gains a black background.
 *
 * Uses a softly-referenced thread-local scratch [IntArray] for icon-sized bitmaps to avoid
 * transient array churn while allowing worker threads' idle buffers to be reclaimed under GC.
 */
fun Bitmap.compactIfOpaque(): Bitmap {
    if (config != Bitmap.Config.ARGB_8888) return this
    val pixelCount = width * height
    if (pixelCount <= 0) return this
    val pixels = if (pixelCount <= MAX_COMPACT_SCRATCH_PIXELS) {
        val existing = compactScratchPixels.get()?.get()
        if (existing != null && existing.size >= pixelCount) {
            existing
        } else {
            IntArray(pixelCount).also { compactScratchPixels.set(SoftReference(it)) }
        }
    } else {
        IntArray(pixelCount)
    }
    getPixels(pixels, 0, width, 0, 0, width, height)
    if (!isFullyOpaque(pixels, pixelCount)) return this
    val compact = copy(Bitmap.Config.RGB_565, false) ?: return this
    recycle()
    return compact
}

internal fun isFullyOpaque(pixels: IntArray, count: Int = pixels.size): Boolean {
    if (count <= 0 || pixels.isEmpty()) return false
    val limit = count.coerceAtMost(pixels.size)
    for (i in 0 until limit) {
        if (pixels[i] ushr 24 != 0xFF) return false
    }
    return true
}

/**
 * Calculates a power-of-two sample size so that decoded dimensions fit within [reqWidth] x [reqHeight].
 */
fun calculateInSampleSize(
    options: BitmapFactory.Options,
    reqWidth: Int = 480,
    reqHeight: Int = 800
): Int {
    val height = options.outHeight
    val width = options.outWidth
    var inSampleSize = 1

    if (height > reqHeight || width > reqWidth) {
        val halfHeight = height / 2
        val halfWidth = width / 2
        while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
            inSampleSize *= 2
        }
    }
    return inSampleSize
}

/**
 * Downsamples an image file using RGB_565 and writes it to [destFile] to conserve graphics RAM on MT6761.
 */
fun downsampleAndSaveImage(
    srcFile: File,
    destFile: File,
    reqWidth: Int = 480,
    reqHeight: Int = 800
) {
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(srcFile.absolutePath, boundsOpts)

    val sample = calculateInSampleSize(boundsOpts, reqWidth, reqHeight)
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    val bitmap = BitmapFactory.decodeFile(srcFile.absolutePath, decodeOpts) ?: return

    FileOutputStream(destFile).use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
        out.flush()
    }
    bitmap.recycle()
}

/** Loads the wallpaper so it fits the 480 × 800 screen, as RGB_565. */
fun loadWallpaperBitmap(
    context: Context,
    uri: Uri
): Bitmap? = decodeSampledRgb565(context, uri, maxWidth = 480, maxHeight = 800, label = "wallpaper")

/**
 * Decodes a photo-frame picture so neither side exceeds [targetDim] pixels, as RGB_565.
 * At the default 300 px that caps the bitmap at ~180 KB (300 × 300 × 2 bytes).
 */
fun loadDownsampledPhotoBitmap(
    context: Context,
    uri: Uri,
    targetDim: Int = 300
): Bitmap? = decodeSampledRgb565(context, uri, maxWidth = targetDim, maxHeight = targetDim, label = "photo frame bitmap")

/**
 * Two-pass decode of a content [uri]: reads the bounds first, then decodes with the smallest
 * power-of-two inSampleSize that fits [maxWidth] × [maxHeight], in RGB_565 (2 bytes per pixel).
 */
private fun decodeSampledRgb565(
    context: Context,
    uri: Uri,
    maxWidth: Int,
    maxHeight: Int,
    label: String
): Bitmap? {
    return try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // A bounds-only decode always returns null; the size lands in bounds.outWidth/outHeight
        resolver.openInputStream(uri)?.use { rawStream ->
            BufferedInputStream(rawStream).use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null
        }

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxWidth || bounds.outHeight / sampleSize > maxHeight) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }

        resolver.openInputStream(uri)?.use { rawStream ->
            BufferedInputStream(rawStream).use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        }?.also { it.prepareToDraw() }
    } catch (e: Exception) {
        Log.e("BitmapUtils", "Failed to decode $label from $uri: ${e.message}")
        null
    }
}

