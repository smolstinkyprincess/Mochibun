package one.crinklecod.mochibun.ui.components

import one.crinklecod.mochibun.pet.PetMood

/**
 * System events that can trigger an automatic Home speech bubble on Mochibunny using her
 * existing [PetMood] speech pools and [MascotAnimSlot] animations.
 */
enum class MascotSystemEvent(
    val mood: PetMood,
    val slot: MascotAnimSlot
) {
    CHARGER_PLUGGED_IN(PetMood.HAPPY, MascotAnimSlot.HAPPY),
    LOW_BATTERY(PetMood.SLEEPY, MascotAnimSlot.TALK),
    MUSIC_STARTED(PetMood.HAPPY, MascotAnimSlot.HAPPY),
    LID_WAKE(PetMood.CONTENT, MascotAnimSlot.TALK),
    MANNER_MODE_ON(PetMood.CONTENT, MascotAnimSlot.TALK),
    INCOMING_NOTIFICATION(PetMood.HAPPY, MascotAnimSlot.TALK),
}

enum class MascotRingerMode {
    NORMAL,
    VIBRATE,
    SILENT,
}

object MascotEventTuning {
    const val PER_EVENT_COOLDOWN_MS = 45_000L
    const val GLOBAL_MIN_GAP_MS = 8_000L
    const val LOW_BATTERY_TRIGGER_BELOW_PCT = 20
    const val LOW_BATTERY_RESET_ABOVE_PCT = 25
    const val LID_WAKE_MIN_OFF_MS = 120_000L
    const val WAKE_SETTLE_WINDOW_MS = 4_000L
}

/**
 * Pure-Kotlin state machine governing edge detection, low-battery hysteresis, lid-wake settle
 * gating, active-interaction protection, and per-event / global cooldowns for [MascotSystemEvent]s.
 *
 * Missed events while Home is hidden are never queued or replayed.
 */
