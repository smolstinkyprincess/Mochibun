package one.crinklecod.mochibun.ui

import com.android.quickstep.RecentTasksManager
import one.crinklecod.mochibun.service.VirtualCursorService
import one.crinklecod.mochibun.core.system.ClamshellManager
import one.crinklecod.mochibun.data.prefs.LidOpenAction
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import one.crinklecod.mochibun.ui.components.KeitaiMannerModeToastPill
import one.crinklecod.mochibun.ui.components.MANNER_MODE_TOAST_DURATION_MS
import one.crinklecod.mochibun.ui.components.MannerModeToastState
import one.crinklecod.mochibun.ui.components.WallpaperOverlay
import one.crinklecod.mochibun.ui.components.shouldDisplayMannerModeToast
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_MASCOT
import one.crinklecod.mochibun.core.keypad.LauncherKeypadState
import one.crinklecod.mochibun.core.keypad.PET_PILL_AUTO_CLOSE_MS
import one.crinklecod.mochibun.core.keypad.PET_PILL_FEED
import one.crinklecod.mochibun.core.keypad.PET_PILL_PET
import one.crinklecod.mochibun.core.sound.SoundEffect
import one.crinklecod.mochibun.core.sound.SoundEffectManager
import one.crinklecod.mochibun.data.model.FavoriteFolder
import one.crinklecod.mochibun.data.model.FavoriteSlotItem
import one.crinklecod.mochibun.data.model.LauncherApp
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.LidLedAnimationRepository
import one.crinklecod.mochibun.data.repository.ExternalThemeManager
import one.crinklecod.mochibun.data.repository.J2meGameRepository
import one.crinklecod.mochibun.data.repository.MediaSessionTracker
import one.crinklecod.mochibun.data.repository.NotificationTracker
import one.crinklecod.mochibun.data.repository.ThemeBundleManager
import one.crinklecod.mochibun.ui.components.WidgetPage
import one.crinklecod.mochibun.ui.components.MascotAtlasMath
import one.crinklecod.mochibun.ui.components.MascotEventCoordinator
import one.crinklecod.mochibun.ui.components.MascotReaction
import one.crinklecod.mochibun.ui.components.MascotReactionKind
import one.crinklecod.mochibun.ui.components.MascotRingerMode
import one.crinklecod.mochibun.ui.components.MascotSystemEvent
import one.crinklecod.mochibun.pet.FeedResult
import one.crinklecod.mochibun.pet.PetManager
import one.crinklecod.mochibun.ui.dialogs.awaitFocusSafely
import one.crinklecod.mochibun.ui.screens.AppDrawerScreen
import one.crinklecod.mochibun.ui.screens.firstFavoriteIndexOfPage
import one.crinklecod.mochibun.ui.screens.HomeScreen
import one.crinklecod.mochibun.ui.screens.NotificationsScreen
import one.crinklecod.mochibun.ui.theme.LocalLauncherTheme
import one.crinklecod.mochibun.ui.theme.MochibunSystemBarsEffect
import one.crinklecod.mochibun.ui.theme.loadSavedTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue
import kotlin.math.roundToInt


internal const val LID_OPEN_ACTION_FRESHNESS_MS = 4_000L

internal fun isPendingOpenActionFresh(
    nowUptimeMs: Long,
    pendingActionUptimeMs: Long,
    lastUnlockUptimeMs: Long,
    lastUserHomePressUptimeMs: Long,
    maxAgeMs: Long = LID_OPEN_ACTION_FRESHNESS_MS
): Boolean {
    val referenceTime = maxOf(pendingActionUptimeMs, lastUnlockUptimeMs)
    if (lastUserHomePressUptimeMs > referenceTime) return false
    val ageMs = (nowUptimeMs - referenceTime).coerceAtLeast(0L)
    return ageMs <= maxAgeMs
}

