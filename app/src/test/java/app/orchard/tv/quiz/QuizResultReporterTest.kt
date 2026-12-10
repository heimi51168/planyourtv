package app.orchard.tv.quiz

import com.planyourtv.policy.quiz.QuizAnswerKind
import com.planyourtv.policy.quiz.QuizConfig
import com.planyourtv.policy.quiz.QuizItem
import com.planyourtv.policy.quiz.QuizRun
import com.planyourtv.policy.quiz.QuizSession
import com.planyourtv.policy.quiz.QuizSessionStatus
import com.planyourtv.policy.quiz.QuizSubmission
import com.planyourtv.quiz.UploadOutbox
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class QuizResultReporterTest {
    private val runUid = "run-u1"

    private fun singleItem(questionId: String) = QuizItem(
        questionId = questionId,
        prompt = "p1",
        options = listOf("a", "b", "c"),
        answerIndex = 2,
        difficulty = "easy",
        // Display order -> published order: display 1 is published 0.
        optionOrder = listOf(2, 0, 1),
    )

    private fun multipleItem(questionId: String) = QuizItem(
        questionId = questionId,
        prompt = "p2",
        options = listOf("a", "b", "c"),
        answerIndex = 1,
        difficulty = "hard",
        optionOrder = listOf(1, 0, 2),
        answerIndices = listOf(1, 2),
        answerKind = QuizAnswerKind.MULTIPLE,
    )

    private fun readAloudItem(questionId: String) = QuizItem(
        questionId = questionId,
        prompt = "p3",
        options = emptyList(),
        answerIndex = 0,
        difficulty = "medium",
        answerKind = QuizAnswerKind.READ_ALOUD,
    )

    private fun session(): QuizSession {
        val q1 = CloudRunClient.questionId(runUid, 1)
        val q2 = CloudRunClient.questionId(runUid, 2)
        val q3 = CloudRunClient.questionId(runUid, 3)
        return QuizSession(
            id = "session-1",
            createdAt = 1_000L,
            updatedAt = 2_000L,
            expiresAt = 9_000L,
            status = QuizSessionStatus.SETTLING,
            config = QuizConfig(),
            cloudMemberId = 42L,
            cloudRunUid = runUid,
            cloudRunRequest = JSONObject().put("deviceNo", "TV-001"),
            items = listOf(singleItem(q1), multipleItem(q2), readAloudItem(q3)),
            run = QuizRun(
                startedAt = 10_000L,
                index = 3,
                correctCount = 2,
                earnedSeconds = 300,
                submissions = listOf(
                    QuizSubmission(
                        questionId = q1,
                        selectedIndex = 1,
                        correct = true,
                        timedOut = false,
                        answeredAt = 12_000L,
                    ),
                    QuizSubmission(
                        questionId = q2,
                        selectedIndex = null,
                        correct = true,
                        timedOut = false,
                        answeredAt = 15_000L,
                        selectedIndices = listOf(2, 0),
                    ),
                    QuizSubmission(
                        questionId = q3,
                        selectedIndex = null,
                        correct = false,
                        timedOut = true,
                        answeredAt = 20_000L,
                    ),
                ),
            ),
        )
    }

    @Test
    fun buildPayloadMapsLocalAnswersToPublishedOrder() {
        val payload = QuizResultReporter.buildPayload(session(), earnedSeconds = 300, grantedSeconds = 120)

        assertEquals(42L, payload.getLong("learnerId"))
        assertEquals(runUid, payload.getString("runUid"))
        val main = payload.getJSONObject("mainBody")
        assertEquals(10_000L, main.getLong("startedAtMs"))
        assertEquals(20_000L, main.getLong("finishedAtMs"))
        assertEquals(300, main.getInt("earnedSeconds"))
        assertEquals(120, main.getInt("grantedSeconds"))
        assertEquals("TV-001", main.getString("deviceNo"))

        val counts = main.getJSONObject("counts")
        assertEquals(1, counts.getJSONObject("EASY").getInt("correct"))
        assertEquals(1, counts.getJSONObject("HARD").getInt("correct"))
        assertEquals(1, counts.getJSONObject("MEDIUM").getInt("timeout"))
        assertEquals(0, counts.getJSONObject("EASY").getInt("wrong"))
        assertEquals(0, counts.getJSONObject("HARD").getInt("timeout"))

        val answers = payload.getJSONArray("answers")
        assertEquals(3, answers.length())

        // Single choice: display 1 -> published 0.
        val a1 = answers.getJSONObject(0)
        assertEquals(1, a1.getInt("orderNo"))
        assertEquals(0, a1.getInt("choiceIndex"))
        assertTrue(a1.getBoolean("correct"))
        assertFalse(a1.getBoolean("timedOut"))
        assertFalse(a1.has("choiceIndexes"))

        // Multiple choice: display {2,0} -> published {2,1}, distinct + sorted.
        val a2 = answers.getJSONObject(1)
        assertEquals(2, a2.getInt("orderNo"))
        val indexes = a2.getJSONArray("choiceIndexes")
        assertEquals(2, indexes.length())
        assertEquals(1, indexes.getInt(0))
        assertEquals(2, indexes.getInt(1))
        assertFalse(a2.has("choiceIndex"))

        // Read-aloud timeout: no local score is reported.
        val a3 = answers.getJSONObject(2)
        assertEquals(3, a3.getInt("orderNo"))
        assertTrue(a3.getBoolean("timedOut"))
        assertFalse(a3.getBoolean("correct"))
        assertFalse(a3.has("score"))
    }

    @Test
    fun placeholderAndFinalBodiesDifferOnlyInTheGrant() {
        val placeholder = QuizResultReporter.buildPayload(session(), 300, 0)
        val finalBody = QuizResultReporter.buildPayload(session(), 300, 120)
        assertEquals(finalBody.getJSONArray("answers").toString(), placeholder.getJSONArray("answers").toString())
        val samePlaceholder = JSONObject(placeholder.getJSONObject("mainBody").toString())
        val sameFinal = JSONObject(finalBody.getJSONObject("mainBody").toString())
        samePlaceholder.remove("grantedSeconds")
        sameFinal.remove("grantedSeconds")
        assertEquals(sameFinal.toString(), samePlaceholder.toString())
    }

    @Test
    fun clampGrantKeepsServerAcceptedRange() {
        assertEquals(120, QuizResultReporter.clampGrant(300, 120))
        assertEquals(300, QuizResultReporter.clampGrant(300, 900))
        assertEquals(0, QuizResultReporter.clampGrant(300, -5))
        assertEquals(0, QuizResultReporter.clampGrant(0, 0))
    }

    @Test
    fun enqueueStoresPlaceholderUntilFinalize() {
        val context = RuntimeEnvironment.getApplication()
        UploadOutbox.initForTest(context, "quiz_result_reporter_test.db")
        try {
            UploadOutbox.clear()
            val session = session()

            assertTrue(QuizResultReporter.enqueue(session))
            // A second enqueue of the same round is not a new row.
            assertFalse(QuizResultReporter.enqueue(session))
            assertEquals(1, UploadOutbox.pendingCount("quiz.result"))
            // The placeholder must not upload before the grant is known.
            assertTrue(UploadOutbox.due("quiz.result", nowMs = Long.MAX_VALUE).isEmpty())

            val finalPayload = QuizResultReporter.buildPayload(session, 300, 120).toString()
            assertTrue(
                UploadOutbox.finalize("quiz.result", "quiz.result:$runUid", finalPayload),
            )
            val due = UploadOutbox.due("quiz.result", nowMs = Long.MAX_VALUE)
            assertEquals(1, due.size)
            val parsed = JSONObject(due[0].payload)
            assertEquals(120, parsed.getJSONObject("mainBody").getInt("grantedSeconds"))

            // Unbind clears only this feature's rows.
            assertTrue(UploadOutbox.clear("other.kind"))
            assertEquals(1, UploadOutbox.pendingCount())
            assertTrue(UploadOutbox.clear("quiz.result"))
            assertEquals(0, UploadOutbox.pendingCount())
        } finally {
            UploadOutbox.closeForTest()
        }
    }
}