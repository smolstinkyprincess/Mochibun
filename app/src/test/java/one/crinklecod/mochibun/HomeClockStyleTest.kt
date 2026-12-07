package one.crinklecod.mochibun

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import one.crinklecod.mochibun.data.prefs.HomeClockStyle
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.BackupRestoreManager
import one.crinklecod.mochibun.ui.components.formatHomeClockSnapshot
import one.crinklecod.mochibun.ui.components.retroLcdDigits
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class HomeClockStyleTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        PreferencesManager.init(context)
        PreferencesManager.setHomeClockStyle(context, HomeClockStyle.PIXEL)
    }

    @Test
    fun homeClockStyle_enumHasExpectedSixEntriesAndLabels() {
        assertEquals(6, HomeClockStyle.entries.size)
        assertEquals("Classic Pixel", HomeClockStyle.PIXEL.label)
        assertEquals("Split-Flap Flip", HomeClockStyle.FLIP_CLOCK.label)
        assertEquals("Retro LCD", HomeClockStyle.RETRO_LCD.label)
        assertEquals("Deco Lace & Bow", HomeClockStyle.DECO_BOW.label)
        assertEquals("Pocket Analog", HomeClockStyle.ANALOG.label)
        assertEquals("Floating Minimal", HomeClockStyle.MINIMAL.label)
    }

    @Test
    fun homeClockStyle_defaultsToPixel_cyclesAndPersists() {
        assertEquals(HomeClockStyle.PIXEL, PreferencesManager.getHomeClockStyle(context))
        assertEquals(HomeClockStyle.PIXEL, PreferencesManager.homeClockStyle.value)

        var current = HomeClockStyle.PIXEL
        HomeClockStyle.entries.forEach { expected ->
            assertEquals(expected, current)
            assertEquals(expected, current.next().previous())
            current = current.next()
        }
        assertEquals(HomeClockStyle.PIXEL, current)

        for (style in HomeClockStyle.entries) {
            PreferencesManager.setHomeClockStyle(context, style)
            assertEquals(style, PreferencesManager.getHomeClockStyle(context))
            assertEquals(style, PreferencesManager.homeClockStyle.value)
            assertEquals(style, HomeClockStyle.fromId(style.id))
            assertEquals(style, HomeClockStyle.fromId(style.name))
        }

        assertEquals(HomeClockStyle.PIXEL, HomeClockStyle.fromId("unknown_clock_style"))
        assertEquals(HomeClockStyle.PIXEL, HomeClockStyle.fromId(null))
    }

    @Test
    fun homeClockStyle_backupAndRestoreRoundTripAndFallbacks() {
        PreferencesManager.setHomeClockStyle(context, HomeClockStyle.RETRO_LCD)
        val exportedStr = BackupRestoreManager.createBackupJson(context)
        val exported = JSONObject(exportedStr)
        assertEquals(
            HomeClockStyle.RETRO_LCD.id,
            exported.getJSONObject("theme").getString("home_clock_style")
        )

        PreferencesManager.setHomeClockStyle(context, HomeClockStyle.MINIMAL)
        assertTrue(BackupRestoreManager.restoreBackupJson(context, exportedStr).isSuccess)
        assertEquals(HomeClockStyle.RETRO_LCD, PreferencesManager.getHomeClockStyle(context))

        // Older backups without home_clock_style default safely to PIXEL
        val legacy = JSONObject(exportedStr)
        legacy.getJSONObject("theme").remove("home_clock_style")
        assertTrue(BackupRestoreManager.restoreBackupJson(context, legacy.toString()).isSuccess)
        assertEquals(HomeClockStyle.PIXEL, PreferencesManager.getHomeClockStyle(context))

        // Unknown enum name falls back safely to PIXEL
        val unknown = JSONObject(exportedStr)
        unknown.getJSONObject("theme").put("home_clock_style", "HOLOGRAM_FUTURE")
        assertTrue(BackupRestoreManager.restoreBackupJson(context, unknown.toString()).isSuccess)
        assertEquals(HomeClockStyle.PIXEL, PreferencesManager.getHomeClockStyle(context))
    }

    @Test
    fun formatHomeClockSnapshot_respects12HourAnd24HourAcrossAllStyles() {
        val tz = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(tz, Locale.US).apply {
            set(2026, Calendar.DECEMBER, 7, 14, 5, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val afternoonMs = cal.timeInMillis

        val snap12 = formatHomeClockSnapshot(afternoonMs, is24Hour = false, locale = Locale.US, timeZone = tz)
        val snap24 = formatHomeClockSnapshot(afternoonMs, is24Hour = true, locale = Locale.US, timeZone = tz)

        assertEquals("2", snap12.hourText)
        assertEquals("02", snap12.paddedHourText)
        assertEquals("05", snap12.minuteText)
        assertEquals("PM", snap12.amPmText)
        assertEquals(14, snap12.hour24)
        assertEquals(5, snap12.minute)
        assertEquals("Monday, December 7", snap12.dateText)
        assertEquals("Mon, Dec 7", snap12.shortDateText)

        assertEquals("14", snap24.hourText)
        assertEquals("14", snap24.paddedHourText)
        assertEquals("05", snap24.minuteText)
        assertEquals("", snap24.amPmText)
        assertEquals(14, snap24.hour24)
        assertEquals(5, snap24.minute)

        // Verify per-style assumptions for all 6 styles in 12h and 24h
        HomeClockStyle.entries.forEach { style ->
            when (style) {
                HomeClockStyle.PIXEL,
                HomeClockStyle.DECO_BOW,
                HomeClockStyle.MINIMAL -> {
                    assertEquals("2:05", "${snap12.hourText}:${snap12.minuteText}")
                    assertEquals("PM", snap12.amPmText)
                    assertEquals("14:05", "${snap24.hourText}:${snap24.minuteText}")
                    assertEquals("", snap24.amPmText)
                }
                HomeClockStyle.FLIP_CLOCK -> {
                    assertEquals("02", snap12.paddedHourText)
                    assertEquals("05", snap12.minuteText)
                    assertEquals("14", snap24.paddedHourText)
                    assertEquals("", snap24.amPmText)
                }
                HomeClockStyle.RETRO_LCD -> {
                    assertEquals(" 205", String(retroLcdDigits(snap12)))
                    assertEquals("1405", String(retroLcdDigits(snap24)))
                }
                HomeClockStyle.ANALOG -> {
                    assertEquals(2, snap12.hour24 % 12)
                    assertEquals(2, snap24.hour24 % 12)
                    assertEquals("Mon, Dec 7", snap12.shortDateText)
                    assertEquals("", snap24.amPmText)
                }
            }
        }
    }

    @Test
    fun formatHomeClockSnapshot_handlesMidnightIn12HourAnd24Hour() {
        val tz = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(tz, Locale.US).apply {
            set(2026, Calendar.DECEMBER, 7, 0, 9, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val midnightMs = cal.timeInMillis

        val snap12 = formatHomeClockSnapshot(midnightMs, is24Hour = false, locale = Locale.US, timeZone = tz)
        val snap24 = formatHomeClockSnapshot(midnightMs, is24Hour = true, locale = Locale.US, timeZone = tz)

        assertEquals("12", snap12.hourText)
        assertEquals("12", snap12.paddedHourText)
        assertEquals("09", snap12.minuteText)
        assertEquals("AM", snap12.amPmText)
        assertEquals("1209", String(retroLcdDigits(snap12)))

        assertEquals("00", snap24.hourText)
        assertEquals("00", snap24.paddedHourText)
        assertEquals("09", snap24.minuteText)
        assertEquals("", snap24.amPmText)
        assertEquals("0009", String(retroLcdDigits(snap24)))
    }
}