@Composable
fun MainLauncher(
    viewModel: LauncherViewModel? = null,
    homePressCount: Int = 0,
    homePressedWhileVisible: Boolean = false,
    appListRefreshCount: Int = 0,
    lidOpenCount: Int = 0,
    lidClosedCount: Int = 0,
    screenOffResetCount: Int = 0,
    unlockCount: Int = 0,
    isActivityResumed: Boolean = true,
    isKeyguardLocked: Boolean = false,
    lastUnlockUptimeMs: Long = 0L,
    lastUserHomePressUptimeMs: Long = 0L,
    settingsRequestCount: Int = 0,
    quickMemoRequestCount: Int = 0,
    requestedPage: Int? = null,
    onPageConsumed: () -> Unit = {},
    incomingBundleUri: Uri? = null,
    onConsumeIncomingBundleUri: () -> Unit = {}
) {
    val context = LocalContext.current
    val launcherVm: LauncherViewModel = viewModel ?: remember {
        LauncherViewModel(context.applicationContext as android.app.Application)
    }

    val nav = rememberLauncherNavigationState(launcherVm)
    var activeModal by nav.activeModalState
    LaunchedEffect(settingsRequestCount) {
        if (settingsRequestCount > launcherVm.handledSettingsRequestCount) {
            launcherVm.handledSettingsRequestCount = settingsRequestCount
            activeModal = ActiveModal.KeyboardSettings
        }
    }

    // Persist small navigation scalars in LauncherViewModel so stopped ComposeView disposal
    // under critical background trim restores the exact page and focus spot on return.
    LaunchedEffect(nav, launcherVm) {
        snapshotFlow {
            Triple(
                nav.pagerState.currentPage,
                nav.selectedFavoriteIndex,
                nav.homeFocusArea
            )
        }.collect { (page, selFav, focusArea) ->
            launcherVm.savedPagerPage = page
            launcherVm.savedSelectedFavoriteIndex = selFav
            launcherVm.savedFavoriteIndexOnHome = nav.savedFavoriteIndexOnHome
            launcherVm.savedHomeFocusArea = focusArea
        }
    }
    DisposableEffect(nav, launcherVm) {
        onDispose {
            launcherVm.savedPagerPage = nav.pagerState.currentPage
            launcherVm.savedSelectedFavoriteIndex = nav.selectedFavoriteIndex
            launcherVm.savedFavoriteIndexOnHome = nav.savedFavoriteIndexOnHome
            launcherVm.savedHomeFocusArea = nav.homeFocusArea
        }
    }

    // Initialize PreferencesManager synchronously before any StateFlow collection; only scan
    // external YAML themes on cold start when the saved preset is actually an external theme.
    val preferences = remember(context) {
        PreferencesManager.init(context)
        ExternalThemeManager.initIfExternalThemeSelected(context)
        PreferencesManager.getPrefs(context)
    }

    val themeState = remember {
        mutableStateOf(loadSavedTheme(preferences))
    }
    var currentTheme by themeState
    val activeBorderStyle by one.crinklecod.mochibun.data.repository.CustomCardBorderManager.activeBorderStyle.collectAsState()
    LaunchedEffect(activeBorderStyle) {
        if (currentTheme.borderStyle != activeBorderStyle.id) {
            currentTheme = currentTheme.copy(borderStyle = activeBorderStyle.id)
        }
    }
    val themeOptions by ExternalThemeManager.themes.collectAsState()
    LaunchedEffect(themeOptions) {
        val savedPreset = preferences.getString(PreferencesManager.KEY_THEME_PRESET, null)
        if (savedPreset != null && currentTheme.name != savedPreset) {
            val matching = ExternalThemeManager.findTheme(savedPreset)
            if (matching != null) {
                currentTheme = matching.theme
                one.crinklecod.mochibun.data.repository.CustomCardBorderManager.setBorderStyle(
                    context,
                    matching.theme.borderStyle
                )
            }
        }
    }

    // Inspect incoming theme bundles completely on Dispatchers.IO to avoid blocking the main UI thread
    LaunchedEffect(incomingBundleUri) {
        val uri = incomingBundleUri
        // Lid LED animation files import straight into the Lid LED Studio library
        val isLidAnimation = uri != null && withContext(Dispatchers.IO) {
            LidLedAnimationRepository.isAnimationFileName(LidLedAnimationRepository.displayName(context, uri))
        }
        if (uri != null && isLidAnimation) {
            val imported = withContext(Dispatchers.IO) { LidLedAnimationRepository.importFromUri(context, uri) }
            Toast.makeText(
                context,
                imported.fold(
                    onSuccess = { "Lid animation \"${it.name}\" added to Lid LED Studio ♡" },
                    onFailure = { "Failed to import lid animation: ${it.message ?: "invalid file"}" }
                ),
                Toast.LENGTH_SHORT
            ).show()
            onConsumeIncomingBundleUri()
        } else if (uri != null) {
            val result = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ThemeBundleManager.readBundleManifest(stream)
                    } ?: Result.failure(IllegalStateException("Could not open stream for uri: $uri"))
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            if (result.isSuccess) {
                activeModal = ActiveModal.IncomingBundlePreview(
                    preview = result.getOrThrow(),
                    uri = uri
                )
            } else {
                val exception = result.exceptionOrNull()
                android.util.Log.e("MainLauncher", "Invalid or unreadable theme bundle", exception)
                Toast.makeText(
                    context,
                    "Failed to read theme bundle: ${exception?.message ?: "Invalid bundle"}",
                    Toast.LENGTH_SHORT
                ).show()
                onConsumeIncomingBundleUri()
            }
        }
    }

    val theme = currentTheme
    val cardRoundness = theme.cardRoundnessDp.dp
    val cardBgColor = theme.cardBgColor
    val cardTextColor = theme.cardTextColor
    val appActionColor = theme.appActionColor

    val wallpaperBitmap = launcherVm.wallpaperBitmap
    val wallpaperImageBitmap = remember(wallpaperBitmap) {
        wallpaperBitmap?.asImageBitmap()
    }
    val wallpaperPicker =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (e: SecurityException) {
                    android.util.Log.w("MainLauncher", "No persistable permission for wallpaper $uri", e)
                } catch (_: Exception) {}
                launcherVm.setWallpaper(uri)
            }
        }

    var drawerOpen by nav.drawerOpenState
    nav.drawerVisibleState.targetState = drawerOpen
    // Active pages: 0 = Widgets, 1 = Home, 2 = Notifications
    val pagerState = nav.pagerState
    var pendingTargetPage by nav.pendingTargetPageState
    val userName by PreferencesManager.customUserName.collectAsState()
    val isWallpaperOverlayEnabled by PreferencesManager.isWallpaperOverlayEnabled.collectAsState()

    LaunchedEffect(requestedPage) {
        requestedPage?.let { target ->
            val clampedTarget = target.coerceIn(0, 2)
            pendingTargetPage = clampedTarget
            pagerState.animateScrollToPage(clampedTarget)
            onPageConsumed()
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(appListRefreshCount) {
        if (appListRefreshCount != launcherVm.handledAppListRefreshCount) {
            launcherVm.handledAppListRefreshCount = appListRefreshCount
            launcherVm.loadApps()
        }
    }

    val isIconPickerOpen = activeModal is ActiveModal.IconPicker
    LaunchedEffect(isIconPickerOpen) {
        if (isIconPickerOpen) {
            launcherVm.loadKawaiiIconNames()
        } else {
            launcherVm.clearKawaiiIconNames()
        }
    }

    val favoriteItems = launcherVm.favoriteItems

    val favoriteItemCount = favoriteItems.size
    val homeTracker = nav.homeTracker
    // Mochibunny pet pill: selection, auto-close timer tick, and stats toggle live in MutableState
    // containers without `by` reads here so D-pad/pill ticks never recompose the root.
    val petPillSelectionState = remember { mutableIntStateOf(PET_PILL_FEED) }
    val petPillInteractionTickState = remember { mutableIntStateOf(0) }
    val showPetStatsState = remember { mutableStateOf(false) }
    var mascotReaction by remember { mutableStateOf(MascotReaction()) }
    var chargingCelebrationSeq by remember { mutableIntStateOf(0) }

    val t9State = nav.t9State
    val focusRequester = nav.focusRequester

    val anyModalOpen = nav.anyModalOpen

    // snapshotFlow, not LaunchedEffect keys: reading settledPage / isScrollInProgress as keys in
    // this body would recompose the whole launcher root on every swipe. pendingTargetPage is read
    // inside collect (untracked) so it fires on the same transitions as before.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }
            .collect { (settledPage, scrolling) ->
                if (!scrolling && (pendingTargetPage == null || pendingTargetPage == settledPage)) {
                    pendingTargetPage = null
                }
            }
    }

    val isHomeScreenActive = nav.isHomeScreenActive
    val isHomeVisible = nav.isHomeVisible

    fun openPetPillModal() {
        if (activeModal != null || drawerOpen) return
        PetManager.refresh()
        nav.homeFocusArea = HOME_FOCUS_MASCOT
        petPillSelectionState.intValue = PET_PILL_FEED
        showPetStatsState.value = false
        petPillInteractionTickState.intValue++
        nav.isPetPillOpen = true
    }

    // Back, tap outside, or the auto-close timer: closes the pill without moving current Home focus
    // (so timer expiry never yanks focus back up if the user scrolled down to Favorites).
    fun closePetPillModal() {
        if (!nav.isPetPillOpen) return
        nav.isPetPillOpen = false
        showPetStatsState.value = false
    }

    fun runPetPillOption(index: Int) {
        if (!nav.isPetPillOpen) return
        nav.homeFocusArea = HOME_FOCUS_MASCOT
        petPillSelectionState.intValue = index
        petPillInteractionTickState.intValue++
        val kind = when (index) {
            PET_PILL_FEED -> when (PetManager.tryFeed()) {
                FeedResult.FED -> {
                    SoundEffectManager.play(context, SoundEffect.FEED)
                    MascotReactionKind.FED
                }
                FeedResult.ALREADY_FULL -> MascotReactionKind.ALREADY_FULL
                FeedResult.NO_TREATS -> MascotReactionKind.NO_TREATS
            }
            PET_PILL_PET -> {
                PetManager.pet()
                SoundEffectManager.play(context, SoundEffect.PET)
                MascotReactionKind.PETTED
            }
            else -> {
                showPetStatsState.value = true
                MascotReactionKind.CHAT
            }
        }
        launcherVm.mascotEventCoordinator.onManualReactionStarted(SystemClock.elapsedRealtime())
        mascotReaction = MascotReaction(id = mascotReaction.id + 1, kind = kind)
    }

    // Clear showPetStats whenever the pill closes
    LaunchedEffect(nav) {
        snapshotFlow { nav.isPetPillOpen }.collect { open ->
            if (!open) showPetStatsState.value = false
        }
    }

    // Close the pill if Home becomes inactive (modal opened, drawer opened, or pager swiping away)
    LaunchedEffect(isHomeScreenActive) {
        if (!isHomeScreenActive) {
            nav.isPetPillOpen = false
        }
    }

    // Catch her up on decay, grant today's check-in treat, and show +N 🍡 if treats were earned
    val pendingEarnedTreats by PetManager.pendingEarnedTreats.collectAsState()
    LaunchedEffect(isHomeVisible, pendingEarnedTreats) {
        if (isHomeVisible) {
            PetManager.refresh()
            PetManager.claimDailyCheckIn()
            val earned = PetManager.consumePendingEarnedTreats()
            if (earned > 0) {
                launcherVm.mascotEventCoordinator.onManualReactionStarted(SystemClock.elapsedRealtime())
                mascotReaction = MascotReaction(
                    id = mascotReaction.id + 1,
                    kind = MascotReactionKind.TREATS_EARNED,
                    earnedCount = earned
                )
            }
        }
    }

    // Auto-close after PET_PILL_AUTO_CLOSE_MS without a key or tap (every interaction bumps the tick)
    LaunchedEffect(nav) {
        snapshotFlow { nav.isPetPillOpen to petPillInteractionTickState.intValue }
            .collectLatest { (open, _) ->
                if (open) {
                    delay(PET_PILL_AUTO_CLOSE_MS)
                    closePetPillModal()
                }
            }
    }

    // Process-wide clamshell sequences from ClamshellManager so MainActivity never misses a close
    // or open that occurred before MainActivity was created or while Keyguard was locked.
    val lidCloseSeq by ClamshellManager.lidCloseSequence.collectAsState()
    val openAwakeSeq by ClamshellManager.openAwakeSequence.collectAsState()
    val pendingOpenActionSeq by ClamshellManager.pendingOpenActionSequence.collectAsState()
    val initialCloseSeq = remember(launcherVm) {
        launcherVm.initialCloseSeqCaptured ?: lidCloseSeq.also { launcherVm.initialCloseSeqCaptured = it }
    }
    var handledCloseSeq by remember(launcherVm) { mutableIntStateOf(launcherVm.handledCloseSeq) }
    var handledWakeSeq by remember(launcherVm) {
        mutableIntStateOf(launcherVm.handledWakeSeq ?: openAwakeSeq.also { launcherVm.handledWakeSeq = it })
    }
    var handledOpenActionSeq by remember(launcherVm) { mutableIntStateOf(launcherVm.handledOpenActionSeq) }

    // Flip physically closed (never a display timeout): dismiss transient modals, collapse folder/drawer, reset T9 state, and position on Home
    LaunchedEffect(lidCloseSeq, lidClosedCount) {
        val newLidClosedCount = lidClosedCount > launcherVm.handledLidClosedCount
        if (lidCloseSeq > handledCloseSeq || newLidClosedCount) {
            val playSnap = lidCloseSeq > initialCloseSeq || newLidClosedCount
            handledCloseSeq = lidCloseSeq
            launcherVm.handledCloseSeq = lidCloseSeq
            launcherVm.handledLidClosedCount = lidClosedCount
            if (playSnap) SoundEffectManager.playSnap(context)
            VirtualCursorService.hideCursor()
            nav.isPetPillOpen = false
            activeModal = null
            drawerOpen = false
            nav.centerKeyState = 0
            nav.poundKeyState = 0
            t9State.t9Key = null
            t9State.t9Time = 0L
            nav.homeFocusArea = if (favoriteItemCount > 0) 0 else 1
            pendingTargetPage = 1
            pagerState.scrollToPage(1)
        }
    }

    // Non-root Screen-Off Flip Reset: same clean slate as a detected flip close, minus the snap sound
    LaunchedEffect(screenOffResetCount) {
        if (screenOffResetCount > launcherVm.handledScreenOffResetCount) {
            launcherVm.handledScreenOffResetCount = screenOffResetCount
            VirtualCursorService.hideCursor()
            nav.isPetPillOpen = false
            activeModal = null
            drawerOpen = false
            nav.drawerRailFocused = false
            nav.centerKeyState = 0
            nav.poundKeyState = 0
            t9State.t9Key = null
            t9State.t9Time = 0L
            nav.homeFocusArea = if (favoriteItemCount > 0) 0 else 1
            pendingTargetPage = 1
            pagerState.scrollToPage(1)
        }
    }

    // Keyguard dismissed: unlocking always lands on Home, never inside a drawer left open before the lock
    LaunchedEffect(unlockCount) {
        if (unlockCount > launcherVm.handledUnlockCount) {
            launcherVm.handledUnlockCount = unlockCount
            drawerOpen = false
            nav.drawerRailFocused = false
        }
    }

    // Entered OPEN_AWAKE: wake focus recovery for physical D-pad contracts.
    LaunchedEffect(openAwakeSeq, lidOpenCount) {
        val newLidOpenCount = lidOpenCount > launcherVm.handledLidOpenCount
        if ((openAwakeSeq > handledWakeSeq || newLidOpenCount) && !anyModalOpen) {
            handledWakeSeq = openAwakeSeq
            launcherVm.handledWakeSeq = openAwakeSeq
            launcherVm.handledLidOpenCount = lidOpenCount
            homeTracker.wasActive = true
            homeTracker.settledTimestamp = SystemClock.uptimeMillis()
            focusRequester.requestFocus()
        } else if (openAwakeSeq > handledWakeSeq || newLidOpenCount) {
            handledWakeSeq = openAwakeSeq
            launcherVm.handledWakeSeq = openAwakeSeq
            launcherVm.handledLidOpenCount = lidOpenCount
        }
    }

    // Flip open / non-root wake action: waits until MainActivity is resumed and Keyguard is unlocked
    // so Android 12 never silently blocks startActivity() behind the lockscreen or background state,
    // and waits for any pending close-reset to clear activeModal first.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(
        pendingOpenActionSeq,
        handledCloseSeq,
        lidCloseSeq,
        isActivityResumed,
        isKeyguardLocked,
        unlockCount,
        activeModal
    ) {
        if (pendingOpenActionSeq <= handledOpenActionSeq) return@LaunchedEffect
        if (handledCloseSeq < lidCloseSeq) return@LaunchedEffect
        val keyguardManager = context.getSystemService(KeyguardManager::class.java)
        val currentlyLocked = isKeyguardLocked || (keyguardManager?.isKeyguardLocked == true)
        if (!isActivityResumed || currentlyLocked) return@LaunchedEffect

        handledOpenActionSeq = pendingOpenActionSeq
        launcherVm.handledOpenActionSeq = pendingOpenActionSeq
        val fresh = isPendingOpenActionFresh(
            nowUptimeMs = SystemClock.uptimeMillis(),
            pendingActionUptimeMs = ClamshellManager.lastPendingOpenActionUptimeMs,
            lastUnlockUptimeMs = lastUnlockUptimeMs,
            lastUserHomePressUptimeMs = lastUserHomePressUptimeMs
        )
        if (!fresh || activeModal != null) return@LaunchedEffect

        val action = PreferencesManager.getLidOpenAction(context)
        val resumed = if (action == LidOpenAction.RESUME_LAST_APP) {
            val recentPkg = withContext(Dispatchers.IO) {
                RecentTasksManager(context.applicationContext).getMostRecentActivePackage()
            }
            val fallbackPkg = launcherVm.refreshLastLaunchedPackage()
            val candidates = listOfNotNull(recentPkg, fallbackPkg).distinct()
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                candidates.any { pkg ->
                    if (pkg.isEmpty() || pkg == context.packageName) return@any false
                    val resumeIntent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return@any false
                    try {
                        context.startActivity(resumeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
            } else {
                false
            }
        } else {
            false
        }
        if (resumed) {
            launcherVm.mascotEventCoordinator.suppressOpenAwakeSeq(openAwakeSeq)
        } else {
            if (action == LidOpenAction.NOTIFICATIONS || action == LidOpenAction.QUICK_MEMO) {
                drawerOpen = false
                nav.drawerRailFocused = false
            }
            val targetPage = when (action) {
                LidOpenAction.NOTIFICATIONS -> 2
                LidOpenAction.QUICK_MEMO, LidOpenAction.RESUME_LAST_APP -> 1
                LidOpenAction.HOME -> null
            }
            if (targetPage != null) {
                pendingTargetPage = targetPage
                pagerState.scrollToPage(targetPage)
            }
            if (action == LidOpenAction.QUICK_MEMO) {
                activeModal = ActiveModal.QuickMemo
            }
            homeTracker.wasActive = true
            homeTracker.settledTimestamp = SystemClock.uptimeMillis()
            focusRequester.requestFocus()
        }
    }

    MascotSystemEventObserver(
        coordinator = launcherVm.mascotEventCoordinator,
        isHomeVisibleProvider = remember(nav) { { nav.isHomeVisible } },
        isPetPillOpenProvider = remember(nav) { { nav.isPetPillOpen } },
        isActivityResumed = isActivityResumed,
        isKeyguardLocked = isKeyguardLocked,
        hasPendingLidOpenAction = (pendingOpenActionSeq > handledOpenActionSeq) || (handledCloseSeq < lidCloseSeq),
        lastUserHomePressUptimeMs = lastUserHomePressUptimeMs,
        openAwakeSeq = openAwakeSeq,
        onEmitSystemEvent = { event ->
            val isChargingPlugIn = event == MascotSystemEvent.CHARGER_PLUGGED_IN
            if (isChargingPlugIn && isActivityResumed && nav.isHomeVisible) {
                chargingCelebrationSeq++
            }
            mascotReaction = MascotReaction(
                id = mascotReaction.id + 1,
                kind = MascotReactionKind.SYSTEM_EVENT,
                moodOverride = event.mood,
                slotOverride = event.slot,
                systemEvent = event,
                reactionDurationMs = if (isChargingPlugIn) 1_800L else MascotAtlasMath.REACTION_MS
            )
        }
    )

    LaunchedEffect(isHomeScreenActive) {
        if (isHomeScreenActive) {
            homeTracker.wasActive = true
            homeTracker.settledTimestamp = SystemClock.uptimeMillis()
            val liveFavCount = launcherVm.favoriteItems.size
            nav.selectedFavoriteIndex = nav.savedFavoriteIndexOnHome.coerceIn(
                0,
                (liveFavCount - 1).coerceAtLeast(0)
            )
            if (liveFavCount > 0) {
                nav.homeFocusArea = 0
            }
        }
    }

    LaunchedEffect(favoriteItemCount) {
        val liveFavCount = launcherVm.favoriteItems.size
        nav.selectedFavoriteIndex = nav.selectedFavoriteIndex.coerceIn(
            0,
            (liveFavCount - 1).coerceAtLeast(0)
        )
        nav.savedFavoriteIndexOnHome = nav.savedFavoriteIndexOnHome.coerceIn(
            0,
            (liveFavCount - 1).coerceAtLeast(0)
        )
        if (liveFavCount == 0) {
            nav.homeFocusArea = 1
        } else if (nav.homeFocusArea == 1) {
            nav.homeFocusArea = 0
        }
    }

    LaunchedEffect(launcherVm) {
        snapshotFlow { launcherVm.visibleApps.size }.collect { count ->
            nav.selectedDrawerIndex =
                nav.selectedDrawerIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
        }
    }

    val openContextActionForCurrentFocus: () -> Unit = {
        if (drawerOpen) {
            launcherVm.visibleApps.getOrNull(nav.selectedDrawerIndex)?.let { app ->
                activeModal = ActiveModal.AppAction(app)
            }
        } else if (isHomeScreenActive) {
            val favItems = launcherVm.favoriteItems
            if (nav.homeFocusArea == 0 && favItems.isNotEmpty()) {
                when (val item = favItems.getOrNull(nav.selectedFavoriteIndex)) {
                    is FavoriteSlotItem.App -> {
                        activeModal = ActiveModal.AppAction(item.app)
                    }
                    is FavoriteSlotItem.Folder -> {
                        activeModal = ActiveModal.FolderAction(item.folder)
                    }
                    null -> {}
                }
            }
        }
    }

    // Timed long-press detection for Center/OK button so holding OK opens menus immediately.
    // Observed via snapshotFlow so every OK press/release does not recompose the launcher root.
    LaunchedEffect(nav, drawerOpen, isHomeScreenActive, anyModalOpen) {
        if (anyModalOpen || (!drawerOpen && !isHomeScreenActive)) return@LaunchedEffect
        snapshotFlow { nav.centerKeyState }.collectLatest { state ->
            if (state == 1 && !nav.anyModalOpen) {
                delay(420L)
                if (nav.centerKeyState == 1 && !nav.anyModalOpen) {
                    nav.centerKeyState = 2
                    openContextActionForCurrentFocus()
                }
            }
        }
    }

    // '#' hold (Quick Memo on Home) is timed by LauncherKeyHandler's poundHoldJob.

    // "Open Quick Memo" key remap action (MainActivity.EXTRA_OPEN_QUICK_MEMO): show it over Home
    LaunchedEffect(quickMemoRequestCount) {
        if (quickMemoRequestCount > launcherVm.handledQuickMemoRequestCount) {
            launcherVm.handledQuickMemoRequestCount = quickMemoRequestCount
            nav.isPetPillOpen = false
            drawerOpen = false
            nav.poundKeyState = 0
            activeModal = ActiveModal.QuickMemo
            if (pagerState.currentPage != 1) {
                pendingTargetPage = 1
                pagerState.scrollToPage(1)
            }
        }
    }

    // focus requester handling for physical hardware key navigation
    LaunchedEffect(
        drawerOpen,
        isHomeScreenActive,
        anyModalOpen
    ) {
        // Modal dialogs manage their own focus.
        if (anyModalOpen) {
            nav.centerKeyState = 0
            return@LaunchedEffect
        }

        if (drawerOpen || isHomeScreenActive) {
            focusRequester.awaitFocusSafely(attempts = 6)
        }
    }

    // physical home button press brings user back to home screen;
    // pressed again while already sitting on Home, it opens the app drawer instead
    LaunchedEffect(homePressCount) {
        if (homePressCount <= launcherVm.handledHomePressCount) return@LaunchedEffect
        launcherVm.handledHomePressCount = homePressCount
        if (homePressedWhileVisible && isHomeScreenActive) {
            if (nav.isPetPillOpen && nav.homeFocusArea == HOME_FOCUS_MASCOT) {
                closePetPillModal()
            } else {
                nav.isPetPillOpen = false
                nav.selectedDrawerIndex = 0
                drawerOpen = true
            }
        } else {
            nav.isPetPillOpen = false
            drawerOpen = false
            activeModal = null
            nav.poundKeyState = 0
            nav.homeFocusArea = if (favoriteItemCount > 0) 0 else 1
            pendingTargetPage = 1
            scope.launch {
                pagerState.animateScrollToPage(1)
            }
        }
    }

    var mannerModeToast by remember { mutableStateOf<MannerModeToastState?>(null) }
    LaunchedEffect(mannerModeToast?.sequence, isHomeScreenActive) {
        if (!isHomeScreenActive) {
            if (mannerModeToast != null) mannerModeToast = null
            return@LaunchedEffect
        }
        if (mannerModeToast != null) {
            delay(MANNER_MODE_TOAST_DURATION_MS)
            mannerModeToast = null
        }
    }

    val keypadActions = remember(launcherVm) {
        LauncherNavigationKeypadActions(
            nav = nav,
            launcherVm = launcherVm,
            context = context,
            onOpenContextAction = openContextActionForCurrentFocus,
            onOpenPetPill = ::openPetPillModal,
            onSetPetPillSelection = { index -> petPillSelectionState.intValue = index },
            onActivatePetPillOption = ::runPetPillOption,
            onClosePetPill = ::closePetPillModal,
            onPetPillInteractionTick = { petPillInteractionTickState.intValue++ },
            onMannerModeChangedCallback = { ringerMode ->
                mannerModeToast = MannerModeToastState(
                    ringerMode = ringerMode,
                    sequence = (mannerModeToast?.sequence ?: 0) + 1
                )
            }
        )
    }

    // True while the Widgets page is in Arrange / Presets mode (blocks pager swipes)
    var isWidgetArrangeActive by remember { mutableStateOf(false) }
    val keyHandler = rememberLauncherKeyHandler(context, scope, nav, listState, keypadActions)

    fun getCurrentKeypadState(): LauncherKeypadState =
        nav.buildKeypadState(isHomeScreenActive, launcherVm, petPillSelectionState.intValue)

    LauncherKeyEventInterceptorEffect(keyHandler, ::getCurrentKeypadState)

    val onPickWallpaperClick: () -> Unit = remember(wallpaperPicker) {
        {
            activeModal = null
            try {
                wallpaperPicker.launch(arrayOf("image/*"))
            } catch (e: Exception) {
                android.util.Log.e("MainLauncher", "Failed to launch wallpaper picker", e)
            }
        }
    }

    CompositionLocalProvider(LocalLauncherTheme provides currentTheme) {
        MochibunSystemBarsEffect()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(currentTheme.bgColor)
                .focusable()
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    keyHandler.handleKeyEvent(event, getCurrentKeypadState())
                }
                .combinedClickable(
                    onClick = {},
                    onLongClick = {
                        if (isHomeScreenActive) {
                            activeModal = ActiveModal.SettingsHub
                        }
                    }
                )
        ) {
            LauncherBackHandlers(
                nav = nav,
                launcherVm = launcherVm,
                scope = scope,
                onClosePetPill = ::closePetPillModal,
                onConsumeIncomingBundleUri = onConsumeIncomingBundleUri
            )

            val wallpaperParallaxModifier = remember(pagerState) {
                Modifier.graphicsLayer {
                    val normalizedPagerOffset =
                        ((pagerState.currentPage - 1) + pagerState.currentPageOffsetFraction)
                            .coerceIn(-1f, 1f)
                    val maxDriftPx = 36.dp.toPx()
                    val overscanScale = if (size.width > 0f) {
                        maxOf(1.08f, 1f + (2f * maxDriftPx) / size.width)
                    } else {
                        1.08f
                    }
                    scaleX = overscanScale
                    scaleY = overscanScale
                    translationX = (-normalizedPagerOffset * maxDriftPx).roundToInt().toFloat()
                }
            }

            if (wallpaperImageBitmap != null || isWallpaperOverlayEnabled) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(wallpaperParallaxModifier)
                ) {
                    if (wallpaperImageBitmap != null) {
                        Image(
                            bitmap = wallpaperImageBitmap,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                    if (isWallpaperOverlayEnabled) {
                        WallpaperOverlay()
                    }
                }
            }

            val keyboardController = LocalSoftwareKeyboardController.current
            LaunchedEffect(pagerState, keyboardController) {
                snapshotFlow { pagerState.currentPage }.collect { keyboardController?.hide() }
            }

            val onHomeHeaderClick = remember(nav) {
                {
                    nav.homeFocusArea = 1
                    activeModal = ActiveModal.SettingsHub
                }
            }
            val onHomeHeaderLongClick = remember(nav) {
                {
                    nav.homeFocusArea = 1
                    activeModal = ActiveModal.SettingsHub
                }
            }
            val onHomeAppClick: (LauncherApp) -> Unit = remember(nav, favoriteItems) {
                { app ->
                    launcherVm.recordAppLaunch(app.packageName)
                    val appIdx = favoriteItems.indexOfFirst {
                        it is FavoriteSlotItem.App && it.app.packageName == app.packageName
                    }
                    if (appIdx != -1) {
                        nav.homeFocusArea = 0
                        nav.selectedFavoriteIndex = appIdx
                        nav.savedFavoriteIndexOnHome = appIdx
                    }
                }
            }
            val onHomeAppLongClick: (LauncherApp) -> Unit = remember(nav, favoriteItems) {
                { app ->
                    val appIdx = favoriteItems.indexOfFirst {
                        it is FavoriteSlotItem.App && it.app.packageName == app.packageName
                    }
                    if (appIdx != -1) {
                        nav.homeFocusArea = 0
                        nav.selectedFavoriteIndex = appIdx
                        nav.savedFavoriteIndexOnHome = appIdx
                    }
                    activeModal = ActiveModal.AppAction(app)
                }
            }
            val onHomeFolderClick: (FavoriteFolder) -> Unit = remember(nav, favoriteItems) {
                { folder ->
                    val folderIdx = favoriteItems.indexOfFirst {
                        it is FavoriteSlotItem.Folder && it.folder.id == folder.id
                    }
                    if (folderIdx != -1) {
                        nav.homeFocusArea = 0
                        nav.selectedFavoriteIndex = folderIdx
                        nav.savedFavoriteIndexOnHome = folderIdx
                    }
                    activeModal = ActiveModal.FolderView(
                        folderId = folder.id,
                        startRename = false,
                        startPicker = false
                    )
                }
            }
            val onHomeFolderLongClick: (FavoriteFolder) -> Unit = remember(nav, favoriteItems) {
                { folder ->
                    val folderIdx = favoriteItems.indexOfFirst {
                        it is FavoriteSlotItem.Folder && it.folder.id == folder.id
                    }
                    if (folderIdx != -1) {
                        nav.homeFocusArea = 0
                        nav.selectedFavoriteIndex = folderIdx
                        nav.savedFavoriteIndexOnHome = folderIdx
                    }
                    activeModal = ActiveModal.FolderAction(folder)
                }
            }
            val onHomeOpenDrawer = remember(nav) {
                {
                    nav.selectedDrawerIndex = 0
                    drawerOpen = true
                }
            }
            val selectedFavoriteIndexProvider = remember(nav) { { nav.selectedFavoriteIndex } }
            val homeFocusAreaProvider = remember(nav) { { nav.homeFocusArea } }
            val isPetPillOpenProvider = remember(nav) { { nav.isPetPillOpen } }
            val petPillSelectionProvider = remember(petPillSelectionState) { { petPillSelectionState.intValue } }
            val showPetStatsProvider = remember(showPetStatsState) { { showPetStatsState.value } }
            val onHomeMascotClick = remember(nav) {
                {
                    if (nav.isPetPillOpen) closePetPillModal() else openPetPillModal()
                }
            }
            val onHomePetPillOptionClick: (Int) -> Unit = remember {
                { index -> runPetPillOption(index) }
            }
            val onHomeDismissPetPill = remember {
                { closePetPillModal() }
            }
            val onHomeNavigateToStats = remember(nav, scope) {
                {
                    nav.savedFavoriteIndexOnHome = nav.selectedFavoriteIndex
                    pendingTargetPage = 0
                    scope.launch { pagerState.animateScrollToPage(0) }
                    Unit
                }
            }
            val onHomeNavigateToNotifications = remember(nav, scope) {
                {
                    nav.savedFavoriteIndexOnHome = nav.selectedFavoriteIndex
                    pendingTargetPage = 2
                    scope.launch { pagerState.animateScrollToPage(2) }
                    Unit
                }
            }
            val onHomeFavoritePageChange: (Int) -> Unit = remember(nav, favoriteItems) {
                { favPage ->
                    // Swipe / page-dot tap: select the first slot of that page so the
                    // D-pad continues from where the card is now showing.
                    val firstIdx = firstFavoriteIndexOfPage(favPage, favoriteItems.size)
                    nav.selectedFavoriteIndex = firstIdx
                    nav.savedFavoriteIndexOnHome = firstIdx
                }
            }
            val onSidePageNavigateHome = remember(nav, scope) {
                {
                    nav.savedFavoriteIndexOnHome = 0
                    pendingTargetPage = 1
                    scope.launch { pagerState.animateScrollToPage(1) }
                    Unit
                }
            }
            val onWidgetArrangeModeChanged: (Boolean) -> Unit = remember {
                { active -> isWidgetArrangeActive = active }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Transparent)
                    // Keyed on Unit and reading nav live: keying on currentPage restarted the
                    // detector mid-swipe and subscribed the root to page changes.
                    .pointerInput(nav) {
                        detectVerticalDragGestures { _, dragAmount ->
                            if (!nav.drawerOpen && nav.isHomeScreenActive && dragAmount < -32) {
                                nav.selectedDrawerIndex = 0
                                nav.drawerOpen = true
                            }
                        }
                    },
                // Widget Arrange mode owns the D-pad; a stray swipe mustn't flip pages mid-edit
                userScrollEnabled = !drawerOpen && !nav.isDrawerExiting && !anyModalOpen && !isWidgetArrangeActive
            ) { page ->
                val pageDepthModifier = remember(pagerState, page) {
                    Modifier.graphicsLayer {
                        val pageOffset =
                            ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                .coerceIn(-1f, 1f)
                        val absOffset = pageOffset.absoluteValue
                        val pageScale = 1f - (0.03f * absOffset)
                        scaleX = pageScale
                        scaleY = pageScale
                        translationX = (pageOffset * 12.dp.toPx()).roundToInt().toFloat()
                        alpha = 1f
                        clip = false
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(pageDepthModifier)
                ) {
                    when (page) {
                        0 -> {
                            WidgetPagerSlot(
                                nav = nav,
                                context = context,
                                cardBgColor = cardBgColor,
                                cardTextColor = cardTextColor,
                                appActionColor = appActionColor,
                                cardRoundness = cardRoundness,
                                onNavigateHome = onSidePageNavigateHome,
                                onArrangeModeChanged = onWidgetArrangeModeChanged
                            )
                        }

                        1 -> {
                            HomeScreen(
                                context = context,
                                favoriteItems = favoriteItems,
                                userName = userName,
                                selectedFavoriteIndexProvider = selectedFavoriteIndexProvider,
                                folderIconRefreshKey = launcherVm.folderIconRefreshKey,
                                homeFocusAreaProvider = homeFocusAreaProvider,
                                isHomeScreenActive = isHomeScreenActive,
                                isHomeVisible = isHomeVisible,
                                isChargingBurstActive = isActivityResumed && isHomeVisible,
                                isPetPillOpenProvider = isPetPillOpenProvider,
                                petPillSelectionProvider = petPillSelectionProvider,
                                showPetStatsProvider = showPetStatsProvider,
                                mascotReaction = mascotReaction,
                                chargingCelebrationSeq = chargingCelebrationSeq,
                                onMascotClick = onHomeMascotClick,
                                onPetPillOptionClick = onHomePetPillOptionClick,
                                onDismissPetPill = onHomeDismissPetPill,
                                onHeaderClick = onHomeHeaderClick,
                                onHeaderLongClick = onHomeHeaderLongClick,
                                onAppClick = onHomeAppClick,
                                onAppLongClick = onHomeAppLongClick,
                                onFolderClick = onHomeFolderClick,
                                onFolderLongClick = onHomeFolderLongClick,
                                onOpenDrawer = onHomeOpenDrawer,
                                onNavigateToStats = onHomeNavigateToStats,
                                onNavigateToNotifications = onHomeNavigateToNotifications,
                                onFavoritePageChange = onHomeFavoritePageChange
                            )
                        }

                        2 -> {
                            NotificationsPagerSlot(
                                nav = nav,
                                context = context,
                                cardRoundness = cardRoundness,
                                onNavigateHome = onSidePageNavigateHome
                            )
                        }
                    }
                }
            }

            val activeMannerToast = mannerModeToast
            if (activeMannerToast != null && shouldDisplayMannerModeToast(activeMannerToast, isHomeScreenActive)) {
                KeitaiMannerModeToastPill(
                    ringerMode = activeMannerToast.ringerMode,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 14.dp, end = 14.dp, bottom = 60.dp)
                )
            }

            LauncherModalHost(
                nav = nav,
                launcherVm = launcherVm,
                themeState = themeState,
                preferences = preferences,
                scope = scope,
                cardRoundness = cardRoundness,
                onPickWallpaperClick = onPickWallpaperClick,
                onConsumeIncomingBundleUri = onConsumeIncomingBundleUri
            )

            LauncherDrawerHost(
                nav = nav,
                launcherVm = launcherVm,
                listState = listState,
                scope = scope,
                anyModalOpen = anyModalOpen
            )
        }
    }
}

