package one.crinklecod.mochibun.ui.screens.settings

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.crinklecod.mochibun.BuildConfig
import one.crinklecod.mochibun.core.sound.SoundEffect
import one.crinklecod.mochibun.core.sound.SoundEffectManager
import one.crinklecod.mochibun.ui.components.DocomoPictogram
import one.crinklecod.mochibun.ui.components.MochibunMascot
import one.crinklecod.mochibun.ui.components.currentMoodSlot
import one.crinklecod.mochibun.ui.components.getDigitFromKeyCode
import one.crinklecod.mochibun.ui.components.mascotTintColor
import one.crinklecod.mochibun.ui.dialogs.isCenterActivateKey
import one.crinklecod.mochibun.ui.dialogs.requestFocusSafely
import one.crinklecod.mochibun.ui.theme.ActiveTheme
import one.crinklecod.mochibun.ui.theme.LocalLauncherTheme

internal const val GITHUB_REPO_URL = "https://github.com/smolstinkyprincess/Mochibun"
internal const val LIBERAPAY_URL = "https://liberapay.com/crinklecodone/"
internal const val GITHUB_ISSUES_URL = "https://github.com/smolstinkyprincess/Mochibun/issues"
internal const val COMMUNITY_WORKSHOP_URL = "https://crinklecod.one/Mochibun/community/workshop.html"

internal enum class AboutRowId(val id: String) {
    GITHUB_STAR("github_star"),
    LIBERAPAY("liberapay"),
    REPORT_ISSUE("report_issue"),
    COMMUNITY_WORKSHOP("community_workshop")
}

internal val ABOUT_ROW_IDS: List<String> = AboutRowId.entries.map { it.id }

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }.onFailure {
        Toast.makeText(context, "Visit $url", Toast.LENGTH_LONG).show()
    }
}

/** Last "Memory" row text, so reopening About paints a value on its first frame. */
@Volatile
private var lastAboutMemoryText: String? = null

private const val ABOUT_STOP_APP_INFO = 0
private const val ABOUT_STOP_HARDWARE = 1
private const val ABOUT_STOP_SUPPORT_START = 2
private val ABOUT_STOP_CREDITS = ABOUT_STOP_SUPPORT_START + ABOUT_ROW_IDS.size
private val ABOUT_TOTAL_STOPS = ABOUT_STOP_CREDITS + 1

private fun aboutLazyItemForStop(stopIndex: Int): Int = when (stopIndex) {
    ABOUT_STOP_APP_INFO -> 0
    ABOUT_STOP_HARDWARE -> 1
    in ABOUT_STOP_SUPPORT_START until ABOUT_STOP_CREDITS -> 2
    else -> 3
}

/**
 * Tier 4: About & System Sub-Screen
 */
