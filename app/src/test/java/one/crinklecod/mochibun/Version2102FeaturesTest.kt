package one.crinklecod.mochibun

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_CLOCK
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_FAVORITES
import one.crinklecod.mochibun.core.keypad.HomeTransitionTracker
import one.crinklecod.mochibun.core.keypad.LauncherKeypadActions
import one.crinklecod.mochibun.core.keypad.LauncherKeypadState
import one.crinklecod.mochibun.core.keypad.T9InputState
import one.crinklecod.mochibun.data.prefs.CornerDecoStamp
import one.crinklecod.mochibun.data.prefs.MannerModeOption
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.BackupRestoreManager
import one.crinklecod.mochibun.ui.LauncherKeyHandler
import androidx.compose.ui.Alignment
import one.crinklecod.mochibun.ui.components.MANNER_MODE_TOAST_DURATION_MS
import one.crinklecod.mochibun.ui.components.MannerModeToastState
import one.crinklecod.mochibun.ui.components.clearCornerDecoStampCache
import one.crinklecod.mochibun.ui.components.cornerDecoDrawableRes
import one.crinklecod.mochibun.ui.components.mannerModeToastText
import one.crinklecod.mochibun.ui.components.shouldDisplayMannerModeToast
import one.crinklecod.mochibun.ui.components.shouldMirrorCornerDecoStamp
import one.crinklecod.mochibun.ui.theme.SystemUiThemeBridge
import one.crinklecod.mochibun.xposed.systemui.ActiveHookTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class Version2102FeaturesTest {

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        context = app
        PreferencesManager.init(context)
        PreferencesManager.setCornerDecoStamp(context, CornerDecoStamp.NONE)
        PreferencesManager.setShowCellularStatusIcon(context, false)
        ActiveHookTheme.showCellularStatusIcon = false
    }

    // ── Part 1: Purikura Corner Deco Stamps ────────────────────────────────

    @Test
    fun cornerDecoStamp_defaultsToNone_cyclesAndPersists() {
        assertEquals(CornerDecoStamp.NONE, PreferencesManager.getCornerDecoStamp(context))
        assertEquals(
            listOf(
                CornerDecoStamp.NONE,
                CornerDecoStamp.BOW,
                CornerDecoStamp.CANDY,
                CornerDecoStamp.FLOWER,
                CornerDecoStamp.MILK
            ),
            CornerDecoStamp.entries
        )
        assertEquals("Bow", CornerDecoStamp.BOW.label)
        assertEquals("Candy", CornerDecoStamp.CANDY.label)
        assertEquals("Sakura Flower", CornerDecoStamp.FLOWER.label)
        assertEquals("Strawberry Milk", CornerDecoStamp.MILK.label)

        var cur = CornerDecoStamp.NONE
        CornerDecoStamp.entries.forEach { expected ->
            assertEquals(expected, cur)
            assertEquals(expected, cur.next().previous())
            cur = cur.next()
        }
        assertEquals(CornerDecoStamp.NONE, cur)

        PreferencesManager.setCornerDecoStamp(context, CornerDecoStamp.CANDY)
        assertEquals(CornerDecoStamp.CANDY, PreferencesManager.getCornerDecoStamp(context))
        assertEquals(CornerDecoStamp.CANDY, PreferencesManager.cornerDecoStamp.value)

        // Legacy IDs & enum names resolve cleanly without throwing
        assertEquals(CornerDecoStamp.BOW, CornerDecoStamp.fromId("ribbon_bow"))
        assertEquals(CornerDecoStamp.BOW, CornerDecoStamp.fromId("RIBBON_BOW"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId("strawberry"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId("STRAWBERRY"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId("pixel_heart"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId("PIXEL_HEART"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId("star_cluster"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId("STAR_CLUSTER"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId("unknown_id"))
        assertEquals(CornerDecoStamp.NONE, CornerDecoStamp.fromId(null))
    }

    @Test
    fun cornerDecoStamp_drawablesMapDistinctlyAndMirrorAsymmetricStampsOnLeftCorner() {
        assertNull(cornerDecoDrawableRes(CornerDecoStamp.NONE))
        val expectedRes = mapOf(
            CornerDecoStamp.BOW to R.drawable.bow_stamp,
            CornerDecoStamp.CANDY to R.drawable.candy,
            CornerDecoStamp.FLOWER to R.drawable.flower,
            CornerDecoStamp.MILK to R.drawable.milk
        )
        assertEquals(expectedRes.size, expectedRes.values.toSet().size)
        for ((stamp, resId) in expectedRes) {
            assertEquals(resId, cornerDecoDrawableRes(stamp))
        }
        clearCornerDecoStampCache()

        // TopEnd (right corner) keeps natural orientation for every stamp
        CornerDecoStamp.entries.forEach { stamp ->
            assertFalse("Did not expect TopEnd mirror for $stamp", shouldMirrorCornerDecoStamp(stamp, Alignment.TopEnd))
        }
        // TopStart (left corner) mirrors only asymmetric stamps (CANDY, MILK)
        assertFalse(shouldMirrorCornerDecoStamp(CornerDecoStamp.NONE, Alignment.TopStart))
        assertFalse(shouldMirrorCornerDecoStamp(CornerDecoStamp.BOW, Alignment.TopStart))
        assertTrue(shouldMirrorCornerDecoStamp(CornerDecoStamp.CANDY, Alignment.TopStart))
        assertFalse(shouldMirrorCornerDecoStamp(CornerDecoStamp.FLOWER, Alignment.TopStart))
        assertTrue(shouldMirrorCornerDecoStamp(CornerDecoStamp.MILK, Alignment.TopStart))
    }

    @Test
    fun cornerDecoStamp_backupAndRestoreRoundTripAndLegacyMapping() {
        PreferencesManager.setCornerDecoStamp(context, CornerDecoStamp.MILK)
        val exportedStr = BackupRestoreManager.createBackupJson(context)
        val exported = JSONObject(exportedStr)
        assertEquals(
            CornerDecoStamp.MILK.id,
            exported.getJSONObject("theme").getString("corner_deco_stamp")
        )

        PreferencesManager.setCornerDecoStamp(context, CornerDecoStamp.NONE)
        val restoreResult = BackupRestoreManager.restoreBackupJson(context, exportedStr)
        assertTrue(restoreResult.isSuccess)
        assertEquals(CornerDecoStamp.MILK, PreferencesManager.getCornerDecoStamp(context))

        // Older backups with legacy stamp names restore cleanly without throwing
        val legacyRibbon = JSONObject(exportedStr)
        legacyRibbon.getJSONObject("theme").put("corner_deco_stamp", "RIBBON_BOW")
        assertTrue(BackupRestoreManager.restoreBackupJson(context, legacyRibbon.toString()).isSuccess)
        assertEquals(CornerDecoStamp.BOW, PreferencesManager.getCornerDecoStamp(context))

        for (legacyId in listOf("STRAWBERRY", "PIXEL_HEART", "STAR_CLUSTER", "unknown_stamp")) {
            val legacyOther = JSONObject(exportedStr)
            legacyOther.getJSONObject("theme").put("corner_deco_stamp", legacyId)
            assertTrue(BackupRestoreManager.restoreBackupJson(context, legacyOther.toString()).isSuccess)
            assertEquals(CornerDecoStamp.NONE, PreferencesManager.getCornerDecoStamp(context))
        }

        // Older backups without corner_deco_stamp default cleanly to NONE
        val legacyOmitted = JSONObject(exportedStr)
        legacyOmitted.getJSONObject("theme").remove("corner_deco_stamp")
        assertTrue(BackupRestoreManager.restoreBackupJson(context, legacyOmitted.toString()).isSuccess)
        assertEquals(CornerDecoStamp.NONE, PreferencesManager.getCornerDecoStamp(context))
    }

    // ── Part 2: Keitai Manner Mode Toast Pill ──────────────────────────────

    @Test
    fun mannerModeToastText_matchesExactCopyForAllModes() {
        assertEquals(
            "♡ Manner Mode: Ring ♪ ( ˘͈ ᵕ ˘͈ ) ♡",
            mannerModeToastText(AudioManager.RINGER_MODE_NORMAL)
        )
        assertEquals(
            "♡ Manner Mode: Vibrate ~ ( ˶ˆᗜˆ˵ ) ♡",
            mannerModeToastText(AudioManager.RINGER_MODE_VIBRATE)
        )
        assertEquals(
            "♡ Manner Mode: Silent zzZ ( ᴗ͈ˬᴗ͈ ) ♡",
            mannerModeToastText(AudioManager.RINGER_MODE_SILENT)
        )
    }

    @Test
    fun mannerModeToast_visibilityRespectsHomeFocusAndDuration() {
        assertEquals(2_000L, MANNER_MODE_TOAST_DURATION_MS)
        val state = MannerModeToastState(AudioManager.RINGER_MODE_VIBRATE, sequence = 1)
        assertTrue(shouldDisplayMannerModeToast(state, isHomeScreenActive = true))
        assertFalse(shouldDisplayMannerModeToast(state, isHomeScreenActive = false))
        assertFalse(shouldDisplayMannerModeToast(null, isHomeScreenActive = true))
    }

    @Test
    fun starHoldOnHome_cyclesRingerModeAndTriggersMannerModeCallback() {
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_AND_SILENT)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        Shadows.shadowOf(nm).setNotificationPolicyAccessGranted(true)
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL

        val modeCallbacks = mutableListOf<Int>()
        var contextMenuOpens = 0
        val actions = object : LauncherKeypadActions {
            override fun setDrawerOpen(open: Boolean) {}
            override fun setSelectedDrawerIndex(index: Int) {}
            override fun setHomeFocusArea(area: Int) {}
            override fun setSelectedFavoriteIndex(index: Int) {}
            override fun setSavedFavoriteIndexOnHome(index: Int) {}
            override fun setPendingTargetPage(page: Int?) {}
            override fun setCenterKeyState(state: Int) {}
            override fun openContextActionForCurrentFocus() { contextMenuOpens++ }
            override fun openFolder(folderId: String) {}
            override fun openLauncherMenu() {}
            override fun openSpeedDial(digit: Int) {}
            override fun onMannerModeChanged(ringerMode: Int) { modeCallbacks += ringerMode }
        }

        val handler = LauncherKeyHandler(
            context = context,
            scope = CoroutineScope(Job().apply { cancel() }),
            pagerState = PagerState(currentPage = 1) { 3 },
            listState = LazyListState(),
            homeTracker = HomeTransitionTracker().apply {
                wasActive = true
                settledTimestamp = -1_000L
            },
            t9State = T9InputState(),
            actions = actions
        )

        val homeState = LauncherKeypadState(
            anyModalOpen = false,
            drawerOpen = false,
            isHomeScreenActive = true,
            isPageTransitioning = false,
            pendingTargetPage = null,
            favoriteItemCount = 3,
            selectedFavoriteIndex = 0,
            savedFavoriteIndexOnHome = 0,
            homeFocusArea = HOME_FOCUS_FAVORITES,
            centerKeyState = 0,
            selectedDrawerIndex = 0,
            visibleApps = emptyList(),
            letterStarts = emptyMap()
        )

        // Short press on a focused Favorite opens context action, not manner mode toast
        assertTrue(
            handler.handleKeyEvent(
                ComposeKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_STAR, 0)),
                homeState
            )
        )
        assertTrue(
            handler.handleKeyEvent(
                ComposeKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_STAR, 0)),
                homeState
            )
        )
        assertEquals(1, contextMenuOpens)
        assertTrue(modeCallbacks.isEmpty())

        // Hold (>= 450 ms) on non-Favorite Home focus cycles Normal -> Vibrate -> Silent -> Normal
        val clockHomeState = homeState.copy(homeFocusArea = HOME_FOCUS_CLOCK)
        repeat(3) { cycle ->
            val downTime = cycle * 1000L
            assertTrue(
                handler.handleKeyEvent(
                    ComposeKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_STAR, 0)),
                    clockHomeState
                )
            )
            assertTrue(
                handler.handleKeyEvent(
                    ComposeKeyEvent(
                        KeyEvent(downTime, downTime + 450L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_STAR, 1)
                    ),
                    clockHomeState
                )
            )
            assertTrue(
                handler.handleKeyEvent(
                    ComposeKeyEvent(
                        KeyEvent(downTime, downTime + 460L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_STAR, 0)
                    ),
                    clockHomeState
                )
            )
        }
        assertEquals(1, contextMenuOpens)
        assertEquals(
            listOf(
                AudioManager.RINGER_MODE_VIBRATE,
                AudioManager.RINGER_MODE_SILENT,
                AudioManager.RINGER_MODE_NORMAL
            ),
            modeCallbacks
        )
    }

    // ── Part 3: Status-Bar Cellular Signal Icon Toggle ─────────────────────

    @Test
    fun showCellularStatusIcon_defaultsFalse_andRoundTripsInBackup() {
        assertFalse(PreferencesManager.isShowCellularStatusIcon(context))
        assertFalse(PreferencesManager.showCellularStatusIcon.value)

        PreferencesManager.setShowCellularStatusIcon(context, true)
        assertTrue(PreferencesManager.isShowCellularStatusIcon(context))
        assertTrue(PreferencesManager.showCellularStatusIcon.value)

        val exportedStr = BackupRestoreManager.createBackupJson(context)
        val exported = JSONObject(exportedStr)
        assertTrue(exported.getJSONObject("theme").getBoolean("show_cellular_status_icon"))

        PreferencesManager.setShowCellularStatusIcon(context, false)
        assertTrue(BackupRestoreManager.restoreBackupJson(context, exportedStr).isSuccess)
        assertTrue(PreferencesManager.isShowCellularStatusIcon(context))

        // Older backups without show_cellular_status_icon default to false
        val legacy = JSONObject(exportedStr)
        legacy.getJSONObject("theme").remove("show_cellular_status_icon")
        assertTrue(BackupRestoreManager.restoreBackupJson(context, legacy.toString()).isSuccess)
        assertFalse(PreferencesManager.isShowCellularStatusIcon(context))
    }

    @Test
    fun systemUiThemeBridge_broadcastsShowCellularIconExtraAndResendsOnToggle() {
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearBroadcastIntents()

        PreferencesManager.setShowCellularStatusIcon(context, false)
        SystemUiThemeBridge.broadcastSavedTheme(context, onlyIfChanged = false)
        val first = shadowApp.broadcastIntents.lastOrNull {
            it.action == SystemUiThemeBridge.ACTION_THEME_CHANGED
        }
        assertNotNull(first)
        assertFalse(first!!.getBooleanExtra(SystemUiThemeBridge.EXTRA_SHOW_CELLULAR_ICON, true))

        // Toggling showCellularStatusIcon must broadcast even with onlyIfChanged = true
        PreferencesManager.setShowCellularStatusIcon(context, true)
        SystemUiThemeBridge.broadcastSavedTheme(context, onlyIfChanged = true)
        val second = shadowApp.broadcastIntents.lastOrNull {
            it.action == SystemUiThemeBridge.ACTION_THEME_CHANGED
        }
        assertNotNull(second)
        assertTrue(second!!.getBooleanExtra(SystemUiThemeBridge.EXTRA_SHOW_CELLULAR_ICON, false))

        assertFalse(ActiveHookTheme.showCellularStatusIcon)
        ActiveHookTheme.showCellularStatusIcon = true
        assertTrue(ActiveHookTheme.showCellularStatusIcon)
    }
}
