package one.crinklecod.mochibun

import androidx.compose.ui.Modifier
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.BackupRestoreManager
import one.crinklecod.mochibun.ui.components.WIGGLY_CLOUD_FRAMES
import one.crinklecod.mochibun.ui.components.WIGGLY_CLOUD_STEP_MS
import one.crinklecod.mochibun.ui.components.WIGGLY_SELECTION_FRAMES
import one.crinklecod.mochibun.ui.components.WIGGLY_SELECTION_STEP_MS
import one.crinklecod.mochibun.ui.components.cloudDriftOverhang
import one.crinklecod.mochibun.ui.components.nextWigglyFrame
import one.crinklecod.mochibun.ui.components.shouldRunWigglyTicker
import one.crinklecod.mochibun.ui.components.softGlowFocus
import one.crinklecod.mochibun.ui.components.wigglyCloudVerticalPad
import one.crinklecod.mochibun.ui.components.wigglyFrameSeed
import one.crinklecod.mochibun.ui.components.wigglySelectionOutline
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.floor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class WigglyPaintEffectsTest {

    @Test
    fun wigglyCloudsPrefDefaultsTrueAndPersistsAcrossReload() {
        val context = RuntimeEnvironment.getApplication()
        PreferencesManager.getPrefs(context).edit()
            .remove(PreferencesManager.KEY_WIGGLY_CLOUDS_ENABLED)
            .commit()
        PreferencesManager.init(context)

        assertTrue(PreferencesManager.DEFAULT_WIGGLY_CLOUDS_ENABLED)
        assertTrue(PreferencesManager.isWigglyCloudsEnabled(context))
        assertTrue(PreferencesManager.isWigglyCloudsEnabled.value)

        PreferencesManager.setWigglyCloudsEnabled(context, false)
        assertFalse(PreferencesManager.isWigglyCloudsEnabled(context))
        assertFalse(PreferencesManager.isWigglyCloudsEnabled.value)

        // Re-initializing from SharedPreferences preserves false
        PreferencesManager.init(context)
        assertFalse(PreferencesManager.isWigglyCloudsEnabled.value)

        PreferencesManager.setWigglyCloudsEnabled(context, true)
        assertTrue(PreferencesManager.isWigglyCloudsEnabled(context))
        assertTrue(PreferencesManager.isWigglyCloudsEnabled.value)
    }

    @Test
    fun wigglyCloudsPrefRoundTripsThroughBackupAndRestore() {
        val context = RuntimeEnvironment.getApplication()
        PreferencesManager.init(context)

        PreferencesManager.setWigglyCloudsEnabled(context, false)
        val exportedJson = BackupRestoreManager.createBackupJson(context)
        val parsed = JSONObject(exportedJson)
        assertFalse(parsed.getJSONObject("theme").getBoolean("wiggly_clouds_enabled"))

        // Flip locally then restore the exported backup -> returns to false
        PreferencesManager.setWigglyCloudsEnabled(context, true)
        assertTrue(PreferencesManager.isWigglyCloudsEnabled.value)

        BackupRestoreManager.restoreBackupJson(context, exportedJson).getOrThrow()
        assertFalse(PreferencesManager.isWigglyCloudsEnabled(context))
        assertFalse(PreferencesManager.isWigglyCloudsEnabled.value)

        // Restore a backup with wiggly_clouds_enabled = true
        parsed.getJSONObject("theme").put("wiggly_clouds_enabled", true)
        BackupRestoreManager.restoreBackupJson(context, parsed.toString()).getOrThrow()
        assertTrue(PreferencesManager.isWigglyCloudsEnabled(context))
        assertTrue(PreferencesManager.isWigglyCloudsEnabled.value)
    }

    @Test
    fun wigglyCadenceAndOneGbGuardrailContracts() {
        assertEquals(3, WIGGLY_SELECTION_FRAMES)
        assertEquals(100L, WIGGLY_SELECTION_STEP_MS) // 10 Hz
        assertEquals(3, WIGGLY_CLOUD_FRAMES)
        assertEquals(250L, WIGGLY_CLOUD_STEP_MS) // 4 Hz

        // Enabled on >= 1.5 GB devices animates; disabled or ~1 GB devices do not run timers
        assertTrue(shouldRunWigglyTicker(enabled = true, isOneGbClassDevice = false))
        assertFalse(shouldRunWigglyTicker(enabled = false, isOneGbClassDevice = false))
        assertFalse(shouldRunWigglyTicker(enabled = true, isOneGbClassDevice = true))
        assertFalse(shouldRunWigglyTicker(enabled = false, isOneGbClassDevice = true))

        // 3-frame wrap
        assertEquals(1, nextWigglyFrame(0, 3))
        assertEquals(2, nextWigglyFrame(1, 3))
        assertEquals(0, nextWigglyFrame(2, 3))
        assertEquals(0, nextWigglyFrame(0, 0))

        // Distinct deterministic seeds per frame and per layer
        val layerA = (0 until 3).map { wigglyFrameSeed(11, it) }
        val layerB = (0 until 3).map { wigglyFrameSeed(17, it) }
        assertEquals(3, layerA.toSet().size)
        assertNotEquals(layerA, layerB)
    }

    @Test
    fun cloudPaddingIsIntegerPixelAlignedAcrossDensities() {
        val densities = listOf(1.0f, 1.5f, 1.75f, 2.0f, 2.625f, 3.0f)
        for (d in densities) {
            val overhang = cloudDriftOverhang(d)
            assertEquals("Overhang must be integer-aligned at density $d", floor(overhang), overhang, 0f)
            assertTrue(overhang >= 4f + 2f * d)

            val vPad = wigglyCloudVerticalPad(2f * d)
            assertEquals("Vertical pad must be integer-aligned at density $d", floor(vPad), vPad, 0f)
            assertTrue(vPad >= d + 1.9f)
        }
    }

    @Test
    fun unfocusedModifiersShortCircuitWithoutAllocatingNodes() {
        val base: Modifier = Modifier
        assertSame(base, base.wigglySelectionOutline(isSelected = false))
        assertSame(base, base.softGlowFocus(isSelected = false))
    }
}
