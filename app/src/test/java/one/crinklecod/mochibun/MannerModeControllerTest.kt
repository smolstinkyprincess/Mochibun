package one.crinklecod.mochibun

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import one.crinklecod.mochibun.core.haptic.HapticManager
import one.crinklecod.mochibun.core.system.MannerModeController
import one.crinklecod.mochibun.core.util.MochibunSystemActions
import one.crinklecod.mochibun.data.model.ActionType
import one.crinklecod.mochibun.data.model.ButtonActionConfig
import one.crinklecod.mochibun.data.model.PhysicalKey
import one.crinklecod.mochibun.data.prefs.MannerModeOption
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.BackupRestoreManager
import one.crinklecod.mochibun.data.repository.HardwareRemapManager
import one.crinklecod.mochibun.ui.components.mannerModeToastText
import one.crinklecod.mochibun.xposed.StarMannerHoldTracker
import org.json.JSONObject
import org.junit.After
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
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class MannerModeControllerTest {

    private lateinit var app: Application
    private lateinit var context: Context
    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        context = app
        PreferencesManager.init(context)
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_ONLY)
        HardwareRemapManager.saveButtonActionConfig(context, PhysicalKey.STAR, ButtonActionConfig())
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        Shadows.shadowOf(notificationManager).setNotificationPolicyAccessGranted(false)
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        HardwareRemapManager.saveButtonActionConfig(context, PhysicalKey.STAR, ButtonActionConfig())
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_ONLY)
    }

    @Test
    fun mannerModeOption_defaultsToVibrateOnly_cyclesAndMirrorsToSettingsGlobal() {
        PreferencesManager.getPrefs(context).edit().remove(PreferencesManager.KEY_MANNER_MODE_OPTION).commit()
        assertEquals(MannerModeOption.VIBRATE_ONLY, PreferencesManager.getMannerModeOption(context))

        assertEquals(MannerModeOption.VIBRATE_AND_SILENT, MannerModeOption.VIBRATE_ONLY.next())
        assertEquals(MannerModeOption.OFF, MannerModeOption.VIBRATE_AND_SILENT.next())
        assertEquals(MannerModeOption.VIBRATE_ONLY, MannerModeOption.OFF.next())
        assertEquals(MannerModeOption.VIBRATE_ONLY, MannerModeOption.VIBRATE_AND_SILENT.previous())

        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_AND_SILENT)
        assertEquals(
            MannerModeOption.VIBRATE_AND_SILENT.globalValue,
            Settings.Global.getInt(
                context.contentResolver,
                PreferencesManager.GLOBAL_MANNER_MODE_OPTION,
                -1
            )
        )

        PreferencesManager.setMannerModeOption(context, MannerModeOption.OFF)
        assertEquals(
            MannerModeOption.OFF.globalValue,
            Settings.Global.getInt(
                context.contentResolver,
                PreferencesManager.GLOBAL_MANNER_MODE_OPTION,
                -1
            )
        )
    }

    @Test
    fun mannerModeOption_backupValidationAndRoundTrip() {
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_AND_SILENT)
        val exportedStr = BackupRestoreManager.createBackupJson(context)
        val exported = JSONObject(exportedStr)
        assertEquals(
            MannerModeOption.VIBRATE_AND_SILENT.id,
            exported.getJSONObject("behavior").getString("manner_mode_option")
        )

        PreferencesManager.setMannerModeOption(context, MannerModeOption.OFF)
        assertTrue(BackupRestoreManager.restoreBackupJson(context, exportedStr).isSuccess)
        assertEquals(MannerModeOption.VIBRATE_AND_SILENT, PreferencesManager.getMannerModeOption(context))

        // Legacy backup without manner_mode_option defaults to VIBRATE_ONLY
        val legacy = JSONObject(exportedStr)
        legacy.getJSONObject("behavior").remove("manner_mode_option")
        assertTrue(BackupRestoreManager.restoreBackupJson(context, legacy.toString()).isSuccess)
        assertEquals(MannerModeOption.VIBRATE_ONLY, PreferencesManager.getMannerModeOption(context))

        // Invalid manner_mode_option fails validation
        val invalid = JSONObject(exportedStr)
        invalid.getJSONObject("behavior").put("manner_mode_option", "bogus_mode")
        assertTrue(BackupRestoreManager.restoreBackupJson(context, invalid.toString()).isFailure)
    }

    @Test
    fun nextRingerMode_pureTransitionsRespectOptionAndDndAccess() {
        assertNull(
            MannerModeController.nextRingerMode(
                AudioManager.RINGER_MODE_NORMAL,
                MannerModeOption.OFF,
                hasDndPolicyAccess = true
            )
        )

        assertEquals(
            MannerModeController.Transition(AudioManager.RINGER_MODE_VIBRATE),
            MannerModeController.nextRingerMode(
                AudioManager.RINGER_MODE_NORMAL,
                MannerModeOption.VIBRATE_ONLY,
                hasDndPolicyAccess = false
            )
        )
        assertEquals(
            MannerModeController.Transition(AudioManager.RINGER_MODE_NORMAL),
            MannerModeController.nextRingerMode(
                AudioManager.RINGER_MODE_VIBRATE,
                MannerModeOption.VIBRATE_ONLY,
                hasDndPolicyAccess = false
            )
        )

        assertEquals(
            MannerModeController.Transition(AudioManager.RINGER_MODE_SILENT),
            MannerModeController.nextRingerMode(
                AudioManager.RINGER_MODE_VIBRATE,
                MannerModeOption.VIBRATE_AND_SILENT,
                hasDndPolicyAccess = true
            )
        )
        assertEquals(
            MannerModeController.Transition(AudioManager.RINGER_MODE_VIBRATE, missingDndAccess = true),
            MannerModeController.nextRingerMode(
                AudioManager.RINGER_MODE_VIBRATE,
                MannerModeOption.VIBRATE_AND_SILENT,
                hasDndPolicyAccess = false
            )
        )
    }

    @Test
    fun cycleRingerMode_vibrateOnlyTogglesNormalAndVibrateWithFeedback() {
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_ONLY)
        val homePills = mutableListOf<Int>()

        val first = MannerModeController.cycleRingerMode(context, onHomePill = { homePills += it })
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, first)
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, audioManager.ringerMode)
        assertEquals(listOf(AudioManager.RINGER_MODE_VIBRATE), homePills)

        val vibrator = HapticManager.resolveVibrator(context)
        if (vibrator != null && vibrator.hasVibrator()) {
            assertTrue(Shadows.shadowOf(vibrator).isVibrating)
        }

        // Without onHomePill (e.g. App Drawer / over another app), falls back to Toast
        val second = MannerModeController.cycleRingerMode(context, onHomePill = null)
        assertEquals(AudioManager.RINGER_MODE_NORMAL, second)
        assertEquals(AudioManager.RINGER_MODE_NORMAL, audioManager.ringerMode)
        assertEquals(mannerModeToastText(AudioManager.RINGER_MODE_NORMAL), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun cycleRingerMode_silentWithoutDndAccessFallsBackAndShowsGuidanceToast() {
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_AND_SILENT)
        audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        Shadows.shadowOf(notificationManager).setNotificationPolicyAccessGranted(false)
        val homePills = mutableListOf<Int>()

        val result = MannerModeController.cycleRingerMode(context, onHomePill = { homePills += it })
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, result)
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, audioManager.ringerMode)
        assertTrue(homePills.isEmpty())
        assertEquals(MannerModeController.DND_ACCESS_TOAST_TEXT, ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun cycleRingerMode_silentWithDndAccessCyclesAllThreeStates() {
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_AND_SILENT)
        Shadows.shadowOf(notificationManager).setNotificationPolicyAccessGranted(true)
        val homePills = mutableListOf<Int>()

        MannerModeController.cycleRingerMode(context, onHomePill = { homePills += it })
        MannerModeController.cycleRingerMode(context, onHomePill = { homePills += it })
        MannerModeController.cycleRingerMode(context, onHomePill = { homePills += it })

        assertEquals(
            listOf(
                AudioManager.RINGER_MODE_VIBRATE,
                AudioManager.RINGER_MODE_SILENT,
                AudioManager.RINGER_MODE_NORMAL
            ),
            homePills
        )
        assertEquals(AudioManager.RINGER_MODE_NORMAL, audioManager.ringerMode)
    }

    @Test
    fun cycleRingerMode_offIsNoOp() {
        PreferencesManager.setMannerModeOption(context, MannerModeOption.OFF)
        val homePills = mutableListOf<Int>()
        assertNull(MannerModeController.cycleRingerMode(context, onHomePill = { homePills += it }))
        assertEquals(AudioManager.RINGER_MODE_NORMAL, audioManager.ringerMode)
        assertTrue(homePills.isEmpty())
        assertNull(ShadowToast.getLatestToast())
    }

    @Test
    fun broadcastReceiver_triggersMannerModeUnlessStarCustomRemapped() {
        Shadows.shadowOf(app).grantPermissions(MochibunSystemActions.SYSTEM_SERVER_BROADCAST_PERMISSION)
        MannerModeController.init(context)
        PreferencesManager.setMannerModeOption(context, MannerModeOption.VIBRATE_ONLY)

        context.sendBroadcast(Intent(MochibunSystemActions.ACTION_MANNER_MODE_TRIGGER).setPackage(context.packageName))
        ShadowLooper.idleMainLooper()
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, audioManager.ringerMode)

        // Custom remap on `*` suppresses system-wide Manner Mode broadcast too
        HardwareRemapManager.saveButtonActionConfig(
            context,
            PhysicalKey.STAR,
            ButtonActionConfig(longPressAction = ActionType.ToggleFlashlight)
        )
        assertTrue(HardwareRemapManager.isStarCustomRemapped(context))
        assertEquals(
            1,
            Settings.Global.getInt(context.contentResolver, PreferencesManager.GLOBAL_STAR_CUSTOM_REMAPPED, 0)
        )

        context.sendBroadcast(Intent(MochibunSystemActions.ACTION_MANNER_MODE_TRIGGER).setPackage(context.packageName))
        ShadowLooper.idleMainLooper()
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, audioManager.ringerMode)
    }

    @Test
    fun starMannerHoldTracker_distinguishesShortTapHoldAndConcurrentRelease() {
        val tracker = StarMannerHoldTracker()

        // Short tap: never marked triggered, finishPress returns false (pass ACTION_UP through)
        tracker.startPress(100L)
        assertFalse(tracker.isTriggered(100L))
        assertFalse(tracker.finishPress(100L))
        assertFalse(tracker.markTriggeredIfActive(100L))

        // Hold >= 450 ms: markTriggeredIfActive fires once, repeats & UP are swallowed
        tracker.startPress(200L)
        assertTrue(tracker.markTriggeredIfActive(200L))
        assertFalse(tracker.markTriggeredIfActive(200L))
        assertTrue(tracker.isTriggered(200L))
        assertFalse(tracker.isTriggered(999L))
        assertTrue(tracker.finishPress(200L))
        assertFalse(tracker.isTriggered(200L))
        assertFalse(tracker.finishPress(200L))

        // Reset cancels active hold cleanly
        tracker.startPress(300L)
        tracker.reset()
        assertFalse(tracker.markTriggeredIfActive(300L))
    }
}
