package one.crinklecod.mochibun

import android.app.Application
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import one.crinklecod.mochibun.core.sound.SoundEffectManager
import one.crinklecod.mochibun.core.system.ClamshellManager
import one.crinklecod.mochibun.core.system.CursorServiceWatchdog
import one.crinklecod.mochibun.core.system.LidLedManager
import one.crinklecod.mochibun.core.system.MannerModeController
import one.crinklecod.mochibun.core.system.MediaVolumeLockSync
import one.crinklecod.mochibun.core.system.MemoryTrimTier
import one.crinklecod.mochibun.core.system.memoryTrimTier
import one.crinklecod.mochibun.data.prefs.CursorPreferences
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.CustomCardBorderManager
import one.crinklecod.mochibun.data.repository.CustomMascotManager
import one.crinklecod.mochibun.data.repository.CustomStickerRepository
import one.crinklecod.mochibun.data.repository.ExternalThemeManager
import one.crinklecod.mochibun.data.repository.HardwareRemapManager
import one.crinklecod.mochibun.data.repository.IconPackManager
import one.crinklecod.mochibun.data.repository.J2meGameRepository
import one.crinklecod.mochibun.data.repository.MediaSessionTracker
import one.crinklecod.mochibun.data.repository.NotificationTracker
import one.crinklecod.mochibun.data.repository.TypographyManager
import one.crinklecod.mochibun.data.repository.WidgetRepository
import one.crinklecod.mochibun.pet.PetBleCompanionServer
import one.crinklecod.mochibun.pet.PetManager
import one.crinklecod.mochibun.ui.components.MascotSpriteStore
import one.crinklecod.mochibun.ui.components.clearWallpaperOverlayCache
import one.crinklecod.mochibun.ui.dialogs.clearDialogBitmapCaches

class MochibunApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        Shell.enableVerboseLogging = BuildConfig.DEBUG

        // Establish default builder configuration
        // Process creation is lazy: no su process or thread is spawned
        Shell.setDefaultBuilder(Shell.Builder.create().setTimeout(10))
    }

    override fun onCreate() {
        super.onCreate()
        one.crinklecod.mochibun.ui.theme.ensureMochibunMotionDurationScaleInstalled()
        ClamshellManager.init(this)
        val userManager = getSystemService(android.os.UserManager::class.java)
        if (userManager != null && !userManager.isUserUnlocked) {
            registerReceiver(
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                        if (android.content.Intent.ACTION_USER_UNLOCKED == intent?.action) {
                            try {
                                unregisterReceiver(this)
                            } catch (_: Exception) {}
                            initUnlockedServices()
                        }
                    }
                },
                android.content.IntentFilter(android.content.Intent.ACTION_USER_UNLOCKED)
            )
        } else {
            initUnlockedServices()
        }
    }

    private fun initUnlockedServices() {
        PreferencesManager.init(this)
        PetManager.init(this)
        // Registers the hardware key receiver; preference table loading runs off the main thread.
        HardwareRemapManager.init(this)
        MannerModeController.init(this)
        SoundEffectManager.init(this)
        // VirtualCursorService is started on demand (F4 / cursor toggle) and stops when hidden.
        // CustomStickerRepository and TorchManager initialize lazily when Page 0 / sticker UIs /
        // Quick Settings card or flashlight toggle are used (avoiding cold-start disk & cameraserver IPC).

        // Non-first-frame disk/JSON/PNG/YAML/sysfs restores and Binder IPCs run off the main thread
        // so cold launch reaches MainActivity.onCreate() without blocking on I/O or system_server.
        appScope.launch {
            if (PreferencesManager.bleCompanionEnabled.value) {
                PetBleCompanionServer.init(this@MochibunApp)
            }
            if (PreferencesManager.isCursorWatchdogEnabled(this@MochibunApp)) {
                CursorServiceWatchdog.init(this@MochibunApp)
            }
            ExternalThemeManager.initIfExternalThemeSelected(this@MochibunApp)
            TypographyManager.loadActiveFontInBackground(this@MochibunApp)
            WidgetRepository.init(this@MochibunApp)
            LidLedManager.init(this@MochibunApp)
            CustomMascotManager.restore(this@MochibunApp)
            CustomCardBorderManager.restore(this@MochibunApp)
            MediaVolumeLockSync.init(this@MochibunApp)
            PreferencesManager.syncSoftKeyNavToGlobal(this@MochibunApp)
            PreferencesManager.syncMannerModeToGlobal(this@MochibunApp)
            PreferencesManager.syncStarCustomRemappedToGlobal(
                this@MochibunApp,
                HardwareRemapManager.isStarCustomRemapped(this@MochibunApp)
            )
            CursorPreferences.syncToggleKeyToGlobal(this@MochibunApp)
        }
    }

    // Process-wide caches. The drawer list and stopped ComposeView tree are released by MainActivity.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val tier = memoryTrimTier(level, launcherVisible = one.crinklecod.mochibun.ui.MainActivity.isForeground)
        if (tier >= MemoryTrimTier.PICKER) {
            IconPackManager.trimPickerCache()
        }
        if (tier >= MemoryTrimTier.UI_HIDDEN) {
            NotificationTracker.clearCache()
            com.android.quickstep.RecentTasksManager.clearCache()
            CustomStickerRepository.clearCache()
            J2meGameRepository.clearCache()
            clearDialogBitmapCaches()
            CustomCardBorderManager.clearCache()
        }
        if (tier >= MemoryTrimTier.RELEASE_DRAWER) {
            MascotSpriteStore.clearCache()
            MediaSessionTracker.clearArtworkCache()
            clearWallpaperOverlayCache()
        }
    }
}

/** Phones below this total RAM (e.g. 1 GB Kyocera keitai) get the tighter image budget. */
internal const val ONE_GB_CLASS_RAM_BYTES = 1_500_000_000L

/**
 * True for ~1 GB devices. Uses total RAM rather than `isLowRamDevice`, because 2 GB Android Go
 * builds (like the AT-M120 class) also report low-RAM and must keep their current behavior.
 * Unknown (0) counts as not tiny.
 */
internal fun isOneGbClassDevice(totalRamBytes: Long): Boolean =
    totalRamBytes in 1 until ONE_GB_CLASS_RAM_BYTES
