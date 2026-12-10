package one.crinklecod.mochibun

import com.android.quickstep.RecentTasksManager
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.ui.LauncherViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class ResumeLastAppTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        PreferencesManager.getPrefs(context).edit().clear().commit()
        PreferencesManager.reload(context)
    }

    @Test
    fun clearLastLaunchedPackageIfMatches_onlyClearsMatchingPackage() {
        PreferencesManager.setLastLaunchedPackage(context, "com.discord")
        assertEquals("com.discord", PreferencesManager.getLastLaunchedPackage(context))

        assertFalse(PreferencesManager.clearLastLaunchedPackageIfMatches(context, "mark.via.gp"))
        assertEquals("com.discord", PreferencesManager.getLastLaunchedPackage(context))

        assertTrue(PreferencesManager.clearLastLaunchedPackageIfMatches(context, "com.discord"))
        assertNull(PreferencesManager.getLastLaunchedPackage(context))
    }

    @Test
    fun removeTask_clearsMatchingLastLaunchedPackageInPrefsAndViewModel() {
        val vm = LauncherViewModel(context)
        vm.recordAppLaunch("com.discord")
        assertEquals("com.discord", vm.lastLaunchedPackage)
        assertEquals("com.discord", PreferencesManager.getLastLaunchedPackage(context))

        val tasksManager = RecentTasksManager(context)
        tasksManager.removeTask(taskId = 42, packageName = "com.discord")

        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(PreferencesManager.getLastLaunchedPackage(context))
        assertNull(vm.lastLaunchedPackage)
        assertNull(vm.refreshLastLaunchedPackage())
    }

    @Test
    fun removeTask_preservesLastLaunchedPackageWhenDifferentAppKilled() {
        val vm = LauncherViewModel(context)
        vm.recordAppLaunch("mark.via.gp")

        val tasksManager = RecentTasksManager(context)
        tasksManager.removeTask(taskId = 99, packageName = "com.discord")

        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("mark.via.gp", PreferencesManager.getLastLaunchedPackage(context))
        assertEquals("mark.via.gp", vm.lastLaunchedPackage)
    }

    @Test
    fun viewModelSyncsWhenExternalCallerUpdatesLastLaunchedPackage() {
        val vm = LauncherViewModel(context)
        assertNull(vm.lastLaunchedPackage)

        PreferencesManager.setLastLaunchedPackage(context, "org.telegram.messenger")
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals("org.telegram.messenger", vm.lastLaunchedPackage)
    }

    @Test
    fun dumpsysParser_skipsLauncherSystemUiAndDeadTasks_returnsMostRecentAliveApp() {
        val tasksManager = RecentTasksManager(context)
        val lines = """
            ACTIVITY MANAGER RECENT TASKS (dumpsys activity recents)
              Recent tasks:
              * Recent #0: Task{a1b2c3d #3470 type=home A=10123:one.crinklecod.mochibun U=0 visible=true mode=fullscreen translucent=false sz=1}
                affinity=10123:one.crinklecod.mochibun
                intent={act=android.intent.action.MAIN cat=[android.intent.category.HOME] cmp=one.crinklecod.mochibun/.ui.MainActivity}
                mActivityComponent=one.crinklecod.mochibun/.ui.MainActivity
                taskId=3470
              * Recent #1: Task{b2c3d4e #3469 type=recents A=10088:com.android.systemui U=0 visible=false mode=fullscreen translucent=false sz=1}
                mActivityComponent=com.android.systemui/.recents.RecentsActivity
                taskId=3469
              * Recent #2: Task{c3d4e5f #3468 type=standard A=10088:com.android.systemui U=0 visible=false mode=fullscreen translucent=false sz=1}
                mActivityComponent=com.android.systemui/.usb.UsbPermissionActivity
                taskId=3468
              * Recent #3: Task{d4e5f60 #3467 type=standard A=10151:com.discord U=0 visible=false mode=fullscreen translucent=false sz=0}
                mActivityComponent=com.discord/.MainActivity
                taskId=3467
              * Recent #4: Task{e5f6071 #3466 type=standard A=10140:mark.via.gp U=0 visible=false mode=fullscreen translucent=false sz=1}
                intent={act=android.intent.action.VIEW dat=https://example.com pkg=mark.via.gp}
                mActivityComponent=mark.via.gp/mark.via.ui.activity.BrowserActivity
                taskId=3466
        """.trimIndent().lines()

        val pkg = tasksManager.getMostRecentActivePackage(
            canLaunch = { it != "com.android.permissioncontroller" },
            dumpsysProvider = { lines }
        )
        assertEquals("mark.via.gp", pkg)
    }

    @Test
    fun dumpsysParser_skipsNonLaunchableAndEmptyTasks_stopsBeforeVisibleSection() {
        val tasksManager = RecentTasksManager(context)
        val lines = """
            ACTIVITY MANAGER RECENT TASKS (dumpsys activity recents)
              Recent tasks:
              * Recent #0: Task{111 #100 type=standard A=1000:com.android.permissioncontroller U=0 visible=false sz=1}
                mActivityComponent=com.android.permissioncontroller/.permission.ui.GrantPermissionsActivity
              * Recent #1: Task{222 #101 type=standard A=10150:com.example.stopped U=0 visible=false sz=1}
                mActivityComponent=com.example.stopped/.MainActivity
                numActivities=0
              * Recent #2: Task{333 #102 type=standard A=10151:com.example.empty U=0 visible=false}
                mActivityComponent=com.example.empty/.MainActivity
                mActivities=[]
              Visible recent tasks:
              * Task{444 #103 type=standard A=10160:com.example.trailing U=0 visible=true sz=1}
                mActivityComponent=com.example.trailing/.MainActivity
        """.trimIndent().lines()

        val pkg = tasksManager.getMostRecentActivePackage(
            canLaunch = { it != "com.android.permissioncontroller" },
            dumpsysProvider = { lines }
        )
        assertNull(pkg)
    }

    @Test
    fun dumpsysParser_handlesNotificationLaunchedAppWithoutActivityComponent() {
        val tasksManager = RecentTasksManager(context)
        val lines = """
              Recent tasks:
              * Recent #0: Task{111 #200 type=home A=10123:one.crinklecod.mochibun U=0 visible=true sz=1}
                mActivityComponent=one.crinklecod.mochibun/.ui.MainActivity
              * Recent #1: Task{222 #201 type=standard A=10170:com.google.android.apps.messaging U=0 visible=false sz=1}
                intent={act=android.intent.action.VIEW pkg=com.google.android.apps.messaging}
                taskId=201
        """.trimIndent().lines()

        val pkg = tasksManager.getMostRecentActivePackage(
            canLaunch = { true },
            dumpsysProvider = { lines }
        )
        assertEquals("com.google.android.apps.messaging", pkg)
    }

    @Test
    fun duplicateLidOpenSignals_onlyIncrementOncePerWakeTransition() {
        val clamshell = one.crinklecod.mochibun.core.system.ClamshellManager
        clamshell.resetForTest()
        var openAwakeEvents = 0
        val listener = object : one.crinklecod.mochibun.core.system.ClamshellListener {
            override fun onStateChanged(
                previous: one.crinklecod.mochibun.core.system.ClamshellState,
                current: one.crinklecod.mochibun.core.system.ClamshellState
            ) {
                if (current == one.crinklecod.mochibun.core.system.ClamshellState.OPEN_AWAKE) {
                    openAwakeEvents++
                }
            }
        }
        clamshell.addListener(listener)
        try {
            // Simulate non-root screen-off fallback set first, then hardware Hall close
            clamshell.onDisplayPowerChanged(awake = false, allowScreenOffFallback = true)
            clamshell.onHallChanged(closed = true)

            // Screen turns on while lid is still closed, then Hall sensor reports lid open
            clamshell.onDisplayPowerChanged(awake = true, allowScreenOffFallback = true)
            assertEquals(0, clamshell.pendingOpenActionSequence.value)
            assertEquals(0, openAwakeEvents)

            clamshell.onHallChanged(closed = false)
            // Duplicate wake/hall signals after already OPEN_AWAKE must not re-fire
            clamshell.onDisplayPowerChanged(awake = true, allowScreenOffFallback = true)
            clamshell.onHallChanged(closed = false)

            assertEquals(1, clamshell.pendingOpenActionSequence.value)
            assertEquals(1, clamshell.openAwakeSequence.value)
            assertEquals(1, openAwakeEvents)
        } finally {
            clamshell.removeListener(listener)
            clamshell.resetForTest()
        }
    }
}
