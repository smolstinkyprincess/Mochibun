package one.crinklecod.mochibun

import one.crinklecod.mochibun.pet.PetMood
import one.crinklecod.mochibun.ui.components.MascotAnimSlot
import one.crinklecod.mochibun.ui.components.MascotEventCoordinator
import one.crinklecod.mochibun.ui.components.MascotEventTuning
import one.crinklecod.mochibun.ui.components.MascotRingerMode
import one.crinklecod.mochibun.ui.components.MascotSystemEvent
import one.crinklecod.mochibun.ui.components.SPEECH_BUBBLE_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MascotEventCoordinatorTest {

    @Test
    fun allSixEventsMapToExpectedMoodAndSlot() {
        assertEquals(PetMood.HAPPY to MascotAnimSlot.HAPPY, MascotSystemEvent.CHARGER_PLUGGED_IN.mood to MascotSystemEvent.CHARGER_PLUGGED_IN.slot)
        assertEquals(PetMood.SLEEPY to MascotAnimSlot.TALK, MascotSystemEvent.LOW_BATTERY.mood to MascotSystemEvent.LOW_BATTERY.slot)
        assertEquals(PetMood.HAPPY to MascotAnimSlot.HAPPY, MascotSystemEvent.MUSIC_STARTED.mood to MascotSystemEvent.MUSIC_STARTED.slot)
        assertEquals(PetMood.CONTENT to MascotAnimSlot.TALK, MascotSystemEvent.LID_WAKE.mood to MascotSystemEvent.LID_WAKE.slot)
        assertEquals(PetMood.CONTENT to MascotAnimSlot.TALK, MascotSystemEvent.MANNER_MODE_ON.mood to MascotSystemEvent.MANNER_MODE_ON.slot)
        assertEquals(PetMood.HAPPY to MascotAnimSlot.TALK, MascotSystemEvent.INCOMING_NOTIFICATION.mood to MascotSystemEvent.INCOMING_NOTIFICATION.slot)
    }

    @Test
    fun baselinesNeverFireOnInitialRead() {
        val c = MascotEventCoordinator()
        assertNull(
            c.onBatteryUpdate(
                batteryPct = 15,
                isCharging = true,
                isBaseline = true,
                nowMs = 1_000L,
                isHomeReady = true,
                isPetPillOpen = false
            )
        )
        assertNull(
            c.onMediaPlayingChanged(
                isPlaying = true,
                isBaseline = true,
                nowMs = 10_000L,
                isHomeReady = true,
                isPetPillOpen = false
            )
        )
        assertNull(
            c.onRingerModeChanged(
                mode = MascotRingerMode.SILENT,
                isBaseline = true,
                nowMs = 20_000L,
                isHomeReady = true,
                isPetPillOpen = false
            )
        )
        assertNull(
            c.onIncomingNotificationSequence(
                sequence = 5L,
                isBaseline = true,
                nowMs = 30_000L,
                isHomeReady = true,
                isPetPillOpen = false
            )
        )
        c.onOpenAwakeSequence(
            openAwakeSeq = 3,
            awayDurationMs = 300_000L,
            wakeElapsedMs = 40_000L,
            isBaseline = true
        )
        assertNull(
            c.onWakeSettled(
                nowMs = 40_100L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )
    }

    @Test
    fun chargerPluggedInFiresOnlyOnFalseToTrueTransition() {
        val c = MascotEventCoordinator()
        assertNull(c.onBatteryUpdate(50, isCharging = false, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))

        assertEquals(
            MascotSystemEvent.CHARGER_PLUGGED_IN,
            c.onBatteryUpdate(50, isCharging = true, nowMs = 1_000L, isHomeReady = true, isPetPillOpen = false)
        )
        // Repeated charging updates do not re-fire
        assertNull(c.onBatteryUpdate(51, isCharging = true, nowMs = 60_000L, isHomeReady = true, isPetPillOpen = false))
    }

    @Test
    fun lowBatteryHasHysteresisUntilAbove25OrChargerPluggedIn() {
        val c = MascotEventCoordinator()
        assertNull(c.onBatteryUpdate(22, isCharging = false, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))

        // Drops below 20% -> fires once
        assertEquals(
            MascotSystemEvent.LOW_BATTERY,
            c.onBatteryUpdate(19, isCharging = false, nowMs = 1_000L, isHomeReady = true, isPetPillOpen = false)
        )
        // Continues dropping and even reaches 25% -> still disarmed (> 25% required)
        assertNull(c.onBatteryUpdate(18, isCharging = false, nowMs = 60_000L, isHomeReady = true, isPetPillOpen = false))
        assertNull(c.onBatteryUpdate(25, isCharging = false, nowMs = 120_000L, isHomeReady = true, isPetPillOpen = false))
        assertNull(c.onBatteryUpdate(19, isCharging = false, nowMs = 180_000L, isHomeReady = true, isPetPillOpen = false))

        // Rises to 26% (> 25%) -> re-arms
        assertNull(c.onBatteryUpdate(26, isCharging = false, nowMs = 240_000L, isHomeReady = true, isPetPillOpen = false))
        assertEquals(
            MascotSystemEvent.LOW_BATTERY,
            c.onBatteryUpdate(19, isCharging = false, nowMs = 300_000L, isHomeReady = true, isPetPillOpen = false)
        )

        // Plugging charger resets arm; unplugging below 20% later fires after cooldown
        assertEquals(
            MascotSystemEvent.CHARGER_PLUGGED_IN,
            c.onBatteryUpdate(18, isCharging = true, nowMs = 310_000L, isHomeReady = true, isPetPillOpen = false)
        )
        assertEquals(
            MascotSystemEvent.LOW_BATTERY,
            c.onBatteryUpdate(18, isCharging = false, nowMs = 360_000L, isHomeReady = true, isPetPillOpen = false)
        )
    }

    @Test
    fun lowBatteryBaselineBelow20DoesNotFireImmediately() {
        val c = MascotEventCoordinator()
        assertNull(c.onBatteryUpdate(15, isCharging = false, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))
        assertNull(c.onBatteryUpdate(14, isCharging = false, nowMs = 10_000L, isHomeReady = true, isPetPillOpen = false))
    }

    @Test
    fun musicAndRingerAndNotificationEdgesWork() {
        val c = MascotEventCoordinator()
        assertNull(c.onMediaPlayingChanged(isPlaying = false, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))
        assertEquals(
            MascotSystemEvent.MUSIC_STARTED,
            c.onMediaPlayingChanged(isPlaying = true, nowMs = 1_000L, isHomeReady = true, isPetPillOpen = false)
        )
        assertNull(c.onMediaPlayingChanged(isPlaying = true, nowMs = 60_000L, isHomeReady = true, isPetPillOpen = false))

        assertNull(c.onRingerModeChanged(MascotRingerMode.NORMAL, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))
        assertEquals(
            MascotSystemEvent.MANNER_MODE_ON,
            c.onRingerModeChanged(MascotRingerMode.VIBRATE, nowMs = 10_000L, isHomeReady = true, isPetPillOpen = false)
        )
        // Switching back to NORMAL never fires
        assertNull(c.onRingerModeChanged(MascotRingerMode.NORMAL, nowMs = 60_000L, isHomeReady = true, isPetPillOpen = false))
        assertEquals(
            MascotSystemEvent.MANNER_MODE_ON,
            c.onRingerModeChanged(MascotRingerMode.SILENT, nowMs = 70_000L, isHomeReady = true, isPetPillOpen = false)
        )

        assertNull(c.onIncomingNotificationSequence(1L, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))
        assertEquals(
            MascotSystemEvent.INCOMING_NOTIFICATION,
            c.onIncomingNotificationSequence(2L, nowMs = 80_000L, isHomeReady = true, isPetPillOpen = false)
        )
    }

    @Test
    fun lidWakeRequiresThresholdAndSettlesWithoutReplaying() {
        val c = MascotEventCoordinator()
        c.onOpenAwakeSequence(openAwakeSeq = 1, awayDurationMs = 0L, wakeElapsedMs = 0L, isBaseline = true)

        // Short sleep (< 2 min) does not trigger
        c.onOpenAwakeSequence(openAwakeSeq = 2, awayDurationMs = MascotEventTuning.LID_WAKE_MIN_OFF_MS - 1L, wakeElapsedMs = 10_000L)
        assertNull(
            c.onWakeSettled(
                nowMs = 10_050L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )

        // Long sleep (>= 2 min): waits behind keyguard, then fires on unlock onto Home
        c.onOpenAwakeSequence(openAwakeSeq = 3, awayDurationMs = MascotEventTuning.LID_WAKE_MIN_OFF_MS, wakeElapsedMs = 20_000L)
        assertNull(
            c.onWakeSettled(
                nowMs = 20_500L,
                isActivityResumed = true,
                isKeyguardLocked = true,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )
        assertEquals(
            MascotSystemEvent.LID_WAKE,
            c.onWakeSettled(
                nowMs = 21_500L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )
        // Second settle call does not replay
        assertNull(
            c.onWakeSettled(
                nowMs = 22_000L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )

        // Settling on non-Home (e.g. LidOpenAction.NOTIFICATIONS) consumes and never replays on return to Home
        c.onOpenAwakeSequence(openAwakeSeq = 4, awayDurationMs = 180_000L, wakeElapsedMs = 100_000L)
        assertNull(
            c.onWakeSettled(
                nowMs = 100_200L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = false,
                isPetPillOpen = false
            )
        )
        assertNull(
            c.onWakeSettled(
                nowMs = 101_000L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )

        // User pressed Home from another app after wake -> suppressed
        c.onOpenAwakeSequence(openAwakeSeq = 5, awayDurationMs = 180_000L, wakeElapsedMs = 200_000L)
        assertNull(
            c.onWakeSettled(
                nowMs = 201_000L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = true,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )

        // Suppressed by RESUME_LAST_APP -> suppressed even before onOpenAwakeSequence arrives
        c.suppressOpenAwakeSeq(6)
        c.onOpenAwakeSequence(openAwakeSeq = 6, awayDurationMs = 180_000L, wakeElapsedMs = 300_000L)
        assertNull(
            c.onWakeSettled(
                nowMs = 300_100L,
                isActivityResumed = true,
                isKeyguardLocked = false,
                hasPendingLidOpenAction = false,
                userReturnedViaHome = false,
                isHomeVisible = true,
                isPetPillOpen = false
            )
        )
    }

    @Test
    fun homeVisibilityAndPillAndManualReactionSuppressWithoutQueueing() {
        val c = MascotEventCoordinator()
        assertNull(c.onMediaPlayingChanged(isPlaying = false, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))
        assertNull(c.onIncomingNotificationSequence(0L, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))

        // Off Home -> ignored, never replayed
        assertNull(c.onMediaPlayingChanged(isPlaying = true, nowMs = 1_000L, isHomeReady = false, isPetPillOpen = false))

        // Pill open -> ignored
        assertNull(c.onIncomingNotificationSequence(1L, nowMs = 2_000L, isHomeReady = true, isPetPillOpen = true))

        // Manual reaction playing -> suppressed for SPEECH_BUBBLE_MS (3,500 ms)
        c.onManualReactionStarted(nowMs = 5_000L)
        assertNull(c.onIncomingNotificationSequence(2L, nowMs = 5_000L + SPEECH_BUBBLE_MS - 1L, isHomeReady = true, isPetPillOpen = false))

        // Once manual window finishes, new event succeeds
        assertEquals(
            MascotSystemEvent.INCOMING_NOTIFICATION,
            c.onIncomingNotificationSequence(3L, nowMs = 5_000L + SPEECH_BUBBLE_MS, isHomeReady = true, isPetPillOpen = false)
        )
    }

    @Test
    fun perEventAndGlobalCooldownsEnforced() {
        val c = MascotEventCoordinator()
        assertNull(c.onIncomingNotificationSequence(0L, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))
        assertNull(c.onMediaPlayingChanged(isPlaying = false, isBaseline = true, nowMs = 0L, isHomeReady = true, isPetPillOpen = false))

        assertEquals(
            MascotSystemEvent.INCOMING_NOTIFICATION,
            c.onIncomingNotificationSequence(1L, nowMs = 10_000L, isHomeReady = true, isPetPillOpen = false)
        )

        // Different event within 8s global gap -> blocked
        assertNull(
            c.onMediaPlayingChanged(
                isPlaying = true,
                nowMs = 10_000L + MascotEventTuning.GLOBAL_MIN_GAP_MS - 1L,
                isHomeReady = true,
                isPetPillOpen = false
            )
        )
        // Different event at >= 8s global gap -> allowed
        assertNull(c.onMediaPlayingChanged(isPlaying = false, nowMs = 18_000L, isHomeReady = true, isPetPillOpen = false))
        assertEquals(
            MascotSystemEvent.MUSIC_STARTED,
            c.onMediaPlayingChanged(isPlaying = true, nowMs = 18_000L, isHomeReady = true, isPetPillOpen = false)
        )

        // Same event (notification) within 45s per-event cooldown -> blocked even though >8s since music
        assertNull(
            c.onIncomingNotificationSequence(
                sequence = 2L,
                nowMs = 10_000L + MascotEventTuning.PER_EVENT_COOLDOWN_MS - 1L,
                isHomeReady = true,
                isPetPillOpen = false
            )
        )
        // Same event at >= 45s -> allowed
        assertEquals(
            MascotSystemEvent.INCOMING_NOTIFICATION,
            c.onIncomingNotificationSequence(
                sequence = 3L,
                nowMs = 10_000L + MascotEventTuning.PER_EVENT_COOLDOWN_MS,
                isHomeReady = true,
                isPetPillOpen = false
            )
        )
    }
}
