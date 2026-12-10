package app.orchard.tv.quiz

import android.os.Build
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.TvStore
import com.planyourtv.policy.quiz.QuizAnswerScope
import com.planyourtv.policy.quiz.QuizAnswerKind
import com.planyourtv.policy.quiz.QuizConfig
import com.planyourtv.policy.quiz.QuizItem
import com.planyourtv.policy.quiz.QuizLevelPackage
import com.planyourtv.policy.quiz.QuizPackageSource
import com.planyourtv.policy.quiz.QuizPresentation
import com.planyourtv.policy.quiz.QuizReadAloudSpec
import com.planyourtv.policy.quiz.QuizRun
import com.planyourtv.policy.quiz.QuizSession
import com.planyourtv.policy.quiz.QuizSessionStatus
import com.planyourtv.policy.quiz.QuizSubmission
import com.planyourtv.policy.quiz.QuizTypeFilter
import com.planyourtv.policy.quiz.CourseOrigin
import com.planyourtv.policy.quiz.ReadAloudCategory
import com.planyourtv.quiz.QuizHost
import com.planyourtv.quiz.QuizHostHolder
import com.planyourtv.quiz.QuizQuestionCache
import com.planyourtv.quiz.QuizRuntime
import com.planyourtv.quiz.QuizSessionStore
import com.planyourtv.quiz.ReadAloudScoringStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * Pins the read-aloud runtime contract: a scoring result (not a tap) commits the
 * answer, the pass threshold comes from the frozen item, a timeout stays a
 * timeout, and a level that cannot execute read-aloud refuses to start instead
 * of silently dropping those questions.
 *
 * Robolectric 4.17 no longer ships API 21 and has no AndroidKeyStore, so the
 * runtime SDK is reported as 21 here. Session records then take the documented
 * API 21/22 plaintext-marker branch of [com.planyourtv.quiz.QuizCrypto]; the
 * API 23+ cipher path is verified on a real device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class ReadAloudRuntimeTest {
    private val now = 1_760_000_000_000L

    private object LocalQuizHost : QuizHost {
        override fun mode(): PolicyMode = PolicyMode.LOCAL
        override fun parentPageInUse(): Boolean = false
    }

    @Before
    fun setUp() {
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 21)
        val context = RuntimeEnvironment.getApplication()
        QuizHostHolder.install(LocalQuizHost)
        TvStore.init(context)
        QuizQuestionCache.initForTest(context, "read_aloud_runtime_test.db")
        QuizSessionStore.clearSession()
        ReadAloudScoringStore.clear()
    }

    @After
    fun tearDown() {
        QuizSessionStore.clearSession()
        ReadAloudScoringStore.clear()
    }

    @Test
    fun scoreAtOrAboveTheThresholdIsCorrectAndAdvancesTheRound() {
        save(runningSession(listOf(readAloudItem(threshold = 90), choiceItem())))

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerReadAloud(
                score = 92,
                timedOut = false,
                recordedAt = now + 3_000L,
                nowMs = now + 4_000L,
            ),
        )

        val run = requireNotNull(requireNotNull(QuizSessionStore.loadSession()).run)
        assertEquals(1, run.index)
        assertEquals(1, run.correctCount)
        assertTrue(run.feedbackOpen)
        val submission = run.submissions.single()
        assertEquals(92, submission.score)
        assertTrue(submission.correct)
        assertFalse(submission.timedOut)
        assertEquals(now + 3_000L, submission.answeredAt)
        assertNull(submission.selectedIndex)
        assertTrue(submission.selectedIndices.isEmpty())
    }

    @Test
    fun aLowScoreIsWrongButStillCommitsTheRound() {
        save(runningSession(listOf(readAloudItem(threshold = 90), choiceItem())))

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerReadAloud(
                score = 70,
                timedOut = false,
                recordedAt = now + 3_000L,
                nowMs = now + 4_000L,
            ),
        )

        val run = requireNotNull(requireNotNull(QuizSessionStore.loadSession()).run)
        assertEquals(1, run.index)
        assertEquals(0, run.correctCount)
        val submission = run.submissions.single()
        assertEquals(70, submission.score)
        assertFalse(submission.correct)
    }

    @Test
    fun theThresholdIsTheItemValueNotTheDefault() {
        save(runningSession(listOf(readAloudItem(threshold = 60), choiceItem())))

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerReadAloud(
                score = 65,
                timedOut = false,
                recordedAt = now + 3_000L,
                nowMs = now + 4_000L,
            ),
        )

        val submission = requireNotNull(
            requireNotNull(QuizSessionStore.loadSession()).run,
        ).submissions.single()
        assertTrue(submission.correct)
    }

    @Test
    fun aTimeoutHasNoScoreAndCountsAsWrong() {
        save(runningSession(listOf(readAloudItem(), choiceItem())))

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerReadAloud(
                score = null,
                timedOut = true,
                recordedAt = now + 15_000L,
                nowMs = now + 16_000L,
            ),
        )

        val submission = requireNotNull(
            requireNotNull(QuizSessionStore.loadSession()).run,
        ).submissions.single()
        assertNull(submission.score)
        assertTrue(submission.timedOut)
        assertFalse(submission.correct)
    }

    @Test
    fun invalidScoreCombinationsLeaveTheRoundUntouched() {
        save(runningSession(listOf(readAloudItem(), choiceItem())))

        val invalid = listOf(
            QuizChallenge.answerReadAloud(null, false, now + 1_000L),
            QuizChallenge.answerReadAloud(-1, false, now + 1_000L),
            QuizChallenge.answerReadAloud(101, false, now + 1_000L),
            QuizChallenge.answerReadAloud(90, true, now + 1_000L),
            QuizChallenge.answerReadAloud(90, false, 0L),
        )
        invalid.forEach { outcome ->
            assertEquals(
                "INVALID_ANSWER",
                (outcome as QuizChallenge.AnswerOutcome.Failed).code,
            )
        }

        val run = requireNotNull(requireNotNull(QuizSessionStore.loadSession()).run)
        assertEquals(0, run.index)
        assertTrue(run.submissions.isEmpty())
        assertFalse(run.feedbackOpen)
    }

    @Test
    fun theChoicePathCannotGradeAReadAloudItem() {
        save(runningSession(listOf(readAloudItem(), choiceItem())))

        val outcome = QuizChallenge.answer(
            selectedIndices = emptyList(),
            timedOut = false,
            nowMs = now + 1_000L,
        )
        assertEquals(
            "WRONG_ANSWER_KIND",
            (outcome as QuizChallenge.AnswerOutcome.Failed).code,
        )
        assertEquals(
            0,
            requireNotNull(requireNotNull(QuizSessionStore.loadSession()).run).index,
        )
    }

    @Test
    fun aSecondCommitForTheSameItemIsRefused() {
        val item = readAloudItem()
        save(
            runningSession(
                items = listOf(item, choiceItem()),
                submissions = listOf(
                    QuizSubmission(
                        questionId = item.questionId,
                        selectedIndex = null,
                        correct = true,
                        timedOut = false,
                        answeredAt = now,
                        score = 95,
                    ),
                ),
            ),
        )

        val outcome = QuizChallenge.answerReadAloud(95, false, now + 1_000L)
        assertEquals(
            "DUPLICATE_ANSWER",
            (outcome as QuizChallenge.AnswerOutcome.Failed).code,
        )
    }

    @Test
    fun readAloudStartGatesNameTheFirstMissingSetupStep() {
        val level = readAloudLevel()
        val ready = QuizQuestionCache.PackageAvailability(sourceCounts = listOf(3), available = 3)
        val empty = QuizQuestionCache.PackageAvailability(sourceCounts = listOf(0), available = 0)

        assertEquals(
            "READ_ALOUD_UNSUPPORTED_DEVICE",
            QuizChallenge.readAloudStartIssue(level, ready, phone = false),
        )
        assertEquals(
            "READ_ALOUD_KEY_MISSING",
            QuizChallenge.readAloudStartIssue(level, ready, phone = true),
        )

        assertTrue(
            ReadAloudScoringStore.saveCredentials(
                ReadAloudScoringStore.Credentials(
                    appId = "1250000000",
                    secretId = "AKIDexampleSecretId123",
                    secretKey = "exampleSecretKey456",
                ),
            ),
        )
        assertEquals(
            "READ_ALOUD_CONSENT_MISSING",
            QuizChallenge.readAloudStartIssue(level, ready, phone = true),
        )

        assertTrue(ReadAloudScoringStore.recordConsent(now))
        assertEquals(
            "READ_ALOUD_BANK_EMPTY",
            QuizChallenge.readAloudStartIssue(level, empty, phone = true),
        )
        assertNull(QuizChallenge.readAloudStartIssue(level, ready, phone = true))

        // A level with no read-aloud source is never blocked by any gate.
        val choiceOnly = QuizLevelPackage(
            id = "level-choice",
            name = "choice",
            sources = listOf(QuizPackageSource.Course(choiceScope())),
        )
        assertNull(QuizChallenge.readAloudStartIssue(choiceOnly, empty, phone = false))
    }

    @Test
    fun publishReservedKeepsTheReadAloudRecordingWindow() {
        val readAloud = cached(readAloudItem())
        val published = QuizChallenge.publishReserved(readAloud, defaultTimeLimitSec = 60)

        assertEquals(readAloud.cacheId, published.cacheId)
        assertEquals(readAloud.sourceKind, published.sourceKind)
        assertEquals(readAloud.sourceRef, published.sourceRef)
        // The seed budget (8 s record + margin) must survive the round default.
        assertEquals(15, published.timeLimitSec)
        assertEquals(15, published.recommendedTimeSec)

        val choice = QuizChallenge.publishReserved(cached(choiceItem()), 60)
        assertEquals(60, choice.timeLimitSec)
        assertEquals(60, choice.recommendedTimeSec)
    }

    @Test
    fun optionShuffleNeverRewritesTheReadAloudAnswerIndex() {
        val readAloud = readAloudItem()
        val choice = choiceItem()

        val shuffled = QuizChallenge.shuffleOptions(listOf(readAloud, choice))

        val shuffledReadAloud = shuffled[0]
        assertTrue(shuffledReadAloud.isReadAloud)
        assertEquals(-1, shuffledReadAloud.answerIndex)
        assertTrue(shuffledReadAloud.options.isEmpty())

        val shuffledChoice = shuffled[1]
        assertEquals(3, shuffledChoice.options.size)
        shuffledChoice.answerIndices.forEach { displayIndex ->
            assertTrue(displayIndex in shuffledChoice.options.indices)
            assertEquals("2", shuffledChoice.options[displayIndex])
        }
    }

    private fun save(session: QuizSession) {
        assertTrue(QuizSessionStore.saveSession(session))
        assertNotNull(QuizRuntime.refresh().session)
    }

    private fun runningSession(
        items: List<QuizItem>,
        submissions: List<QuizSubmission> = emptyList(),
    ): QuizSession = QuizSession(
        id = "sess_readaloud_test",
        source = QuizChallenge.LOCAL_BANK_SESSION_SOURCE,
        createdAt = now,
        updatedAt = now,
        expiresAt = now + 3_600_000L,
        status = QuizSessionStatus.RUNNING,
        config = QuizConfig(pullCount = 2, defaultTimeLimitSec = 60),
        items = items,
        run = QuizRun(
            startedAt = now,
            startedDate = "2026-12-05",
            index = 0,
            // Stored-session decoding refuses a run whose counters disagree
            // with its submissions, so a pre-seeded answer must be counted.
            correctCount = submissions.count { it.correct },
            earnedPoints = submissions.filter { it.correct }.sumOf { sub ->
                items.firstOrNull { it.questionId == sub.questionId }?.points ?: 0
            },
            deadlineAt = now + 60_000L,
            submissions = submissions,
        ),
    )

    private fun readAloudItem(
        threshold: Int = 90,
        maxRecordSec: Int = 8,
    ): QuizItem = QuizItem(
        questionId = "ra-test-0001",
        prompt = "apple",
        options = emptyList(),
        answerIndex = -1,
        difficulty = "easy",
        timeLimitSec = maxRecordSec + 7,
        recommendedTimeSec = maxRecordSec + 7,
        answerKind = QuizAnswerKind.READ_ALOUD,
        presentation = QuizPresentation.READ_ALOUD,
        readAloud = QuizReadAloudSpec(
            passScore = threshold,
            maxRecordSec = maxRecordSec,
        ),
    )

    private fun choiceItem(): QuizItem = QuizItem(
        questionId = "choice-0001",
        prompt = "1 + 1 = ?",
        options = listOf("1", "2", "3"),
        answerIndex = 1,
        difficulty = "easy",
    )

    private fun cached(question: QuizItem): QuizQuestionCache.CachedQuestion =
        QuizQuestionCache.CachedQuestion(
            cacheId = "cache-${question.questionId}",
            question = question,
            sourceKind = "seed",
            sourceRef = "preset-ra-v1",
            scopeKey = QuizQuestionCache.LOCAL_SCOPE,
            collectionId = null,
            receivedAt = now,
            expiresAt = null,
            state = "UNUSED",
        )

    private fun choiceScope(): QuizAnswerScope = QuizAnswerScope.create(
        grade = 4,
        semester = 1,
        subject = "MATH",
        textbook = "BUBIAN",
        scopeType = "MIDTERM",
        unitNo = null,
        difficulty = null,
    )!!

    private fun readAloudLevel(): QuizLevelPackage = QuizLevelPackage(
        id = "level-ra",
        name = "英语朗读",
        sources = listOf(
            QuizPackageSource.Course(
                scope = QuizAnswerScope.create(
                    grade = 4,
                    semester = 1,
                    subject = "ENGLISH",
                    textbook = "PEP",
                    scopeType = "REVIEW",
                    unitNo = null,
                    difficulty = null,
                )!!,
                answerKind = QuizTypeFilter.READ_ALOUD,
                origin = CourseOrigin.PRESET,
                readAloudCategory = ReadAloudCategory.WORD,
                readAloudPassScore = 90,
            ),
        ),
    )
}