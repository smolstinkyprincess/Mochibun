package one.crinklecod.mochibun.xposed

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import one.crinklecod.mochibun.core.util.MochibunSystemActions
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * LSPosed / Xposed hook inside system_server (target package: "android").
 * Intercepts low-level hardware keys before they reach the window manager dispatcher:
 * - F4 / Side key (plus the Cursor Toggle Key chosen in settings): Toggles virtual cursor state
 *   and notifies VirtualCursorService.
 * - Directional D-pad & numeric cursor keys: Redirected to Mochibun when the cursor is active.
 * - KEYCODE_APP_SWITCH: Swallows system Recents invocation when Mochibun is in foreground.
 * - KEYCODE_BACK: Prevents OS minimization when on Mochibun's Home screen.
 * - KEYCODE_VOLUME_UP/DOWN: With Media Volume Lock on, always steps STREAM_MUSIC (outside calls).
 */
class MochibunKeyHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "MochibunKeyHook"

        const val PACKAGE_MOCHIBUN = "one.crinklecod.mochibun"
        const val ACTIVITY_MAIN = "one.crinklecod.mochibun.ui.MainActivity"

        // Shared broadcast actions and extras live in a no-Xposed constants object so the app
        // process can safely register receivers without linking against the Xposed API directly.
        const val ACTION_TOGGLE_CURSOR = MochibunSystemActions.ACTION_TOGGLE_CURSOR
        const val ACTION_CURSOR_KEY = MochibunSystemActions.ACTION_CURSOR_KEY
        const val ACTION_LSK_TRIGGER = MochibunSystemActions.ACTION_LSK_TRIGGER
        const val ACTION_BACK_TRIGGER = MochibunSystemActions.ACTION_BACK_TRIGGER
        const val ACTION_HOME_TRIGGER = MochibunSystemActions.ACTION_HOME_TRIGGER
        const val ACTION_HARDWARE_KEY_TRIGGER = MochibunSystemActions.ACTION_HARDWARE_KEY_TRIGGER
        private const val ACTION_MANNER_MODE_TRIGGER =
            MochibunSystemActions.ACTION_MANNER_MODE_TRIGGER
        private const val MANNER_MODE_HOLD_DELAY_MS =
            MochibunSystemActions.MANNER_MODE_HOLD_DELAY_MS
        private const val ACTION_CURSOR_MODE_CHANGED = MochibunSystemActions.ACTION_CURSOR_MODE_CHANGED
        private const val ACTION_REQUEST_CURSOR_MODE = MochibunSystemActions.ACTION_REQUEST_CURSOR_MODE
        private const val ACTION_REQUEST_KEY_HOOK_STATUS =
            MochibunSystemActions.ACTION_REQUEST_KEY_HOOK_STATUS
        private const val ACTION_KEY_HOOK_STATUS = MochibunSystemActions.ACTION_KEY_HOOK_STATUS
        private const val ACTION_MEDIA_VOLUME_LOCK_CHANGED =
            MochibunSystemActions.ACTION_MEDIA_VOLUME_LOCK_CHANGED
        private const val ACTION_REQUEST_MEDIA_VOLUME_LOCK =
            MochibunSystemActions.ACTION_REQUEST_MEDIA_VOLUME_LOCK
        private const val HOOK_SETTING_CACHE_TTL_MS = 2_000L

        const val EXTRA_KEY_EVENT = MochibunSystemActions.EXTRA_KEY_EVENT
        const val EXTRA_KEY_CODE = MochibunSystemActions.EXTRA_KEY_CODE
        const val EXTRA_ACTION = MochibunSystemActions.EXTRA_ACTION
        const val EXTRA_REPEAT_COUNT = MochibunSystemActions.EXTRA_REPEAT_COUNT
        const val EXTRA_CURSOR_ACTIVE = MochibunSystemActions.EXTRA_CURSOR_ACTIVE
        private const val EXTRA_MEDIA_VOLUME_LOCK_ENABLED =
            MochibunSystemActions.EXTRA_MEDIA_VOLUME_LOCK_ENABLED

        // AT-M120 physical scan codes
        private const val SCANCODE_APP_SWITCH = 580

        // Volatile internal cursor state tracked across key events in system_server
        @Volatile
        var isCursorActive: Boolean = false

        // Volatile internal Home key press state tracked across key events in system_server
        @Volatile
        var isHomePressedOnMochibun: Boolean = false

        // Mirrors PreferencesManager.isMediaVolumeLockEnabled; pushed by the app via
        // ACTION_MEDIA_VOLUME_LOCK_CHANGED (see MediaVolumeLockSync). Off until the app reports in.
        @Volatile
        var isMediaVolumeLockEnabled: Boolean = false

        // Separate per-key trackers so screen-off (beforeQueueing) and interactive
        // (beforeDispatching) volume presses never collide and Vol Up/Down stay independent.
        private val screenOffVolumeTracker = VolumeKeyHoldTracker()
        private val dispatchVolumeTracker = VolumeKeyHoldTracker()
        private val interceptKeyOwnershipTracker = InterceptKeyOwnershipTracker()
        private val starMannerHoldTracker = StarMannerHoldTracker()

        @Volatile
        private var mainHandler: Handler? = null

        @Volatile
        private var starHoldRunnable: Runnable? = null

        @Volatile
        private var appStateReceiverRegistered = false

        private var appStateReceiver: BroadcastReceiver? = null

        @Volatile
        private var keyHookStatusReceiverRegistered = false

        @Volatile
        private var cachedHookEnabled = true

        @Volatile
        private var lastHookSettingCheckElapsed = 0L

        @Volatile
        private var hasHookSettingCheck = false

        @Volatile
        private var cachedSoftKeyNavEnabled = true

        // Settings.Global mirror of the Cursor Toggle Key pref (2 s cache, like soft-key nav)
        @Volatile
        private var cachedCursorToggleKeyCode = KeyEvent.KEYCODE_F4

        @Volatile
        private var lastCursorToggleKeyCheckElapsed = 0L

        @Volatile
        private var hasCursorToggleKeyCheck = false

        // Mochibun IME is typing in a text field; pushed by the app only while `*` is the toggle key
        @Volatile
        var isAppInputActive: Boolean = false

        @Volatile
        private var lastSoftKeyNavCheckElapsed = 0L

        @Volatile
        private var hasSoftKeyNavCheck = false

        @Volatile
        private var cachedMannerModeOption = 1

        @Volatile
        private var lastMannerModeCheckElapsed = 0L

        @Volatile
        private var hasMannerModeCheck = false

        @Volatile
        private var cachedStarCustomRemapped = false

        @Volatile
        private var lastStarCustomRemappedCheckElapsed = 0L

        @Volatile
        private var hasStarCustomRemappedCheck = false

        @Volatile
        private var heartbeatRecorded = false

        @Volatile
        private var recordedHeartbeatBootCount: Int = Int.MIN_VALUE

        @Volatile
        private var bootCompletedHeartbeatSynced = false

        @Volatile
        private var hookStatusInitialized = false

        @Volatile
        private var systemServerResolver: android.content.ContentResolver? = null
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        // Gate execution strictly to system_server
        if (lpparam.packageName != "android") return

        try {
            hookPhoneWindowManager(lpparam.classLoader)
            val systemContext = try {
                val activityThread = XposedHelpers.findClass(
                    "android.app.ActivityThread",
                    lpparam.classLoader
                )
                XposedHelpers.callStaticMethod(activityThread, "currentApplication") as? Context
            } catch (_: Throwable) {
                null
            }
            if (systemContext != null) initializeHookStatus(systemContext)
            XposedBridge.log("$TAG: Successfully installed PhoneWindowManager key hook")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: Failed to hook PhoneWindowManager: ${t.message}")
        }
    }

    private fun hookPhoneWindowManager(classLoader: ClassLoader) {
        val pwmClass = XposedHelpers.findClass(
            "com.android.server.policy.PhoneWindowManager",
            classLoader
        )
        XposedHelpers.findAndHookMethod(
            pwmClass,
            "interceptKeyBeforeQueueing",
            KeyEvent::class.java,
            Int::class.javaPrimitiveType,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        handleInterceptKey(param)
                    } catch (t: Throwable) {
                        XposedBridge.log("$TAG: Error in interceptKeyBeforeQueueing: ${t.message}")
                    }
                }
            }
        )
        XposedBridge.hookAllMethods(
            pwmClass,
            "interceptKeyBeforeDispatching",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val method = param.method as? java.lang.reflect.Method ?: return
                    if (!MediaVolumeHookPolicy.isInterceptKeyBeforeDispatchingMethod(method)) return
                    try {
                        handleInterceptKeyBeforeDispatching(param)
                    } catch (t: Throwable) {
                        XposedBridge.log("$TAG: Error in interceptKeyBeforeDispatching: ${t.message}")
                    }
                }
            }
        )
        val bootRetryHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try {
                    if (hookStatusInitialized) return
                    val context = XposedHelpers.getObjectField(param.thisObject, "mContext") as? Context
                    if (context != null) initializeHookStatus(context)
                } catch (_: Throwable) {}
            }
        }
        XposedBridge.hookAllMethods(pwmClass, "systemReady", bootRetryHook)
        XposedBridge.hookAllMethods(pwmClass, "systemBooted", bootRetryHook)
    }

    private fun handleInterceptKey(param: XC_MethodHook.MethodHookParam) {
        val event = param.args[0] as? KeyEvent ?: return
        val keyCode = event.keyCode
        val scanCode = event.scanCode
        val action = event.action
        val downTime = event.downTime
        val isDown = action == KeyEvent.ACTION_DOWN
        val isFreshDown = isDown && event.repeatCount == 0

        val phoneWindowManager = param.thisObject
        val context = XposedHelpers.getObjectField(phoneWindowManager, "mContext") as? Context
        if (context != null && !hookStatusInitialized) initializeHookStatus(context)
        if (context != null && isHookEnabled()) ensureAppStateReceiver(context)

        // Symmetric press ownership:
        // - If Mochibun swallowed ACTION_DOWN, always swallow repeats and the matching ACTION_UP
        //   even if focus, cursor, input, or hook state changed mid-press.
        // - If Mochibun let ACTION_DOWN pass through to PhoneWindowManager, never swallow repeats
        //   or ACTION_UP so KeyCombinationManager.mDownTimes never gets stuck with an un-released key.
        if (isFreshDown) {
            interceptKeyOwnershipTracker.clearForUnownedFreshDown(keyCode, scanCode)
            if (keyCode == KeyEvent.KEYCODE_STAR) {
                cancelPendingStarHold()
            }
            if (keyCode == KeyEvent.KEYCODE_HOME || scanCode == 172 || scanCode == 102) {
                isHomePressedOnMochibun = false
            }
        } else {
            val owned = interceptKeyOwnershipTracker.matchExisting(action, keyCode, scanCode, downTime)
            if (owned != null) {
                when (owned.owner) {
                    InterceptKeyOwnershipTracker.Owner.CURSOR_TOGGLE -> Unit
                    InterceptKeyOwnershipTracker.Owner.CURSOR_KEY ->
                        forwardCursorKey(context, event, owned.cursorKeyCode)
                    InterceptKeyOwnershipTracker.Owner.HOME -> {
                        if (!isDown) isHomePressedOnMochibun = false
                        broadcastHomeTrigger(context, event)
                    }
                    InterceptKeyOwnershipTracker.Owner.LSK -> broadcastLskTrigger(context, event)
                    InterceptKeyOwnershipTracker.Owner.BACK -> broadcastBackTrigger(context, event)
                    InterceptKeyOwnershipTracker.Owner.FUNCTION_KEY -> broadcastHardwareKey(context, event)
                }
                param.result = 0
                return
            }

            // Screen-off Media Volume Lock release (or screen-off -> screen-on mid-press release)
            if (MochibunSystemActions.mediaVolumeDirection(keyCode) != null && isHookEnabled()) {
                val policyFlags = param.args[1] as? Int ?: 0
                val handleScreenOff = MediaVolumeHookPolicy.shouldHandleInBeforeQueueing(policyFlags) ||
                    (!isDown && screenOffVolumeTracker.isOwned(keyCode, downTime))
                if (handleScreenOff && handleMediaVolumeKeyBeforeQueueing(context, event)) {
                    param.result = 0
                    return
                }
            }

            // Keitai Manner Mode (`*` hold >= 450ms): swallow post-threshold repeats & matching UP
            if (keyCode == KeyEvent.KEYCODE_STAR && isHookEnabled()) {
                if (isDown) {
                    if (starMannerHoldTracker.isTriggered(downTime)) {
                        param.result = 0
                        return
                    }
                } else {
                    val wasTriggered = starMannerHoldTracker.finishPress(downTime)
                    cancelStarHoldRunnableOnly()
                    if (wasTriggered) {
                        param.result = 0
                        return
                    }
                }
            }
            return
        }

        if (!isHookEnabled()) return

        // 1. Cursor toggle: F4 side key (scanCode 62) always, plus the user's chosen toggle key
        val isToggleKey = MochibunSystemActions.isCursorToggleKey(
            keyCode,
            scanCode,
            cursorToggleKeyCode(),
            isAppInputActive
        )
        if (isToggleKey) {
            interceptKeyOwnershipTracker.markOwned(
                keyCode,
                scanCode,
                downTime,
                InterceptKeyOwnershipTracker.Owner.CURSOR_TOGGLE
            )
            isCursorActive = !isCursorActive
            XposedBridge.log("$TAG: toggle key $keyCode pressed -> isCursorActive=$isCursorActive")
            broadcastCursorToggle(context, isCursorActive)

            // Swallow key from the OS on ACTION_DOWN (and matching ACTION_UP via tracker)
            param.result = 0
            return
        }

        // 2. Cursor active redirection
        val cursorKeyCode = MochibunSystemActions.cursorKeyCodeForEvent(keyCode, scanCode)
        if (isCursorActive && cursorKeyCode != null) {
            interceptKeyOwnershipTracker.markOwned(
                keyCode,
                scanCode,
                downTime,
                InterceptKeyOwnershipTracker.Owner.CURSOR_KEY,
                cursorKeyCode
            )
            forwardCursorKey(context, event, cursorKeyCode)
            // Swallow key so foreground application and OS never receive directional or numeric inputs
            param.result = 0
            return
        }

        // 3. Launcher HOME handling with press-state tracking and Quick Settings toggle
        val isHome = keyCode == KeyEvent.KEYCODE_HOME || scanCode == 172 || scanCode == 102
        if (isHome) {
            val topActivity = getTopActivity(phoneWindowManager, context)
            val isMochibunForeground = topActivity?.packageName == PACKAGE_MOCHIBUN
            val isMochibunHome = isMochibunForeground && (
                topActivity?.className?.isEmpty() == true ||
                topActivity?.className == ACTIVITY_MAIN ||
                topActivity?.className?.endsWith("MainActivity") == true
            )
            val isShadeOverMochibun = !isMochibunHome && isNotificationShadeOverMochibun(phoneWindowManager, context)

            if (isMochibunHome || isShadeOverMochibun) {
                isHomePressedOnMochibun = true
                interceptKeyOwnershipTracker.markOwned(
                    keyCode,
                    scanCode,
                    downTime,
                    InterceptKeyOwnershipTracker.Owner.HOME
                )
                broadcastHomeTrigger(context, event)
                // Swallow KEYCODE_HOME so OS default Home intent / assistant launch is suppressed
                param.result = 0
                return
            }
        }

        // Launcher LSK & RSK (Recents & Back) handling when Mochibun is in foreground
        val isAppSwitch = keyCode == KeyEvent.KEYCODE_APP_SWITCH || scanCode == SCANCODE_APP_SWITCH
        val isBack = keyCode == KeyEvent.KEYCODE_BACK

        // Soft-Key Navigation off in Mochibun settings: leave Recents / Back to the OS
        if ((isAppSwitch || isBack) && isSoftKeyNavEnabled()) {
            val topActivity = getTopActivity(phoneWindowManager, context)
            val isMochibunForeground = topActivity?.packageName == PACKAGE_MOCHIBUN

            if (isMochibunForeground) {
                if (isAppSwitch) {
                    interceptKeyOwnershipTracker.markOwned(
                        keyCode,
                        scanCode,
                        downTime,
                        InterceptKeyOwnershipTracker.Owner.LSK
                    )
                    broadcastLskTrigger(context, event)
                    // Swallow KEYCODE_APP_SWITCH so OS Recents overview is never triggered
                    param.result = 0
                    return
                } else {
                    val isMochibunHome = topActivity.className.isEmpty() ||
                            topActivity.className == ACTIVITY_MAIN ||
                            topActivity.className.endsWith("MainActivity")

                    if (isMochibunHome) {
                        interceptKeyOwnershipTracker.markOwned(
                            keyCode,
                            scanCode,
                            downTime,
                            InterceptKeyOwnershipTracker.Owner.BACK
                        )
                        broadcastBackTrigger(context, event)
                        // Swallow KEYCODE_BACK on Home to prevent OS minimization
                        param.result = 0
                        return
                    }
                }
            }
        }

        // 4. Media Volume Lock (screen-off only): interactive volume presses flow through
        // PhoneWindowManager's chord detector and are handled post-chord in interceptKeyBeforeDispatching.
        if (MochibunSystemActions.mediaVolumeDirection(keyCode) != null) {
            val policyFlags = param.args[1] as? Int ?: 0
            if (MediaVolumeHookPolicy.shouldHandleInBeforeQueueing(policyFlags) &&
                handleMediaVolumeKeyBeforeQueueing(context, event)
            ) {
                param.result = 0
                return
            }
        }

        // 5. Physical function keys: F1 (59), F2 (60), F3 (61), CAMERA (212)
        val isFunctionKey = keyCode == KeyEvent.KEYCODE_F1 ||
                keyCode == KeyEvent.KEYCODE_F2 ||
                keyCode == KeyEvent.KEYCODE_F3 ||
                keyCode == KeyEvent.KEYCODE_CAMERA ||
                when (scanCode) { 59, 60, 61, 212 -> true else -> false }

        if (isFunctionKey) {
            interceptKeyOwnershipTracker.markOwned(
                keyCode,
                scanCode,
                downTime,
                InterceptKeyOwnershipTracker.Owner.FUNCTION_KEY
            )
            broadcastHardwareKey(context, event)
            // Swallow key so stock ROM apps never launch and F3 long press never crashes
            param.result = 0
            return
        }

        // 6. System-wide Keitai Manner Mode (`*` hold >= 450 ms outside Mochibun & IME fields).
        // Short taps pass through un-swallowed; only if the timer fires do we dispatch the trigger
        // and swallow subsequent repeats + ACTION_UP.
        if (keyCode == KeyEvent.KEYCODE_STAR &&
            context != null &&
            mannerModeOptionGlobal() != 0 &&
            !isStarCustomRemapped() &&
            getTopActivity(phoneWindowManager, context)?.packageName != PACKAGE_MOCHIBUN &&
            !isImeWindowActive(phoneWindowManager)
        ) {
            starMannerHoldTracker.startPress(downTime)
            val runnable = Runnable {
                starHoldRunnable = null
                if (starMannerHoldTracker.markTriggeredIfActive(downTime)) {
                    broadcastMannerModeTrigger(context)
                }
            }
            starHoldRunnable = runnable
            mainHandlerOrNull()?.postDelayed(runnable, MANNER_MODE_HOLD_DELAY_MS)
        }
    }

    private fun initializeHookStatus(context: Context) {
        if (hookStatusInitialized) return
        synchronized(MochibunKeyHook::class.java) {
            if (hookStatusInitialized) return
            systemServerResolver = context.contentResolver
            recordHeartbeat(context)
            ensureKeyHookStatusReceiver(context)
            // Register early so the Media Volume Lock state is known before the first volume press
            ensureAppStateReceiver(context)
            hasHookSettingCheck = false
            hookStatusInitialized =
                heartbeatRecorded && keyHookStatusReceiverRegistered && appStateReceiverRegistered
        }
    }

    /**
     * Writes the current boot-scoped hook heartbeat to Settings.Global whenever it hasn't been
     * recorded yet or BOOT_COUNT has incremented (Android increments BOOT_COUNT after
     * PhoneWindowManager.systemReady(), around BOOT_COMPLETED).
     */
    private fun recordHeartbeat(context: Context): Boolean {
        val resolver = context.contentResolver
        return try {
            val currentBootCount = Settings.Global.getInt(
                resolver,
                Settings.Global.BOOT_COUNT,
                -1
            )
            if (heartbeatRecorded && currentBootCount == recordedHeartbeatBootCount) {
                return true
            }
            Settings.Global.putLong(
                resolver,
                PreferencesManager.GLOBAL_KEY_HOOK_ALIVE_ELAPSED,
                SystemClock.elapsedRealtime()
            )
            Settings.Global.putInt(
                resolver,
                PreferencesManager.GLOBAL_KEY_HOOK_ALIVE_BOOT_COUNT,
                currentBootCount
            )
            recordedHeartbeatBootCount = currentBootCount
            heartbeatRecorded = true
            true
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: Failed to record key hook heartbeat: ${t.message}")
            false
        }
    }

    private fun isHookEnabled(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!hasHookSettingCheck ||
            now - lastHookSettingCheckElapsed >= HOOK_SETTING_CACHE_TTL_MS
        ) {
            synchronized(MochibunKeyHook::class.java) {
                if (!hasHookSettingCheck ||
                    now - lastHookSettingCheckElapsed >= HOOK_SETTING_CACHE_TTL_MS
                ) {
                    val resolver = systemServerResolver
                    if (resolver != null) {
                        cachedHookEnabled = try {
                            Settings.Global.getInt(
                                resolver,
                                PreferencesManager.GLOBAL_HOOK_KEY_ENABLED,
                                1
                            ) == 1
                        } catch (_: Throwable) {
                            true
                        }
                        if (!bootCompletedHeartbeatSynced && heartbeatRecorded) {
                            try {
                                val currentBootCount = Settings.Global.getInt(
                                    resolver,
                                    Settings.Global.BOOT_COUNT,
                                    -1
                                )
                                if (currentBootCount != recordedHeartbeatBootCount) {
                                    Settings.Global.putLong(
                                        resolver,
                                        PreferencesManager.GLOBAL_KEY_HOOK_ALIVE_ELAPSED,
                                        SystemClock.elapsedRealtime()
                                    )
                                    Settings.Global.putInt(
                                        resolver,
                                        PreferencesManager.GLOBAL_KEY_HOOK_ALIVE_BOOT_COUNT,
                                        currentBootCount
                                    )
                                    recordedHeartbeatBootCount = currentBootCount
                                }
                            } catch (_: Throwable) {}
                        }
                    }
                    lastHookSettingCheckElapsed = now
                    hasHookSettingCheck = true
                }
            }
        }
        return cachedHookEnabled
    }

    /** Settings.Global mirror of PreferencesManager.isSoftKeyNavEnabled, cached like [isHookEnabled]. */
    private fun isSoftKeyNavEnabled(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (hasSoftKeyNavCheck && now - lastSoftKeyNavCheckElapsed < HOOK_SETTING_CACHE_TTL_MS) {
            return cachedSoftKeyNavEnabled
        }
        val resolver = systemServerResolver
        if (resolver != null) {
            cachedSoftKeyNavEnabled = try {
                Settings.Global.getInt(
                    resolver,
                    PreferencesManager.GLOBAL_SOFT_KEY_NAV_ENABLED,
                    1
                ) == 1
            } catch (_: Throwable) {
                true
            }
        }
        lastSoftKeyNavCheckElapsed = now
        hasSoftKeyNavCheck = true
        return cachedSoftKeyNavEnabled
    }

    /** Settings.Global mirror of CursorPreferences.getToggleKeyCode, cached like [isSoftKeyNavEnabled]. */
    private fun cursorToggleKeyCode(): Int {
        val now = SystemClock.elapsedRealtime()
        if (hasCursorToggleKeyCheck &&
            now - lastCursorToggleKeyCheckElapsed < HOOK_SETTING_CACHE_TTL_MS
        ) {
            return cachedCursorToggleKeyCode
        }
        val resolver = systemServerResolver
        if (resolver != null) {
            cachedCursorToggleKeyCode = try {
                Settings.Global.getInt(
                    resolver,
                    PreferencesManager.GLOBAL_CURSOR_TOGGLE_KEYCODE,
                    KeyEvent.KEYCODE_F4
                )
            } catch (_: Throwable) {
                KeyEvent.KEYCODE_F4
            }
        }
        lastCursorToggleKeyCheckElapsed = now
        hasCursorToggleKeyCheck = true
        return cachedCursorToggleKeyCode
    }

    /** Settings.Global mirror of PreferencesManager.getMannerModeOption, 2 s TTL cached. */
    private fun mannerModeOptionGlobal(): Int {
        val now = SystemClock.elapsedRealtime()
        if (hasMannerModeCheck && now - lastMannerModeCheckElapsed < HOOK_SETTING_CACHE_TTL_MS) {
            return cachedMannerModeOption
        }
        val resolver = systemServerResolver
        if (resolver != null) {
            cachedMannerModeOption = try {
                Settings.Global.getInt(
                    resolver,
                    PreferencesManager.GLOBAL_MANNER_MODE_OPTION,
                    1
                )
            } catch (_: Throwable) {
                1
            }
        }
        lastMannerModeCheckElapsed = now
        hasMannerModeCheck = true
        return cachedMannerModeOption
    }

    /** Settings.Global mirror of HardwareRemapManager.isStarCustomRemapped, 2 s TTL cached. */
    private fun isStarCustomRemapped(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (hasStarCustomRemappedCheck &&
            now - lastStarCustomRemappedCheckElapsed < HOOK_SETTING_CACHE_TTL_MS
        ) {
            return cachedStarCustomRemapped
        }
        val resolver = systemServerResolver
        if (resolver != null) {
            cachedStarCustomRemapped = try {
                Settings.Global.getInt(
                    resolver,
                    PreferencesManager.GLOBAL_STAR_CUSTOM_REMAPPED,
                    0
                ) == 1
            } catch (_: Throwable) {
                false
            }
        }
        lastStarCustomRemappedCheckElapsed = now
        hasStarCustomRemappedCheck = true
        return cachedStarCustomRemapped
    }

    private fun ensureKeyHookStatusReceiver(context: Context) {
        if (keyHookStatusReceiverRegistered) return
        synchronized(MochibunKeyHook::class.java) {
            if (keyHookStatusReceiverRegistered) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val ctx = context ?: return
                    when (intent?.action) {
                        ACTION_REQUEST_KEY_HOOK_STATUS -> {
                            recordHeartbeat(ctx)
                            val response = Intent(ACTION_KEY_HOOK_STATUS).apply {
                                setPackage(PACKAGE_MOCHIBUN)
                                putExtra(
                                    MochibunSystemActions.EXTRA_KEY_HOOK_ACTIVE,
                                    isHookEnabled()
                                )
                            }
                            ctx.sendBroadcast(response)
                        }
                        Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                            recordHeartbeat(ctx)
                            requestAppStateSafe(ctx)
                        }
                        Intent.ACTION_BOOT_COMPLETED -> {
                            recordHeartbeat(ctx)
                            requestAppStateSafe(ctx)
                            // BootReceiver may increment Settings.Global.BOOT_COUNT concurrently
                            // with ACTION_BOOT_COMPLETED delivery; re-sync once shortly after.
                            mainHandlerOrNull()?.postDelayed(
                                {
                                    recordHeartbeat(ctx)
                                    bootCompletedHeartbeatSynced = true
                                },
                                3_000L
                            )
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(ACTION_REQUEST_KEY_HOOK_STATUS)
                addAction(Intent.ACTION_LOCKED_BOOT_COMPLETED)
                addAction(Intent.ACTION_BOOT_COMPLETED)
            }
            try {
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    context.registerReceiver(receiver, filter)
                }
                keyHookStatusReceiverRegistered = true
            } catch (t: Throwable) {
                XposedBridge.log("$TAG: Failed to register key hook status receiver: ${t.message}")
            }
        }
    }

    private fun mainHandlerOrNull(): Handler? {
        mainHandler?.let { return it }
        val looper = Looper.getMainLooper() ?: return null
        return synchronized(MochibunKeyHook::class.java) {
            mainHandler ?: Handler(looper).also { mainHandler = it }
        }
    }

    private fun requestAppStateSafe(context: Context) {
        try {
            sendBroadcastSafe(context, Intent(ACTION_REQUEST_CURSOR_MODE))
            sendBroadcastSafe(context, Intent(ACTION_REQUEST_MEDIA_VOLUME_LOCK))
        } catch (_: Throwable) {}
    }

    private fun broadcastCursorToggle(context: Context?, active: Boolean) {
        if (context == null) return
        val intent = Intent(ACTION_TOGGLE_CURSOR).apply {
            setPackage(PACKAGE_MOCHIBUN)
            putExtra(EXTRA_CURSOR_ACTIVE, active)
        }
        if (active) {
            // VirtualCursorService only runs while the cursor is visible, so its receiver is not
            // registered yet: start it (system_server may start our non-exported service).
            val serviceIntent = Intent(intent).setComponent(
                ComponentName(PACKAGE_MOCHIBUN, "$PACKAGE_MOCHIBUN.service.VirtualCursorService")
            )
            try {
                val userCurrent = XposedHelpers.getStaticObjectField(
                    android.os.UserHandle::class.java, "CURRENT"
                )
                XposedHelpers.callMethod(context, "startForegroundServiceAsUser", serviceIntent, userCurrent)
                return
            } catch (t: Throwable) {
                XposedBridge.log("$TAG: Failed to start cursor service: ${t.message}")
                try {
                    context.startForegroundService(serviceIntent)
                    return
                } catch (_: Throwable) {}
            }
        }
        sendBroadcastSafe(context, intent)
    }

    /**
     * Receives state pushed by the Mochibun app process (cursor mode, Media Volume Lock).
     * Only senders holding Mochibun's signature permission are accepted.
     */
    private fun ensureAppStateReceiver(context: Context) {
        if (appStateReceiverRegistered) return
        synchronized(MochibunKeyHook::class.java) {
            if (appStateReceiverRegistered) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (context != null) recordHeartbeat(context)
                    when (intent?.action) {
                        ACTION_CURSOR_MODE_CHANGED ->
                            isCursorActive = intent.getBooleanExtra(EXTRA_CURSOR_ACTIVE, false)
                        MochibunSystemActions.ACTION_INPUT_ACTIVE_CHANGED ->
                            isAppInputActive = intent.getBooleanExtra(
                                MochibunSystemActions.EXTRA_INPUT_ACTIVE,
                                false
                            )
                        ACTION_MEDIA_VOLUME_LOCK_CHANGED -> {
                            isMediaVolumeLockEnabled =
                                intent.getBooleanExtra(EXTRA_MEDIA_VOLUME_LOCK_ENABLED, false)
                            XposedBridge.log("$TAG: Media Volume Lock -> $isMediaVolumeLockEnabled")
                        }
                    }
                }
            }
            try {
                val filter = IntentFilter().apply {
                    addAction(ACTION_CURSOR_MODE_CHANGED)
                    addAction(ACTION_MEDIA_VOLUME_LOCK_CHANGED)
                    addAction(MochibunSystemActions.ACTION_INPUT_ACTIVE_CHANGED)
                }
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(
                        receiver,
                        filter,
                        MochibunSystemActions.CURSOR_MODE_SYNC_PERMISSION,
                        null,
                        Context.RECEIVER_EXPORTED
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.registerReceiver(
                        receiver,
                        filter,
                        MochibunSystemActions.CURSOR_MODE_SYNC_PERMISSION,
                        null
                    )
                }
                appStateReceiver = receiver
                appStateReceiverRegistered = true
                // Ask the app for its current state if broadcasts are already allowed;
                // ACTION_LOCKED_BOOT_COMPLETED / ACTION_BOOT_COMPLETED also request it post-boot.
                requestAppStateSafe(context)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG: Failed to register app state receiver: ${t.message}")
            }
        }
    }

    /**
     * Screen-off Media Volume Lock in interceptKeyBeforeQueueing (interactive presses are
     * deferred to [handleInterceptKeyBeforeDispatching] so Vol+Power/End chords work untouched).
     */
    private fun handleMediaVolumeKeyBeforeQueueing(
        context: Context?,
        event: KeyEvent
    ): Boolean {
        val direction = MochibunSystemActions.mediaVolumeDirection(event.keyCode) ?: return false
        val audioManager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        val decision = MediaVolumeHookPolicy.evaluate(
            action = event.action,
            keyCode = event.keyCode,
            repeatCount = event.repeatCount,
            downTime = event.downTime,
            originalResult = 0L,
            lockEnabled = isMediaVolumeLockEnabled,
            audioMode = audioManager.mode,
            tracker = screenOffVolumeTracker
        )
        return applyMediaVolumeDecision(decision, audioManager, event.keyCode, direction, screenOffVolumeTracker)
    }

    /**
     * Post-chord interactive Media Volume Lock in PhoneWindowManager.interceptKeyBeforeDispatching.
     * Runs after Android 12 / OEM KeyCombinationManager & SingleKeyGestureDetector have evaluated
     * hardware chords (such as Vol Down + End/Power screenshot): if stock delayed (> 0ms) or
     * consumed (-1L) the event, we leave it untouched; only when stock returns 0L (dispatch to app)
     * do we step STREAM_MUSIC and return -1L to prevent double-stepping.
     */
    private fun handleInterceptKeyBeforeDispatching(param: XC_MethodHook.MethodHookParam) {
        val event = param.args[1] as? KeyEvent ?: return
        if (event.keyCode == KeyEvent.KEYCODE_STAR &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount > 0 &&
            isHookEnabled() &&
            starMannerHoldTracker.isTriggered(event.downTime)
        ) {
            param.result = -1L
            return
        }

        val direction = MochibunSystemActions.mediaVolumeDirection(event.keyCode) ?: return
        val originalResult = (param.result as? Number)?.toLong() ?: return

        val phoneWindowManager = param.thisObject
        val context = XposedHelpers.getObjectField(phoneWindowManager, "mContext") as? Context
        if (context != null && !hookStatusInitialized) initializeHookStatus(context)
        if (!isHookEnabled()) return
        if (context != null) ensureAppStateReceiver(context)

        val audioManager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return
        val decision = MediaVolumeHookPolicy.evaluate(
            action = event.action,
            keyCode = event.keyCode,
            repeatCount = event.repeatCount,
            downTime = event.downTime,
            originalResult = originalResult,
            lockEnabled = isMediaVolumeLockEnabled,
            audioMode = audioManager.mode,
            tracker = dispatchVolumeTracker
        )
        if (applyMediaVolumeDecision(decision, audioManager, event.keyCode, direction, dispatchVolumeTracker)) {
            param.result = -1L
        }
    }

    private fun applyMediaVolumeDecision(
        decision: MediaVolumeHookPolicy.Decision,
        audioManager: AudioManager,
        keyCode: Int,
        direction: Int,
        tracker: VolumeKeyHoldTracker
    ): Boolean = when (decision) {
        MediaVolumeHookPolicy.Decision.PASS_THROUGH -> false
        MediaVolumeHookPolicy.Decision.CONSUME_ONLY -> true
        MediaVolumeHookPolicy.Decision.ADJUST_AND_CONSUME -> {
            val token = Binder.clearCallingIdentity()
            try {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    direction,
                    AudioManager.FLAG_SHOW_UI
                )
                true
            } catch (t: Throwable) {
                tracker.clearKey(keyCode)
                XposedBridge.log("$TAG: Media Volume Lock adjust failed: ${t.message}")
                false
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
    }

    private fun forwardCursorKey(context: Context?, event: KeyEvent, cursorKeyCode: Int) {
        if (context == null) return
        val intent = Intent(ACTION_CURSOR_KEY).apply {
            setPackage(PACKAGE_MOCHIBUN)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            // Copy: system_server recycles `event` after interceptKeyBeforeQueueing returns and
            // reuses it for the next key, but the broadcast is parceled later (on delivery).
            putExtra(EXTRA_KEY_EVENT, KeyEvent(event))
            putExtra(EXTRA_KEY_CODE, cursorKeyCode)
            putExtra(EXTRA_ACTION, event.action)
            putExtra(EXTRA_REPEAT_COUNT, event.repeatCount)
        }
        sendBroadcastSafe(context, intent)
    }

    private fun broadcastLskTrigger(context: Context?, event: KeyEvent) {
        if (context == null) return
        val keyCode = if (event.keyCode != KeyEvent.KEYCODE_UNKNOWN) event.keyCode else KeyEvent.KEYCODE_APP_SWITCH
        val intent = Intent(ACTION_LSK_TRIGGER).apply {
            setPackage(PACKAGE_MOCHIBUN)
            // Copy: system_server recycles `event` after interceptKeyBeforeQueueing returns and
            // reuses it for the next key, but the broadcast is parceled later (on delivery).
            putExtra(EXTRA_KEY_EVENT, KeyEvent(event))
            putExtra(EXTRA_KEY_CODE, keyCode)
            putExtra(EXTRA_ACTION, event.action)
            putExtra(EXTRA_REPEAT_COUNT, event.repeatCount)
        }
        sendBroadcastSafe(context, intent)
    }

    private fun broadcastBackTrigger(context: Context?, event: KeyEvent) {
        if (context == null) return
        val keyCode = if (event.keyCode != KeyEvent.KEYCODE_UNKNOWN) event.keyCode else KeyEvent.KEYCODE_BACK
        val intent = Intent(ACTION_BACK_TRIGGER).apply {
            setPackage(PACKAGE_MOCHIBUN)
            // Copy: system_server recycles `event` after interceptKeyBeforeQueueing returns and
            // reuses it for the next key, but the broadcast is parceled later (on delivery).
            putExtra(EXTRA_KEY_EVENT, KeyEvent(event))
            putExtra(EXTRA_KEY_CODE, keyCode)
            putExtra(EXTRA_ACTION, event.action)
            putExtra(EXTRA_REPEAT_COUNT, event.repeatCount)
        }
        sendBroadcastSafe(context, intent)
    }

    private fun broadcastHomeTrigger(context: Context?, event: KeyEvent) {
        if (context == null) return
        val keyCode = if (event.keyCode != KeyEvent.KEYCODE_UNKNOWN) event.keyCode else KeyEvent.KEYCODE_HOME
        val intent = Intent(ACTION_HOME_TRIGGER).apply {
            setPackage(PACKAGE_MOCHIBUN)
            // Copy: system_server recycles `event` after interceptKeyBeforeQueueing returns and
            // reuses it for the next key, but the broadcast is parceled later (on delivery).
            putExtra(EXTRA_KEY_EVENT, KeyEvent(event))
            putExtra(EXTRA_KEY_CODE, keyCode)
            putExtra(EXTRA_ACTION, event.action)
            putExtra(EXTRA_REPEAT_COUNT, event.repeatCount)
        }
        sendBroadcastSafe(context, intent)
    }

    private fun broadcastHardwareKey(context: Context?, event: KeyEvent) {
        if (context == null) return
        val intent = Intent(ACTION_HARDWARE_KEY_TRIGGER).apply {
            setPackage(PACKAGE_MOCHIBUN)
            // Copy: system_server recycles `event` after interceptKeyBeforeQueueing returns and
            // reuses it for the next key, but the broadcast is parceled later (on delivery).
            putExtra(EXTRA_KEY_EVENT, KeyEvent(event))
            putExtra(EXTRA_KEY_CODE, event.keyCode)
            putExtra(EXTRA_ACTION, event.action)
            putExtra(EXTRA_REPEAT_COUNT, event.repeatCount)
        }
        sendBroadcastSafe(context, intent)
    }

    private fun broadcastMannerModeTrigger(context: Context) {
        val intent = Intent(ACTION_MANNER_MODE_TRIGGER).apply {
            setPackage(PACKAGE_MOCHIBUN)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        sendBroadcastSafe(context, intent)
    }

    private fun cancelStarHoldRunnableOnly() {
        starHoldRunnable?.let { mainHandler?.removeCallbacks(it) }
        starHoldRunnable = null
    }

    private fun cancelPendingStarHold() {
        cancelStarHoldRunnableOnly()
        starMannerHoldTracker.reset()
    }

    private fun isImeWindowActive(phoneWindowManager: Any): Boolean {
        if (isAppInputActive) return true
        return try {
            val imeWindow = findInputMethodWindow(phoneWindowManager) ?: return false
            isWindowVisible(imeWindow)
        } catch (_: Throwable) {
            false
        }
    }

    private fun findInputMethodWindow(phoneWindowManager: Any): Any? {
        try {
            XposedHelpers.getObjectField(phoneWindowManager, "mInputMethodWindow")?.let { return it }
        } catch (_: Throwable) {}
        val displayPolicy = try {
            XposedHelpers.getObjectField(phoneWindowManager, "mDefaultDisplayPolicy")
        } catch (_: Throwable) { null } ?: return null
        try {
            XposedHelpers.getObjectField(displayPolicy, "mInputMethodWindow")?.let { return it }
        } catch (_: Throwable) {}
        val displayContent = try {
            XposedHelpers.getObjectField(displayPolicy, "mDisplayContent")
        } catch (_: Throwable) { null } ?: return null
        try {
            XposedHelpers.callMethod(displayContent, "getInputMethodWindow")?.let { return it }
        } catch (_: Throwable) {}
        return try {
            XposedHelpers.getObjectField(displayContent, "mInputMethodWindow")
        } catch (_: Throwable) { null }
    }

    private fun isWindowVisible(windowState: Any): Boolean {
        for (methodName in arrayOf("isVisibleLw", "isVisible", "isVisibleNow", "isDrawnLw")) {
            try {
                val result = XposedHelpers.callMethod(windowState, methodName) as? Boolean
                if (result != null) return result
            } catch (_: Throwable) {}
        }
        return try {
            (XposedHelpers.getObjectField(windowState, "mViewVisibility") as? Int) == android.view.View.VISIBLE
        } catch (_: Throwable) {
            false
        }
    }

    private fun sendBroadcastSafe(context: Context, intent: Intent) {
        intent.setPackage(PACKAGE_MOCHIBUN)
        try {
            val userAll = XposedHelpers.getStaticObjectField(android.os.UserHandle::class.java, "ALL")
            XposedHelpers.callMethod(context, "sendBroadcastAsUser", intent, userAll)
        } catch (_: Throwable) {
            context.sendBroadcast(intent)
        }
    }

    @Suppress("DEPRECATION")
    private fun getTopActivity(phoneWindowManager: Any, context: Context?): ComponentName? {
        // Method 1: Check focused window from DisplayPolicy / DisplayContent
        try {
            val displayPolicy = XposedHelpers.getObjectField(phoneWindowManager, "mDefaultDisplayPolicy")
            if (displayPolicy != null) {
                var focusedWindow = try {
                    XposedHelpers.getObjectField(displayPolicy, "mFocusedWindow")
                } catch (_: Throwable) { null }
                if (focusedWindow == null) {
                    val displayContent = try {
                        XposedHelpers.getObjectField(displayPolicy, "mDisplayContent")
                    } catch (_: Throwable) { null }
                    if (displayContent != null) {
                        focusedWindow = try {
                            XposedHelpers.getObjectField(displayContent, "mCurrentFocus")
                        } catch (_: Throwable) { null }
                    }
                }
                if (focusedWindow != null) {
                    val owningPackage = try {
                        XposedHelpers.callMethod(focusedWindow, "getOwningPackage") as? String
                    } catch (_: Throwable) {
                        try {
                            XposedHelpers.getObjectField(focusedWindow, "mOwningPackage") as? String
                        } catch (_: Throwable) { null }
                    }
                    if (!owningPackage.isNullOrEmpty()) {
                        val activityRecord = try {
                            XposedHelpers.getObjectField(focusedWindow, "mActivityRecord")
                        } catch (_: Throwable) { null }
                        val componentName = try {
                            activityRecord?.let {
                                XposedHelpers.getObjectField(it, "mActivityComponent") as? ComponentName
                            }
                        } catch (_: Throwable) { null }
                        if (componentName != null) return componentName

                        val shortComponentName = try {
                            activityRecord?.let {
                                XposedHelpers.getObjectField(it, "shortComponentName") as? String
                            }
                        } catch (_: Throwable) { null }
                        val className = if (!shortComponentName.isNullOrEmpty() && shortComponentName.contains("/")) {
                            val part = shortComponentName.substringAfter("/")
                            if (part.startsWith(".")) "$owningPackage$part" else part
                        } else {
                            ""
                        }
                        return ComponentName(owningPackage, className)
                    }
                }
            }
        } catch (_: Throwable) {}

        // Method 2: Check RunningTaskInfo via ActivityManager
        try {
            if (context != null) {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val top = am?.getRunningTasks(1)?.firstOrNull()?.topActivity
                if (top != null) return top
            }
        } catch (_: Throwable) {}

        // Method 3: Query ActivityTaskManagerService directly via reflection
        try {
            val atmClass = Class.forName("android.app.ActivityTaskManager")
            val getService = atmClass.getMethod("getService")
            val atm = getService.invoke(null)
            val getTasks = atm.javaClass.getMethod("getTasks", Int::class.javaPrimitiveType)
            val tasks = getTasks.invoke(atm, 1) as? List<*>
            val task = tasks?.firstOrNull()
            if (task != null) {
                val top = XposedHelpers.getObjectField(task, "topActivity") as? ComponentName
                if (top != null) return top
            }
        } catch (_: Throwable) {}

        return null
    }

    private fun isNotificationShadeOverMochibun(phoneWindowManager: Any, context: Context?): Boolean {
        try {
            val displayPolicy = XposedHelpers.getObjectField(phoneWindowManager, "mDefaultDisplayPolicy") ?: return false
            var focusedWindow = try {
                XposedHelpers.getObjectField(displayPolicy, "mFocusedWindow")
            } catch (_: Throwable) { null }
            if (focusedWindow == null) {
                val displayContent = try {
                    XposedHelpers.getObjectField(displayPolicy, "mDisplayContent")
                } catch (_: Throwable) { null }
                if (displayContent != null) {
                    focusedWindow = try {
                        XposedHelpers.getObjectField(displayContent, "mCurrentFocus")
                    } catch (_: Throwable) { null }
                }
            }
            if (focusedWindow != null) {
                val owningPackage = try {
                    XposedHelpers.callMethod(focusedWindow, "getOwningPackage") as? String
                } catch (_: Throwable) {
                    try {
                        XposedHelpers.getObjectField(focusedWindow, "mOwningPackage") as? String
                    } catch (_: Throwable) { null }
                }
                if (owningPackage == "com.android.systemui") {
                    val displayContent = try {
                        XposedHelpers.getObjectField(displayPolicy, "mDisplayContent")
                    } catch (_: Throwable) { null }
                    if (displayContent != null) {
                        val focusedApp = try {
                            XposedHelpers.getObjectField(displayContent, "mFocusedApp")
                        } catch (_: Throwable) { null }
                        if (focusedApp != null) {
                            val comp = try {
                                XposedHelpers.getObjectField(focusedApp, "mActivityComponent") as? ComponentName
                            } catch (_: Throwable) { null }
                            if (comp?.packageName == PACKAGE_MOCHIBUN) return true
                        }
                    }
                    if (context != null) {
                        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                        val top = am?.getRunningTasks(1)?.firstOrNull()?.topActivity
                        if (top?.packageName == PACKAGE_MOCHIBUN) return true
                    }
                }
            }
        } catch (_: Throwable) {}
        return false
    }
}

/**
 * Tracks per-key press ownership for [MochibunKeyHook.handleInterceptKey] so an ACTION_DOWN
 * swallowed by Mochibun always has its repeats and matching ACTION_UP swallowed and routed
 * consistently, while an ACTION_DOWN passed through to PhoneWindowManager always lets its repeats
 * and matching ACTION_UP reach PhoneWindowManager / KeyCombinationManager.
 */
internal class InterceptKeyOwnershipTracker {
    enum class Owner {
        CURSOR_TOGGLE,
        CURSOR_KEY,
        HOME,
        LSK,
        BACK,
        FUNCTION_KEY
    }

    data class OwnedPress(
        val owner: Owner,
        val downTime: Long,
        val cursorKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    )

    private val lock = Any()
    private val activePresses = HashMap<Long, OwnedPress>(4)

    private fun keyId(keyCode: Int, scanCode: Int): Long =
        (keyCode.toLong() shl 32) or (scanCode.toLong() and 0xFFFFFFFFL)

    fun markOwned(
        keyCode: Int,
        scanCode: Int,
        downTime: Long,
        owner: Owner,
        cursorKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    ) {
        synchronized(lock) {
            activePresses[keyId(keyCode, scanCode)] = OwnedPress(owner, downTime, cursorKeyCode)
        }
    }

    fun matchExisting(action: Int, keyCode: Int, scanCode: Int, downTime: Long): OwnedPress? {
        synchronized(lock) {
            val id = keyId(keyCode, scanCode)
            val entry = activePresses[id] ?: return null
            if (entry.downTime != downTime) return null
            if (action != KeyEvent.ACTION_DOWN) {
                activePresses.remove(id)
            }
            return entry
        }
    }

    fun clearForUnownedFreshDown(keyCode: Int, scanCode: Int) {
        synchronized(lock) {
            activePresses.remove(keyId(keyCode, scanCode))
        }
    }

    fun isOwned(keyCode: Int, scanCode: Int, downTime: Long): Boolean {
        synchronized(lock) {
            val entry = activePresses[keyId(keyCode, scanCode)] ?: return false
            return entry.downTime == downTime
        }
    }
}

/**
 * Per-key ownership tracker for volume presses handled by Media Volume Lock.
 * Tracks KEYCODE_VOLUME_UP and KEYCODE_VOLUME_DOWN independently by event downTime so
 * simultaneous chord presses (Vol Up + Vol Down) or rapid alternating presses stay isolated.
 */
internal class VolumeKeyHoldTracker {
    @Volatile
    private var volUpDownTime: Long = NO_DOWN_TIME

    @Volatile
    private var volDownDownTime: Long = NO_DOWN_TIME

    fun markOwned(keyCode: Int, downTime: Long) {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> volUpDownTime = downTime
            KeyEvent.KEYCODE_VOLUME_DOWN -> volDownDownTime = downTime
        }
    }

    fun isOwned(keyCode: Int, downTime: Long): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> volUpDownTime != NO_DOWN_TIME && volUpDownTime == downTime
        KeyEvent.KEYCODE_VOLUME_DOWN -> volDownDownTime != NO_DOWN_TIME && volDownDownTime == downTime
        else -> false
    }

    fun clear(keyCode: Int, downTime: Long): Boolean {
        val wasOwned = isOwned(keyCode, downTime)
        if (wasOwned) clearKey(keyCode)
        return wasOwned
    }

    fun clearKey(keyCode: Int) {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> volUpDownTime = NO_DOWN_TIME
            KeyEvent.KEYCODE_VOLUME_DOWN -> volDownDownTime = NO_DOWN_TIME
        }
    }

    companion object {
        const val NO_DOWN_TIME = -1L
    }
}

