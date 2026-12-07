package one.crinklecod.mochibun.core.system

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.ContextCompat
import one.crinklecod.mochibun.core.haptic.HapticManager
import one.crinklecod.mochibun.core.sound.SoundEffect
import one.crinklecod.mochibun.core.sound.SoundEffectManager
import one.crinklecod.mochibun.core.util.MochibunSystemActions
import one.crinklecod.mochibun.data.prefs.MannerModeOption
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.HardwareRemapManager
import one.crinklecod.mochibun.ui.components.mannerModeToastText

/**
 * Shared Keitai Manner Mode (`*` key long-press) controller used both in-process by
 * [one.crinklecod.mochibun.ui.LauncherKeyHandler] and cross-process via
 * [MochibunSystemActions.ACTION_MANNER_MODE_TRIGGER] from `MochibunKeyHook`.
 */
object MannerModeController {

    internal const val DND_ACCESS_TOAST_TEXT =
        "Silent mode needs Do Not Disturb access in Android Settings"

    internal data class Transition(
        val targetMode: Int,
        val missingDndAccess: Boolean = false
    )

    @Volatile
    private var isInitialized = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val triggerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = context ?: return
            if (intent?.action != MochibunSystemActions.ACTION_MANNER_MODE_TRIGGER) return
            if (HardwareRemapManager.isStarCustomRemapped(ctx)) return
            cycleRingerMode(ctx, onHomePill = null)
        }
    }

    fun init(context: Context) {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            val appContext = context.applicationContext ?: context
            val filter = IntentFilter(MochibunSystemActions.ACTION_MANNER_MODE_TRIGGER)
            ContextCompat.registerReceiver(
                appContext,
                triggerReceiver,
                filter,
                MochibunSystemActions.SYSTEM_SERVER_BROADCAST_PERMISSION,
                null,
                ContextCompat.RECEIVER_EXPORTED
            )
            isInitialized = true
        }
    }

    /**
     * Pure state transition for Manner Mode cycling. Returns `null` when Manner Mode is disabled
     * ([MannerModeOption.OFF]).
     */
    internal fun nextRingerMode(
        currentMode: Int,
        option: MannerModeOption,
        hasDndPolicyAccess: Boolean
    ): Transition? = when (option) {
        MannerModeOption.OFF -> null
        MannerModeOption.VIBRATE_ONLY -> {
            val next = if (currentMode == AudioManager.RINGER_MODE_NORMAL) {
                AudioManager.RINGER_MODE_VIBRATE
            } else {
                AudioManager.RINGER_MODE_NORMAL
            }
            Transition(next)
        }
        MannerModeOption.VIBRATE_AND_SILENT -> when (currentMode) {
            AudioManager.RINGER_MODE_NORMAL -> Transition(AudioManager.RINGER_MODE_VIBRATE)
            AudioManager.RINGER_MODE_VIBRATE -> if (hasDndPolicyAccess) {
                Transition(AudioManager.RINGER_MODE_SILENT)
            } else {
                Transition(AudioManager.RINGER_MODE_VIBRATE, missingDndAccess = true)
            }
            else -> Transition(AudioManager.RINGER_MODE_NORMAL)
        }
    }

    /**
     * Cycles the device ringer mode according to [PreferencesManager.getMannerModeOption].
     *
     * @param onHomePill Optional callback invoked on the Home screen to show
     *   [one.crinklecod.mochibun.ui.components.KeitaiMannerModeToastPill]. When `null` (such as
     *   in the App Drawer or when triggered over another app), displays a kawaii `Toast`.
     * @return The resulting `AudioManager.RINGER_MODE_*`, or `null` if Manner Mode is `OFF`.
     */
    fun cycleRingerMode(
        context: Context,
        onHomePill: ((Int) -> Unit)? = null
    ): Int? {
        val option = PreferencesManager.getMannerModeOption(context)
        if (option == MannerModeOption.OFF) return null

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return null
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val hasDndAccess = notificationManager?.isNotificationPolicyAccessGranted == true

        val transition = nextRingerMode(audioManager.ringerMode, option, hasDndAccess)
            ?: return null

        var appliedMode = transition.targetMode
        var missingDndAccess = transition.missingDndAccess

        try {
            audioManager.ringerMode = appliedMode
        } catch (_: SecurityException) {
            appliedMode = AudioManager.RINGER_MODE_VIBRATE
            missingDndAccess = true
            try {
                audioManager.ringerMode = appliedMode
            } catch (_: SecurityException) {
                return null
            }
        }

        if (appliedMode == AudioManager.RINGER_MODE_VIBRATE) {
            HapticManager.vibrateTick(context)
        } else if (appliedMode == AudioManager.RINGER_MODE_NORMAL) {
            SoundEffectManager.play(context, SoundEffect.SELECT)
        }

        if (missingDndAccess) {
            showToast(context, DND_ACCESS_TOAST_TEXT, Toast.LENGTH_LONG)
        } else if (onHomePill != null) {
            onHomePill(appliedMode)
        } else {
            showToast(context, mannerModeToastText(appliedMode), Toast.LENGTH_SHORT)
        }
        return appliedMode
    }

    private fun showToast(context: Context, message: String, duration: Int) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(context, message, duration).show()
        } else {
            mainHandler.post {
                Toast.makeText(context, message, duration).show()
            }
        }
    }
}
