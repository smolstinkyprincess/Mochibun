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
}
