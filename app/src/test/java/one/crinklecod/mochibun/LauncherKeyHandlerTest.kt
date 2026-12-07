package one.crinklecod.mochibun

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_CLOCK
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_DRAWER_HANDLE
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_FAVORITES
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_HEADER
import one.crinklecod.mochibun.core.keypad.HOME_FOCUS_MASCOT
import one.crinklecod.mochibun.core.keypad.HomeTransitionTracker
import one.crinklecod.mochibun.core.keypad.LauncherKeypadActions
import one.crinklecod.mochibun.core.keypad.LauncherKeypadState
import one.crinklecod.mochibun.core.keypad.PET_PILL_AUTO_CLOSE_MS
import one.crinklecod.mochibun.core.keypad.PET_PILL_CHAT
import one.crinklecod.mochibun.core.keypad.PET_PILL_FEED
import one.crinklecod.mochibun.core.keypad.PET_PILL_PET
import one.crinklecod.mochibun.core.keypad.T9InputState
import one.crinklecod.mochibun.core.keypad.petPillTargetIndex
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.ui.LauncherKeyHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

/** Records the pet pill and Home navigation calls the key handler makes. */
private class RecordingActions : LauncherKeypadActions {
    val selections = mutableListOf<Int>()
    val activated = mutableListOf<Int>()
    val focusAreas = mutableListOf<Int>()
    val favoriteIndices = mutableListOf<Int>()
    val drawerOpenCalls = mutableListOf<Boolean>()
    val mannerModeChanges = mutableListOf<Int>()
    var opened = 0
    var closed = 0
    var interactions = 0
    var dismissed = 0
    var contextActions = 0
    var launcherMenuOpens = 0