/**
 * Isolated Page 0 (Widgets) host: derives mount and active flags via [derivedStateOf] so
 * mid-swipe pager progress does not recompose [WidgetPage] 4–5× per drag.
 */
@Composable
private fun WidgetPagerSlot(
    nav: LauncherNavigationState,
    context: android.content.Context,
    cardBgColor: Color,
    cardTextColor: Color,
    appActionColor: Color,
    cardRoundness: androidx.compose.ui.unit.Dp,
    onNavigateHome: () -> Unit,
    onArrangeModeChanged: (Boolean) -> Unit
) {
    val shouldMount by remember(nav) {
        derivedStateOf {
            !nav.drawerOpen && (
                nav.pagerState.currentPage == 0 ||
                    nav.pagerState.targetPage == 0 ||
                    nav.pendingTargetPage == 0
                )
        }
    }
    if (!shouldMount) {
        Box(modifier = Modifier.fillMaxSize())
        return
    }
    val isWidgetPageActive by remember(nav) {
        derivedStateOf {
            !nav.drawerOpen &&
                !nav.anyModalOpen &&
                (nav.pendingTargetPage ?: nav.pagerState.targetPage) == 0 &&
                nav.pagerState.currentPage == 0 &&
                nav.pagerState.settledPage == 0 &&
                !nav.pagerState.isScrollInProgress
        }
    }
    WidgetPage(
        context = context,
        cardBgColor = cardBgColor,
        cardTextColor = cardTextColor,
        appActionColor = appActionColor,
        cardRoundness = cardRoundness,
        isActivePage = isWidgetPageActive,
        onNavigateHome = onNavigateHome,
        onArrangeModeChanged = onArrangeModeChanged
    )
}

