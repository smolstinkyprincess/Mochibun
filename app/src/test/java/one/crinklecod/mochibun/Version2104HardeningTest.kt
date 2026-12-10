package one.crinklecod.mochibun

import com.android.quickstep.RECENTS_DRAG_RELEASE_DISMISS_PX
import com.android.quickstep.RecentTasksManager
import com.android.quickstep.resolveTaskTintIndex
import com.android.quickstep.shouldDismissOnDragStop
import one.crinklecod.mochibun.core.keypad.WheelMode
import one.crinklecod.mochibun.data.repository.ClipRingEntry
import one.crinklecod.mochibun.data.repository.TypographyManager
import one.crinklecod.mochibun.ui.dialogs.KaomojiWheelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for v2.10.4 stability & pre-release hardening fixes.
 */
class Version2104HardeningTest {

    @Test
    fun recentsDragStopDismissesInsideFormerDeadZoneAndSnapsBackAboveThreshold() {
        // Former dead zone (-240f..-180f) must dismiss instead of leaving the card stuck mid-air
        assertTrue(shouldDismissOnDragStop(offsetY = -200f, isAlreadyDismissing = false))
        assertTrue(shouldDismissOnDragStop(offsetY = RECENTS_DRAG_RELEASE_DISMISS_PX, isAlreadyDismissing = false))
        assertTrue(shouldDismissOnDragStop(offsetY = -300f, isAlreadyDismissing = false))

        // Shallow upward or downward drag snaps cleanly back to 0f
        assertFalse(shouldDismissOnDragStop(offsetY = RECENTS_DRAG_RELEASE_DISMISS_PX + 0.1f, isAlreadyDismissing = false))
        assertFalse(shouldDismissOnDragStop(offsetY = 0f, isAlreadyDismissing = false))
        assertFalse(shouldDismissOnDragStop(offsetY = 48f, isAlreadyDismissing = false))

        // Already-dismissing cards always remain dismissing
        assertTrue(shouldDismissOnDragStop(offsetY = 0f, isAlreadyDismissing = true))
    }

    @Test
    fun recentsTintIndexNeverNegativeEvenForIntMinValueHashCode() {
        // "polygenelubricants" has hashCode() == Int.MIN_VALUE where Math.abs() stays negative
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        val tint = RecentTasksManager.computeTaskTintIndex("polygenelubricants", tintCount = 4)
        assertTrue("Expected tint in 0..3, got $tint", tint in 0..3)

        assertEquals(3, resolveTaskTintIndex(-1, 4))
        assertEquals(0, resolveTaskTintIndex(Int.MIN_VALUE, 4))
        assertEquals(0, resolveTaskTintIndex(-5, 0))
    }

    @Test
    fun typographyImportSanitizesTraversalAndUnsafeFileNames() {
        assertEquals(
            "evil.ttf",
            TypographyManager.sanitizeImportedFontFileName("../../evil.ttf", nowMs = 123L)
        )
        assertEquals(
            "baz.otf",
            TypographyManager.sanitizeImportedFontFileName("foo/bar\\baz.otf", nowMs = 123L)
        )
        assertEquals(
            "font_123.ttf",
            TypographyManager.sanitizeImportedFontFileName("..", nowMs = 123L)
        )
        assertEquals(
            "font_123.ttf",
            TypographyManager.sanitizeImportedFontFileName(null, nowMs = 123L)
        )
        assertEquals(
            "kawaii.ttf",
            TypographyManager.sanitizeImportedFontFileName("kawaii.exe", nowMs = 123L)
        )
        assertEquals(
            "pixelfont.ttc",
            TypographyManager.sanitizeImportedFontFileName("pixel\u0000font.ttc", nowMs = 123L)
        )
        val longName = "a".repeat(120) + ".ttf"
        val sanitizedLong = TypographyManager.sanitizeImportedFontFileName(longName, nowMs = 123L)
        assertTrue(sanitizedLong.length <= 80)
        assertTrue(sanitizedLong.endsWith(".ttf"))
    }

    @Test
    fun kaomojiWheelHandlesOutOfBoundsCategoryAndLargeNegativeStepsSafely() {
        val clips = listOf(
            ClipRingEntry("one", pinned = true),
            ClipRingEntry("two", pinned = false),
            ClipRingEntry("three", pinned = false)
        )
        val state = KaomojiWheelState(clipEntriesProvider = { clips })

        // Force out-of-range categoryIndex and ensure lookups/stepping do not throw
        state.categoryIndex = 99
        assertTrue(state.currentKaomoji.isNotEmpty())
        assertTrue(state.selectItem(0))
        assertTrue(state.stepItem(-25))
        assertTrue(state.itemIndex >= 0)

        state.categoryIndex = -5
        assertTrue(state.currentKaomoji.isNotEmpty())
        assertTrue(state.stepItem(-1))
        assertTrue(state.itemIndex >= 0)

        // Cycle KAOMOJI -> EMOJI -> CLIPBOARD_SNIPPETS and verify large negative clip step wraps safely
        state.toggleMode()
        assertEquals(WheelMode.EMOJI, state.mode)
        assertEquals(0, state.categoryIndex)
        assertTrue(state.currentText.isNotEmpty())

        state.toggleMode()
        assertEquals(WheelMode.CLIPBOARD_SNIPPETS, state.mode)
        assertTrue(state.stepClip(-17))
        assertTrue(state.clipIndex in clips.indices)
    }
}