/**
 * Pure policy decisions for Media Volume Lock across interceptKeyBeforeQueueing (screen-off)
 * and interceptKeyBeforeDispatching (interactive post-chord). Kept Xposed-free for JVM unit tests.
 */
internal object MediaVolumeHookPolicy {
    internal const val FLAG_INTERACTIVE = 0x20000000

    enum class Decision {
        PASS_THROUGH,
        CONSUME_ONLY,
        ADJUST_AND_CONSUME
    }

    fun isInteractive(policyFlags: Int): Boolean = (policyFlags and FLAG_INTERACTIVE) != 0

    fun shouldHandleInBeforeQueueing(policyFlags: Int): Boolean = !isInteractive(policyFlags)

    fun isInterceptKeyBeforeDispatchingMethod(method: java.lang.reflect.Method): Boolean {
        if (method.name != "interceptKeyBeforeDispatching") return false
        val types = method.parameterTypes
        return types.size == 3 &&
            (types[0].name == "android.os.IBinder" || types[0].simpleName == "WindowState") &&
            types[1] == KeyEvent::class.java &&
            types[2] == Int::class.javaPrimitiveType
    }

    fun evaluate(
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        downTime: Long,
        originalResult: Long,
        lockEnabled: Boolean,
        audioMode: Int,
        tracker: VolumeKeyHoldTracker
    ): Decision {
        if (MochibunSystemActions.mediaVolumeDirection(keyCode) == null) {
            return Decision.PASS_THROUGH
        }

        if (action != KeyEvent.ACTION_DOWN) {
            val owned = if (action == KeyEvent.ACTION_UP) {
                tracker.clear(keyCode, downTime)
            } else {
                tracker.isOwned(keyCode, downTime)
            }
            return if (originalResult == 0L && owned) {
                Decision.CONSUME_ONLY
            } else {
                Decision.PASS_THROUGH
            }
        }

        // Stock is delaying (> 0ms) for a chord window or already consumed (-1L) as part of a chord.
        if (originalResult != 0L) return Decision.PASS_THROUGH

        if (!lockEnabled || !MochibunSystemActions.shouldRouteVolumeToMedia(audioMode)) {
            if (repeatCount == 0) tracker.clearKey(keyCode)
            return Decision.PASS_THROUGH
        }

        if (repeatCount == 0) {
            tracker.markOwned(keyCode, downTime)
            return Decision.ADJUST_AND_CONSUME
        }

        return if (tracker.isOwned(keyCode, downTime)) {
            Decision.ADJUST_AND_CONSUME
        } else {
            Decision.PASS_THROUGH
        }
    }
}

