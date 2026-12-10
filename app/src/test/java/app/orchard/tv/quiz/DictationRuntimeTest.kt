package app.orchard.tv.quiz

import android.os.Build
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.TvStore
import com.planyourtv.policy.quiz.CourseOrigin
import com.planyourtv.policy.quiz.QuizAnswerKind
import com.planyourtv.policy.quiz.QuizAnswerScope
import com.planyourtv.policy.quiz.QuizConfig
import com.planyourtv.policy.quiz.QuizDictationSpec
import com.planyourtv.policy.quiz.QuizItem
import com.planyourtv.policy.quiz.QuizLevelPackage
import com.planyourtv.policy.quiz.QuizPackageSource
import com.planyourtv.policy.quiz.QuizPresentation
import com.planyourtv.policy.quiz.QuizRun
import com.planyourtv.policy.quiz.QuizSession
import com.planyourtv.policy.quiz.QuizSessionStatus
import com.planyourtv.policy.quiz.QuizSubmission
import com.planyourtv.policy.quiz.QuizTypeFilter
import com.planyourtv.policy.quiz.ReadAloudCategory
import com.planyourtv.quiz.QuizHost
import com.planyourtv.quiz.QuizHostHolder
import com.planyourtv.quiz.QuizQuestionCache
import com.planyourtv.quiz.QuizRuntime
import com.planyourtv.quiz.QuizSessionStore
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
 * Pins the dictation runtime contract: the typed spelling (not a tap, not a
 * score) commits the answer, normalization is case- and punctuation-insensitive,
 * a timeout is always wrong but keeps the typed prefix for feedback, and a
 * level that cannot execute dictation refuses to start instead of silently
 * dropping those questions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class DictationRuntimeTest {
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
        QuizQuestionCache.initForTest(context, "dictation_runtime_test.db")
        QuizSessionStore.clearSession()
    }

    @After
    fun tearDown() {
        QuizSessionStore.clearSession()
    }

    @Test
    fun aCorrectSpellingIsCaseInsensitiveAndAdvancesTheRound() {
        save(runningSession(listOf(dictationItem(), choiceItem())))

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerDictation(
                textAnswer = "ApPlE",
                timedOut = false,
                answeredAt = now + 3_000L,
                nowMs = now + 4_000L,
            ),
        )

        val run = requireNotNull(requireNotNull(QuizSessionStore.loadSession()).run)
        assertEquals(1, run.index)
        assertEquals(1, run.correctCount)
        assertTrue(run.feedbackOpen)
        val submission = run.submissions.single()
        assertEquals("apple", submission.textAnswer)
        assertTrue(submission.correct)
        assertFalse(submission.timedOut)
        assertNull(submission.score)
        assertNull(submission.selectedIndex)
        assertTrue(submission.selectedIndices.isEmpty())
    }

    @Test
    fun spacesAndPunctuationNeverChangeCorrectness() {
        save(
            runningSession(
                listOf(
                    dictationItem(prompt = "T-shirt", meaning = "T恤"),
                    choiceItem(),
                ),
            ),
        )

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerDictation(
                textAnswer = "t shirt",
                timedOut = false,
                answeredAt = now + 1_000L,
            ),
        )

        val submission = requireNotNull(
            requireNotNull(QuizSessionStore.loadSession()).run,
        ).submissions.single()
        assertEquals("tshirt", submission.textAnswer)
        assertTrue(submission.correct)
    }

    @Test
    fun aWrongSpellingIsWrongButStillCommitsTheRound() {
        save(runningSession(listOf(dictationItem(), choiceItem())))

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerDictation(
                textAnswer = "appl",
                timedOut = false,
                answeredAt = now + 1_000L,
            ),
        )

        val run = requireNotNull(requireNotNull(QuizSessionStore.loadSession()).run)
        assertEquals(1, run.index)
        assertEquals(0, run.correctCount)
        val submission = run.submissions.single()
        assertEquals("appl", submission.textAnswer)
        assertFalse(submission.correct)
    }

    @Test
    fun aTimeoutIsAlwaysWrongAndKeepsTheTypedPrefix() {
        save(runningSession(listOf(dictationItem(), choiceItem())))

        assertEquals(
            QuizChallenge.AnswerOutcome.Answered,
            QuizChallenge.answerDictation(
                textAnswer = "app",
                timedOut = true,
                answeredAt = now + 45_000L,
                nowMs = now + 46_000L,
            ),
        )

        val submission = requireNotNull(
            requireNotNull(QuizSessionStore.loadSession()).run,
        ).submissions.single()
        assertEquals("app", submission.textAnswer)
        assertTrue(submission.timedOut)
        assertFalse(submission.correct)
        assertNull(submission.score)
    }

    @Test
    fun anEmptySubmitLeavesTheRoundUntouched() {
        save(runningSession(listOf(dictationItem(), choiceItem())))

        val invalid = listOf(
            QuizChallenge.answerDictation(null, false, now + 1_000L),
            QuizChallenge.answerDictation("   ", false, now + 1_000L),
            QuizChallenge.answerDictation("apple", false, 0L),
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
    fun theChoicePathCannotGradeADictationItem() {
        save(runningSession(listOf(dictationItem(), choiceItem())))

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
    fun theReadAloudPathCannotGradeADictationItem() {
        save(runningSession(listOf(dictationItem(), choiceItem())))

        val outcome = QuizChallenge.answerReadAloud(95, false, now + 1_000L)
        assertEquals(
            "WRONG_ANSWER_KIND",
            (outcome as QuizChallenge.AnswerOutcome.Failed).code,
        )
    }

    @Test
    fun aSecondCommitForTheSameItemIsRefused() {
        val item = dictationItem()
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
                        textAnswer = "apple",
                    ),
                ),
            ),
        )

        val outcome = QuizChallenge.answerDictation("apple", false, now + 1_000L)
        assertEquals(
            "DUPLICATE_ANSWER",
            (outcome as QuizChallenge.AnswerOutcome.Failed).code,
        )
    }

    @Test
    fun dictationStartGatesNeedOnlyABank() {
        val level = dictationLevel()
        val ready = QuizQuestionCache.PackageAvailability(sourceCounts = listOf(3), available = 3)
        val empty = QuizQuestionCache.PackageAvailability(sourceCounts = listOf(0), available = 0)

        assertEquals("DICTATION_BANK_EMPTY", QuizChallenge.dictationStartIssue(level, empty))
        assertNull(QuizChallenge.dictationStartIssue(level, ready))

        // Dictation never requires the SOE scoring setup the read-aloud gate
        // checks, and a choice-only level is never blocked by either gate.
        val choiceOnly = QuizLevelPackage(
            id = "level-choice",
            name = "choice",
            sources = listOf(QuizPackageSource.Course(choiceScope())),
        )
        assertNull(QuizChallenge.readAloudStartIssue(level, ready, phone = true))
        assertNull(QuizChallenge.dictationStartIssue(choiceOnly, empty))
    }

    @Test
    fun publishReservedUsesTheRoundTimeLimitForDictation() {
        val dictation = cached(dictationItem(timeLimitSec = 45))
        val published = QuizChallenge.publishReserved(dictation, defaultTimeLimitSec = 60)

        assertEquals(dictation.cacheId, published.cacheId)
        assertEquals(dictation.sourceKind, published.sourceKind)
        assertEquals(dictation.sourceRef, published.sourceRef)
        // Dictation timing is the quiz's configured per-question limit; the
        // stored difficulty-derived value must not survive the round default.
        assertEquals(60, published.timeLimitSec)
        assertEquals(60, published.recommendedTimeSec)

        val choice = QuizChallenge.publishReserved(cached(choiceItem()), 60)
        assertEquals(60, choice.timeLimitSec)
        assertEquals(60, choice.recommendedTimeSec)
    }

    @Test
    fun optionShuffleNeverRewritesTheDictationAnswerIndex() {
        val dictation = dictationItem()
        val choice = choiceItem()

        val shuffled = QuizChallenge.shuffleOptions(listOf(dictation, choice))

        val shuffledDictation = shuffled[0]
        assertTrue(shuffledDictation.isDictation)
        assertEquals(-1, shuffledDictation.answerIndex)
        assertTrue(shuffledDictation.options.isEmpty())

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
        id = "sess_dictation_test",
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

    private fun dictationItem(
        prompt: String = "apple",
        meaning: String = "苹果",
        timeLimitSec: Int = 45,
    ): QuizItem = QuizItem(
        questionId = "rd-test-0001",
        prompt = prompt,
        options = emptyList(),
        answerIndex = -1,
        difficulty = "medium",
        timeLimitSec = timeLimitSec,
        recommendedTimeSec = timeLimitSec,
        answerKind = QuizAnswerKind.DICTATION,
        presentation = QuizPresentation.DICTATION,
        dictation = QuizDictationSpec(
            language = "en",
            phonetic = "/ˈæp.əl/",
            meaning = meaning,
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
            sourceRef = "preset-dict-v1",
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

    private fun dictationLevel(): QuizLevelPackage = QuizLevelPackage(
        id = "level-dict",
        name = "英语听写",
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
                answerKind = QuizTypeFilter.DICTATION,
                origin = CourseOrigin.PRESET,
                dictationCategory = ReadAloudCategory.WORD,
            ),
        ),
    )
}