/**
 * Isolated Page 2 (Notifications) host: derives mount and active flags via [derivedStateOf] so
 * mid-swipe pager progress does not recompose [NotificationsScreen] 4–5× per drag.
 */
@Composable
private fun NotificationsPagerSlot(
    nav: LauncherNavigationState,
    context: android.content.Context,
    cardRoundness: androidx.compose.ui.unit.Dp,
    onNavigateHome: () -> Unit
) {
    val shouldMount by remember(nav) {
        derivedStateOf {
            !nav.drawerOpen && (
                nav.pagerState.currentPage == 2 ||
                    nav.pagerState.targetPage == 2 ||
                    nav.pendingTargetPage == 2
                )
        }
    }
    if (!shouldMount) {
        Box(modifier = Modifier.fillMaxSize())
        return
    }
    val isNotificationPageActive by remember(nav) {
        derivedStateOf {
            !nav.drawerOpen &&
                !nav.anyModalOpen &&
                (nav.pendingTargetPage ?: nav.pagerState.targetPage) == 2 &&
                nav.pagerState.currentPage == 2 &&
                nav.pagerState.settledPage == 2 &&
                !nav.pagerState.isScrollInProgress
        }
    }
    NotificationsScreen(
        context = context,
        cardRoundness = cardRoundness,
        isActivePage = isNotificationPageActive,
        onNavigateHome = onNavigateHome
    )
}

