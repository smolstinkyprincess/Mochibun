package one.crinklecod.mochibun.ui

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import one.crinklecod.mochibun.core.system.ClamshellListener
import one.crinklecod.mochibun.core.system.ClamshellManager
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.core.system.ClamshellState
import one.crinklecod.mochibun.core.system.MemoryTrimTier
import one.crinklecod.mochibun.core.system.memoryTrimTier
import one.crinklecod.mochibun.core.util.MochibunSystemActions
import one.crinklecod.mochibun.core.widget.MochibunWidgetHost
import one.crinklecod.mochibun.ui.theme.MochibunTheme
import one.crinklecod.mochibun.ui.theme.SystemUiThemeBridge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import one.crinklecod.mochibun.data.repository.HardwareRemapManager
import one.crinklecod.mochibun.data.repository.IconPackManager
import one.crinklecod.mochibun.data.repository.WidgetRepository
import one.crinklecod.mochibun.service.InputArbiter
import one.crinklecod.mochibun.service.InputLayer

class MainActivity : ComponentActivity() {
    private val launcherViewModel: LauncherViewModel by viewModels()

    // Hosts the Widgets page's app widgets; listens only while this activity is started
    private val widgetHost by lazy { MochibunWidgetHost.get(this) }

    // Root ComposeView for stopped-state composition disposal while backgrounded in other apps
    private var rootComposeView: androidx.compose.ui.platform.ComposeView? = null
    private var isActivityStopped = false
    private var compositionDisposed = false
    // True while waiting for an ActivityResult / permission dialog launched from Compose so we
    // never dispose rootComposeView and unregister rememberLauncherForActivityResult callbacks.
    private var awaitingActivityResult = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val deferredStoppedDisposalRunnable = Runnable {
        disposeStoppedCompositionIfSafe(allowWhenModalOpen = false)
    }

    private fun disposeStoppedCompositionIfSafe(allowWhenModalOpen: Boolean) {
        if (!isActivityStopped || compositionDisposed || awaitingActivityResult) return
        if (!allowWhenModalOpen && isLauncherModalOpen) return
        val view = rootComposeView
        if (view != null && view.hasComposition) {
            view.disposeComposition()
            compositionDisposed = true
        }
    }

    // Coalesced IO jobs for resume/focus IPCs so onResume/onWindowFocusChanged stay off main-thread Binder I/O
    private var clipboardSyncJob: Job? = null
    private var themeBroadcastJob: Job? = null

    private fun scheduleClipboardSync() {
        clipboardSyncJob?.cancel()
        val appContext = applicationContext
        clipboardSyncJob = lifecycleScope.launch(Dispatchers.IO) {
            one.crinklecod.mochibun.data.repository.ClipboardRingRepository.syncFromClipboard(appContext)
        }
    }

    private fun scheduleThemeBroadcast(onlyIfChanged: Boolean) {
        if (onlyIfChanged && themeBroadcastJob?.isActive == true) return
        if (!onlyIfChanged) themeBroadcastJob?.cancel()
        val appContext = applicationContext
        themeBroadcastJob = lifecycleScope.launch(Dispatchers.IO) {
            SystemUiThemeBridge.broadcastSavedTheme(appContext, onlyIfChanged = onlyIfChanged)
        }
    }

    var homePressCount by mutableStateOf(0)
        private set

    // True when the latest Home press arrived while the launcher already had window focus
    // (user was looking at Mochibun), as opposed to returning from another app.
    var homePressedWhileVisible by mutableStateOf(false)
        private set

    var requestedPage by mutableStateOf<Int?>(null)
        private set

    fun consumeRequestedPage() {
        requestedPage = null
    }

    var pendingThemeBundleUri by mutableStateOf<android.net.Uri?>(null)
        private set

    fun consumePendingThemeBundleUri() {
        pendingThemeBundleUri = null
        try {
            intent?.data = null
        } catch (_: Exception) {}
    }

    var appListRefreshCount by mutableIntStateOf(0)

    /** Bumped by the "Open Quick Memo" key remap action (EXTRA_OPEN_QUICK_MEMO intent). */
    var quickMemoRequestCount by mutableIntStateOf(0)
        private set