@Composable
internal fun AboutMochibunScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialFocusedIndex: Int = 0,
    onFocusedIndexChange: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val rowIds = ABOUT_ROW_IDS
    val supportCount = rowIds.size
    var focusedIndex by rememberSettingsFocusIndex(
        initialFocusedIndex.coerceIn(0, ABOUT_TOTAL_STOPS - 1),
        onFocusedIndexChange
    )
    var sawCenterDown by remember { mutableStateOf(false) }

    // ActivityManager.getMemoryInfo is a binder call into system_server: read it on IO instead of
    // during the first composition. Until it lands the row shows this process's last reading.
    var memoryText by remember { mutableStateOf(lastAboutMemoryText ?: "…") }
    LaunchedEffect(context) {
        memoryText = withContext(Dispatchers.IO) {
            val info = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
                .getMemoryInfo(info)
            val totalRamMb = info.totalMem / (1024 * 1024)
            val usedRamMb = (info.totalMem - info.availMem) / (1024 * 1024)
            "$usedRamMb MB used / $totalRamMb MB total"
        }.also { lastAboutMemoryText = it }
    }

    val dm = context.resources.displayMetrics
    val displayResolution = remember(configuration, dm.widthPixels, dm.heightPixels) {
        "${dm.widthPixels} × ${dm.heightPixels} px (${configuration.densityDpi} dpi)"
    }

    val deviceDisplay = remember { "${Build.MANUFACTURER} ${Build.MODEL}".trim() }

    val osVersion = remember {
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    }

    val primaryAbi = remember {
        Build.SUPPORTED_ABIS.firstOrNull() ?: "Unknown"
    }

    val isTargetDevice = remember {
        Build.MODEL.contains("M120", ignoreCase = true) || Build.DEVICE.contains("M120", ignoreCase = true)
    }

    fun activateRow(rowId: AboutRowId) {
        when (rowId) {
            AboutRowId.GITHUB_STAR -> openExternalUrl(context, GITHUB_REPO_URL)
            AboutRowId.LIBERAPAY -> openExternalUrl(context, LIBERAPAY_URL)
            AboutRowId.REPORT_ISSUE -> openExternalUrl(context, GITHUB_ISSUES_URL)
            AboutRowId.COMMUNITY_WORKSHOP -> openExternalUrl(context, COMMUNITY_WORKSHOP_URL)
        }
    }

    fun stepIndex(direction: Int) {
        val next = (focusedIndex + direction).coerceIn(0, ABOUT_TOTAL_STOPS - 1)
        if (next != focusedIndex) {
            focusedIndex = next
            SoundEffectManager.play(context, SoundEffect.NAV)
        }
    }

    // Scroll whenever focus transitions to a different card (0=App Info, 1=Hardware, 2=Support, 3=Credits).
    ScrollToFocusedItem(listState, onlyIfHidden = false) {
        aboutLazyItemForStop(focusedIndex)
    }

    requestFocusSafely(focusRequester)

    SettingsScaffold(
        title = "About Mochibun",
        showBack = true,
        onBack = onBack,
        isLastItemFocused = { focusedIndex == ABOUT_TOTAL_STOPS - 1 },
        headerDocomoIndex = 132,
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
                    val supportIndex = focusedIndex - ABOUT_STOP_SUPPORT_START
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        sawCenterDown = true
                        if (supportIndex in 0 until supportCount) {
                            SoundEffectManager.play(context, SoundEffect.CLICK)
                        }
                    } else if (event.type == KeyEventType.KeyUp && sawCenterDown) {
                        sawCenterDown = false
                        if (supportIndex in 0 until supportCount) {
                            SoundEffectManager.play(context, SoundEffect.SELECT)
                            activateRow(AboutRowId.entries[supportIndex])
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                val digit = getDigitFromKeyCode(native.keyCode)
                if (digit != null && digit in 1..supportCount) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        val supportIndex = digit - 1
                        focusedIndex = ABOUT_STOP_SUPPORT_START + supportIndex
                        SoundEffectManager.play(context, SoundEffect.SELECT)
                        activateRow(AboutRowId.entries[supportIndex])
                    }
                    return@onPreviewKeyEvent true
                }
                when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (event.type == KeyEventType.KeyDown) stepIndex(-1)
                        return@onPreviewKeyEvent true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (event.type == KeyEventType.KeyDown) stepIndex(1)
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 44.dp, bottom = 72.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(contentType = "about_hero") {
                val theme = LocalLauncherTheme.current
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MochibunMascot(
                        slot = currentMoodSlot(),
                        size = 78.dp,
                        themeTintColor = theme.mascotTintColor
                    )
                }
                SettingsCard(
                    categoryTitle = "App Info",
                    isFocused = focusedIndex == ABOUT_STOP_APP_INFO
                ) {
                    SettingsInfoRow(label = "Application", value = "Mochibun")
                    SettingsInfoRow(label = "Version", value = BuildConfig.VERSION_NAME)
                    SettingsInfoRow(label = "Package Name", value = context.packageName)
                }
            }

            item(contentType = "about_hardware_card") {
                SettingsCard(
                    categoryTitle = "Hardware Specs",
                    isFocused = focusedIndex == ABOUT_STOP_HARDWARE
                ) {
                    SettingsInfoRow(label = "Model / Device", value = deviceDisplay)
                    if (isTargetDevice) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(ActiveTheme.surfaceTint.copy(alpha = 0.25f))
                                .border(1.dp, ActiveTheme.cardBorder.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                DocomoPictogram(
                                    index = 132,
                                    size = 12.dp
                                )
                                Text(
                                    text = "Home sweet home! Running on native M120 hardware ✦",
                                    color = ActiveTheme.accentDeep,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    SettingsInfoRow(label = "OS Version", value = osVersion)
                    SettingsInfoRow(label = "Architecture", value = primaryAbi)
                    SettingsInfoRow(label = "Display", value = displayResolution)
                    SettingsInfoRow(label = "Memory", value = memoryText)
                }
            }

            item(contentType = "about_support_card") {
                SettingsCard(categoryTitle = "Support Mochibun") {
                    val isRowFocused = { id: AboutRowId ->
                        focusedIndex == ABOUT_STOP_SUPPORT_START + id.ordinal
                    }
                    val jumpNumber = { id: AboutRowId ->
                        rowIds.indexOf(id.id).takeIf { it in 0 until MAX_JUMP_ROWS }?.plus(1)
                    }
                    val onSupportClick = { id: AboutRowId ->
                        focusedIndex = ABOUT_STOP_SUPPORT_START + id.ordinal
                        activateRow(id)
                    }

                    SettingsNavigationRow(
                        title = "Star on GitHub",
                        subtitle = "github.com/smolstinkyprincess/Mochibun",
                        docomoIndex = 13,
                        isFocused = isRowFocused(AboutRowId.GITHUB_STAR),
                        jumpNumber = jumpNumber(AboutRowId.GITHUB_STAR),
                        onClick = { onSupportClick(AboutRowId.GITHUB_STAR) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsNavigationRow(
                        title = "Tip on Liberapay",
                        subtitle = "Buy emii a boba on liberapay.com/crinklecodone ♡",
                        docomoIndex = 105,
                        isFocused = isRowFocused(AboutRowId.LIBERAPAY),
                        jumpNumber = jumpNumber(AboutRowId.LIBERAPAY),
                        onClick = { onSupportClick(AboutRowId.LIBERAPAY) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsNavigationRow(
                        title = "Report a Bug / Feature",
                        subtitle = "Open an issue or idea on GitHub",
                        docomoIndex = 151,
                        isFocused = isRowFocused(AboutRowId.REPORT_ISSUE),
                        jumpNumber = jumpNumber(AboutRowId.REPORT_ISSUE),
                        onClick = { onSupportClick(AboutRowId.REPORT_ISSUE) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsNavigationRow(
                        title = "Community Workshop",
                        subtitle = "Build & share .mochibundle packs • crinklecod.one",
                        docomoIndex = 95,
                        isFocused = isRowFocused(AboutRowId.COMMUNITY_WORKSHOP),
                        jumpNumber = jumpNumber(AboutRowId.COMMUNITY_WORKSHOP),
                        onClick = { onSupportClick(AboutRowId.COMMUNITY_WORKSHOP) }
                    )
                }
            }

            item(contentType = "about_credits_card") {
                SettingsCard(
                    categoryTitle = "Open Source & Credits",
                    isFocused = focusedIndex == ABOUT_STOP_CREDITS
                ) {
                    SettingsInfoRow(label = "License", value = "Apache 2.0 License")
                    SettingsInfoRow(label = "Root Bridge", value = "libsu:core daemon")
                    SettingsInfoRow(label = "Image Loader", value = "Coil (GIF & Bitmap)")
                    SettingsInfoRow(label = "YAML Parser", value = "kaml")
                    SettingsInfoRow(label = "Typography", value = "MaruMinya (マルミーニャ)")
                    SettingsInfoRow(label = "Pictograms", value = "og-emoji-font")
                    SettingsInfoRow(label = "T9 Frequencies", value = "FrequencyWords (CC BY-SA 4.0)")
                    SettingsInfoRow(label = "T9 Wordlist", value = "SCOWL")
                }
            }
        }
    }
}
