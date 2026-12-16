package one.crinklecod.mochibun.service

/**
 * Resolution of a physical `#` ([android.view.KeyEvent.KEYCODE_POUND]) interaction in
 * [MochibunImeService].
 */
internal enum class PoundKeyAction {
    NONE,
    COMMIT_SPACE,
    OPEN_WHEEL
}

/**
 * Pure-Kotlin state machine for a `#` press in [MochibunImeService].
 *
 * Guarantees a strict partition with zero dead zone: every non-canceled `#` press resolves to
 * either [PoundKeyAction.OPEN_WHEEL] (when held past [holdDelayMs] or flagged long-press) or
 * [PoundKeyAction.COMMIT_SPACE] (on release or immediately on rollover onto another key).
 */
internal class PoundKeyTracker(
    private val holdDelayMs: Long
) {
    /** True while a `#` press is physically down and has not yet resolved to space or wheel. */
    var isPending: Boolean = false
        private set

    /** Begins tracking a fresh `#` `ACTION_DOWN` (`repeatCount == 0`). */
    fun onPress() {
        isPending = true
    }

    /**
     * Handles an auto-repeat (`repeatCount > 0`) for `#`.
     *
     * Android's `KeyRepeatTimeout` (400 ms on the AT-M120) matches `POUND_HOLD_MS`, so the first
     * repeat can arrive before the `Handler` timer executes. A repeat that has reached
     * [holdDelayMs] or carries [isLongPress] opens the Kaomoji Wheel immediately; an earlier
     * repeat leaves [isPending] intact so releasing `#` still commits the active word and space.
     */
    fun onRepeat(isLongPress: Boolean, elapsedMs: Long): PoundKeyAction {
        if (!isPending) return PoundKeyAction.NONE
        if (isLongPress || elapsedMs >= holdDelayMs) {
            isPending = false
            return PoundKeyAction.OPEN_WHEEL
        }
        return PoundKeyAction.NONE
    }

    /** Called when the `#` hold timer fires. */
    fun onHoldTimeout(): PoundKeyAction {
        if (!isPending) return PoundKeyAction.NONE
        isPending = false
        return PoundKeyAction.OPEN_WHEEL
    }

    /**
     * Called when another key's fresh `ACTION_DOWN` arrives while `#` is still held down
     * (e.g., fast T9 `#` -> digit rollover). Flushes `#` as a space commit immediately so the
     * incoming key starts on a clean word boundary, and suppresses any subsequent `#` repeat/UP.
     */
    fun onRolloverToOtherKey(): PoundKeyAction {
        if (!isPending) return PoundKeyAction.NONE
        isPending = false
        return PoundKeyAction.COMMIT_SPACE
    }

    /**
     * Handles `#` `ACTION_UP`.
     *
     * Canceled releases (`FLAG_CANCELED`) clear pending state without inserting a stray space.
     * Normal releases commit space only if `#` has not already opened the wheel or flushed on
     * rollover.
     */
    fun onKeyUp(isCanceled: Boolean): PoundKeyAction {
        if (!isPending) return PoundKeyAction.NONE
        isPending = false
        return if (isCanceled) PoundKeyAction.NONE else PoundKeyAction.COMMIT_SPACE
    }

    /** Clears pending state (input finish/restart, wheel dismissal, or direct wheel open). */
    fun reset() {
        isPending = false
    }
}