private val DrawerEnterTransition =
    slideInVertically(animationSpec = tween(160, easing = FastOutSlowInEasing)) { fullHeight ->
        fullHeight / 5
    } + fadeIn(animationSpec = tween(160, easing = FastOutSlowInEasing))

private val DrawerExitTransition =
    slideOutVertically(animationSpec = tween(160, easing = FastOutSlowInEasing)) { fullHeight ->
        fullHeight / 6
    } + fadeOut(animationSpec = tween(160, easing = FastOutSlowInEasing))

/**
 * Animated App Drawer host: runs a GPU-layer slide + fade while holding a stationary full-screen
 * pointer shield across the entire enter/exit transition so taps never leak to Home underneath.
 */
@Composable
private fun LauncherDrawerHost(
    nav: LauncherNavigationState,
    launcherVm: LauncherViewModel,
    listState: androidx.compose.foundation.lazy.LazyListState,
    scope: kotlinx.coroutines.CoroutineScope,
    anyModalOpen: Boolean
) {
    val isDrawerVisibleOrAnimating by remember(nav) {
        derivedStateOf { nav.drawerOpen || nav.drawerVisibleState.currentState }
    }
    if (!isDrawerVisibleOrAnimating) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { }
            }
    ) {
        AnimatedVisibility(
            visibleState = nav.drawerVisibleState,
            enter = DrawerEnterTransition,
            exit = DrawerExitTransition,
            modifier = Modifier.fillMaxSize()
        ) {
            LauncherDrawerOverlay(
                nav = nav,
                launcherVm = launcherVm,
                listState = listState,
                scope = scope,
                anyModalOpen = anyModalOpen
            )
        }
    }
}

