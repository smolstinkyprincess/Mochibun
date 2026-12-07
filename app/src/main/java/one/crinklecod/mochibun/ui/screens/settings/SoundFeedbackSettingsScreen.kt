package one.crinklecod.mochibun.ui.screens.settings

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import one.crinklecod.mochibun.core.sound.SoundEffect
import one.crinklecod.mochibun.core.sound.SoundEffectManager
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.ui.components.getDigitFromKeyCode
import one.crinklecod.mochibun.ui.dialogs.isCenterActivateKey
import one.crinklecod.mochibun.ui.dialogs.requestFocusSafely

internal val SOUND_FEEDBACK_ROW_IDS = listOf(
    "audio_stream",
    "sound_volume",
    "media_volume_lock",
    "manner_mode",
    "sound_profile",
    "lid_snap_sound"
)

@Composable
internal fun SoundFeedbackSettingsScreen(
    onBack: () -> Unit,
    initialFocusedIndex: Int = 0,
    onFocusedIndexChange: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    var focusedIndex by rememberSettingsFocusIndex(initialFocusedIndex, onFocusedIndexChange)
    var sawCenterDown by remember { mutableStateOf(false) }

    val audioStream by PreferencesManager.launcherAudioStream.collectAsState()
    val soundVolume by PreferencesManager.launcherSoundVolume.collectAsState()
    val keypadSoundMode by PreferencesManager.keypadSoundMode.collectAsState()
    val mediaVolumeLock by PreferencesManager.isMediaVolumeLockEnabled.collectAsState()
    val mannerModeOption by PreferencesManager.mannerModeOption.collectAsState()
    val lidSnapSound by PreferencesManager.isLidCloseSnapSoundEnabled.collectAsState()
    // Non-null while a .mochibundle sound pack is installed (refreshed off-thread by preloadAllThemes)
    val bundleSoundPackName by SoundEffectManager.bundleSoundPackName.collectAsState()
    val totalItems = SOUND_FEEDBACK_ROW_IDS.size

    LaunchedEffect(Unit) {
        SoundEffectManager.preloadAllThemes(context)
    }

    fun stepIndex(direction: Int) {
        focusedIndex = (focusedIndex + direction + totalItems) % totalItems
        SoundEffectManager.play(context, SoundEffect.NAV)
    }

    fun changeAudioStream() {
        val next = if (audioStream == PreferencesManager.AUDIO_STREAM_MEDIA) {
            PreferencesManager.AUDIO_STREAM_NOTIFICATION
        } else {
            PreferencesManager.AUDIO_STREAM_MEDIA
        }
        PreferencesManager.setLauncherAudioStream(context, next)
    }

    // Cycles every SoundEffectManager theme (incl. Muted, plus "Custom Bundle" while a bundle sound
    // pack is installed). Reads the pref directly rather than the collected state, which lags a
    // frame and made quick repeated presses land on the same theme.
    fun changeSoundProfile(direction: Int) {
        val current = PreferencesManager.getKeypadSoundMode(context)
        val includeBundle = SoundEffectManager.bundleSoundPackName.value != null
        PreferencesManager.setKeypadSoundMode(
            context,
            SoundEffectManager.nextThemeId(current, direction, includeBundle)
        )
        // Live preview with the newly selected profile (silent for Muted)
        SoundEffectManager.play(context, SoundEffect.CLICK)
    }

    fun setMediaVolumeLock(enabled: Boolean) {
        PreferencesManager.setMediaVolumeLockEnabled(context, enabled)
    }

    fun stepMannerMode(direction: Int) {
        val current = PreferencesManager.getMannerModeOption(context)
        val next = if (direction >= 0) current.next() else current.previous()
        PreferencesManager.setMannerModeOption(context, next)
    }

    fun setLidSnapSound(enabled: Boolean) {
        PreferencesManager.setLidCloseSnapSoundEnabled(context, enabled)
        if (enabled) SoundEffectManager.playSnap(context)
    }

    fun adjustSetting(index: Int, direction: Int): Boolean {
        when (index) {
            0 -> changeAudioStream()
            1 -> PreferencesManager.setLauncherSoundVolume(
                context,
                (soundVolume + direction * 10).coerceIn(0, 100)
            )
            3 -> stepMannerMode(direction)
            4 -> changeSoundProfile(direction)
            else -> return false
        }
        if (index != 4) SoundEffectManager.play(context, SoundEffect.NAV)
        return true
    }

    fun activate(index: Int) {
        when (index) {
            0 -> changeAudioStream()
            1 -> PreferencesManager.setLauncherSoundVolume(
                context,
                if (soundVolume >= 100) 0 else soundVolume + 10
            )
            2 -> setMediaVolumeLock(!mediaVolumeLock)
            3 -> stepMannerMode(1)
            4 -> changeSoundProfile(1)
            5 -> setLidSnapSound(!lidSnapSound)
        }
    }

    ScrollToFocusedItem(listState) { if (focusedIndex <= 3) 0 else 1 }

    requestFocusSafely(focusRequester)
    SettingsScaffold(
        title = "Sound & Feedback",
        showBack = true,
        onBack = onBack,
        isLastItemFocused = { focusedIndex == totalItems - 1 },
        headerDocomoIndex = 9,
        modifier = modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    if (event.type == KeyEventType.KeyUp) {
                        SoundEffectManager.play(context, SoundEffect.BACK)
                        onBack()
                    }
                    return@onPreviewKeyEvent true
                }
                if (isCenterActivateKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        sawCenterDown = true
                        SoundEffectManager.play(context, SoundEffect.CLICK)
                    } else if (event.type == KeyEventType.KeyUp && sawCenterDown) {
                        sawCenterDown = false
                        activate(focusedIndex)
                        if (focusedIndex != 4) SoundEffectManager.play(context, SoundEffect.SELECT)
                    }
                    return@onPreviewKeyEvent true
                }
                val digit = getDigitFromKeyCode(native.keyCode)
                if (digit != null && digit in 1..totalItems) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        focusedIndex = digit - 1
                        activate(focusedIndex)
                    }
                    return@onPreviewKeyEvent true
                }
                if (native.keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                    native.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                ) {
                    if (event.type == KeyEventType.KeyDown) {
                        stepIndex(if (native.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
                    }
                    return@onPreviewKeyEvent true
                }
                if (native.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                    native.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                ) {
                    if (event.type == KeyEventType.KeyDown) {
                        val direction = if (native.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                        if (!adjustSetting(focusedIndex, direction)) stepIndex(direction)
                    }
                    return@onPreviewKeyEvent true
                }
                false
            }
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 44.dp, bottom = 72.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(contentType = "sound_routing_card") {
                SettingsCard(categoryTitle = "Routing & Volume") {
                    SettingsStepperRow(
                        title = "Audio Routing",
                        subtitle = "Choose which audio stream plays keypad clicks",
                        valueDisplay = if (audioStream == PreferencesManager.AUDIO_STREAM_MEDIA) "Media" else "Notification",
                        isFocused = focusedIndex == 0,
                        jumpNumber = 1,
                        onDecrement = { adjustSetting(0, -1) },
                        onIncrement = { adjustSetting(0, 1) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsStepperRow(
                        title = "Keypad Volume",
                        subtitle = "Volume level for keypad & launcher sounds",
                        valueDisplay = "$soundVolume%",
                        isFocused = focusedIndex == 1,
                        jumpNumber = 2,
                        onDecrement = { adjustSetting(1, -1) },
                        onIncrement = { adjustSetting(1, 1) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsToggleRow(
                        title = "Media Volume Lock",
                        subtitle = "Keep volume buttons on media even in Silent mode",
                        checked = mediaVolumeLock,
                        isFocused = focusedIndex == 2,
                        jumpNumber = 3,
                        onCheckedChange = { setMediaVolumeLock(it) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsStepperRow(
                        title = "Manner Mode (* Hold)",
                        subtitle = "Long-press * anywhere (outside typing) to switch ringer mode",
                        valueDisplay = mannerModeOption.label,
                        isFocused = focusedIndex == 3,
                        jumpNumber = 4,
                        onDecrement = { adjustSetting(3, -1) },
                        onIncrement = { adjustSetting(3, 1) }
                    )
                }
            }
            item(contentType = "sound_effects_card") {
                SettingsCard(categoryTitle = "Sound Effects") {
                    SettingsStepperRow(
                        title = "Sound Profile",
                        subtitle = "Pick a cute keypad sound theme (plays a preview ♪)",
                        valueDisplay = SoundEffectManager.themeName(keypadSoundMode, bundleSoundPackName),
                        isFocused = focusedIndex == 4,
                        jumpNumber = 5,
                        onDecrement = { changeSoundProfile(-1) },
                        onIncrement = { changeSoundProfile(1) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsToggleRow(
                        title = "Lid Snap Sound",
                        subtitle = "Play a crisp mechanical snap when closing the lid",
                        checked = lidSnapSound,
                        isFocused = focusedIndex == 5,
                        jumpNumber = 6,
                        onCheckedChange = {
                            setLidSnapSound(it)
                        }
                    )
                }
            }
        }
    }
}
