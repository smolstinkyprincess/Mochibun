package one.crinklecod.mochibun.xposed

import android.media.AudioManager
import android.os.IBinder
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyCombinationBridgeTest {

    @Suppress("unused")
    private class FakeWindowState

    @Suppress("unused")
    private class FakePolicy {
        fun interceptKeyBeforeDispatching(win: IBinder?, event: KeyEvent, policyFlags: Int): Long = 0L
        fun interceptKeyBeforeDispatching(win: FakeWindowState?, event: KeyEvent, policyFlags: Int): Long = 0L
        fun interceptKeyBeforeDispatching(event: KeyEvent, policyFlags: Int): Long = 0L
        fun otherMethod(win: IBinder?, event: KeyEvent, policyFlags: Int): Long = 0L
    }

    @Test
    fun interactivePolicyFlagsGateBeforeQueueingToScreenOffOnly() {
        assertTrue(MediaVolumeHookPolicy.isInteractive(0x20000000))
        assertTrue(MediaVolumeHookPolicy.isInteractive(0x22000000))
        assertFalse(MediaVolumeHookPolicy.isInteractive(0x00000000))
        assertFalse(MediaVolumeHookPolicy.isInteractive(0x02000000))

        assertFalse(MediaVolumeHookPolicy.shouldHandleInBeforeQueueing(0x20000000))
        assertFalse(MediaVolumeHookPolicy.shouldHandleInBeforeQueueing(0x22000000))
        assertTrue(MediaVolumeHookPolicy.shouldHandleInBeforeQueueing(0x00000000))
        assertTrue(MediaVolumeHookPolicy.shouldHandleInBeforeQueueing(0x02000000))
    }

    @Test
    fun matchesExpectedInterceptKeyBeforeDispatchingOverloadsOnly() {
        val binderMethod = FakePolicy::class.java.getMethod(
            "interceptKeyBeforeDispatching",
            IBinder::class.java,
            KeyEvent::class.java,
            Int::class.javaPrimitiveType
        )
        val windowStateMethod = FakePolicy::class.java.getMethod(
            "interceptKeyBeforeDispatching",
            FakeWindowState::class.java,
            KeyEvent::class.java,
            Int::class.javaPrimitiveType
        )
        val twoArgMethod = FakePolicy::class.java.getMethod(
            "interceptKeyBeforeDispatching",
            KeyEvent::class.java,
            Int::class.javaPrimitiveType
        )
        val otherMethod = FakePolicy::class.java.getMethod(
            "otherMethod",
            IBinder::class.java,
            KeyEvent::class.java,
            Int::class.javaPrimitiveType
        )

        assertTrue(MediaVolumeHookPolicy.isInterceptKeyBeforeDispatchingMethod(binderMethod))
        assertFalse(MediaVolumeHookPolicy.isInterceptKeyBeforeDispatchingMethod(windowStateMethod))
        assertFalse(MediaVolumeHookPolicy.isInterceptKeyBeforeDispatchingMethod(twoArgMethod))
        assertFalse(MediaVolumeHookPolicy.isInterceptKeyBeforeDispatchingMethod(otherMethod))
    }

    @Test
    fun chordDelayOrConsumptionPassesThroughWithoutTakingOwnership() {
        val tracker = VolumeKeyHoldTracker()

        // Stock delays key for 150ms chord window (originalResult > 0)
        assertEquals(
            MediaVolumeHookPolicy.Decision.PASS_THROUGH,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                repeatCount = 0,
                downTime = 1000L,
                originalResult = 150L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
        assertFalse(tracker.isOwned(KeyEvent.KEYCODE_VOLUME_DOWN, 1000L))

        // Stock consumed the key as part of Vol Down + End/Power screenshot chord (originalResult == -1)
        assertEquals(
            MediaVolumeHookPolicy.Decision.PASS_THROUGH,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                repeatCount = 0,
                downTime = 1000L,
                originalResult = -1L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
        // Follow-up repeat or UP from a chorded press must not be hijacked
        assertEquals(
            MediaVolumeHookPolicy.Decision.PASS_THROUGH,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                repeatCount = 1,
                downTime = 1000L,
                originalResult = 0L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
        assertEquals(
            MediaVolumeHookPolicy.Decision.PASS_THROUGH,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_UP,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                repeatCount = 0,
                downTime = 1000L,
                originalResult = 0L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
    }

    @Test
    fun normalDispatchAdjustsAndConsumesDownRepeatsAndConsumesMatchingUp() {
        val tracker = VolumeKeyHoldTracker()

        assertEquals(
            MediaVolumeHookPolicy.Decision.ADJUST_AND_CONSUME,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                repeatCount = 0,
                downTime = 2000L,
                originalResult = 0L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
        assertEquals(
            MediaVolumeHookPolicy.Decision.ADJUST_AND_CONSUME,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                repeatCount = 1,
                downTime = 2000L,
                originalResult = 0L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
        assertEquals(
            MediaVolumeHookPolicy.Decision.CONSUME_ONLY,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_UP,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                repeatCount = 0,
                downTime = 2000L,
                originalResult = 0L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
        assertFalse(tracker.isOwned(KeyEvent.KEYCODE_VOLUME_DOWN, 2000L))
    }

    @Test
    fun inCallAndDisabledLockPassThrough() {
        val tracker = VolumeKeyHoldTracker()

        assertEquals(
            MediaVolumeHookPolicy.Decision.PASS_THROUGH,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                repeatCount = 0,
                downTime = 3000L,
                originalResult = 0L,
                lockEnabled = true,
                audioMode = AudioManager.MODE_IN_CALL,
                tracker = tracker
            )
        )
        assertEquals(
            MediaVolumeHookPolicy.Decision.PASS_THROUGH,
            MediaVolumeHookPolicy.evaluate(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                repeatCount = 0,
                downTime = 3000L,
                originalResult = 0L,
                lockEnabled = false,
                audioMode = AudioManager.MODE_NORMAL,
                tracker = tracker
            )
        )
    }

    @Test
    fun volumeKeyHoldTrackerIsolatesUpAndDownAndSupportsZeroDownTime() {
        val tracker = VolumeKeyHoldTracker()
        tracker.markOwned(KeyEvent.KEYCODE_VOLUME_UP, 0L)
        tracker.markOwned(KeyEvent.KEYCODE_VOLUME_DOWN, 50L)

        assertTrue(tracker.isOwned(KeyEvent.KEYCODE_VOLUME_UP, 0L))
        assertTrue(tracker.isOwned(KeyEvent.KEYCODE_VOLUME_DOWN, 50L))

        assertTrue(tracker.clear(KeyEvent.KEYCODE_VOLUME_UP, 0L))
        assertFalse(tracker.isOwned(KeyEvent.KEYCODE_VOLUME_UP, 0L))
        assertTrue(tracker.isOwned(KeyEvent.KEYCODE_VOLUME_DOWN, 50L))
    }

    @Test
    fun interceptOwnershipSwallowsMatchingRepeatsAndUpAndClearsOnUp() {
        val tracker = InterceptKeyOwnershipTracker()
        tracker.markOwned(
            keyCode = KeyEvent.KEYCODE_DPAD_UP,
            scanCode = 103,
            downTime = 0L,
            owner = InterceptKeyOwnershipTracker.Owner.CURSOR_KEY,
            cursorKeyCode = KeyEvent.KEYCODE_2
        )

        assertTrue(tracker.isOwned(KeyEvent.KEYCODE_DPAD_UP, 103, 0L))

        val repeatMatch = tracker.matchExisting(
            action = KeyEvent.ACTION_DOWN,
            keyCode = KeyEvent.KEYCODE_DPAD_UP,
            scanCode = 103,
            downTime = 0L
        )
        assertEquals(InterceptKeyOwnershipTracker.Owner.CURSOR_KEY, repeatMatch?.owner)
        assertEquals(KeyEvent.KEYCODE_2, repeatMatch?.cursorKeyCode)
        assertTrue(tracker.isOwned(KeyEvent.KEYCODE_DPAD_UP, 103, 0L))

        val upMatch = tracker.matchExisting(
            action = KeyEvent.ACTION_UP,
            keyCode = KeyEvent.KEYCODE_DPAD_UP,
            scanCode = 103,
            downTime = 0L
        )
        assertEquals(InterceptKeyOwnershipTracker.Owner.CURSOR_KEY, upMatch?.owner)
        assertFalse(tracker.isOwned(KeyEvent.KEYCODE_DPAD_UP, 103, 0L))
    }

    @Test
    fun unownedFreshDownClearsStaleEntryAndNeverMatchesUp() {
        val tracker = InterceptKeyOwnershipTracker()
        tracker.markOwned(
            keyCode = KeyEvent.KEYCODE_BACK,
            scanCode = 158,
            downTime = 100L,
            owner = InterceptKeyOwnershipTracker.Owner.BACK
        )

        // Fresh BACK DOWN outside Mochibun Home passes through to OS and clears any stale entry.
        tracker.clearForUnownedFreshDown(KeyEvent.KEYCODE_BACK, 158)
        assertFalse(tracker.isOwned(KeyEvent.KEYCODE_BACK, 158, 100L))
        assertEquals(
            null,
            tracker.matchExisting(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 158, 200L)
        )
    }

    @Test
    fun interceptOwnershipIsolatesScanCodesAndChecksDownTime() {
        val tracker = InterceptKeyOwnershipTracker()
        tracker.markOwned(
            keyCode = KeyEvent.KEYCODE_UNKNOWN,
            scanCode = 62,
            downTime = 500L,
            owner = InterceptKeyOwnershipTracker.Owner.CURSOR_TOGGLE
        )
        tracker.markOwned(
            keyCode = KeyEvent.KEYCODE_UNKNOWN,
            scanCode = 580,
            downTime = 600L,
            owner = InterceptKeyOwnershipTracker.Owner.LSK
        )

        // Mismatched downTime does not match or remove the active press.
        assertEquals(
            null,
            tracker.matchExisting(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_UNKNOWN, 62, 501L)
        )
        assertTrue(tracker.isOwned(KeyEvent.KEYCODE_UNKNOWN, 62, 500L))

        val sideUp = tracker.matchExisting(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_UNKNOWN, 62, 500L)
        assertEquals(InterceptKeyOwnershipTracker.Owner.CURSOR_TOGGLE, sideUp?.owner)
        assertFalse(tracker.isOwned(KeyEvent.KEYCODE_UNKNOWN, 62, 500L))
        assertTrue(tracker.isOwned(KeyEvent.KEYCODE_UNKNOWN, 580, 600L))
    }
}