    var lidOpenCount by mutableIntStateOf(0)
        private set

    var lidClosedCount by mutableIntStateOf(0)
        private set

    var isActivityResumed by mutableStateOf(false)
        private set

    var isKeyguardLocked by mutableStateOf(false)
        private set

    var lastUnlockUptimeMs by mutableLongStateOf(0L)
        private set

    var lastUserHomePressUptimeMs by mutableLongStateOf(0L)
        private set

    // Keyguard dismissed (ACTION_USER_PRESENT): MainLauncher closes the drawer so unlocking lands on Home
    var unlockCount by mutableIntStateOf(0)
        private set

    // Screen turned off with the Screen-Off Flip Reset pref on (non-root flip-shut stand-in)
    var screenOffResetCount by mutableIntStateOf(0)
        private set

    /** Bumped when the keyboard's settings entry (ImeSettingsActivity alias) starts us. */
    var settingsRequestCount by mutableIntStateOf(0)
        private set

    private fun isImeSettingsIntent(intent: Intent?): Boolean =
        intent?.component?.className?.endsWith(".ImeSettingsActivity") == true

    // Display wake or keyguard dismissal. A Home intent right after it is the wake/unlock press,
    // not a second press on a visible Home screen, so it must not open the drawer.
    private var lastWakeOrUnlockUptime = 0L

    // Entering CLOSED resets the UI; entering OPEN_AWAKE restores D-pad focus. A display timeout with
    // the flip open only moves between OPEN_AWAKE and OPEN_DOZING, so it never resets anything.
    private val clamshellListener = object : ClamshellListener {
        override fun onStateChanged(previous: ClamshellState, current: ClamshellState) {
            if (current.isClosed && !previous.isClosed) lidClosedCount++
            if (current == ClamshellState.OPEN_AWAKE) {
                lastWakeOrUnlockUptime = SystemClock.uptimeMillis()
                isKeyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
                lidOpenCount++
            }
        }
    }

