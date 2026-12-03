package app.orchard.tv.ui.policy

import com.planyourtv.policy.quiz.QuizSession
import com.planyourtv.policy.quiz.QuizSessionStatus
import com.planyourtv.quiz.QuizRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The unlock-choice row and the cloud quiz setup face share [quizEntryIssue]; these pin the
 * precedence so the row's orange notice always matches what entering the quiz page would say.
 */
class QuizEntryGateTest {

    private fun level(available: Int) =
        QuizRuntime.LevelState(id = "cloud:1", name = "L1", available = available, qbLevelId = 1L)

    private fun session(status: QuizSessionStatus) = QuizSession(
        id = "session-1",
        createdAt = 0L,
        updatedAt = 0L,
        expiresAt = Long.MAX_VALUE,
        status = status,
    )

    @Test
    fun planErrorWinsOverEveryOtherGate() {
        val state = QuizRuntime.UiState(
            enabled = false,
            cloudPlanError = "DISABLED",
            cloudCheckinBlocked = true,
            cloudCheckinMessage = "打卡",
            answerLevels = emptyList(),
        )
        assertEquals(QuizEntryIssue.PlanError("DISABLED"), quizEntryIssue(state))
    }

    @Test
    fun checkinGateCarriesBackendMessage() {
        val state = QuizRuntime.UiState(
            cloudCheckinBlocked = true,
            cloudCheckinMessage = "当前还有打卡任务未完成",
            answerLevels = listOf(level(5)),
        )
        assertEquals(
            QuizEntryIssue.CheckinBlocked("当前还有打卡任务未完成"),
            quizEntryIssue(state),
        )
    }

    @Test
    fun checkinGateWithoutMessageStaysBlankForTheDefaultCopy() {
        val state = QuizRuntime.UiState(
            cloudCheckinBlocked = true,
            cloudCheckinMessage = null,
            answerLevels = listOf(level(5)),
        )
        assertEquals(QuizEntryIssue.CheckinBlocked(null), quizEntryIssue(state))
    }

    @Test
    fun disabledWinsOverLevelProblems() {
        val state = QuizRuntime.UiState(enabled = false, answerLevels = emptyList())
        assertEquals(QuizEntryIssue.Disabled, quizEntryIssue(state))
    }

    @Test
    fun emptyLevelsAreReportedSeparately() {
        val state = QuizRuntime.UiState(enabled = true, answerLevels = emptyList())
        assertEquals(QuizEntryIssue.NoLevels, quizEntryIssue(state))
    }

    @Test
    fun allLevelsEmptyIsNoQuestionsNotNoLevels() {
        val state = QuizRuntime.UiState(
            enabled = true,
            answerLevels = listOf(level(0), level(0)),
        )
        assertEquals(QuizEntryIssue.NoQuestions, quizEntryIssue(state))
    }

    @Test
    fun oneUsableLevelOpensTheRoute() {
        val state = QuizRuntime.UiState(
            enabled = true,
            answerLevels = listOf(level(0), level(3)),
        )
        assertNull(quizEntryIssue(state))
    }

    @Test
    fun runningRoundIsResumedEvenWhileTheCheckinGateIsClosed() {
        val state = QuizRuntime.UiState(
            session = session(QuizSessionStatus.RUNNING),
            cloudCheckinBlocked = true,
            cloudCheckinMessage = "打卡",
        )
        assertNull(quizEntryIssue(state))
    }

    @Test
    fun settlingAndStartingRoundsAreNeverBlocked() {
        for (status in listOf(
            QuizSessionStatus.SETTLING,
            QuizSessionStatus.STARTING,
            QuizSessionStatus.START_FAILED,
        )) {
            val state = QuizRuntime.UiState(
                session = session(status),
                cloudPlanError = "CLOUD_ENVELOPE_MISSING",
            )
            assertNull("status=$status must stay resumable", quizEntryIssue(state))
        }
    }

    @Test
    fun syncingWinsOverMissingDocumentAndEmptyLevels() {
        // A first binding clears the active cloud document; until the async fetch returns,
        // the row must say "syncing", not "a parent has not configured the quiz".
        val state = QuizRuntime.UiState(
            enabled = false,
            cloudPlanError = "NO_ACTIVE_DOCUMENT",
            cloudQuizSyncing = true,
            answerLevels = emptyList(),
        )
        assertEquals(QuizEntryIssue.Syncing, quizEntryIssue(state))
    }

    @Test
    fun syncingDoesNotBlockCachedLevels() {
        val state = QuizRuntime.UiState(
            enabled = true,
            cloudQuizSyncing = true,
            answerLevels = listOf(level(5)),
        )
        assertNull(quizEntryIssue(state))
    }

    @Test
    fun syncingDoesNotHideAResumableRound() {
        val state = QuizRuntime.UiState(
            session = session(QuizSessionStatus.RUNNING),
            cloudQuizSyncing = true,
            cloudPlanError = "NO_ACTIVE_DOCUMENT",
        )
        assertNull(quizEntryIssue(state))
    }

    @Test
    fun readyRoundStillNeedsANewRoundGate() {
        // READY means a fresh round may start; it is not a resume.
        val state = QuizRuntime.UiState(
            session = session(QuizSessionStatus.READY),
            cloudCheckinBlocked = true,
        )
        assertTrue(quizEntryIssue(state) is QuizEntryIssue.CheckinBlocked)
    }
}