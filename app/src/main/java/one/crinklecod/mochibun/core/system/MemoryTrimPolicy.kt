package one.crinklecod.mochibun.core.system

import android.content.ComponentCallbacks2

/**
 * How much the launcher gives back at each onTrimMemory level. Tiers are cumulative.
 *
 * While VirtualCursorService runs in the foreground (or MochibunImeService is the bound keyboard),
 * the system keeps this process at a raised OOM adj, so it usually never receives the background
 * levels (BACKGROUND / MODERATE / COMPLETE). Under real pressure it gets TRIM_MEMORY_UI_HIDDEN,
 * TRIM_MEMORY_RUNNING_LOW, and TRIM_MEMORY_RUNNING_CRITICAL instead:
 * - [UI_HIDDEN] fires on UI_HIDDEN or RUNNING_LOW while hidden to evict non-visible caches
 *   (picker thumbnails, parsed icon pack XML, recent tasks, notifications, custom stickers, J2ME
 *   metadata, dialog bitmaps, and custom 9-slice card border cache) without touching Home icons.
 * - [RELEASE_DRAWER] fires on RUNNING_CRITICAL while hidden (or COMPLETE) to also release mascot
 *   sprites, drawer bitmaps, media artwork, wallpaper overlay, and the stopped ComposeView tree.
 */
enum class MemoryTrimTier {
    NONE,

    /** Critically low while visible: drop icon picker thumbnails and parsed icon pack XML. */
    PICKER,

    /**
     * Launcher UI is hidden (UI_HIDDEN or RUNNING_LOW while hidden): evict non-visible caches that
     * reload lazily when their screen or picker next opens.
     */
    UI_HIDDEN,

    /** In the background LRU (BACKGROUND / MODERATE): cumulative with [UI_HIDDEN]. */
    BACKGROUND,

    /**
     * Critically low with the launcher hidden, or next in line for the low-memory killer: keep only
     * home-favorite icons and release the drawer list, mascot sprites, wallpaper overlay, media
     * artwork, and the stopped ComposeView composition. Everything reloads cleanly on return.
     */
    RELEASE_DRAWER
}

@Suppress("DEPRECATION")
fun memoryTrimTier(level: Int, launcherVisible: Boolean): MemoryTrimTier = when {
    level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> MemoryTrimTier.RELEASE_DRAWER
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> MemoryTrimTier.BACKGROUND
    level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && !launcherVisible -> MemoryTrimTier.UI_HIDDEN
    level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> MemoryTrimTier.PICKER
    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL && !launcherVisible -> MemoryTrimTier.RELEASE_DRAWER
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> MemoryTrimTier.PICKER
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !launcherVisible -> MemoryTrimTier.UI_HIDDEN
    else -> MemoryTrimTier.NONE
}