    private val userPresentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                val now = SystemClock.uptimeMillis()
                lastWakeOrUnlockUptime = now
                lastUnlockUptimeMs = now
                isKeyguardLocked = false
                unlockCount++
            }
        }
    }

    // Without root the hall switch is unreadable, so a screen-off is the best "flip shut" signal.
    // Skipped when the lid close was already detected (lidClosedCount handles that case).
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_OFF) return
            if (ClamshellManager.state.value.isClosed) return
            if (PreferencesManager.isNonRootScreenOffResetEnabled(this@MainActivity)) {
                screenOffResetCount++
            }
        }
    }

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (
                intent?.action == Intent.ACTION_PACKAGE_ADDED ||
                intent?.action == Intent.ACTION_PACKAGE_REMOVED ||
                intent?.action == Intent.ACTION_PACKAGE_REPLACED
            ) {
                IconPackManager.clearCache()
                appListRefreshCount++
            }
        }
    }

    private val softKeyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val action = intent.action
            if (action == MochibunSystemActions.ACTION_LSK_TRIGGER ||
                action == MochibunSystemActions.ACTION_BACK_TRIGGER ||
                action == MochibunSystemActions.ACTION_HOME_TRIGGER
            ) {
                val rawEvent = MochibunSystemActions.hookKeyEvent(intent)
                val targetKeyCode = when (action) {
                    MochibunSystemActions.ACTION_LSK_TRIGGER -> KeyEvent.KEYCODE_APP_SWITCH
                    MochibunSystemActions.ACTION_BACK_TRIGGER -> KeyEvent.KEYCODE_BACK
                    else -> KeyEvent.KEYCODE_HOME
                }
                val event = if (rawEvent != null) {
                    if (rawEvent.keyCode == KeyEvent.KEYCODE_UNKNOWN) {
                        KeyEvent(
                            rawEvent.downTime,
                            rawEvent.eventTime,
                            rawEvent.action,
                            targetKeyCode,
                            rawEvent.repeatCount,
                            rawEvent.metaState,
                            rawEvent.deviceId,
                            if (action == MochibunSystemActions.ACTION_LSK_TRIGGER) 580 else rawEvent.scanCode,
                            rawEvent.flags,
                            rawEvent.source
                        )
                    } else {
                        rawEvent
                    }
                } else {
                    val keyAction = intent.getIntExtra(MochibunSystemActions.EXTRA_ACTION, KeyEvent.ACTION_DOWN)
                    val repeatCount = intent.getIntExtra(MochibunSystemActions.EXTRA_REPEAT_COUNT, 0)
                    KeyEvent(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), keyAction, targetKeyCode, repeatCount)
                }
                dispatchKeyEvent(event)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStopped = false
        mainHandler.removeCallbacks(deferredStoppedDisposalRunnable)
        if (compositionDisposed) {
            compositionDisposed = false
            val view = rootComposeView
            if (view != null && !view.hasComposition) {
                if (view.isAttachedToWindow) {
                    view.createComposition()
                } else {
                    view.post {
                        if (view.isAttachedToWindow && !view.hasComposition) {
                            view.createComposition()
                        }
                    }
                }
            }
        }
        isKeyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        ClamshellManager.ensureHallReaderRunning()
        widgetHost.startListeningFor(this)
        launcherViewModel.restoreAfterMemoryRelease()
        one.crinklecod.mochibun.data.repository.MediaSessionTracker.refreshArtworkIfNeeded()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val tier = memoryTrimTier(level, launcherVisible = isForeground)
        if (tier >= MemoryTrimTier.UI_HIDDEN) {
            val isCritical = tier >= MemoryTrimTier.RELEASE_DRAWER
            if (isCritical || (!isLauncherModalOpen && !awaitingActivityResult)) {
                launcherViewModel.releaseDrawerForMemory()
            }
            if (isCritical) {
                mainHandler.removeCallbacks(deferredStoppedDisposalRunnable)
                disposeStoppedCompositionIfSafe(allowWhenModalOpen = true)
            } else if (isActivityStopped && !compositionDisposed && !isLauncherModalOpen && !awaitingActivityResult) {
                mainHandler.removeCallbacks(deferredStoppedDisposalRunnable)
                mainHandler.postDelayed(deferredStoppedDisposalRunnable, STOPPED_DISPOSAL_DELAY_MS)
            }
        }
    }

    override fun onStop() {
        isActivityStopped = true
        widgetHost.stopListeningFor(this)
        super.onStop()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        awaitingActivityResult = true
        mainHandler.removeCallbacks(deferredStoppedDisposalRunnable)
        super.startActivityForResult(intent, requestCode, options)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun startIntentSenderForResult(
        intent: android.content.IntentSender,
        requestCode: Int,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: Bundle?
    ) {
        awaitingActivityResult = true
        mainHandler.removeCallbacks(deferredStoppedDisposalRunnable)
        super.startIntentSenderForResult(
            intent,
            requestCode,
            fillInIntent,
            flagsMask,
            flagsValues,
            extraFlags,
            options
        )
    }

    override fun onResume() {
        super.onResume()
        awaitingActivityResult = false
        isForeground = true
        isActivityResumed = true
        isKeyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        activeInstance = java.lang.ref.WeakReference(this)
        if (PreferencesManager.isCursorWatchdogEnabled(this)) {
            one.crinklecod.mochibun.core.system.CursorServiceWatchdog.init(this)
            one.crinklecod.mochibun.core.system.CursorServiceWatchdog.checkAsync(this, force = false)
        }
        scheduleThemeBroadcast(onlyIfChanged = true)
        // Catches copies made while another keyboard was the default (our IME's listener misses them)
        scheduleClipboardSync()
    }

    override fun onPause() {
        super.onPause()
        isForeground = false
        isActivityResumed = false
    }

    companion object {
        /** Intent extra (boolean) that opens the Quick Memo dialog on Home. */
        const val EXTRA_OPEN_QUICK_MEMO = "OPEN_QUICK_MEMO"

        @Volatile
        var isForeground = false
            private set

        @Volatile
        var keyEventInterceptor: ((KeyEvent) -> Boolean)? = null

        @Volatile
        var settingsBackKeyHandler: ((KeyEvent) -> Boolean)? = null

        /** True while a launcher [ActiveModal] is open; see [routeBackToOpenModal]. */
        @Volatile
        var isLauncherModalOpen = false

        private const val WAKE_SETTLE_MS = 1000L
        private const val STOPPED_DISPOSAL_DELAY_MS = 5_000L

        @Volatile
        private var activeInstance: java.lang.ref.WeakReference<MainActivity>? = null

        /**
         * Non-root soft keys: [one.crinklecod.mochibun.service.MochibunAccessibilityService]
         * filters LSK / RSK before PhoneWindowManager and hands them here. Must be called on
         * the main thread (accessibility key callbacks already are).
         */
        fun dispatchSoftKeyFromService(event: KeyEvent): Boolean {
            val activity = activeInstance?.get() ?: return false
            if (activity.isFinishing || activity.isDestroyed) return false
            activity.dispatchKeyEvent(event)
            return true
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            LauncherKeyHandler.isQuickSettingsExpanded = false
            isKeyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            // Android 10+ only serves the clipboard to the focused window, which onResume may
            // precede; coalescing + the timestamp check keep this off the main thread and cheap.
            scheduleClipboardSync()
        }
    }

    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        HardwareRemapManager.keyDiagnosticListener?.invoke(event)
        if (settingsBackKeyHandler?.invoke(event) == true) return true
        if (routeBackToOpenModal(event)) return true
        if (HardwareRemapManager.keyCaptureListener?.invoke(event) == true) return true
        val interceptor = keyEventInterceptor
        if (InputArbiter.isNewPress(event)) {
            val consumed = interceptor != null && interceptor(event)
            InputArbiter.setOwner(event.keyCode, if (consumed) InputLayer.LAUNCHER else InputLayer.NONE)
            if (consumed) return true
        } else if (InputArbiter.ownerOf(event.keyCode) == InputLayer.LAUNCHER) {
            // The launcher handler took this press: keep its repeats and release away from the
            // Compose tree (and any dialog the press just opened), even if the handler is gone
            interceptor?.invoke(event)
            return true
        } else if (interceptor != null && interceptor(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * With Soft-Key Nav on, MochibunKeyHook swallows BACK while MainActivity is on top and re-sends
     * it via ACTION_BACK_TRIGGER, so it lands on this activity window even while a modal's dialog
     * window has focus (the dialog's own key handling never sees it). Left to Compose, the DOWN is
     * spent as a focus "exit" on the launcher underneath and the UP arrives untracked, so the modal
     * only closed on a second press. Hand it to the back dispatcher instead: the topmost enabled
     * BackHandler wins (e.g. FolderActionDialog's delete confirm before the launcher's modal close).
     */
    private fun routeBackToOpenModal(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return false
        if (!isLauncherModalOpen || hasWindowFocus()) return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
            onBackPressedDispatcher.onBackPressed()
        }
        return true
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(deferredStoppedDisposalRunnable)
        if (activeInstance?.get() === this) activeInstance = null
        // Drop the host's references to widget views, which hold this activity
        widgetHost.releaseViews(this)
        keyEventInterceptor = null
        settingsBackKeyHandler = null
        isForeground = false
        ClamshellManager.removeListener(clamshellListener)
        try {
            unregisterReceiver(packageChangeReceiver)
        } catch (_: IllegalArgumentException) {}
        try {
            unregisterReceiver(userPresentReceiver)
        } catch (_: IllegalArgumentException) {}
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: IllegalArgumentException) {}
        try {
            unregisterReceiver(softKeyReceiver)
        } catch (_: IllegalArgumentException) {}
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        if (isImeSettingsIntent(intent)) settingsRequestCount++

        if (intent.hasExtra("OPEN_PAGE")) {
            val page = intent.getIntExtra("OPEN_PAGE", 1)
            requestedPage = page.coerceIn(0, 2)
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_QUICK_MEMO, false)) quickMemoRequestCount++

        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            // When SystemUI triggers Recents on Android 12 with a 3rd party launcher,
            // it starts the default Home activity with FLAG_ACTIVITY_RESET_TASK_IF_NEEDED (0x00200000)
            // without FLAG_ACTIVITY_TASK_ON_HOME (0x00000100).
            val isRecentAppsInvocation = (intent.flags and Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED != 0) &&
                    (intent.flags and 0x00000100 == 0)
            if (isRecentAppsInvocation) {
                val recentsIntent = Intent(this, com.android.quickstep.RecentsActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(recentsIntent)
            } else {
                val keyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
                isKeyguardLocked = keyguardLocked
                val now = SystemClock.uptimeMillis()
                val justWokeOrUnlocked = now - lastWakeOrUnlockUptime < WAKE_SETTLE_MS
                if (!keyguardLocked && !justWokeOrUnlocked && !ClamshellManager.state.value.isClosed) {
                    lastUserHomePressUptimeMs = now
                }
                homePressedWhileVisible = hasWindowFocus() &&
                    !keyguardLocked &&
                    !justWokeOrUnlocked &&
                    (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT == 0)
                homePressCount++
            }
        }

        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            pendingThemeBundleUri = intent.data
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        volumeControlStream = AudioManager.STREAM_MUSIC

        if (savedInstanceState == null && isImeSettingsIntent(intent)) settingsRequestCount++

        if (intent?.hasExtra("OPEN_PAGE") == true) {
            val page = intent.getIntExtra("OPEN_PAGE", 1)
            requestedPage = page.coerceIn(0, 2)
        }

        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_OPEN_QUICK_MEMO, false) == true) {
            quickMemoRequestCount++
        }

        if (intent?.action == Intent.ACTION_VIEW && intent?.data != null) {
            pendingThemeBundleUri = intent?.data
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.decorView.isSoundEffectsEnabled = false
        WindowInsetsControllerCompat(
            window,
            window.decorView
        ).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }

        registerReceiver(packageChangeReceiver, packageFilter)
        registerReceiver(userPresentReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))

        val softKeyFilter = IntentFilter().apply {
            addAction(MochibunSystemActions.ACTION_LSK_TRIGGER)
            addAction(MochibunSystemActions.ACTION_BACK_TRIGGER)
            addAction(MochibunSystemActions.ACTION_HOME_TRIGGER)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            softKeyReceiver,
            softKeyFilter,
            MochibunSystemActions.SYSTEM_SERVER_BROADCAST_PERMISSION,
            null,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
        )

        ClamshellManager.init(this)
        ClamshellManager.addListener(clamshellListener)

        // Delete widget IDs left over from crashed or cancelled adds, and drop widgets whose app
        // is gone. A restored instance may be mid-way through adding a widget, so keep that one.
        val keepPending = savedInstanceState != null
        lifecycleScope.launch(Dispatchers.IO) {
            widgetHost.hostIdsOrNull()?.let { hostIds ->
                WidgetRepository.reconcile(applicationContext, hostIds, keepPending = keepPending)
                    .forEach(widgetHost::deleteAppWidgetIdSafely)
            }
        }

        scheduleThemeBroadcast(onlyIfChanged = false)
        enableEdgeToEdge()
        one.crinklecod.mochibun.ui.theme.ensureMochibunMotionDurationScaleInstalled()
        setContent {
            MochibunTheme {
                MainLauncher(
                    viewModel = launcherViewModel,
                    homePressCount = homePressCount,
                    homePressedWhileVisible = homePressedWhileVisible,
                    appListRefreshCount = appListRefreshCount,
                    lidOpenCount = lidOpenCount,
                    lidClosedCount = lidClosedCount,
                    screenOffResetCount = screenOffResetCount,
                    unlockCount = unlockCount,
                    isActivityResumed = isActivityResumed,
                    isKeyguardLocked = isKeyguardLocked,
                    lastUnlockUptimeMs = lastUnlockUptimeMs,
                    lastUserHomePressUptimeMs = lastUserHomePressUptimeMs,
                    settingsRequestCount = settingsRequestCount,
                    quickMemoRequestCount = quickMemoRequestCount,
                    requestedPage = requestedPage,
                    onPageConsumed = ::consumeRequestedPage,
                    incomingBundleUri = pendingThemeBundleUri,
                    onConsumeIncomingBundleUri = ::consumePendingThemeBundleUri
                )
            }
        }
        rootComposeView = findViewById<android.view.ViewGroup>(android.R.id.content)
            ?.getChildAt(0) as? androidx.compose.ui.platform.ComposeView
    }
}