class MascotEventCoordinator(
    private val perEventCooldownMs: Long = MascotEventTuning.PER_EVENT_COOLDOWN_MS,
    private val globalMinGapMs: Long = MascotEventTuning.GLOBAL_MIN_GAP_MS,
    private val reactionDurationMs: Long = SPEECH_BUBBLE_MS,
    private val wakeSettleWindowMs: Long = MascotEventTuning.WAKE_SETTLE_WINDOW_MS,
) {
    private val lastEventFiredAtMs = LongArray(MascotSystemEvent.entries.size) { Long.MIN_VALUE }
    private var lastAnyEventFiredAtMs: Long = Long.MIN_VALUE
    private var manualReactionUntilMs: Long = Long.MIN_VALUE

    private var lastIsCharging: Boolean? = null
    private var lowBatteryArmed: Boolean = true
    private var lastIsPlaying: Boolean? = null
    private var lastRingerMode: MascotRingerMode? = null
    private var lastNotificationSeq: Long? = null
    private var lastOpenAwakeSeq: Int? = null
    private var suppressedOpenAwakeSeq: Int = -1
    private var pendingWakeExpiresAtMs: Long? = null

    val hasSeenOpenAwakeSequence: Boolean
        get() = lastOpenAwakeSeq != null

    /** Suppresses automatic system events while a manual pill or treat reaction is showing. */
    fun onManualReactionStarted(nowMs: Long, durationMs: Long = reactionDurationMs) {
        manualReactionUntilMs = maxOf(manualReactionUntilMs, nowMs + durationMs)
    }

    /** Suppresses any wake greeting for [openAwakeSeq] (e.g. when LidOpenAction opens another app). */
    fun suppressOpenAwakeSeq(openAwakeSeq: Int) {
        suppressedOpenAwakeSeq = maxOf(suppressedOpenAwakeSeq, openAwakeSeq)
        pendingWakeExpiresAtMs = null
    }

    fun onBatteryUpdate(
        batteryPct: Int,
        isCharging: Boolean,
        isBaseline: Boolean = false,
        nowMs: Long,
        isHomeReady: Boolean,
        isPetPillOpen: Boolean,
    ): MascotSystemEvent? {
        val prevCharging = lastIsCharging
        lastIsCharging = isCharging

        if (isCharging) {
            lowBatteryArmed = true
            val pluggedIn = !isBaseline && prevCharging == false
            return if (pluggedIn) {
                tryEmit(MascotSystemEvent.CHARGER_PLUGGED_IN, nowMs, isHomeReady, isPetPillOpen)
            } else {
                null
            }
        }

        if (batteryPct !in 0..100) return null

        if (batteryPct > MascotEventTuning.LOW_BATTERY_RESET_ABOVE_PCT) {
            lowBatteryArmed = true
            return null
        }

        if (batteryPct < MascotEventTuning.LOW_BATTERY_TRIGGER_BELOW_PCT) {
            if (isBaseline) {
                lowBatteryArmed = false
                return null
            }
            if (lowBatteryArmed) {
                lowBatteryArmed = false
                return tryEmit(MascotSystemEvent.LOW_BATTERY, nowMs, isHomeReady, isPetPillOpen)
            }
        }
        return null
    }

    fun onMediaPlayingChanged(
        isPlaying: Boolean,
        isBaseline: Boolean = false,
        nowMs: Long,
        isHomeReady: Boolean,
        isPetPillOpen: Boolean,
    ): MascotSystemEvent? {
        val prev = lastIsPlaying
        lastIsPlaying = isPlaying
        if (isBaseline || prev != false || !isPlaying) return null
        return tryEmit(MascotSystemEvent.MUSIC_STARTED, nowMs, isHomeReady, isPetPillOpen)
    }

    fun onRingerModeChanged(
        mode: MascotRingerMode,
        isBaseline: Boolean = false,
        nowMs: Long,
        isHomeReady: Boolean,
        isPetPillOpen: Boolean,
    ): MascotSystemEvent? {
        val prev = lastRingerMode
        lastRingerMode = mode
        if (isBaseline || prev == null || prev == mode) return null
        if (mode != MascotRingerMode.SILENT && mode != MascotRingerMode.VIBRATE) return null
        return tryEmit(MascotSystemEvent.MANNER_MODE_ON, nowMs, isHomeReady, isPetPillOpen)
    }

    fun onIncomingNotificationSequence(
        sequence: Long,
        isBaseline: Boolean = false,
        nowMs: Long,
        isHomeReady: Boolean,
        isPetPillOpen: Boolean,
    ): MascotSystemEvent? {
        val prev = lastNotificationSeq
        lastNotificationSeq = sequence
        if (isBaseline || prev == null || sequence <= prev) return null
        return tryEmit(MascotSystemEvent.INCOMING_NOTIFICATION, nowMs, isHomeReady, isPetPillOpen)
    }

    fun onOpenAwakeSequence(
        openAwakeSeq: Int,
        awayDurationMs: Long,
        wakeElapsedMs: Long,
        isBaseline: Boolean = false,
    ) {
        val prev = lastOpenAwakeSeq
        lastOpenAwakeSeq = openAwakeSeq
        if (isBaseline || prev == null || openAwakeSeq <= prev || openAwakeSeq <= suppressedOpenAwakeSeq) {
            pendingWakeExpiresAtMs = null
            return
        }
        pendingWakeExpiresAtMs = if (awayDurationMs >= MascotEventTuning.LID_WAKE_MIN_OFF_MS) {
            wakeElapsedMs + wakeSettleWindowMs
        } else {
            null
        }
    }

    fun onWakeSettled(
        nowMs: Long,
        isActivityResumed: Boolean,
        isKeyguardLocked: Boolean,
        hasPendingLidOpenAction: Boolean,
        userReturnedViaHome: Boolean,
        isHomeVisible: Boolean,
        isPetPillOpen: Boolean,
    ): MascotSystemEvent? {
        val expiresAt = pendingWakeExpiresAtMs ?: return null
        if (nowMs > expiresAt) {
            pendingWakeExpiresAtMs = null
            return null
        }
        if (!isActivityResumed || isKeyguardLocked || hasPendingLidOpenAction) {
            return null
        }
        pendingWakeExpiresAtMs = null
        if (userReturnedViaHome) {
            return null
        }
        return tryEmit(
            event = MascotSystemEvent.LID_WAKE,
            nowMs = nowMs,
            isHomeReady = isHomeVisible,
            isPetPillOpen = isPetPillOpen,
        )
    }

    private fun tryEmit(
        event: MascotSystemEvent,
        nowMs: Long,
        isHomeReady: Boolean,
        isPetPillOpen: Boolean,
    ): MascotSystemEvent? {
        if (!isHomeReady || isPetPillOpen) return null
        if (nowMs < manualReactionUntilMs) return null
        if (lastAnyEventFiredAtMs != Long.MIN_VALUE && nowMs - lastAnyEventFiredAtMs < globalMinGapMs) {
            return null
        }
        val lastForEvent = lastEventFiredAtMs[event.ordinal]
        if (lastForEvent != Long.MIN_VALUE && nowMs - lastForEvent < perEventCooldownMs) {
            return null
        }
        lastAnyEventFiredAtMs = nowMs
        lastEventFiredAtMs[event.ordinal] = nowMs
        return event
    }
}
