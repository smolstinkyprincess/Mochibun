package one.crinklecod.mochibun.ui.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.crinklecod.mochibun.BuildConfig
import one.crinklecod.mochibun.R
import one.crinklecod.mochibun.data.prefs.CursorPreferences
import one.crinklecod.mochibun.data.prefs.HotspotAlignment
import one.crinklecod.mochibun.ui.components.MascotSpriteStore
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.math.round

/**
 * High-performance, pixel-crisp overlay view for the system-wide virtual mouse pointer.
 * Respects MT6761 memory and rendering constraints (using software allocator for decodes,
 * zero bilinear filtering to preserve sharp pixel art, and hardware-accelerated overlay window).
 *
 * Uses a full-screen overlay window and translates the cursor sprite via hardware-accelerated
 * translationX / translationY, completely eliminating WindowManager.updateViewLayout IPC overhead.
 */
class CursorOverlayView(context: Context) : FrameLayout(context) {

    companion object {
        private const val TAG = "CursorOverlayView"

        // 16x16 pixel-art blueprint:
        // '.' = transparent, '#' = dark plum border, 'P' = pastel pink body, 'H' = berry heart
        private val DEFAULT_CURSOR_PATTERN = arrayOf(
            "#...............",
            "##..............",
            "#P#.............",
            "#PP#............",
            "#PPP#...........",
            "#PPPP#..........",
            "#PPPPP#.........",
            "#PPPPPP#........",
            "#PPPPPPP#.......",
            "#PPPPPPPP#......",
            "#PPPPP####......",
            "#PP#PP#.........",
            "#P##PP#.........",
            "##..#PP#........",
            "#...#PP#........",
            ".....##........."
        )

        // Flat [col, row, ...] coordinate pairs for the berry heart accent on the pointer body
        private val HEART_PIXEL_COORDS = intArrayOf(
            3, 4, 5, 4,
            2, 5, 3, 5, 4, 5, 5, 5, 6, 5,
            3, 6, 4, 6, 5, 6,
            4, 7
        )
    }