/**
 * Tracks `*` (`KEYCODE_STAR`) long-press timing inside [MochibunKeyHook] so short taps (< 450 ms)
 * pass straight through to the foreground app, while holds >= 450 ms trigger Keitai Manner Mode
 * once and swallow the matching `ACTION_UP` and any post-threshold `ACTION_DOWN` repeats.
 */
internal class StarMannerHoldTracker {
    private val lock = Any()
    private var activeDownTime: Long = NO_DOWN_TIME
    private var triggered: Boolean = false

    fun startPress(downTime: Long) {
        synchronized(lock) {
            activeDownTime = downTime
            triggered = false
        }
    }

    fun markTriggeredIfActive(downTime: Long): Boolean {
        synchronized(lock) {
            if (activeDownTime != downTime || triggered) return false
            triggered = true
            return true
        }
    }

    fun isTriggered(downTime: Long): Boolean {
        synchronized(lock) {
            return activeDownTime != NO_DOWN_TIME && activeDownTime == downTime && triggered
        }
    }

    fun finishPress(downTime: Long): Boolean {
        synchronized(lock) {
            if (activeDownTime != downTime) return false
            val wasTriggered = triggered
            activeDownTime = NO_DOWN_TIME
            triggered = false
            return wasTriggered
        }
    }

    fun reset() {
        synchronized(lock) {
            activeDownTime = NO_DOWN_TIME
            triggered = false
        }
    }

    companion object {
        const val NO_DOWN_TIME = -1L
    }
}
