package app.orchard.tv.policy

import android.app.Application
import android.os.PowerManager
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.SessionState
import com.planyourtv.policy.TvStore
import com.planyourtv.runtime.LocalPolicyRuntime
import com.planyourtv.runtime.LockLaunchPermit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * PHONE-SEAM: the phone shell hard-codes the Youxiaobei Orchard package as always allowed
 * (no quiz, no countdown of its own) through [LocalPolicyRuntime.setPlatformUnlimitedPackages].
 * TV builds never call the setter, so the package must stay out of their scope. A platform
 * exemption never pauses a running session: the session counts while the screen is on.
 */
@RunWith(RobolectricTestRunner::class)
class PlatformUnlimitedRuntimeTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"
    private val gardenPackage = "com.uxb.garden"
    private val allDay = LocalTimeWindow(0, 24 * 60)
    private lateinit var app: Application

    private fun state() = LocalPolicyRuntime.state.value

    private fun consumed(): Long = state().let {
        (it.totalSeconds - it.remainingSeconds).coerceAtLeast(0L)
    }

    private fun powerManager() = shadowOf(app.getSystemService(PowerManager::class.java))

    private fun rules() = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(allDay),
            weekendWindows = listOf(allDay),
            weekdayLimitMinutes = null,
            weekendLimitMinutes = null,
            studyLimitMinutes = 2,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 0,
        allowedPackages = setOf(videoPackage),
    )

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        LockLaunchPermit.clearForeground()
        powerManager().setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertTrue(LocalPolicyRuntime.completeSetup(pin, rules()) != null)
        LocalPolicyRuntime.setSource(PolicySource.LOCAL)
        LocalPolicyRuntime.activate()
    }

    @After
    fun tearDown() {
        LocalPolicyRuntime.setPlatformUnlimitedPackages(emptySet())
    }

    @Test
    fun withoutThePlatformSetterTheGardenPackageStaysOutOfScope() {
        assertFalse(gardenPackage in state().allowedPackages)
        assertFalse(gardenPackage in state().unlimitedPackages)
    }

    @Test
    fun aPlatformExemptionIsAllowedAndStillCountsTheSession() {
        LocalPolicyRuntime.setPlatformUnlimitedPackages(setOf(gardenPackage))
        assertTrue(gardenPackage in state().allowedPackages)
        assertTrue(gardenPackage in state().unlimitedPackages)

        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(10 * 60L))
        repeat(3) { LocalPolicyRuntime.onTick() }
        val charged = consumed()
        assertTrue(charged >= 3L)

        // Opening the exempt package does not stop the authorization's countdown.
        LocalPolicyRuntime.onForegroundChanged(gardenPackage)
        repeat(30) { LocalPolicyRuntime.onTick() }
        assertEquals(charged + 30, consumed())
        assertEquals(SessionState.ACTIVE, state().sessionState)
    }
}