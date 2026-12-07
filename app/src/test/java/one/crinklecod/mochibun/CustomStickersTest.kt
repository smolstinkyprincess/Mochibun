package one.crinklecod.mochibun

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import one.crinklecod.mochibun.core.widget.WidgetCanvasLayout
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.CustomStickerRepository
import one.crinklecod.mochibun.data.repository.WidgetRepository
import one.crinklecod.mochibun.ui.components.DieCutStickerProcessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class CustomStickersTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        PreferencesManager.getPrefs(context).edit().clear().commit()
        context.getSharedPreferences("mochibun_custom_stickers", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        CustomStickerRepository.stickersDir(context).deleteRecursively()
        CustomStickerRepository.clearCache()
        WidgetRepository.init(context)
        CustomStickerRepository.init(context)
    }

    @After
    fun tearDown() {
        tempFiles.forEach { it.delete() }
        CustomStickerRepository.stickersDir(context).deleteRecursively()
        CustomStickerRepository.clearCache()
    }

    private fun writeTempPng(width: Int, height: Int, draw: (Canvas) -> Unit): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        draw(Canvas(bmp))
        val file = File.createTempFile("sticker_test_", ".png", context.cacheDir)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        tempFiles += file
        return file
    }

    @Test
    fun `die-cut processor paints puffy white border, rim, and offset drop shadow without clipping`() {
        val srcW = 16
        val srcH = 16
        val src = IntArray(srcW * srcH)
        // Single opaque pink pixel in the middle (8, 8)
        val pink = Color.argb(255, 255, 130, 170)
        src[8 * srcW + 8] = pink

        val baked = DieCutStickerProcessor.bakeDieCutPixels(src, srcW, srcH)
        val cx = 8 + baked.pad
        val cy = 8 + baked.pad

        // Original foreground pixel preserved exactly at center
        assertEquals(pink, baked.pixels[cy * baked.width + cx])

        // Neighbors within borderPx around center are solid white vinyl
        assertEquals(Color.WHITE, baked.pixels[cy * baked.width + (cx + 1)])
        assertEquals(Color.WHITE, baked.pixels[(cy - 1) * baked.width + cx])

        // Far top-left corner outside border + shadow stays fully transparent
        assertEquals(0, baked.pixels[0] ushr 24)

        // Down-right offset outside border + rim has non-zero translucent shadow alpha
        val belowRightIdx = (cy + baked.borderPx + 2) * baked.width + (cx + 1)
        val shadowAlpha = baked.pixels[belowRightIdx] ushr 24
        assertTrue("Expected soft drop shadow below-right of die-cut border, alpha=$shadowAlpha", shadowAlpha in 1..120)
    }

    @Test
    fun `die-cut processor rounds corners of opaque rectangular images`() {
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(200, 180, 240))
        val baked = DieCutStickerProcessor.bakeDieCutBitmap(bmp)
        bmp.recycle()

        assertTrue(baked.width > 32)
        assertTrue(baked.height > 32)
        // Outer top-left corner of the padded die-cut should stay transparent due to rounded border
        assertEquals(0, Color.alpha(baked.getPixel(0, 0)))
        baked.recycle()
    }

    @Test
    fun `importing large image downsamples to MT6761 cap while preserving alpha`() {
        val large = writeTempPng(512, 256) { canvas ->
            val paint = android.graphics.Paint().apply { color = Color.argb(255, 120, 200, 255) }
            canvas.drawCircle(256f, 128f, 100f, paint)
        }

        val imported = CustomStickerRepository.importStagedFile(context, large, "bunny_sticker.png")
            .getOrThrow()

        assertTrue(imported.width <= CustomStickerRepository.MAX_STICKER_DIM_PX)
        assertTrue(imported.height <= CustomStickerRepository.MAX_STICKER_DIM_PX)
        assertEquals(128, imported.width)
        assertEquals(64, imported.height)
        assertEquals("bunny sticker", imported.label)

        val storedFile = CustomStickerRepository.stickerFile(context, imported)!!
        assertTrue(storedFile.isFile)
        assertEquals(CustomStickerRepository.CUSTOM_STICKERS_DIR_NAME, storedFile.parentFile?.name)

        // Baked die-cut ImageBitmap loads cleanly
        val dieCut = CustomStickerRepository.loadDieCutBitmap(context, imported)
        assertNotNull(dieCut)
        assertTrue(dieCut!!.width > imported.width)
    }

    @Test
    fun `importing small pixel art preserves exact dimensions and delete cleans up placements`() {
        val pixelArt = writeTempPng(24, 24) { canvas ->
            val paint = android.graphics.Paint().apply { color = Color.RED }
            canvas.drawRect(6f, 6f, 18f, 18f, paint)
        }

        val sticker = CustomStickerRepository.importStagedFile(context, pixelArt, "pixel_heart")
            .getOrThrow()
        assertEquals(24, sticker.width)
        assertEquals(24, sticker.height)

        // Re-init reloads persisted sticker
        CustomStickerRepository.init(context)
        assertEquals(1, CustomStickerRepository.stickers.value.size)

        // Place sticker on widget canvas, then delete custom sticker
        val cols = WidgetCanvasLayout.columnsFor(320 - 24)
        val (layout, key) = WidgetCanvasLayout.addCustomSticker(emptyMap(), sticker.id, cols)!!
        WidgetRepository.setPlacements(context, layout)
        assertTrue(key in WidgetRepository.placements.value)

        assertTrue(CustomStickerRepository.deleteSticker(context, sticker.id))
        assertTrue(CustomStickerRepository.stickers.value.isEmpty())
        assertFalse(CustomStickerRepository.stickerFile(context, sticker)?.exists() == true)
        assertFalse(key in WidgetRepository.placements.value)
    }
}