    override fun setDrawerOpen(open: Boolean) { drawerOpenCalls += open }
    override fun setSelectedDrawerIndex(index: Int) {}
    override fun setHomeFocusArea(area: Int) { focusAreas += area }
    override fun setSelectedFavoriteIndex(index: Int) { favoriteIndices += index }
    override fun setSavedFavoriteIndexOnHome(index: Int) {}
    override fun setPendingTargetPage(page: Int?) {}
    override fun setCenterKeyState(state: Int) {}
    override fun openContextActionForCurrentFocus() { contextActions++ }
    override fun openFolder(folderId: String) {}
    override fun openLauncherMenu() { launcherMenuOpens++ }
    override fun openSpeedDial(digit: Int) {}
    override fun dismissModal() { dismissed++ }
    override fun openPetPill() { opened++ }
    override fun setPetPillSelection(index: Int) { selections += index }
    override fun activatePetPillOption(index: Int) { activated += index }
    override fun closePetPill() { closed++ }
    override fun onPetPillInteraction() { interactions++ }
    override fun onMannerModeChanged(ringerMode: Int) { mannerModeChanges += ringerMode }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class LauncherKeyHandlerTest {

    private lateinit var context: Context
    private lateinit var actions: RecordingActions
    private lateinit var handler: LauncherKeyHandler

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        PreferencesManager.setDpadWrapAround(context, false)
        actions = RecordingActions()
        handler = LauncherKeyHandler(
            context = context,
            // Already cancelled: page-scroll launches from the Home key are dropped instead of run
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
    }

    private fun state(
        pillOpen: Boolean = true,
        selected: Int = PET_PILL_FEED,
        centerKeyState: Int = 0,
        homeFocusArea: Int = HOME_FOCUS_MASCOT,
        favoriteItemCount: Int = 0,
        selectedFavoriteIndex: Int = 0
    ) = LauncherKeypadState(
        anyModalOpen = false,
        drawerOpen = false,
        isHomeScreenActive = true,
        isPageTransitioning = false,
        pendingTargetPage = null,
        favoriteItemCount = favoriteItemCount,
        selectedFavoriteIndex = selectedFavoriteIndex,
        savedFavoriteIndexOnHome = selectedFavoriteIndex,
        homeFocusArea = homeFocusArea,
        centerKeyState = centerKeyState,
        selectedDrawerIndex = 0,
        visibleApps = emptyList(),
        letterStarts = emptyMap(),
        isPetPillOpen = pillOpen,
        petPillSelectedIndex = selected
    )

    private fun send(keyCode: Int, action: Int, state: LauncherKeypadState, repeat: Int = 0): Boolean =
        handler.handleKeyEvent(ComposeKeyEvent(KeyEvent(0L, 0L, action, keyCode, repeat)), state)

    private fun press(keyCode: Int, state: LauncherKeypadState): Pair<Boolean, Boolean> =
        send(keyCode, KeyEvent.ACTION_DOWN, state) to send(keyCode, KeyEvent.ACTION_UP, state)

    // ── Opening & Timer ─────────────────────────────────────────────────────

    @Test
    fun centerOnFocusedMascot_opensThePill() {
        val home = state(pillOpen = false)
        assertTrue(send(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN, home))
        assertTrue(send(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP, home.copy(centerKeyState = 1)))
        assertEquals(1, actions.opened)
        assertTrue(actions.activated.isEmpty())
    }

    @Test
    fun autoCloseDuration_isWithinFourToFiveSeconds() {
        assertEquals(4_500L, PET_PILL_AUTO_CLOSE_MS)
    }

    // ── Navigation ──────────────────────────────────────────────────────────

    @Test
    fun leftRight_moveBetweenOptions() {
        assertEquals(true to true, press(KeyEvent.KEYCODE_DPAD_RIGHT, state(selected = PET_PILL_FEED)))
        press(KeyEvent.KEYCODE_DPAD_RIGHT, state(selected = PET_PILL_PET))
        press(KeyEvent.KEYCODE_DPAD_LEFT, state(selected = PET_PILL_CHAT))
        assertEquals(listOf(PET_PILL_PET, PET_PILL_CHAT, PET_PILL_PET), actions.selections)
        assertTrue(actions.activated.isEmpty())
    }

    @Test
    fun edges_stopWithoutWrap_andWrapWhenEnabled() {
        press(KeyEvent.KEYCODE_DPAD_LEFT, state(selected = PET_PILL_FEED))
        press(KeyEvent.KEYCODE_DPAD_RIGHT, state(selected = PET_PILL_CHAT))
        assertTrue(actions.selections.isEmpty())

        PreferencesManager.setDpadWrapAround(context, true)
        press(KeyEvent.KEYCODE_DPAD_LEFT, state(selected = PET_PILL_FEED))
        press(KeyEvent.KEYCODE_DPAD_RIGHT, state(selected = PET_PILL_CHAT))
        assertEquals(listOf(PET_PILL_CHAT, PET_PILL_FEED), actions.selections)
    }

    @Test
    fun petPillTargetIndex_math() {
        assertEquals(1, petPillTargetIndex(0, 1, wrapAround = false))
        assertNull(petPillTargetIndex(0, -1, wrapAround = false))
        assertNull(petPillTargetIndex(2, 1, wrapAround = false))
        assertEquals(2, petPillTargetIndex(0, -1, wrapAround = true))
        assertEquals(0, petPillTargetIndex(2, 1, wrapAround = true))
    }

    // ── Decoupled Up/Down Home Navigation While Pill Stays Open ─────────────

    @Test
    fun dpadDownAndUp_fromFocusedPill_moveFocusWithoutClosingPillOrRefreshingTimer() {
        val pillWithFavorites = state(pillOpen = true, homeFocusArea = HOME_FOCUS_MASCOT, favoriteItemCount = 3)
        assertEquals(true to true, press(KeyEvent.KEYCODE_DPAD_DOWN, pillWithFavorites))
        assertEquals(true to true, press(KeyEvent.KEYCODE_DPAD_UP, pillWithFavorites))

        assertEquals(listOf(HOME_FOCUS_FAVORITES, HOME_FOCUS_CLOCK), actions.focusAreas)
        assertEquals(0, actions.closed)
        assertEquals(0, actions.interactions)
    }

    @Test
    fun favoritesAndReturnToMascot_workNormallyWhilePillTimerRuns() {
        val onFavoritesWithPill = state(
            pillOpen = true,
            homeFocusArea = HOME_FOCUS_FAVORITES,
            favoriteItemCount = 3,
            selectedFavoriteIndex = 0
        )
        assertTrue(send(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, onFavoritesWithPill))
        assertEquals(listOf(1), actions.favoriteIndices)
        assertEquals(0, actions.closed)
        assertEquals(0, actions.interactions)

        // Stepping back UP to Mochibunny refreshes the 4.5s pill auto-close timer
        assertTrue(send(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.ACTION_DOWN, onFavoritesWithPill))
        assertEquals(listOf(HOME_FOCUS_MASCOT), actions.focusAreas)
        assertEquals(1, actions.interactions)
    }

    // ── Activation ──────────────────────────────────────────────────────────

    @Test
    fun centerRelease_activatesTheSelectedOption() {
        val s = state(selected = PET_PILL_PET)
        assertTrue(send(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN, s))
        assertTrue(actions.activated.isEmpty()) // runs on release, not press
        assertTrue(send(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP, s))
        assertEquals(listOf(PET_PILL_PET), actions.activated)

        press(KeyEvent.KEYCODE_ENTER, state(selected = PET_PILL_CHAT))
        assertEquals(listOf(PET_PILL_PET, PET_PILL_CHAT), actions.activated)
    }

    @Test
    fun centerReleaseWithoutPress_doesNothing() {
        // e.g. the release of the press that opened the pill
        assertTrue(send(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP, state()))
        assertTrue(actions.activated.isEmpty())
    }

    @Test
    fun keypad123_runOptionsDirectly() {
        send(KeyEvent.KEYCODE_1, KeyEvent.ACTION_DOWN, state())
        send(KeyEvent.KEYCODE_3, KeyEvent.ACTION_DOWN, state())
        send(KeyEvent.KEYCODE_2, KeyEvent.ACTION_DOWN, state())
        send(KeyEvent.KEYCODE_2, KeyEvent.ACTION_DOWN, state(), repeat = 1) // held: no repeat feeding
        assertEquals(listOf(PET_PILL_FEED, PET_PILL_CHAT, PET_PILL_PET), actions.activated)
        assertEquals(listOf(PET_PILL_FEED, PET_PILL_CHAT, PET_PILL_PET), actions.selections)
    }

    // ── Dismissal & isolation ───────────────────────────────────────────────

    @Test
    fun back_closesThePillOnRelease() {
        assertTrue(send(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, state()))
        assertEquals(0, actions.closed)
        assertTrue(send(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, state()))
        assertEquals(1, actions.closed)

        press(KeyEvent.KEYCODE_ESCAPE, state())
        assertEquals(2, actions.closed)
    }

    @Test
    fun homeKeyShortPress_closesFocusedPill_orOpensDrawerWhenFocusMovedOffPill() {
        assertEquals(true to true, press(KeyEvent.KEYCODE_HOME, state(pillOpen = true, homeFocusArea = HOME_FOCUS_MASCOT)))
        assertEquals(1, actions.closed)
        assertTrue(actions.drawerOpenCalls.isEmpty())

        assertEquals(
            true to true,
            press(
                KeyEvent.KEYCODE_HOME,
                state(pillOpen = true, homeFocusArea = HOME_FOCUS_FAVORITES, favoriteItemCount = 2)
            )
        )
        assertEquals(1, actions.closed)
        assertEquals(listOf(true), actions.drawerOpenCalls)
    }

    @Test
    fun otherHomeKeys_areSwallowed_volumePassesThrough() {
        for (key in listOf(
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_POUND, KeyEvent.KEYCODE_MENU
        )) {
            assertEquals("key $key", true to true, press(key, state()))
        }
        assertTrue(actions.selections.isEmpty())
        assertTrue(actions.activated.isEmpty())
        assertEquals(0, actions.closed)
        assertEquals(0, actions.opened)

        assertFalse(send(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, state()))
    }

    @Test
    fun everyHandledPillKey_restartsTheAutoCloseTimer() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT, state())
        press(KeyEvent.KEYCODE_DPAD_CENTER, state())
        send(KeyEvent.KEYCODE_1, KeyEvent.ACTION_DOWN, state())
        assertEquals(3, actions.interactions)
    }

    // ── Home Star (*) Routing & Manner Mode ────────────────────────────────

    @Test
    fun starTapAndHoldOnFavorite_opensContextActionWithoutCyclingMannerMode() {
        val favoriteState = state(
            pillOpen = false,
            homeFocusArea = HOME_FOCUS_FAVORITES,
            favoriteItemCount = 3,
            selectedFavoriteIndex = 1
        )

        assertEquals(true to true, press(KeyEvent.KEYCODE_STAR, favoriteState))
        assertEquals(1, actions.contextActions)
        assertEquals(0, actions.launcherMenuOpens)
        assertTrue(actions.mannerModeChanges.isEmpty())

        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, favoriteState, repeat = 0))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, favoriteState, repeat = 1))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_UP, favoriteState))
        assertEquals(2, actions.contextActions)
        assertEquals(0, actions.launcherMenuOpens)
        assertTrue(actions.mannerModeChanges.isEmpty())
    }

    @Test
    fun starTapOnNonFavoriteHomeFocus_doesNotOpenSettingsOrContextAction_andConsumesRelease() {
        val nonFavoriteStates = listOf(
            state(pillOpen = false, homeFocusArea = HOME_FOCUS_MASCOT, favoriteItemCount = 3),
            state(pillOpen = false, homeFocusArea = HOME_FOCUS_CLOCK, favoriteItemCount = 3),
            state(pillOpen = false, homeFocusArea = HOME_FOCUS_HEADER, favoriteItemCount = 3),
            state(pillOpen = false, homeFocusArea = HOME_FOCUS_DRAWER_HANDLE, favoriteItemCount = 3),
            state(pillOpen = false, homeFocusArea = HOME_FOCUS_FAVORITES, favoriteItemCount = 0)
        )

        for (s in nonFavoriteStates) {
            assertEquals("area ${s.homeFocusArea}", true to true, press(KeyEvent.KEYCODE_STAR, s))
        }
        assertEquals(0, actions.contextActions)
        assertEquals(0, actions.launcherMenuOpens)
        assertTrue(actions.drawerOpenCalls.isEmpty())
        assertTrue(actions.mannerModeChanges.isEmpty())
    }

    @Test
    fun starHoldOnNonFavoriteHomeFocus_cyclesMannerModeWithoutSettingsHubOrUnhandledRelease() {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL

        val mascotState = state(pillOpen = false, homeFocusArea = HOME_FOCUS_MASCOT, favoriteItemCount = 3)
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, mascotState, repeat = 0))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, mascotState, repeat = 1))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_UP, mascotState))

        val headerState = state(pillOpen = false, homeFocusArea = HOME_FOCUS_HEADER, favoriteItemCount = 3)
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, headerState, repeat = 0))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, headerState, repeat = 1))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_UP, headerState))

        val clockState = state(pillOpen = false, homeFocusArea = HOME_FOCUS_CLOCK, favoriteItemCount = 3)
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, clockState, repeat = 0))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_DOWN, clockState, repeat = 1))
        assertTrue(send(KeyEvent.KEYCODE_STAR, KeyEvent.ACTION_UP, clockState))

        assertEquals(0, actions.contextActions)
        assertEquals(0, actions.launcherMenuOpens)
        assertTrue(actions.drawerOpenCalls.isEmpty())
        assertEquals(
            listOf(
                AudioManager.RINGER_MODE_VIBRATE,
                AudioManager.RINGER_MODE_SILENT,
                AudioManager.RINGER_MODE_NORMAL
            ),
            actions.mannerModeChanges
        )
        assertEquals(AudioManager.RINGER_MODE_NORMAL, audioManager.ringerMode)
    }
}
