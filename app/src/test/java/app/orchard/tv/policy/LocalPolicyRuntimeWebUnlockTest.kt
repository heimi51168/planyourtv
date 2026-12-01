package app.orchard.tv.policy

import android.os.PowerManager
import com.planyourtv.policy.Activation
import com.planyourtv.policy.GuardStatus
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.RejectReason
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.SessionState
import com.planyourtv.policy.TvStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import com.planyourtv.runtime.LocalPolicyRuntime

/**
 * The web parent page may reproduce the lock-screen PIN and start one manual session. It must
 * never end a running session, leave study mode, or unlock a dark screen as a side effect.
 */
@RunWith(RobolectricTestRunner::class)
class LocalPolicyRuntimeWebUnlockTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"
    private val studyPackage = "com.example.study"
    private lateinit var app: android.app.Application

    private fun rules() = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekendWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekdayLimitMinutes = 60,
            weekendLimitMinutes = 60,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 0,
        allowedPackages = setOf(videoPackage),
        // Study mode needs both a study scope and the opt-in master switch.
        studyPackages = setOf(studyPackage),
        studyEarnEnabled = true,
    )

    private fun state() = LocalPolicyRuntime.state.value

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        LocalPolicyRuntime.setSource(PolicySource.HOSTED)
        LocalPolicyRuntime.activate()
    }

    private fun screenInteractive(interactive: Boolean) {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(interactive)
    }

    @Test
    fun lockScreenUnlockMirrorsThePinWithoutStartingATimer() {
        assertEquals(GuardStatus.ENFORCING, state().guardState)
        assertEquals(SessionState.IDLE, state().sessionState)
        assertTrue(LocalPolicyRuntime.canBeginParentOverrideFromLockScreen())

        assertTrue(LocalPolicyRuntime.tryBeginParentOverrideFromLockScreen())
        assertEquals(GuardStatus.PARENT_OVERRIDE, state().guardState)
        assertEquals(SessionState.IDLE, state().sessionState)
        assertFalse(LocalPolicyRuntime.isActive)
        assertTrue(LocalPolicyRuntime.isTemporaryUnlocked())
    }

    @Test
    fun theLocalRuntimeAlwaysRunsInManualMode() {
        // Automatic activation no longer exists locally; web control must see the manual state.
        assertEquals(Activation.MANUAL, state().activation)
        assertNotNull(LocalPolicyRuntime.currentRuleSets)
    }

    @Test
    fun manualSessionKeepsTheRequestedDuration() {
        // The web page no longer exposes a per-session cap. A quiz reward is limited by its own
        // maxEarnedMinutes, and the manual start here is limited only by the daily quota, so a
        // 30-minute request inside a 60-minute day must start 30 minutes.
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(30 * 60L))
        assertEquals(30 * 60L, state().totalSeconds)
        assertEquals(SessionState.ACTIVE, state().sessionState)
    }

    @Test
    fun activeSessionIsNeverEndedFromTheWeb() {
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(10 * 60L))
        assertEquals(SessionState.ACTIVE, state().sessionState)

        assertFalse(LocalPolicyRuntime.canBeginParentOverrideFromLockScreen())
        assertFalse(LocalPolicyRuntime.tryBeginParentOverrideFromLockScreen())
        assertEquals(GuardStatus.ENFORCING, state().guardState)
        assertEquals(SessionState.ACTIVE, state().sessionState)
        assertTrue(LocalPolicyRuntime.isActive)
    }

    @Test
    fun studyModeIsNeverLeftFromTheWeb() {
        assertTrue(LocalPolicyRuntime.enterStudyMode())
        assertEquals(GuardStatus.STUDY_MODE, state().guardState)

        assertFalse(LocalPolicyRuntime.canBeginParentOverrideFromLockScreen())
        assertFalse(LocalPolicyRuntime.tryBeginParentOverrideFromLockScreen())
        assertEquals(
            SessionStartResult.Rejected(RejectReason.BUSY),
            LocalPolicyRuntime.startManualSession(10 * 60L),
        )
        assertEquals(GuardStatus.STUDY_MODE, state().guardState)
        assertEquals(SessionState.IDLE, state().sessionState)
        assertTrue(LocalPolicyRuntime.isStudyMode())
    }

    @Test
    fun darkScreenIsNotUnlockedRemotely() {
        screenInteractive(false)

        assertFalse(LocalPolicyRuntime.canBeginParentOverrideFromLockScreen())
        assertFalse(LocalPolicyRuntime.tryBeginParentOverrideFromLockScreen())
        assertEquals(GuardStatus.ENFORCING, state().guardState)
        assertFalse(LocalPolicyRuntime.isTemporaryUnlocked())
    }

    @Test
    fun setupRequiredRefusesTheWebUnlock() {
        LocalPolicyRuntime.debugResetForTest()
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertTrue(LocalPolicyRuntime.isSetupRequired)

        assertFalse(LocalPolicyRuntime.canBeginParentOverrideFromLockScreen())
        assertFalse(LocalPolicyRuntime.tryBeginParentOverrideFromLockScreen())
        assertFalse(LocalPolicyRuntime.isTemporaryUnlocked())
    }
}