    private val imageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        adjustViewBounds = true
    }

    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var currentLoadJob: Job? = null
    @Volatile
    private var isReleased = false
    private var currentDrawable: Drawable? = null
    private var defaultCursorBitmap: Bitmap? = null
    private var clickFeedbackAnimator: ValueAnimator? = null
    private var isOverlayVisible = false
    private var lastRequestedUri: Uri? = null
    private var lastRequestedSizePx: Int = -1
    private var hasRequestedAsset = false

    var currentX: Float = 240f
        private set
    var currentY: Float = 400f
        private set

    var hotspotAlignment: HotspotAlignment = HotspotAlignment.TOP_LEFT
        private set

    var cursorSizePx: Int = 32
        private set

    val windowLayoutParams: WindowManager.LayoutParams = WindowManager.LayoutParams().apply {
        type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        format = PixelFormat.TRANSLUCENT
        gravity = Gravity.TOP or Gravity.START
        width = WindowManager.LayoutParams.MATCH_PARENT
        height = WindowManager.LayoutParams.MATCH_PARENT
        x = 0
        y = 0
        alpha = 0.79f
    }

    init {
        // Enforce unfiltered nearest-neighbor sampling for pixel-art clarity
        val pixelArtPaint = Paint().apply {
            isFilterBitmap = false
            isDither = false
        }
        imageView.setLayerPaint(pixelArtPaint)

        addView(
            imageView,
            LayoutParams(cursorSizePx, cursorSizePx).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        )
        reloadConfiguration()
    }

    /**
     * Re-reads SharedPreferences settings (size, URI, hotspot alignment)
     * and refreshes the overlay rendering and dimensions.
     */
    fun reloadConfiguration() {
        val sizeDp = CursorPreferences.getCursorSizeDp(context)
        val density = context.resources.displayMetrics.density
        cursorSizePx = (sizeDp * density).toInt().coerceIn(16, 128)
        hotspotAlignment = CursorPreferences.getHotspotAlignment(context)

        val existingLp = imageView.layoutParams as? LayoutParams
        if (existingLp == null || existingLp.width != cursorSizePx || existingLp.height != cursorSizePx) {
            imageView.layoutParams = existingLp?.apply {
                width = cursorSizePx
                height = cursorSizePx
            } ?: LayoutParams(cursorSizePx, cursorSizePx).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }

        val customUri = CursorPreferences.getCustomCursorUri(context)
        if (!hasRequestedAsset || lastRequestedUri != customUri || lastRequestedSizePx != cursorSizePx) {
            loadCursorAsset(customUri)
        }
        updatePosition(currentX, currentY)
    }

    /**
     * Pauses running animated drawables (e.g. GIF) when the cursor is hidden.
     * Prevents unnecessary CPU / Choreographer overhead in the background.
     */
    fun pauseAnimation() {
        isOverlayVisible = false
        (currentDrawable as? Animatable)?.stop()
    }

    /**
     * Resumes animation when the cursor becomes visible on screen.
     */
    fun resumeAnimation() {
        isOverlayVisible = true
        val anim = currentDrawable as? Animatable
        if (BuildConfig.DEBUG) Log.d(TAG, "resumeAnimation: anim=$anim, isRunning=${anim?.isRunning}")
        anim?.start()
    }

    /**
     * Loads the cursor asset asynchronously off the main thread using Android's native
     * [ImageDecoder] on API 28+ (supporting animated GIFs via [AnimatedImageDrawable]) and
     * [BitmapFactory] on API 27, falling back gracefully to bundled `R.drawable.cursor` or
     * programmatic pixel art.
     */
    private fun loadCursorAsset(uri: Uri?) {
        currentLoadJob?.cancel()
        currentLoadJob = null
        (currentDrawable as? Animatable)?.stop()

        hasRequestedAsset = true
        lastRequestedUri = uri
        lastRequestedSizePx = cursorSizePx

        val targetPx = cursorSizePx
        val appContext = context.applicationContext
        currentLoadJob = loadScope.launch {
            val allowAnimated = !MascotSpriteStore.isStaticFramesOnly(appContext)
            val decoded = withContext(Dispatchers.IO) {
                var result: Drawable? = null
                if (uri != null) {
                    result = decodeCursorDrawable(appContext, uri, targetPx, allowAnimated)
                    if (result == null) {
                        Log.w(TAG, "Failed to load custom cursor URI ($uri), falling back to default cursor")
                    }
                }
                if (result == null) {
                    result = decodeCursorDrawable(appContext, null, targetPx, allowAnimated)
                }
                result
            }
            if (decoded != null) {
                applyCursorDrawable(decoded)
            } else {
                Log.w(TAG, "Failed to load bundled fallback cursor, applying programmatic cursor")
                applyProgrammaticFallback()
            }
        }
    }

    private fun decodeCursorDrawable(
        appContext: Context,
        uri: Uri?,
        targetPx: Int,
        allowAnimated: Boolean
    ): Drawable? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeWithImageDecoder(appContext, uri, targetPx, allowAnimated)
        } else {
            decodeWithBitmapFactory(appContext, uri, targetPx)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Error decoding cursor asset ($uri): ${e.message}")
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "OOM decoding cursor asset ($uri): ${e.message}")
        null
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(
        appContext: Context,
        uri: Uri?,
        targetPx: Int,
        allowAnimated: Boolean
    ): Drawable {
        val filePath = uri?.path
        val source = when {
            uri == null -> ImageDecoder.createSource(appContext.resources, R.drawable.cursor)
            uri.scheme == "file" && !filePath.isNullOrEmpty() ->
                ImageDecoder.createSource(File(filePath))
            else -> ImageDecoder.createSource(appContext.contentResolver, uri)
        }
        val headerListener = ImageDecoder.OnHeaderDecodedListener { decoder, info, _ ->
            // Software allocator avoids GPU texture pressure for tiny cursor sprites on MT6761
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val srcW = info.size.width.coerceAtLeast(1)
            val srcH = info.size.height.coerceAtLeast(1)
            if (srcW > targetPx || srcH > targetPx) {
                val scale = minOf(targetPx.toFloat() / srcW, targetPx.toFloat() / srcH)
                decoder.setTargetSize(
                    (srcW * scale).toInt().coerceAtLeast(1),
                    (srcH * scale).toInt().coerceAtLeast(1)
                )
            }
        }
        return if (allowAnimated) {
            ImageDecoder.decodeDrawable(source, headerListener)
        } else {
            val bitmap = ImageDecoder.decodeBitmap(source, headerListener)
            BitmapDrawable(appContext.resources, bitmap)
        }
    }

    private fun decodeWithBitmapFactory(
        appContext: Context,
        uri: Uri?,
        targetPx: Int
    ): Drawable? {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inScaled = false
        }
        if (uri == null) {
            BitmapFactory.decodeResource(appContext.resources, R.drawable.cursor, bounds)
        } else {
            openUriStream(appContext, uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx &&
            bounds.outHeight / (sample * 2) >= targetPx
        ) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inScaled = false
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = if (uri == null) {
            BitmapFactory.decodeResource(appContext.resources, R.drawable.cursor, decodeOpts)
        } else {
            openUriStream(appContext, uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } ?: return null

        return BitmapDrawable(appContext.resources, bitmap)
    }

    private fun openUriStream(appContext: Context, uri: Uri): BufferedInputStream? {
        val filePath = uri.path
        val raw = if (uri.scheme == "file" && !filePath.isNullOrEmpty()) {
            FileInputStream(File(filePath))
        } else {
            appContext.contentResolver.openInputStream(uri)
        } ?: return null
        return BufferedInputStream(raw)
    }

    private fun applyCursorDrawable(drawable: Drawable) {
        if (isReleased) return
        if (BuildConfig.DEBUG) Log.d(TAG, "applyCursorDrawable: loaded ${drawable::class.java.name}, isAnimatable=${drawable is Animatable}, isOverlayVisible=$isOverlayVisible")
        (currentDrawable as? Animatable)?.stop()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
            drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        }

        @Suppress("DEPRECATION")
        drawable.setFilterBitmap(false)
        if (drawable is BitmapDrawable) {
            // Disable bilinear filtering to keep pixel art crisp
            drawable.paint.isFilterBitmap = false
            drawable.paint.isDither = false
            drawable.paint.isAntiAlias = false
        }

        currentDrawable = drawable
        imageView.setImageDrawable(drawable)

        if (isOverlayVisible) {
            val anim = drawable as? Animatable
            if (BuildConfig.DEBUG) Log.d(TAG, "applyCursorDrawable: starting animation on visible overlay (anim=$anim)")
            anim?.start()
        }
    }

    private fun applyProgrammaticFallback() {
        if (isReleased) return
        (currentDrawable as? Animatable)?.stop()
        val bitmap = getDefaultCursorBitmap()
        val bitmapDrawable = BitmapDrawable(context.resources, bitmap).apply {
            paint.isFilterBitmap = false
            paint.isDither = false
            paint.isAntiAlias = false
        }
        currentDrawable = bitmapDrawable
        imageView.setImageDrawable(bitmapDrawable)
    }

    /**
     * Creates an adorable, pixel-sharp kawaii cursor (white/pastel pink arrow with
     * dark plum border and cute berry heart accent).
     */
    private fun getDefaultCursorBitmap(): Bitmap {
        val cached = defaultCursorBitmap
        if (cached != null && !cached.isRecycled && cached.width == cursorSizePx) {
            return cached
        }

        cached?.recycle()

        val bmp = Bitmap.createBitmap(cursorSizePx, cursorSizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val pixelSize = cursorSizePx / 16f
        val paint = Paint().apply {
            isAntiAlias = false
            isFilterBitmap = false
            style = Paint.Style.FILL
        }

        val colorBorder = 0xFF4E2858.toInt() // Dark plum outline
        val colorBody = 0xFFFFEAF5.toInt()   // Soft pastel pink/white
        val colorHeart = 0xFFD94680.toInt()  // Kawaii berry pink

        for (row in DEFAULT_CURSOR_PATTERN.indices) {
            val line = DEFAULT_CURSOR_PATTERN[row]
            for (col in line.indices) {
                val ch = line[col]
                if (ch == '.') continue
                paint.color = when (ch) {
                    '#' -> colorBorder
                    'H' -> colorHeart
                    else -> colorBody
                }
                val left = col * pixelSize
                val top = row * pixelSize
                canvas.drawRect(left, top, left + pixelSize, top + pixelSize, paint)
            }
        }

        // Draw a tiny cute berry heart on the pointer body
        paint.color = colorHeart
        var idx = 0
        while (idx < HEART_PIXEL_COORDS.size) {
            val left = HEART_PIXEL_COORDS[idx] * pixelSize
            val top = HEART_PIXEL_COORDS[idx + 1] * pixelSize
            canvas.drawRect(left, top, left + pixelSize, top + pixelSize, paint)
            idx += 2
        }

        defaultCursorBitmap = bmp
        return bmp
    }

    /**
     * Updates cursor position on screen via hardware layer translation
     * without triggering heavy WindowManager layout recalculations.
     *
     * The hotspot keeps the sub-pixel position, but the sprite is drawn on whole pixels:
     * with nearest-neighbor sampling a fractional offset makes pixel-art columns shimmer.
     * It also skips redraws while slow movement is still within the same pixel, because
     * View ignores a translation that hasn't changed.
     */
    fun updatePosition(newX: Float, newY: Float) {
        currentX = newX
        currentY = newY
        val renderX = when (hotspotAlignment) {
            HotspotAlignment.TOP_LEFT -> currentX
            HotspotAlignment.CENTER -> currentX - cursorSizePx / 2f
        }
        val renderY = when (hotspotAlignment) {
            HotspotAlignment.TOP_LEFT -> currentY
            HotspotAlignment.CENTER -> currentY - cursorSizePx / 2f
        }
        imageView.translationX = round(renderX)
        imageView.translationY = round(renderY)
    }

    /**
     * Returns the exact screen X coordinate where touch gestures will be dispatched.
     */
    fun getHotspotX(): Float {
        return currentX
    }

    /**
     * Returns the exact screen Y coordinate where touch gestures will be dispatched.
     */
    fun getHotspotY(): Float {
        return currentY
    }

    /**
     * Triggers a sweet bounce animation on click for tactile visual feedback.
     */
    fun showClickFeedback() {
        clickFeedbackAnimator?.cancel()
        when (hotspotAlignment) {
            HotspotAlignment.TOP_LEFT -> {
                imageView.pivotX = 0f
                imageView.pivotY = 0f
            }
            HotspotAlignment.CENTER -> {
                imageView.pivotX = cursorSizePx / 2f
                imageView.pivotY = cursorSizePx / 2f
            }
        }
        clickFeedbackAnimator = ValueAnimator.ofFloat(1f, 0.82f, 1f).apply {
            duration = 120L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { va ->
                val scale = va.animatedValue as Float
                imageView.scaleX = scale
                imageView.scaleY = scale
            }
            start()
        }
    }

    /**
     * Teardown cleanup to eliminate memory leaks.
     */
    fun release() {
        isReleased = true
        clickFeedbackAnimator?.cancel()
        clickFeedbackAnimator = null
        currentLoadJob?.cancel()
        currentLoadJob = null
        loadScope.cancel()
        hasRequestedAsset = false
        lastRequestedUri = null
        lastRequestedSizePx = -1
        pauseAnimation()
        imageView.setImageDrawable(null)
        currentDrawable = null
        defaultCursorBitmap?.recycle()
        defaultCursorBitmap = null
    }
}