/**
 * Isolated App Drawer overlay: scopes `visibleApps`, `letterStarts`, `appDrawerSortMode`,
 * rail focus, and drawer auto-scroll reads strictly to when the drawer is open, keeping
 * [MainLauncher]'s root composable unsubscribed while on Home/Widgets/Notifications.
 */
@Composable
private fun LauncherDrawerOverlay(
    nav: LauncherNavigationState,
    launcherVm: LauncherViewModel,
    listState: androidx.compose.foundation.lazy.LazyListState,
    scope: kotlinx.coroutines.CoroutineScope,
    anyModalOpen: Boolean
) {
    val context = LocalContext.current
    val visibleApps = launcherVm.visibleApps
    val letterStarts = launcherVm.letterStarts
    var selectedDrawerIndex by nav.selectedDrawerIndexState
    var drawerRailFocused by nav.drawerRailFocusedState
    var drawerRailHoveredLetter by nav.drawerRailHoveredLetterState

    // Keep the focused drawer card on screen. selectedDrawerIndex is observed with snapshotFlow
    // so every D-pad step / T9 jump scrolls without recomposing this overlay.
    LaunchedEffect(visibleApps.size) {
        snapshotFlow { nav.selectedDrawerIndex }.collectLatest { currentIndex ->
            if (visibleApps.isNotEmpty() && currentIndex in visibleApps.indices) {
                val layoutInfo = listState.layoutInfo
                val clearBottom = (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
                    .coerceAtLeast(0)
                val selectedItem = layoutInfo.visibleItemsInfo.firstOrNull {
                    it.index == currentIndex
                }
                if (selectedItem != null) {
                    val itemEnd = selectedItem.offset + selectedItem.size
                    if (selectedItem.offset < 0) {
                        listState.scrollBy(selectedItem.offset.toFloat())
                    } else if (itemEnd > clearBottom) {
                        listState.scrollBy((itemEnd - clearBottom).toFloat())
                    }
                } else {
                    val firstVisible = layoutInfo.visibleItemsInfo.firstOrNull()
                    val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()
                    if (lastVisible != null &&
                        currentIndex > lastVisible.index &&
                        currentIndex - lastVisible.index <= 2
                    ) {
                        // Use scrollBy so LazyColumn keeps item prefetching active on 1-row steps
                        val delta = currentIndex - lastVisible.index
                        val stepPx = lastVisible.size + layoutInfo.mainAxisItemSpacing
                        val estimatedBottom = lastVisible.offset + lastVisible.size + delta * stepPx
                        val scrollDelta = (estimatedBottom - clearBottom).toFloat()
                        if (scrollDelta > 0f) {
                            listState.scrollBy(scrollDelta)
                        } else {
                            listState.scrollToItem(
                                index = currentIndex,
                                scrollOffset = -(clearBottom - lastVisible.size).coerceAtLeast(0)
                            )
                        }
                    } else if (firstVisible != null &&
                        currentIndex < firstVisible.index &&
                        firstVisible.index - currentIndex <= 2
                    ) {
                        val delta = firstVisible.index - currentIndex
                        val stepPx = firstVisible.size + layoutInfo.mainAxisItemSpacing
                        val scrollDelta = (firstVisible.offset - delta * stepPx).toFloat()
                        if (scrollDelta < 0f) {
                            listState.scrollBy(scrollDelta)
                        } else {
                            listState.scrollToItem(currentIndex)
                        }
                    } else {
                        listState.scrollToItem(currentIndex)
                    }
                }
            }
        }
    }

    val currentVisibleApps by rememberUpdatedState(visibleApps)
    val drawerIndexProvider = remember(nav) { { nav.selectedDrawerIndex } }
    val currentLetterStarts by rememberUpdatedState(letterStarts)
    val onDrawerOptionsClick = remember(launcherVm, nav) {
        {
            currentVisibleApps.getOrNull(nav.selectedDrawerIndex)?.let { app ->
                nav.activeModal = ActiveModal.AppAction(app)
            }
            Unit
        }
    }
    val onDrawerCycleSortClick = remember(context, launcherVm) {
        {
            val nextMode = launcherVm.cycleAppDrawerSortMode()
            SoundEffectManager.play(context, SoundEffect.CLICK)
            Toast.makeText(context, "♡ Sorted: ${nextMode.toastName}", Toast.LENGTH_SHORT).show()
        }
    }
    val onDrawerAppClick = remember(context, launcherVm) {
        { app: LauncherApp ->
            selectedDrawerIndex =
                currentVisibleApps.indexOfFirst { it.componentKey == app.componentKey }
            launcherVm.recordAppLaunch(app.packageName)
            J2meGameRepository.launchLauncherApp(context, app)
            Unit
        }
    }
    val onDrawerAppLongClick = remember(nav) {
        { app: LauncherApp ->
            selectedDrawerIndex =
                currentVisibleApps.indexOfFirst { it.componentKey == app.componentKey }
            nav.activeModal = ActiveModal.AppAction(app)
        }
    }
    val onDrawerBackToHome = remember(nav) {
        {
            drawerRailFocused = false
            nav.drawerOpen = false
        }
    }
    val onDrawerLetterTap = remember(scope, listState) {
        { letter: Char ->
            drawerRailHoveredLetter = letter
            val apps = currentVisibleApps
            val starts = currentLetterStarts
            val target = starts[letter]
                ?: starts.entries.firstOrNull { it.key > letter }?.value
                ?: (apps.size - 1)
            if (target >= 0 && apps.isNotEmpty()) {
                selectedDrawerIndex = target
                scope.launch { listState.scrollToItem(target) }
            }
        }
    }

    AppDrawerScreen(
        visibleApps = visibleApps,
        selectedDrawerIndex = drawerIndexProvider,
        letterStarts = letterStarts,
        isRailFocused = drawerRailFocused,
        hoveredRailLetter = drawerRailHoveredLetter,
        sortMode = launcherVm.appDrawerSortMode,
        listState = listState,
        onOptionsClick = onDrawerOptionsClick,
        onCycleSortClick = onDrawerCycleSortClick,
        onAppClick = onDrawerAppClick,
        onAppLongClick = onDrawerAppLongClick,
        onBackToHome = onDrawerBackToHome,
        isModalOpen = anyModalOpen,
        onLetterTap = onDrawerLetterTap
    )
}

/**
 * Observes system-level events (battery, ringer mode, media playback, incoming notifications,
 * and lid/screen wake) in an isolated composable scope so Home only reacts when strictly visible
 * and idle, without recomposing [MainLauncher] root on background state ticks.
 */
@Composable
private fun MascotSystemEventObserver(
    coordinator: MascotEventCoordinator,
    isHomeVisibleProvider: () -> Boolean,
    isPetPillOpenProvider: () -> Boolean,
    isActivityResumed: Boolean,
    isKeyguardLocked: Boolean,
    hasPendingLidOpenAction: Boolean,
    lastUserHomePressUptimeMs: Long,
    openAwakeSeq: Int,
    onEmitSystemEvent: (MascotSystemEvent) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val currentIsActivityResumed by rememberUpdatedState(isActivityResumed)
    val currentIsKeyguardLocked by rememberUpdatedState(isKeyguardLocked)
    val currentOnEmitSystemEvent by rememberUpdatedState(onEmitSystemEvent)
    val isHomeVisible by remember(isHomeVisibleProvider) {
        derivedStateOf { isHomeVisibleProvider() }
    }
    val isPetPillOpen by remember(isPetPillOpenProvider) {
        derivedStateOf { isPetPillOpenProvider() }
    }

    fun isHomeEventReady(): Boolean =
        isHomeVisibleProvider() &&
            currentIsActivityResumed &&
            !currentIsKeyguardLocked &&
            !ClamshellManager.state.value.isClosed

    DisposableEffect(context, lifecycleOwner, coordinator) {
        fun extractBatteryReading(intent: Intent?): Pair<Int, Boolean>? {
            if (intent == null) return null
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
            return pct to isCharging
        }

        fun toMascotRingerMode(mode: Int): MascotRingerMode = when (mode) {
            AudioManager.RINGER_MODE_SILENT -> MascotRingerMode.SILENT
            AudioManager.RINGER_MODE_VIBRATE -> MascotRingerMode.VIBRATE
            else -> MascotRingerMode.NORMAL
        }

        fun seedBaselines() {
            val nowMs = SystemClock.elapsedRealtime()
            val batteryIntent = try {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            } catch (_: Exception) {
                null
            }
            extractBatteryReading(batteryIntent)?.let { (pct, isCharging) ->
                coordinator.onBatteryUpdate(
                    batteryPct = pct,
                    isCharging = isCharging,
                    isBaseline = true,
                    nowMs = nowMs,
                    isHomeReady = false,
                    isPetPillOpen = false
                )
            }
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager != null) {
                coordinator.onRingerModeChanged(
                    mode = toMascotRingerMode(audioManager.ringerMode),
                    isBaseline = true,
                    nowMs = nowMs,
                    isHomeReady = false,
                    isPetPillOpen = false
                )
            }
        }

        seedBaselines()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val nowMs = SystemClock.elapsedRealtime()
                val homeReady = isHomeEventReady()
                val pillOpen = isPetPillOpenProvider()
                when (intent?.action) {
                    Intent.ACTION_BATTERY_CHANGED -> {
                        extractBatteryReading(intent)?.let { (pct, isCharging) ->
                            coordinator.onBatteryUpdate(
                                batteryPct = pct,
                                isCharging = isCharging,
                                isBaseline = false,
                                nowMs = nowMs,
                                isHomeReady = homeReady,
                                isPetPillOpen = pillOpen
                            )?.let(currentOnEmitSystemEvent)
                        }
                    }
                    AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                        val fallbackMode = (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                            ?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
                        val modeInt = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, fallbackMode)
                        coordinator.onRingerModeChanged(
                            mode = toMascotRingerMode(modeInt),
                            isBaseline = false,
                            nowMs = nowMs,
                            isHomeReady = homeReady,
                            isPetPillOpen = pillOpen
                        )?.let(currentOnEmitSystemEvent)
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                seedBaselines()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {}
        }
    }

    val mediaState by MediaSessionTracker.mediaState.collectAsState()
    val isMediaPlaying = mediaState.isPlaying
    var mediaBaselineSeeded by remember { mutableStateOf(false) }
    LaunchedEffect(isMediaPlaying) {
        val isBaseline = !mediaBaselineSeeded
        mediaBaselineSeeded = true
        coordinator.onMediaPlayingChanged(
            isPlaying = isMediaPlaying,
            isBaseline = isBaseline,
            nowMs = SystemClock.elapsedRealtime(),
            isHomeReady = isHomeEventReady(),
            isPetPillOpen = isPetPillOpenProvider()
        )?.let(currentOnEmitSystemEvent)
    }

    val incomingNotifSeq by NotificationTracker.incomingNotificationSequence.collectAsState()
    var notifBaselineSeeded by remember { mutableStateOf(false) }
    LaunchedEffect(incomingNotifSeq) {
        val isBaseline = !notifBaselineSeeded
        notifBaselineSeeded = true
        coordinator.onIncomingNotificationSequence(
            sequence = incomingNotifSeq,
            isBaseline = isBaseline,
            nowMs = SystemClock.elapsedRealtime(),
            isHomeReady = isHomeEventReady(),
            isPetPillOpen = isPetPillOpenProvider()
        )?.let(currentOnEmitSystemEvent)
    }

    LaunchedEffect(openAwakeSeq) {
        val isBaseline = !coordinator.hasSeenOpenAwakeSequence
        coordinator.onOpenAwakeSequence(
            openAwakeSeq = openAwakeSeq,
            awayDurationMs = ClamshellManager.lastAwayDurationMs,
            wakeElapsedMs = ClamshellManager.lastOpenAwakeElapsedMs,
            isBaseline = isBaseline
        )
    }

    LaunchedEffect(
        openAwakeSeq,
        isActivityResumed,
        isKeyguardLocked,
        hasPendingLidOpenAction,
        isHomeVisible,
        isPetPillOpen
    ) {
        val userReturnedViaHome = lastUserHomePressUptimeMs > ClamshellManager.lastOpenAwakeUptimeMs
        coordinator.onWakeSettled(
            nowMs = SystemClock.elapsedRealtime(),
            isActivityResumed = isActivityResumed,
            isKeyguardLocked = isKeyguardLocked,
            hasPendingLidOpenAction = hasPendingLidOpenAction,
            userReturnedViaHome = userReturnedViaHome,
            isHomeVisible = isHomeVisible && !ClamshellManager.state.value.isClosed,
            isPetPillOpen = isPetPillOpen
        )?.let(currentOnEmitSystemEvent)
    }
}
