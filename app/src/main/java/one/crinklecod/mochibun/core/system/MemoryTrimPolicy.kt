package one.crinklecod.mochibun.core.system

import android.content.ComponentCallbacks2

/**
 * How much the launcher gives back at each onTrimMemory level. Tiers are cumulative.
 *
 * While MochibunImeService is the bound keyboard (or MochibunNotificationListenerService /
 * VirtualCursorService runs), the system keeps this process at OOM_ADJ=200 (perceptible), so
 * ActivityManagerService never sends background levels (BACKGROUND / MODERATE / COMPLETE) and
 * RUNNING_CRITICAL often does not arrive until heavy foreground apps (browsers / WebView) are
 * already thrashing ZRAM. Under real use the process reliably receives TRIM_MEMORY_UI_HIDDEN
 * when leaving Home and TRIM_MEMORY_RUNNING_LOW under moderate pressure:
 * - [UI_HIDDEN] fires on UI_HIDDEN or RUNNING_LOW while hidden to evict non-visible caches
 *   (picker thumbnails, parsed icon pack XML, recent tasks, notifications, custom stickers, J2ME
 *   metadata, dialog bitmaps, custom 9-slice card borders, mascot sprite rows, media artwork,
 *   wallpaper overlay, drawer list / non-favorite icons, and custom wallpaper bitmap) while
 *   keeping Home favorite icons warm, and schedules deferred disposal of the stopped ComposeView.
 * - [RELEASE_DRAWER] fires on RUNNING_CRITICAL while hidden (or COMPLETE) to also force
 *   immediate stopped ComposeView disposal.
 */
enum class MemoryTrimTier {
    NONE,

    /** Critically low while visible: drop icon picker thumbnails and parsed icon pack XML. */
    PICKER,

    /**
     * Launcher UI is hidden (UI_HIDDEN or RUNNING_LOW while hidden): evict non-visible caches and
     * background launcher assets that reload lazily when returning Home, keeping favorite icons.
     */
    UI_HIDDEN,

    /** In the background LRU (BACKGROUND / MODERATE): cumulative with [UI_HIDDEN]. */
    BACKGROUND,

    /**
     * Critically low with the launcher hidden, or next in line for the low-memory killer:
     * cumulative with [UI_HIDDEN] plus immediate stopped ComposeView disposal.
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

/**
 * Whether [one.crinklecod.mochibun.service.MochibunImeService] should release its idle T9
 * dictionary tables and hidden ComposeView composition at [level].
 *
 * Because the bound IME keeps the process at OOM_ADJ=200, BACKGROUND/COMPLETE never fire;
 * releasing on UI_HIDDEN or RUNNING_LOW+ while the input view is hidden gives RAM back to
 * foreground apps without interrupting active typing.
 */
@Suppress("DEPRECATION")
fun shouldReleaseImeIdleMemory(level: Int, inputViewShown: Boolean): Boolean =
    !inputViewShown && (
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        )
