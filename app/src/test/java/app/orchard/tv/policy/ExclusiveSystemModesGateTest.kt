package app.orchard.tv.policy

import android.app.Application
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.TvStore
import com.planyourtv.runtime.LocalPolicyRuntime
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Maker child environments (kids mode / study space / education center) are launchers of their
 * own. They never reach a child category, never appear on the child desktop, and are bounced
 * while child mode owns the screen; the parent override makes them usable again.
 */
@RunWith(RobolectricTestRunner::class)
class ExclusiveSystemModesGateTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"
    private val studyPackage = "com.example.study"
    private val alwaysPackage = "com.example.always"
    private val gardenPackage = "com.uxb.garden"
    private val vivoKids = "com.vivo.childrenmode"
    private val xiaomiCenter = "com.xiaomi.kidspace"
    private val honorLauncher = "com.hihonor.edulauncher"
    private val huaweiKids = "com.huawei.kidsmode"
    private val allDay = LocalTimeWindow(0, 24 * 60)
    private lateinit var app: Application

    private fun state() = LocalPolicyRuntime.state.value

    private fun rules() = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(allDay),
            weekendWindows = listOf(allDay),
            weekdayLimitMinutes = null,
            weekendLimitMinutes = null,
            studyLimitMinutes = 60,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 0,
        // The study list is published only while the study route is switched on.
        studyEarnEnabled = true,
        allowedPackages = setOf(videoPackage, vivoKids, xiaomiCenter),
        studyPackages = setOf(studyPackage, honorLauncher),
        unlimitedPackages = setOf(alwaysPackage, huaweiKids),
    )

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        LocalPolicyRuntime.setSource(PolicySource.LOCAL)
        PolicyModeCoordinator.debugForceMode(PolicyMode.LOCAL)
        LocalPolicyRuntime.activate()
    }

    @After
    fun tearDown() {
        PolicyModeCoordinator.debugForceMode(PolicyMode.NONE)
        LocalPolicyRuntime.setPlatformUnlimitedPackages(emptySet())
        LocalPolicyRuntime.debugResetForTest()
    }

    @Test
    fun noChildEnvironmentSurvivesNormalization() {
        assertTrue(videoPackage in state().allowedPackages)
        assertFalse(vivoKids in state().allowedPackages)
        assertFalse(xiaomiCenter in state().allowedPackages)
        assertTrue(studyPackage in state().studyPackages)
        assertFalse(honorLauncher in state().studyPackages)
        assertTrue(alwaysPackage in state().unlimitedPackages)
        assertFalse(huaweiKids in state().unlimitedPackages)
    }

    @Test
    fun lockDesktopHidesAndBlocksThem() {
        assertTrue(PolicyModeCoordinator.isLockScreen())
        assertTrue(PolicyModeCoordinator.isChildModeExclusive(vivoKids))
        assertFalse(PolicyModeCoordinator.allowsHomePackage(vivoKids))
        assertTrue(PolicyModeCoordinator.shouldBlock(app, vivoKids))
        // Ordinary scoped apps keep the existing behaviour.
        assertTrue(PolicyModeCoordinator.allowsHomePackage(videoPackage))
        assertFalse(PolicyModeCoordinator.shouldBlock(app, videoPackage))
    }

    @Test
    fun anActiveSessionKeepsThemBlocked() {
        assertTrue(LocalPolicyRuntime.startManualSession(10 * 60L) is SessionStartResult.Started)
        assertTrue(PolicyModeCoordinator.isEnabled())
        assertTrue(PolicyModeCoordinator.isChildModeExclusive(xiaomiCenter))
        assertTrue(PolicyModeCoordinator.shouldBlock(app, xiaomiCenter))
        assertFalse(PolicyModeCoordinator.allowsHomePackage(xiaomiCenter))
    }

    @Test
    fun theParentOverrideShowsThemAgain() {
        LocalPolicyRuntime.setTemporaryUnlock(true)
        assertFalse(PolicyModeCoordinator.isChildModeExclusive(vivoKids))
        assertFalse(PolicyModeCoordinator.shouldBlock(app, vivoKids))
        assertTrue(PolicyModeCoordinator.allowsHomePackage(vivoKids))
    }

    @Test
    fun thePlatformSetterCannotSmuggleOneIn() {
        LocalPolicyRuntime.setPlatformUnlimitedPackages(setOf(gardenPackage, xiaomiCenter))
        assertTrue(gardenPackage in state().unlimitedPackages)
        assertFalse(xiaomiCenter in state().unlimitedPackages)
        assertFalse(xiaomiCenter in state().allowedPackages)
    }
}