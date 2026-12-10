package app.orchard.tv.policy

import android.app.Application
import android.os.PowerManager
import com.planyourtv.policy.ForceLockEndReason
import com.planyourtv.policy.ForceLockRejectReason
import com.planyourtv.policy.ForceLockStartResult
import com.planyourtv.policy.ForceLockTiming
import com.planyourtv.policy.GuardStatus
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalRuleSets
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.RejectReason
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.SessionState
import com.planyourtv.policy.TvStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import com.planyourtv.runtime.LocalPolicyRuntime
import com.planyourtv.runtime.LockLaunchPermit

/**
 * V62: a LOCAL force lease is written before the coordinator exits the quiz/round/timer, so the
 * runtime itself must close every admission path and must not restore anything when it ends.
 */
@RunWith(RobolectricTestRunner::class)
class ForceLockRuntimeTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"
    private val studyPackage = "com.example.study"
    private val allDay = LocalTimeWindow(0, 24 * 60)
    private lateinit var app: Application

    private fun state() = LocalPolicyRuntime.state.value

    private fun rules(restMinutes: Int = 10) = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(allDay),
            weekendWindows = listOf(allDay),
            weekdayLimitMinutes = 60,
            weekendLimitMinutes = 60,
        ),
        sessionLimitMinutes = 30,
        sessionCapMinutes = 30,
        restMinutes = restMinutes,
        quizGateEnabled = true,
        studyEarnEnabled = true,
        directStartEnabled = true,
        allowedPackages = setOf(videoPackage),
        studyPackages = setOf(studyPackage),
        studyEarnPackages = setOf(studyPackage),
    )

    private fun startRuntime(rules: LocalRules = rules()) {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        LockLaunchPermit.clearForeground()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules))
        LocalPolicyRuntime.setSource(PolicySource.LOCAL)
        PolicyModeCoordinator.debugForceMode(PolicyMode.LOCAL)
    }

    @Before
    fun setUp() {
        startRuntime()
    }

    @After
    fun tearDown() {
        PolicyModeCoordinator.debugForceMode(PolicyMode.NONE)
        LocalPolicyRuntime.debugResetForTest()
        LockLaunchPermit.clearForeground()
    }

    @Test
    fun beginForceLockWritesTheLeaseAndClosesEveryChildAdmission() {
        assertEquals(ForceLockStartResult.Started, LocalPolicyRuntime.beginForceLock(30))

        assertTrue(state().forceLocked)
        assertEquals(30, state().forceLockDurationMinutes)
        assertEquals(30 * 60L, state().forceLockRemainingSeconds)
        assertTrue(LocalPolicyRuntime.isLockScreen())
        // The guard's foreground exception must not outlive the lock.
        assertTrue(state().unlimitedPackages.isEmpty())

        // A second start never extends or replaces the first lease.
        assertEquals(ForceLockStartResult.AlreadyActive, LocalPolicyRuntime.beginForceLock(10))

        assertEquals(
            SessionStartResult.Rejected(RejectReason.FORCE_LOCKED),
            PolicyModeCoordinator.startLocalDirectSession(),
        )
        assertEquals(
            SessionStartResult.Rejected(RejectReason.FORCE_LOCKED),
            LocalPolicyRuntime.startStudyRound(studyPackage, targetPackage = null),
        )
        assertFalse(LocalPolicyRuntime.enterStudyMode())
        assertNull(LocalPolicyRuntime.currentPlan)
        assertFalse(LocalPolicyRuntime.canSwitchSubject())

        LocalPolicyRuntime.beginParentOverride(60_000L)
        assertNotEquals(GuardStatus.PARENT_OVERRIDE, state().guardState)
    }

    @Test
    fun forceLockSupersedesAParentTemporaryUnlock() {
        LocalPolicyRuntime.beginParentOverride(60_000L)
        assertEquals(GuardStatus.PARENT_OVERRIDE, state().guardState)

        assertEquals(ForceLockStartResult.Started, LocalPolicyRuntime.beginForceLock(10))

        // Entering the lock ends the weaker temporary unlock; only the lease remains.
        assertTrue(state().forceLocked)
        assertEquals(GuardStatus.ENFORCING, state().guardState)
        assertFalse(LocalPolicyRuntime.isTemporaryUnlocked())
        assertTrue(LocalPolicyRuntime.isLockScreen())

        // Releasing the lock must not restore the parent's temporary unlock.
        assertTrue(LocalPolicyRuntime.cancelForceLock(ForceLockEndReason.USER_CANCEL))
        assertFalse(state().forceLocked)
        assertEquals(GuardStatus.ENFORCING, state().guardState)
        assertFalse(LocalPolicyRuntime.isTemporaryUnlocked())
        assertTrue(LocalPolicyRuntime.isLockScreen())
    }

    @Test
    fun beginForceLockRejectsInvalidDuration() {
        assertEquals(
            ForceLockStartResult.Rejected(ForceLockRejectReason.INVALID_DURATION),
            LocalPolicyRuntime.beginForceLock(4),
        )
        assertFalse(state().forceLocked)
    }

    @Test
    fun remoteForceLockUsesTheHostedPartitionAndThePhoneDurationRange() {
        // The phone command is only valid while the hosted rule partition owns execution.
        assertEquals(
            ForceLockStartResult.Rejected(ForceLockRejectReason.NOT_LOCAL),
            LocalPolicyRuntime.beginForceLock(30, remote = true),
        )

        assertTrue(
            LocalPolicyRuntime.enterHostedMode(LocalRuleSets.from(rules()), 1L, subjectId = 42L),
        )
        LocalPolicyRuntime.activate()

        assertEquals(
            ForceLockStartResult.Started,
            LocalPolicyRuntime.beginForceLock(1, remote = true),
        )
        assertTrue(state().forceLocked)
        assertEquals(1, state().forceLockDurationMinutes)
        // A second start never extends the lease.
        assertEquals(
            ForceLockStartResult.AlreadyActive,
            LocalPolicyRuntime.beginForceLock(1440, remote = true),
        )

        assertTrue(LocalPolicyRuntime.cancelForceLock(ForceLockEndReason.USER_CANCEL))
        // 4 minutes is outside the LOCAL Web's 5–120 range but valid from the phone picker.
        assertEquals(
            ForceLockStartResult.Started,
            LocalPolicyRuntime.beginForceLock(4, remote = true),
        )
        assertTrue(LocalPolicyRuntime.cancelForceLock(ForceLockEndReason.USER_CANCEL))
        assertEquals(
            ForceLockStartResult.Rejected(ForceLockRejectReason.INVALID_DURATION),
            LocalPolicyRuntime.beginForceLock(ForceLockTiming.REMOTE_MAX_MINUTES + 1, remote = true),
        )
        assertEquals(
            ForceLockStartResult.Rejected(ForceLockRejectReason.INVALID_DURATION),
            LocalPolicyRuntime.beginForceLock(ForceLockTiming.REMOTE_MIN_MINUTES - 1, remote = true),
        )
    }

    @Test
    fun remoteForceLockAlsoSupersedesTheHostedTemporaryUnlock() {
        assertTrue(
            LocalPolicyRuntime.enterHostedMode(LocalRuleSets.from(rules()), 1L, subjectId = 42L),
        )
        LocalPolicyRuntime.activate()
        LocalPolicyRuntime.beginParentOverride(60_000L)
        assertEquals(GuardStatus.PARENT_OVERRIDE, state().guardState)

        assertEquals(
            ForceLockStartResult.Started,
            LocalPolicyRuntime.beginForceLock(30, remote = true),
        )
        assertTrue(state().forceLocked)
        assertEquals(GuardStatus.ENFORCING, state().guardState)
        assertFalse(LocalPolicyRuntime.isTemporaryUnlocked())
    }

    @Test
    fun endingTheSessionForTheLockDoesNotStartARest() {
        assertEquals(
            SessionStartResult.Started,
            PolicyModeCoordinator.startLocalDirectSession(),
        )
        assertEquals(ForceLockStartResult.Started, LocalPolicyRuntime.beginForceLock(15))

        assertTrue(LocalPolicyRuntime.endSessionForForceLock())
        assertEquals(SessionState.IDLE, state().sessionState)
        assertNull(LocalPolicyRuntime.currentPlan)
        // The parent chose the full lock duration; the stop must not insert a rest behind it.
        assertEquals(0L, state().restRemainingSeconds)
        assertNotEquals(GuardStatus.PARENT_OVERRIDE, state().guardState)
        // Ending an already empty session is a no-op, so entry orchestration stays idempotent.
        assertFalse(LocalPolicyRuntime.endSessionForForceLock())
    }

    @Test
    fun theLeaseSurvivesTheGuardLeavingStudyMode() {
        assertTrue(LocalPolicyRuntime.enterStudyMode())
        assertEquals(GuardStatus.STUDY_MODE, state().guardState)

        assertEquals(ForceLockStartResult.Started, LocalPolicyRuntime.beginForceLock(10))
        LocalPolicyRuntime.exitStudyMode()

        assertTrue(state().forceLocked)
        assertTrue(LocalPolicyRuntime.isForceLocked())
        assertNull(state().studyRound)
    }

    @Test
    fun cancellingReturnsToTheOrdinaryChildLockAndAllowsAStart() {
        assertEquals(ForceLockStartResult.Started, LocalPolicyRuntime.beginForceLock(10))

        assertTrue(LocalPolicyRuntime.cancelForceLock(ForceLockEndReason.USER_CANCEL))
        assertFalse(state().forceLocked)
        assertFalse(LocalPolicyRuntime.isForceLocked())
        // No session exists, so this is the normal child lock after the lease ends.
        assertTrue(LocalPolicyRuntime.isLockScreen())

        assertEquals(
            SessionStartResult.Started,
            PolicyModeCoordinator.startLocalDirectSession(),
        )
    }

    @Test
    fun leavingLocalModeClearsTheLease() {
        assertEquals(ForceLockStartResult.Started, LocalPolicyRuntime.beginForceLock(10))

        LocalPolicyRuntime.deactivate()

        assertFalse(LocalPolicyRuntime.isForceLocked())
        assertFalse(state().forceLocked)
    }
}
