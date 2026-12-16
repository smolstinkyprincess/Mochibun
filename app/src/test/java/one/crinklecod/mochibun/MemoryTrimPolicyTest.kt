package one.crinklecod.mochibun

import android.content.ComponentCallbacks2
import one.crinklecod.mochibun.core.system.MemoryTrimTier
import one.crinklecod.mochibun.core.system.memoryTrimTier
import one.crinklecod.mochibun.core.system.shouldReleaseImeIdleMemory
import one.crinklecod.mochibun.core.util.isFullyOpaque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTrimPolicyTest {

    @Test
    fun runningPressureBelowCriticalKeepsEverythingWhileVisible() {
        assertEquals(MemoryTrimTier.NONE, memoryTrimTier(launcherVisible = true, level = ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertEquals(MemoryTrimTier.NONE, memoryTrimTier(launcherVisible = true, level = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertEquals(MemoryTrimTier.NONE, memoryTrimTier(launcherVisible = false, level = ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
    }

    @Test
    fun uiHiddenAndRunningLowWhileHiddenTriggerUiHiddenTier() {
        assertEquals(MemoryTrimTier.UI_HIDDEN, memoryTrimTier(launcherVisible = false, level = ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals(MemoryTrimTier.UI_HIDDEN, memoryTrimTier(launcherVisible = false, level = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        // If UI_HIDDEN or RUNNING_CRITICAL fires while Home is visible, keep Home bitmaps intact
        assertEquals(MemoryTrimTier.PICKER, memoryTrimTier(launcherVisible = true, level = ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals(MemoryTrimTier.PICKER, memoryTrimTier(launcherVisible = true, level = ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
    }

    @Test
    fun backgroundLevelsDropNonVisibleCaches() {
        assertEquals(MemoryTrimTier.BACKGROUND, memoryTrimTier(launcherVisible = true, level = ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertEquals(MemoryTrimTier.BACKGROUND, memoryTrimTier(launcherVisible = true, level = ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(MemoryTrimTier.BACKGROUND >= MemoryTrimTier.UI_HIDDEN)
    }

    @Test
    fun criticalReleasesTheDrawerOnlyWhenTheLauncherIsHidden() {
        // A process kept up by its IME / foreground service rarely sees background levels;
        // RUNNING_CRITICAL while hidden is its real signal for immediate stopped-tree disposal.
        assertEquals(MemoryTrimTier.RELEASE_DRAWER,
            memoryTrimTier(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, launcherVisible = false))
        assertEquals(MemoryTrimTier.PICKER,
            memoryTrimTier(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, launcherVisible = true))
        assertEquals(MemoryTrimTier.UI_HIDDEN,
            memoryTrimTier(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, launcherVisible = false))
    }

    @Test
    fun completeReleasesTheDrawer() {
        assertEquals(MemoryTrimTier.RELEASE_DRAWER, memoryTrimTier(launcherVisible = true, level = ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertTrue(MemoryTrimTier.NONE < MemoryTrimTier.PICKER)
        assertTrue(MemoryTrimTier.PICKER < MemoryTrimTier.UI_HIDDEN)
        assertTrue(MemoryTrimTier.UI_HIDDEN < MemoryTrimTier.BACKGROUND)
        assertTrue(MemoryTrimTier.BACKGROUND < MemoryTrimTier.RELEASE_DRAWER)
    }

    @Test
    fun imeIdleReleaseTriggersOnUiHiddenAndRunningLowOnlyWhenHidden() {
        assertFalse(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, inputViewShown = false))
        assertTrue(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, inputViewShown = false))
        assertTrue(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, inputViewShown = false))
        assertTrue(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, inputViewShown = false))
        assertTrue(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, inputViewShown = false))
        assertTrue(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, inputViewShown = false))

        // Never drop T9 dictionary or IME composition while actively typing.
        assertFalse(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, inputViewShown = true))
        assertFalse(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, inputViewShown = true))
        assertFalse(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, inputViewShown = true))
        assertFalse(shouldReleaseImeIdleMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, inputViewShown = true))
    }

    @Test
    fun opacityCheckRejectsAnyTransparentPixel() {
        assertTrue(isFullyOpaque(intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF123456.toInt())))
        assertFalse(isFullyOpaque(intArrayOf(0xFF000000.toInt(), 0xFE000000.toInt())))
        assertFalse(isFullyOpaque(intArrayOf(0x00000000)))
        assertFalse(isFullyOpaque(IntArray(0)))

        // Scratch buffer reuse passes an explicit pixel count smaller than pixels.size;
        // stale transparent entries past `count` must be ignored, and 0 count must return false.
        val scratch = intArrayOf(0xFF112233.toInt(), 0xFF445566.toInt(), 0x00000000, 0x00000000)
        assertTrue(isFullyOpaque(scratch, count = 2))
        assertFalse(isFullyOpaque(scratch, count = 3))
        assertFalse(isFullyOpaque(scratch, count = 0))
    }
}
