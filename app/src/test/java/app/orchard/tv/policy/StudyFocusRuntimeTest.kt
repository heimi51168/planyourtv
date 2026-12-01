package app.orchard.tv.policy

import android.app.Application
import android.os.PowerManager
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalRuleSets
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.StudyFocusAction
import com.planyourtv.policy.StudyFocusEvent
import com.planyourtv.policy.TvStore
import org.junit.After
import org.junit.Assert.assertEquals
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
 * The hosted focus round reports START/PROGRESS/END to the parent account, while a LOCAL round
 * stays entirely local. The runtime is the execution authority; these events are reporting only.
 */
@RunWith(RobolectricTestRunner::class)
class StudyFocusRuntimeTest {
    private val pin = "246810"
    private val studyPackage = "com.example.study"
    private val videoPackage = "com.example.video"
    private val memberId = 42L
    private lateinit var app: Application
    private val events = mutableListOf<StudyFocusEvent>()

    private fun rules() = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekendWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekdayLimitMinutes = 60,
            weekendLimitMinutes = 60,
            studyLimitMinutes = 30,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 0,
        allowedPackages = setOf(videoPackage),
        studyPackages = setOf(studyPackage),
        studyEarnEnabled = true,
        studyEarnPackages = setOf(studyPackage),
        studyEarnStudyMinutes = 2,
        studyEarnRewardMinutes = 1,
    )

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        assertTrue(
            LocalPolicyRuntime.enterHostedMode(LocalRuleSets.from(rules()), 1L, memberId),
        )
        LocalPolicyRuntime.activate()
        events.clear()
        LocalPolicyRuntime.setStudyFocusSink { events += it }
    }

    @After
    fun tearDown() {
        LocalPolicyRuntime.debugResetForTest()
    }

    private fun startRound() {
        assertEquals(
            SessionStartResult.Started,
            LocalPolicyRuntime.startStudyRound(studyPackage, videoPackage),
        )
    }

    @Test
    fun startTickAndCancelReportOneHostedRound() {
        startRound()

        val started = events.single()
        assertEquals(StudyFocusAction.START, started.action)
        assertEquals(memberId, started.learnerId)
        assertEquals(studyPackage, started.studyPackage)
        // The plan is the X-minute reward target, not this round's full study allowance.
        assertEquals(120L, started.plannedSeconds)
        assertTrue(started.sessionId.startsWith("tvstudy-"))

        repeat(30) { LocalPolicyRuntime.onTick() }
        val progress = events.last()
        assertEquals(StudyFocusAction.PROGRESS, progress.action)
        assertEquals(30L, progress.studiedSeconds)
        assertEquals(started.sessionId, progress.sessionId)

        assertTrue(LocalPolicyRuntime.cancelStudyRound("PARENT_OVERRIDE"))
        val end = events.last()
        assertEquals(StudyFocusAction.END, end.action)
        assertEquals("PARENT_OVERRIDE", end.endReason)
        assertEquals(30L, end.studiedSeconds)
    }

    @Test
    fun pauseAndResumeReportTheFrozenProgress() {
        startRound()
        repeat(5) { LocalPolicyRuntime.onTick() }

        assertTrue(LocalPolicyRuntime.pauseStudyRound("SCREEN_OFF"))
        assertEquals(5L, events.last().studiedSeconds)
        assertEquals(StudyFocusAction.PROGRESS, events.last().action)

        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.resumeStudyRound())
        assertEquals(5L, events.last().studiedSeconds)
        assertEquals(StudyFocusAction.PROGRESS, events.last().action)
    }

    @Test
    fun aMemberSwitchClosesTheOutgoingMembersRound() {
        startRound()

        assertTrue(LocalPolicyRuntime.ensureHostedSubject(memberId + 1L))

        val end = events.last()
        assertEquals(StudyFocusAction.END, end.action)
        assertEquals("MEMBER_SWITCH", end.endReason)
        assertEquals(memberId, end.learnerId)
    }

    @Test
    fun aLocalRoundNeverReports() {
        LocalPolicyRuntime.debugResetForTest()
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        LocalPolicyRuntime.activate()
        events.clear()
        LocalPolicyRuntime.setStudyFocusSink { events += it }

        startRound()
        repeat(30) { LocalPolicyRuntime.onTick() }
        LocalPolicyRuntime.cancelStudyRound("MODE_CHANGED")

        assertTrue(events.isEmpty())
    }
}
