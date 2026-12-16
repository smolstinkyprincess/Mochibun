package one.crinklecod.mochibun

import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import one.crinklecod.mochibun.data.ime.T9DictionaryEngine
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.service.MochibunImeService
import one.crinklecod.mochibun.service.PoundKeyAction
import one.crinklecod.mochibun.service.PoundKeyTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.StringReader

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PoundKeyTrackerTest {

    // ------------------------------------------------------------------ Pure state machine tests

    @Test
    fun shortTapCommitsSpaceAndIgnoresDuplicateRelease() {
        val tracker = PoundKeyTracker(holdDelayMs = 400L)
        assertFalse(tracker.isPending)

        tracker.onPress()
        assertTrue(tracker.isPending)

        assertEquals(PoundKeyAction.COMMIT_SPACE, tracker.onKeyUp(isCanceled = false))
        assertFalse(tracker.isPending)

        // Second release without a press is a no-op
        assertEquals(PoundKeyAction.NONE, tracker.onKeyUp(isCanceled = false))
    }

    @Test
    fun rolloverCommitsSpaceImmediatelyAndSuppressesLateRepeatAndRelease() {
        val tracker = PoundKeyTracker(holdDelayMs = 400L)
        tracker.onPress()

        // Rolling onto another key flushes '#' immediately
        assertEquals(PoundKeyAction.COMMIT_SPACE, tracker.onRolloverToOtherKey())
        assertFalse(tracker.isPending)

        // Late repeat (even past 400ms / long-press) and late UP must not open wheel or double-space
        assertEquals(PoundKeyAction.NONE, tracker.onRepeat(isLongPress = true, elapsedMs = 500L))
        assertEquals(PoundKeyAction.NONE, tracker.onHoldTimeout())
        assertEquals(PoundKeyAction.NONE, tracker.onKeyUp(isCanceled = false))
    }

    @Test
    fun repeatBoundaryHasZeroDeadZoneBetweenShortCommitAndKaomojiHold() {
        // Repeat arriving just before threshold (399 ms) does NOT poison space commit on release
        val beforeThreshold = PoundKeyTracker(holdDelayMs = 400L)
        beforeThreshold.onPress()
        assertEquals(PoundKeyAction.NONE, beforeThreshold.onRepeat(isLongPress = false, elapsedMs = 399L))
        assertTrue(beforeThreshold.isPending)
        assertEquals(PoundKeyAction.COMMIT_SPACE, beforeThreshold.onKeyUp(isCanceled = false))

        // Repeat at exact threshold (400 ms, matching AT-M120 KeyRepeatTimeout) opens wheel immediately
        val atThreshold = PoundKeyTracker(holdDelayMs = 400L)
        atThreshold.onPress()
        assertEquals(PoundKeyAction.OPEN_WHEEL, atThreshold.onRepeat(isLongPress = false, elapsedMs = 400L))
        assertFalse(atThreshold.isPending)
        // Timer firing afterward and key release both stay no-ops
        assertEquals(PoundKeyAction.NONE, atThreshold.onHoldTimeout())
        assertEquals(PoundKeyAction.NONE, atThreshold.onKeyUp(isCanceled = false))

        // Explicit isLongPress flag opens wheel regardless of elapsedMs
        val longPressFlag = PoundKeyTracker(holdDelayMs = 400L)
        longPressFlag.onPress()
        assertEquals(PoundKeyAction.OPEN_WHEEL, longPressFlag.onRepeat(isLongPress = true, elapsedMs = 200L))
        assertFalse(longPressFlag.isPending)
        assertEquals(PoundKeyAction.NONE, longPressFlag.onKeyUp(isCanceled = false))
    }

    @Test
    fun holdTimeoutOpensWheelAndSuppressesReleaseSpace() {
        val tracker = PoundKeyTracker(holdDelayMs = 400L)
        tracker.onPress()

        assertEquals(PoundKeyAction.OPEN_WHEEL, tracker.onHoldTimeout())
        assertFalse(tracker.isPending)
        assertEquals(PoundKeyAction.NONE, tracker.onKeyUp(isCanceled = false))
    }

    @Test
    fun canceledKeyUpResetsPendingWithoutInsertingSpace() {
        val tracker = PoundKeyTracker(holdDelayMs = 400L)
        tracker.onPress()
        assertTrue(tracker.isPending)

        assertEquals(PoundKeyAction.NONE, tracker.onKeyUp(isCanceled = true))
        assertFalse(tracker.isPending)

        // Subsequent normal press works normally
        tracker.onPress()
        assertEquals(PoundKeyAction.COMMIT_SPACE, tracker.onKeyUp(isCanceled = false))
    }

    @Test
    fun resetClearsPendingStateForWheelDismissOrInputFinish() {
        val tracker = PoundKeyTracker(holdDelayMs = 400L)
        tracker.onPress()
        tracker.reset()
        assertFalse(tracker.isPending)
        assertEquals(PoundKeyAction.NONE, tracker.onHoldTimeout())
        assertEquals(PoundKeyAction.NONE, tracker.onKeyUp(isCanceled = false))
    }

    // ------------------------------------------------------------------ End-to-end IME T9 tests

    private class ImeHarness {
        val context = RuntimeEnvironment.getApplication()
        val editText = EditText(context)
        val inputConnection = object : BaseInputConnection(editText, true) {
            override fun getEditable() = editText.editableText
        }
        val editorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            packageName = "com.example.chat"
        }
        val service: MochibunImeService

        init {
            PreferencesManager.setImePredictiveT9Enabled(context, true)
            PreferencesManager.setImeLastMode(context, PreferencesManager.IME_LAST_MODE_T9)
            PreferencesManager.setImeHoldVibrationEnabled(context, false)

            service = Robolectric.buildService(MochibunImeService::class.java).create().get()
            // Populate shared T9 dictionary deterministically on-thread for fast unit tests
            val engineField = service.javaClass.declaredMethods.first { it.name == "getDictionaryEngine" }
            engineField.isAccessible = true
            val engine = engineField.invoke(service) as T9DictionaryEngine
            val tsv = "43556\thello\t1000\n4355\thell\t900\n96753\tworld\t1000\n96\two\t500\n"
            engine.loadFromReader(T9DictionaryEngine.BUILT_IN_EN_ID, StringReader(tsv))

            // Bind InputConnection + EditorInfo through the standard InputMethod interface
            @Suppress("DEPRECATION")
            service.onCreateInputMethodInterface().startInput(inputConnection, editorInfo)
            val dictField = service.javaClass.getDeclaredField("requestedDictId")
            dictField.isAccessible = true
            dictField.set(service, T9DictionaryEngine.BUILT_IN_EN_ID)
            // Start in T9 mode (ensureDictionaryLoadedForPredictiveMode sees engine.ready + matching dictId)
            service.onStartInputView(editorInfo, false)
        }

        val text: String
            get() = editText.text.toString()

        val predictiveDigits: String
            get() {
                val field = service.javaClass.getDeclaredField("predictiveInput")
                field.isAccessible = true
                val input = field.get(service)
                val digitsGetter = input.javaClass.getMethod("getDigits")
                return digitsGetter.invoke(input) as String
            }

        val isWheelOpen: Boolean
            get() {
                val method = service.javaClass.getDeclaredMethod("getKaomojiWheelState")
                method.isAccessible = true
                return method.invoke(service) != null
            }

        fun down(keyCode: Int, downTime: Long = 100L, eventTime: Long = downTime, repeat: Int = 0, flags: Int = 0) {
            service.onKeyDown(keyCode, KeyEvent(downTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, repeat, 0, 0, 0, flags))
        }

        fun up(keyCode: Int, downTime: Long = 100L, eventTime: Long = downTime + 40L, flags: Int = 0) {
            service.onKeyUp(keyCode, KeyEvent(downTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0, 0, 0, 0, flags))
        }

        fun tap(keyCode: Int, t: Long = 100L) {
            down(keyCode, downTime = t, eventTime = t)
            up(keyCode, downTime = t, eventTime = t + 30L)
        }

        fun typeT9Digits(vararg keyCodes: Int) {
            for (kc in keyCodes) tap(kc)
        }
    }

    @Test
    fun t9PoundShortTapCommitsWordAndSpace() {
        val ime = ImeHarness()
        ime.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6
        )
        assertEquals("43556", ime.predictiveDigits)
        assertEquals("hello", ime.text)

        ime.tap(KeyEvent.KEYCODE_POUND)
        assertEquals("", ime.predictiveDigits)
        assertEquals("hello ", ime.text)
    }

    @Test
    fun t9PoundToDigitRolloverCommitsWordAndStartsFreshWordRegardlessOfUpOrder() {
        // Order A: '#' DOWN -> '9' DOWN -> '9' UP -> '#' UP
        val imeA = ImeHarness()
        imeA.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6
        )
        imeA.down(KeyEvent.KEYCODE_POUND, downTime = 200L)
        imeA.down(KeyEvent.KEYCODE_9, downTime = 230L)
        // Word 1 + space already flushed before '9' resolves!
        assertEquals("hello ", imeA.text)
        assertEquals("", imeA.predictiveDigits)

        imeA.up(KeyEvent.KEYCODE_9, downTime = 230L, eventTime = 260L)
        assertEquals("9", imeA.predictiveDigits)
        imeA.up(KeyEvent.KEYCODE_POUND, downTime = 200L, eventTime = 280L)
        // Late '#' UP must NOT double-space or touch word 2
        assertEquals("9", imeA.predictiveDigits)

        imeA.typeT9Digits(
            KeyEvent.KEYCODE_6,
            KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_3
        )
        assertEquals("96753", imeA.predictiveDigits)
        assertEquals("hello world", imeA.text)

        // Order B: '#' DOWN -> '9' DOWN -> '6' DOWN (multi-digit rollover before '#' UP)
        val imeB = ImeHarness()
        imeB.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6
        )
        imeB.down(KeyEvent.KEYCODE_POUND, downTime = 200L)
        imeB.down(KeyEvent.KEYCODE_9, downTime = 220L)
        imeB.down(KeyEvent.KEYCODE_6, downTime = 250L)
        imeB.up(KeyEvent.KEYCODE_POUND, downTime = 200L, eventTime = 270L)
        imeB.up(KeyEvent.KEYCODE_9, downTime = 220L, eventTime = 280L)
        imeB.up(KeyEvent.KEYCODE_6, downTime = 250L, eventTime = 290L)

        assertEquals("96", imeB.predictiveDigits)
        assertEquals("hello wo", imeB.text)
    }

    @Test
    fun t9DigitToPoundRolloverIncludesFinalDigitBeforePoundCommits() {
        // Order A: '6' DOWN -> '#' DOWN -> '6' UP -> '#' UP
        val imeA = ImeHarness()
        imeA.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5
        )
        imeA.down(KeyEvent.KEYCODE_6, downTime = 100L)
        imeA.down(KeyEvent.KEYCODE_POUND, downTime = 120L)
        // Final digit '6' must already be pushed into predictiveInput before '#' commits
        assertEquals("43556", imeA.predictiveDigits)
        imeA.up(KeyEvent.KEYCODE_6, downTime = 100L, eventTime = 140L)
        imeA.up(KeyEvent.KEYCODE_POUND, downTime = 120L, eventTime = 160L)
        assertEquals("", imeA.predictiveDigits)
        assertEquals("hello ", imeA.text)

        // Order B: '6' DOWN -> '#' DOWN -> '#' UP -> '6' UP (pound releases before final digit)
        val imeB = ImeHarness()
        imeB.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5
        )
        imeB.down(KeyEvent.KEYCODE_6, downTime = 100L)
        imeB.down(KeyEvent.KEYCODE_POUND, downTime = 120L)
        imeB.up(KeyEvent.KEYCODE_POUND, downTime = 120L, eventTime = 140L)
        imeB.up(KeyEvent.KEYCODE_6, downTime = 100L, eventTime = 160L)
        assertEquals("", imeB.predictiveDigits)
        assertEquals("hello ", imeB.text)

        // Order C: Triple rollover ('6' DOWN -> '#' DOWN -> '9' DOWN before any UP)
        val imeC = ImeHarness()
        imeC.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5
        )
        imeC.down(KeyEvent.KEYCODE_6, downTime = 100L)
        imeC.down(KeyEvent.KEYCODE_POUND, downTime = 120L)
        imeC.down(KeyEvent.KEYCODE_9, downTime = 140L)
        imeC.up(KeyEvent.KEYCODE_6, downTime = 100L, eventTime = 160L)
        imeC.up(KeyEvent.KEYCODE_POUND, downTime = 120L, eventTime = 170L)
        imeC.up(KeyEvent.KEYCODE_9, downTime = 140L, eventTime = 180L)
        assertEquals("9", imeC.predictiveDigits)
        assertTrue(imeC.text.startsWith("hello "))
    }

    @Test
    fun t9PoundRepeatAt400msOpensWheelWithoutDeadZoneAndPreThresholdStillCommitsSpace() {
        // Repeat before 400 ms followed by release still commits word + space
        val imeShort = ImeHarness()
        imeShort.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6
        )
        imeShort.down(KeyEvent.KEYCODE_POUND, downTime = 100L, eventTime = 100L)
        imeShort.down(KeyEvent.KEYCODE_POUND, downTime = 100L, eventTime = 450L, repeat = 1)
        // Wait: 450 - 100 = 350 ms < 400 ms -> wheel stays closed
        assertFalse(imeShort.isWheelOpen)
        imeShort.up(KeyEvent.KEYCODE_POUND, downTime = 100L, eventTime = 460L)
        assertEquals("hello ", imeShort.text)
        assertFalse(imeShort.isWheelOpen)

        // Repeat at exactly 400 ms opens Kaomoji Wheel immediately and release does NOT insert space
        val imeHold = ImeHarness()
        imeHold.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6
        )
        imeHold.down(KeyEvent.KEYCODE_POUND, downTime = 100L, eventTime = 100L)
        imeHold.down(KeyEvent.KEYCODE_POUND, downTime = 100L, eventTime = 500L, repeat = 1)
        assertTrue(imeHold.isWheelOpen)
        imeHold.up(KeyEvent.KEYCODE_POUND, downTime = 100L, eventTime = 510L)
        assertEquals("hello", imeHold.text)
    }

    @Test
    fun t9CanceledPoundKeyUpDoesNotInsertStraySpace() {
        val ime = ImeHarness()
        ime.typeT9Digits(
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6
        )
        ime.down(KeyEvent.KEYCODE_POUND, downTime = 100L, eventTime = 100L)
        ime.up(
            KeyEvent.KEYCODE_POUND,
            downTime = 100L,
            eventTime = 150L,
            flags = KeyEvent.FLAG_CANCELED
        )
        // Active word remains uncommitted and no stray space was inserted
        assertEquals("43556", ime.predictiveDigits)
        assertEquals("hello", ime.text)
        // Pending timer was cancelled too, so advancing the looper must not open the wheel
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
        assertFalse(ime.isWheelOpen)
    }
}
