package app.orchard.tv.policy

import android.app.Application
import android.os.PowerManager
import com.planyourtv.policy.LocalPolicyStore
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.PolicyStateRepository
import com.planyourtv.policy.SessionPauseReason
import com.planyourtv.policy.SessionPhase
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.SessionState
import com.planyourtv.policy.TvStore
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
import com.planyourtv.runtime.LocalPolicyRuntime
import com.planyourtv.runtime.LockLaunchPermit

/**
 * Unlimited apps are launched with a one-shot permit, never a session or a ledger entry. While one
 * is in front, a study round freezes (a round counts focused time in its own app) but an
 * entertainment session keeps counting: a session is a screen-time authorization and only
 * screen-off pauses it.
 */
@RunWith(RobolectricTestRunner::class)
class UnlimitedRuntimeTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"
    private val studyPackage = "com.example.study"
    private val unlimitedPackage = "com.example.free"
    private val allDay = LocalTimeWindow(0, 24 * 60)
    private lateinit var app: Application

    private fun state() = LocalPolicyRuntime.state.value

    /** Seconds charged by the running session, not the plan budget. */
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
        studyPackages = setOf(studyPackage),
        // The study round is opt-in since 2.0.001.
        studyEarnEnabled = true,
        unlimitedPackages = setOf(unlimitedPackage),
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

    private fun restartProcess() {
        LocalPolicyRuntime.debugSimulateProcessRestart()
        powerManager().setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        LocalPolicyRuntime.activate()
    }

    @Test
    fun anUnlimitedAppKeepsTheSessionCounting() {
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(10 * 60L))
        repeat(5) { LocalPolicyRuntime.onTick() }
        val charged = consumed()
        assertTrue(charged >= 5L)

        LocalPolicyRuntime.onForegroundChanged(unlimitedPackage)
        repeat(30) { LocalPolicyRuntime.onTick() }

        // A session is a screen-time authorization: an unlimited app in front never freezes it.
        assertEquals(charged + 30, consumed())
        assertEquals(SessionState.ACTIVE, state().sessionState)
        assertTrue(unlimitedPackage in state().allowedPackages)
    }

    @Test
    fun screenOffPausesAndScreenOnResumesWithAnUnlimitedAppInFront() {
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(10 * 60L))
        repeat(3) { LocalPolicyRuntime.onTick() }
        val charged = consumed()

        LocalPolicyRuntime.onForegroundChanged(unlimitedPackage)
        powerManager().setIsInteractive(false)
        LocalPolicyRuntime.onScreenOff()
        repeat(10) { LocalPolicyRuntime.onTick() }
        assertEquals(charged, consumed())

        // Screen-off is the only pause; lighting the screen resumes even with an unlimited app
        // in front.
        powerManager().setIsInteractive(true)
        LocalPolicyRuntime.onScreenOn()
        repeat(10) { LocalPolicyRuntime.onTick() }
        assertEquals(charged + 10, consumed())
    }

    @Test
    fun aLegacyUnlimitedPauseResumesAfterARestart() {
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(10 * 60L))
        repeat(3) { LocalPolicyRuntime.onTick() }
        // The old build could pause a session behind an unlimited app. Write the snapshot it
        // left behind (with a newer checkpoint so it wins over the subject cache); the current
        // runtime must count again instead of restoring that pause.
        val saved = PolicyStateRepository.loadRuntimeOrMigrate().snapshot
        val session = saved.session!!
        PolicyStateRepository.saveRuntime(
            saved.copy(
                session = session.copy(
                    phase = SessionPhase.PAUSED,
                    pausedAtEpochMs = System.currentTimeMillis(),
                    pauseReason = SessionPauseReason.UNLIMITED_APP,
                    checkpointWallMs = session.checkpointWallMs + 1L,
                ),
            ),
            durable = true,
            forceSync = true,
        )

        restartProcess()
        assertEquals(SessionState.ACTIVE, state().sessionState)
        // activate() runs one tick before this loop, so measure from the restored state.
        val restored = consumed()
        repeat(20) { LocalPolicyRuntime.onTick() }
        assertEquals(restored + 20, consumed())
    }

    @Test
    fun aStudyRoundAlsoFreezesBehindAnUnlimitedApp() {
        assertEquals(
            SessionStartResult.Started,
            LocalPolicyRuntime.startStudyRound(studyPackage, null),
        )
        repeat(3) { LocalPolicyRuntime.onTick() }
        val studied = state().studyRound!!.studiedSeconds

        LocalPolicyRuntime.onForegroundChanged(unlimitedPackage)
        repeat(20) { LocalPolicyRuntime.onTick() }

        assertEquals(studied, state().studyRound!!.studiedSeconds)
        assertTrue(state().studyRound!!.paused)

        // Resume must stay explicit: a foreground change alone does not restart the round.
        LocalPolicyRuntime.onForegroundChanged(videoPackage)
        LocalPolicyRuntime.onTick()
        assertEquals(studied, state().studyRound!!.studiedSeconds)

        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.resumeStudyRound())
        LocalPolicyRuntime.onTick()
        assertEquals(studied + 1, state().studyRound!!.studiedSeconds)
    }

    @Test
    fun anUnlimitedLaunchUsesAPermitButNoSessionOrLedger() {
        LockLaunchPermit.grant(unlimitedPackage)
        assertTrue(LockLaunchPermit.consume(unlimitedPackage))
        assertTrue(LockLaunchPermit.allowsForeground(unlimitedPackage))
        // The permit is one-shot.
        assertFalse(LockLaunchPermit.consume(unlimitedPackage))

        LocalPolicyRuntime.onForegroundChanged(unlimitedPackage)
        repeat(30) { LocalPolicyRuntime.onTick() }

        assertEquals(SessionState.IDLE, state().sessionState)
        assertNull(LocalPolicyRuntime.currentPlan)
        assertEquals(0L, state().dailyUsedSeconds)
        assertEquals(0L, state().studyDailyUsedSeconds)
        assertNull(LocalPolicyStore.loadSession())
    }
}
