package app.orchard.tv.quiz

import com.planyourtv.quiz.*
import com.planyourtv.runtime.FamilyHub
import com.planyourtv.runtime.LocalPolicyRuntime
import app.orchard.tv.policy.PolicyCloud
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.policy.QuizSettlementAnswer
import com.planyourtv.policy.Activation
import com.planyourtv.policy.LockReason
import com.planyourtv.policy.PolicyFlowTrace
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.PolicyUiState
import com.planyourtv.policy.RejectReason
import com.planyourtv.policy.RemotePolicyMode
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.SessionState
import com.planyourtv.policy.quiz.QUIZ_DOC_MAX_MAX_EARNED_SECONDS
import com.planyourtv.policy.quiz.QUIZ_EXTRA_PRACTICE_BATCH
import com.planyourtv.policy.quiz.QUIZ_MAX_EARNED_MINUTES
import com.planyourtv.policy.quiz.QUIZ_MAX_EXPLANATION_CHARS
import com.planyourtv.policy.quiz.QUIZ_MAX_ITEMS
import com.planyourtv.policy.quiz.QUIZ_MAX_LISTEN_TEXT_CHARS
import com.planyourtv.policy.quiz.QUIZ_MAX_PULL_COUNT
import com.planyourtv.policy.quiz.QUIZ_MIN_LOCAL_PULL_COUNT
import com.planyourtv.policy.quiz.QuizConfig
import com.planyourtv.policy.quiz.QuizExtraPracticeGate
import com.planyourtv.policy.quiz.QuizFeedbackHold
import com.planyourtv.policy.quiz.QuizItem
import com.planyourtv.policy.quiz.QuizLevelPackage
import com.planyourtv.policy.quiz.QuizRun
import com.planyourtv.policy.quiz.QuizScoringV6
import com.planyourtv.policy.quiz.QuizSession
import com.planyourtv.policy.quiz.QuizSessionStatus
import com.planyourtv.policy.quiz.QuizSubmission
import com.planyourtv.quiz.QuizQuestionCache
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.math.min

/**
 * The exam-like challenge state machine. It deliberately lives outside the policy
 * engines and outside the Aerial UI: the only integration point is the same
 * [PolicyModeCoordinator.startLocalManualSession] call the manual lock-screen
 * flow already uses. Every question in the round is answered, including after a
 * wrong answer. After each answer the round stays RUNNING with [QuizRun.feedbackOpen]
 * set, which pauses the next question; only [closeFeedback] resumes it, and the
 * last answer becomes SETTLING at that point so the child reads the feedback
 * before the positive report. The earned session starts only after
 * [completeReview]. Every answer is persisted before the next question so a
 * process restart cannot re-roll the round.
 */
object QuizChallenge {
    private const val TAG = "QuizChallenge"
    const val LOCAL_BANK_SESSION_SOURCE = "local-bank"
    private const val LOCAL_BANK_SESSION_TTL_MS = 7L * 24 * 60 * 60 * 1000L

    /** Single-flight for the hosted HTTP settlement; @Synchronized cannot wrap suspend. */
    private val hostedReviewMutex = Mutex()

    sealed interface BeginResult {
        data object Started : BeginResult
        data class Rejected(val code: String) : BeginResult
    }

    sealed interface AnswerOutcome {
        /** The answer is stored; feedback is now open and the round is paused. */
        data object Answered : AnswerOutcome
        /**
         * [message] is safe to show verbatim when the server refused with a
         * business reason; null means the UI falls back to the stable code.
         */
        data class Failed(val code: String, val message: String? = null) : AnswerOutcome
    }

    sealed interface FeedbackOutcome {
        /** Feedback is closed and the next question's full time has started. */
        data object Resumed : FeedbackOutcome
        /**
         * One question group ended and extra practice is available. The session
         * is still RUNNING and unsettled; the group-end dialog owns the choice.
         */
        data class BatchDone(val offer: ExtraPracticeOffer) : FeedbackOutcome
        /** The last answer has settled; the report screen now owns the round. */
        data class Finished(val result: Result) : FeedbackOutcome
        data class Failed(val code: String, val message: String? = null) : FeedbackOutcome
    }

    sealed interface AppendOutcome {
        data object Started : AppendOutcome
        data class Failed(val code: String, val message: String? = null) : AppendOutcome
    }

    /**
     * Read-only numbers the group-end dialog shows. They are computed from the
     * frozen session profile and the same V44 planner the report uses.
     */
    data class ExtraPracticeOffer(
        val thresholdSeconds: Int,
        val earnedSeconds: Int,
        val grantSeconds: Long,
        val capSeconds: Long,
        val quotaRemainingSeconds: Long?,
        /** True when a later wrong answer could drop the score below the threshold. */
        val penaltyPossible: Boolean,
        /** Unified QB run: the server still offers another auto-extra batch. */
        val canContinue: Boolean = true,
        /**
         * Unified QB run: the server accepts "unlock with the time earned so
         * far" while the round has not yet reached its cap.
         */
        val waiveAvailable: Boolean = false,
    ) {
        /** The most this round can grant: the lower of the per-session cap and today's quota. */
        val ceilingSeconds: Long
            get() = minOf(capSeconds, quotaRemainingSeconds ?: capSeconds)

        val deficitSeconds: Int
            get() = (thresholdSeconds - earnedSeconds).coerceAtLeast(0)

        val unlockReached: Boolean
            get() = thresholdSeconds == 0 || earnedSeconds >= thresholdSeconds

        /** Below the threshold there is deliberately no result button. */
        val viewResultVisible: Boolean
            get() = unlockReached && grantSeconds > 0L

        /** At least one way out of the group-end dialog is legal. */
        val resultVisible: Boolean
            get() = viewResultVisible || waiveAvailable
    }

    sealed interface ReviewOutcome {
        /** The earned session is running and the quiz record has been cleared. */
        data object Started : ReviewOutcome
        /** No time was earned; the quiz record has been cleared. */
        data object Cleared : ReviewOutcome
        /** The review is still readable and the policy engine refused to start. */
        data class Failed(val code: String) : ReviewOutcome
        /**
         * Hosted settlement was refused with the backend's user-facing reason and
         * the review is still retryable. [message] is safe to display verbatim.
         */
        data class Rejected(val message: String) : ReviewOutcome

        /** Stable label for logs; R8 renames the classes themselves in release builds. */
        fun logLabel(): String = when (this) {
            Started -> "STARTED"
            Cleared -> "CLEARED"
            is Failed -> "FAILED($code)"
            is Rejected -> "REJECTED"
        }
    }

    /**
     * Outcome of a child-confirmed exit from a running round.
     *
     * Unlike [abandon], this path owns the server round: a unified QB run is
     * cancelled so the next entry starts over at the level picker, and only a
     * crash / process death keeps a round resumable.
     */
    sealed interface RunningExitResult {
        /** The round is gone; the next entry starts from the level picker. */
        data object Cleared : RunningExitResult
        /**
         * The round could not be ended (local storage failed or the server was
         * unreachable). It stays resumable and the screen offers a retry.
         */
        data object Kept : RunningExitResult
    }

    data class Result(
        val correct: Boolean,
        val timedOut: Boolean,
        val correctIndex: Int,
        val explanation: String,
        val correctCount: Int,
        val earnedMinutes: Int,
        val earnedSeconds: Int,
    )

    /**
     * Starts a round. Local rounds use [levelId] to pick one of the parent
     * designed levels; a null id falls back to the first level for old callers.
     * Cloud/hosted rounds ignore the id and keep their own scope.
     */
    @Synchronized
    fun start(
        nowMs: Long = System.currentTimeMillis(),
        levelId: String? = null,
    ): BeginResult {
        val policy = PolicyModeCoordinator.state.value
        // Unbound TV: locally produced bank. Bound TV: the cloud source. The
        // engine reserves only from the scope selected by the policy mode.
        // Legacy redemption is a manual grant too; it has no local window, so the
        // phone is the authority instead of LockReason.MANUAL_WAITING.
        val redeemManual = isBoundRedeem(policy)
        // A waiting manual grant (the phone precomputed the time for a redemption)
        // reports PENDING with lockReason NONE. It is still the same manual channel.
        val manualPending = policy.activation == Activation.MANUAL &&
            policy.sessionState == SessionState.PENDING
        val localMode = policy.mode == PolicyMode.LOCAL
        val hostedMode = policy.mode == PolicyMode.CLOUD &&
            (policy.source == PolicySource.HOSTED || redeemManual)
        val policyReady = (localMode || hostedMode) &&
            policy.activation == Activation.MANUAL &&
            !policy.noTimedApps &&
            (policy.lockReason == LockReason.MANUAL_WAITING || redeemManual ||
                manualPending) &&
            policy.sessionState != SessionState.ACTIVE
        PolicyFlowTrace.event(
            "quiz.start.check",
            "mode" to policy.mode,
            "source" to policy.source,
            "activation" to policy.activation,
            "session" to policy.sessionState,
            "lock" to policy.lockReason,
            "redeemManual" to redeemManual,
            "manualPending" to manualPending,
            "noTimedApps" to policy.noTimedApps,
            "ready" to policyReady,
        )
        if (!policyReady) {
            PolicyFlowTrace.event("quiz.start.reject", "reason" to "NOT_AVAILABLE")
            return BeginResult.Rejected("NOT_AVAILABLE")
        }

        if (localMode) {
            var state = QuizRuntime.refresh()
            val existing = state.session
            if (existing != null) {
                when (existing.status) {
                    QuizSessionStatus.READY -> {
                        if (existing.source == QbClient.CLOUD_SESSION_SOURCE) {
                            return BeginResult.Rejected("NOT_READY")
                        }
                        // A session left by the old publish flow becomes bank
                        // rows before the first bank-backed round.
                        if (!QuizRecovery.importLegacyLocalReady(nowMs)) {
                            return BeginResult.Rejected("NOT_READY")
                        }
                        state = QuizRuntime.refresh()
                    }
                    QuizSessionStatus.DRAFT -> {
                        QuizSessionStore.clearSession()
                        QuizRuntime.refresh()
                    }
                    QuizSessionStatus.RUNNING -> return BeginResult.Rejected("ALREADY_RUNNING")
                    else -> return BeginResult.Rejected("NOT_READY")
                }
            }
            return startLocalRound(nowMs, levelId)
        }

        val state = QuizRuntime.refresh()
        val session = state.session ?: return BeginResult.Rejected("NOT_READY")
        if (session.status != QuizSessionStatus.READY) {
            return BeginResult.Rejected(if (session.status == QuizSessionStatus.RUNNING) "ALREADY_RUNNING" else "NOT_READY")
        }
        if (session.expiresAt <= nowMs) {
            QuizQuestionCache.release(session.id)
            QuizSessionStore.clearSession()
            QuizRuntime.refresh()
            return BeginResult.Rejected("EXPIRED")
        }
        // Unified QB run: grading, extra practice and settlement all live on
        // the server; the TV only renders questions and submits answers, so no
        // question-cache reservation happens here.
        if (session.cloudRunUid != null) {
            return startUnifiedRound(session, nowMs)
        }
        // Pre-unified cloud attempts are gone together with the legacy QB
        // attempt endpoints. Recovery normally discards them first; if one still
        // reaches here, drop it explicitly instead of resuming a dead round.
        Log.w(TAG, "refusing pre-unified cloud session: id=${session.id}")
        QuizQuestionCache.clearCloudScopes()
        QuizSessionStore.clearSession()
        QuizRuntime.refresh()
        return BeginResult.Rejected("NOT_READY")
    }

    /**
     * Starts a READY unified QB run. The items carry no answers — the server
     * judges every submission — so the only local work is the optional option
     * shuffle; the chosen display order is persisted as [QuizItem.optionOrder].
     */
    private fun startUnifiedRound(session: QuizSession, nowMs: Long): BeginResult {
        if (session.items.isEmpty()) return BeginResult.Rejected("NOT_READY")
        val items = if (session.config.shuffleOptions) {
            shuffleUnifiedOptions(session.items)
        } else {
            session.items
        }
        val startedRun = QuizRun(
            startedAt = nowMs,
            startedDate = QuizSessionStore.today(nowMs),
            index = 0,
            deadlineAt = nowMs + items[0].timeLimitSec * 1_000L,
        )
        val running = session.copy(
            status = QuizSessionStatus.RUNNING,
            items = items,
            run = startedRun,
            cloudAutoExtraPrompt = null,
            updatedAt = nowMs,
        )
        if (!QuizSessionStore.saveSession(running)) {
            return BeginResult.Rejected("STORAGE")
        }
        QuizRuntime.refresh()
        PolicyFlowTrace.event(
            "quiz.start.ok",
            "source" to "CLOUD_RUN",
            "questions" to items.size,
        )
        return BeginResult.Started
    }

    /**
     * An explicit id names exactly one enabled package; without one, take the
     * first enabled package in the parent's order that can supply at least one
     * question. Paused levels never reach the child, even through a stale id.
     */
    private fun resolveLocalLevel(
        levelId: String?,
        packages: List<QuizLevelPackage>,
        nowMs: Long,
        subjectUserId: String?,
    ): QuizLevelPackage? {
        if (!levelId.isNullOrBlank()) {
            return packages.firstOrNull { it.id == levelId && it.enabled }
        }
        return packages.firstOrNull {
            it.enabled && QuizQuestionCache.packageAvailability(
                it,
                nowMs,
                subjectUserId = subjectUserId,
                activeSubjectUserId = subjectUserId,
            ).available > 0
        }
    }

    /**
     * Local rounds are created at start time from the bank; there is no READY
     * session to publish. The reservation and the session write are paired so a
     * failed save cannot leave questions stranded in RESERVED.
     */
    private fun startLocalRound(nowMs: Long, levelId: String?): BeginResult {
        // One read supplies the document and its package extension. A missing,
        // invalid or broken package list is refused instead of silently falling
        // back to stale legacy keys the parent can no longer see.
        val loaded = when (val result = QuizLevelPackageStore.load(nowMs)) {
            is QuizLevelPackageStore.LoadResult.Ok -> result
            is QuizLevelPackageStore.LoadResult.Unreadable,
            QuizLevelPackageStore.LoadResult.Storage ->
                return BeginResult.Rejected("DOCUMENT_UNREADABLE")
        }
        val plan = when (val planned = QuizLocalRoundPlanner.plan(
            loaded.document,
            nowMs,
            loaded.packages,
        )) {
            is QuizLocalPlanResult.Ready -> planned.plan
            is QuizLocalPlanResult.Rejected -> return BeginResult.Rejected(planned.code)
        }
        // The round runs for the child the TV is switched to. Public seed rows
        // are shared; every private row belongs to exactly one member.
        val family = FamilyHub.state.value
        val subject = family.activeUserId.takeIf { family.ready }
        val config = plan.config
        // A paused level that is still selected on a stale dialog gets its own
        // reason instead of looking like a deleted level. Without an id, take
        // the first enabled package that can actually supply a question.
        if (!levelId.isNullOrBlank() &&
            plan.packages.any { it.id == levelId && !it.enabled }
        ) {
            return BeginResult.Rejected("LEVEL_PAUSED")
        }
        val target = resolveLocalLevel(levelId, plan.packages, nowMs, subject)
            ?: return BeginResult.Rejected("NO_LEVELS")
        val explicitLevel = !levelId.isNullOrBlank()
        val scope = QuizQuestionCache.LOCAL_SCOPE
        val unused = QuizQuestionCache.packageAvailability(
            target,
            nowMs,
            subjectUserId = subject,
            activeSubjectUserId = subject,
        ).available
        if (unused <= 0) return BeginResult.Rejected("LOCAL_BANK_EMPTY")
        // Any level the child explicitly picked, including wrong review, must
        // supply the full configured round. Only the legacy caller without a
        // level id keeps the old clamp.
        val requiresFullRound = explicitLevel
        if (requiresFullRound && unused < config.pullCount) {
            return BeginResult.Rejected("LOCAL_BANK_INSUFFICIENT")
        }
        val count = if (requiresFullRound) config.pullCount else min(config.pullCount, unused)
        val required = if (requiresFullRound) config.pullCount else 1
        val roundId = QbClient.SESSION_ID_PREFIX + UUID.randomUUID().toString().replace("-", "")
        val reserved = try {
            QuizQuestionCache.reservePackageForRound(
                level = target,
                count = count,
                sessionId = roundId,
                minRequired = required,
                nowMs = nowMs,
                scopeKey = scope,
                subjectUserId = subject,
            )
        } catch (_: QuizQuestionCache.CacheException) {
            return BeginResult.Rejected("CACHE_UNAVAILABLE")
        }
        if (reserved.isEmpty()) return BeginResult.Rejected("LOCAL_BANK_INSUFFICIENT")

        val published = reserved.map { cached ->
            cached.question.copy(
                cacheId = cached.cacheId,
                sourceKind = cached.sourceKind,
                sourceRef = cached.sourceRef.orEmpty(),
                timeLimitSec = config.defaultTimeLimitSec,
                recommendedTimeSec = config.defaultTimeLimitSec,
            )
        }
        val items = if (config.shuffleOptions) shuffleOptions(published) else published
        if (items.isEmpty()) {
            QuizQuestionCache.settleRound(roundId, scope, emptyList(), nowMs)
            return BeginResult.Rejected("LOCAL_BANK_EMPTY")
        }
        // Keep the configured legacy field untouched; v5 ignores it. Only the
        // reserved count is frozen into the round snapshot. The shared codec
        // still enforces its configured-pull range, so a legacy no-id start
        // with a short bank must not persist a snapshot the next load rejects
        // as unreadable; the round itself is always driven by [items].
        val runtimeConfig = config.copy(
            pullCount = items.size.coerceIn(QUIZ_MIN_LOCAL_PULL_COUNT, QUIZ_MAX_PULL_COUNT),
        )
        val run = QuizRun(
            startedAt = nowMs,
            startedDate = QuizSessionStore.today(nowMs),
            index = 0,
            deadlineAt = nowMs + items[0].timeLimitSec * 1_000L,
        )
        val session = QuizSession(
            id = roundId,
            source = LOCAL_BANK_SESSION_SOURCE,
            createdAt = nowMs,
            updatedAt = nowMs,
            expiresAt = nowMs + LOCAL_BANK_SESSION_TTL_MS,
            status = QuizSessionStatus.RUNNING,
            language = "zh",
            config = runtimeConfig,
            items = items,
            run = run,
            // The payout is decided by the document as it was at start: a later
            // edit or midnight itself must not rewrite this round's reward.
            docRevision = plan.document.revision,
            docEtag = plan.document.etag,
            levelsEtag = plan.document.levelsEtag,
            dayType = plan.dayType.name,
            rewardProfile = plan.profile,
            // Extra practice must draw from the same package and child even if
            // the active switch or a level edit lands mid-round.
            localLevelId = target.id,
            localSubjectUserId = subject,
        )
        if (!QuizSessionStore.saveSession(session)) {
            QuizQuestionCache.settleRound(roundId, scope, emptyList(), nowMs)
            return BeginResult.Rejected("STORAGE")
        }
        QuizRuntime.refresh()
        PolicyFlowTrace.event(
            "quiz.start.ok",
            "source" to "LOCAL",
            "questions" to items.size,
        )
        return BeginResult.Started
    }

    fun answer(
        selectedIndex: Int?,
        timedOut: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): AnswerOutcome = answer(
        selectedIndices = if (selectedIndex == null) emptyList() else listOf(selectedIndex),
        timedOut = timedOut,
        nowMs = nowMs,
    )

    /**
     * Commits one answer. Single-choice callers pass a one-element list; a
     * multiple-choice caller passes the complete confirmed set. The submission
     * stores display-order indices for feedback, while the cache and cloud
     * mapping convert back through [QuizItem.optionOrder].
     */
    @Synchronized
    fun answer(
        selectedIndices: List<Int>,
        timedOut: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): AnswerOutcome {
        val state = QuizRuntime.refresh()
        val session = state.session ?: return AnswerOutcome.Failed("NOT_RUNNING")
        if (session.status != QuizSessionStatus.RUNNING) return AnswerOutcome.Failed("NOT_RUNNING")
        val run = session.run ?: return AnswerOutcome.Failed("NOT_RUNNING")
        if (run.feedbackOpen) return AnswerOutcome.Failed("FEEDBACK_OPEN")
        val item = session.items.getOrNull(run.index) ?: return AnswerOutcome.Failed("STATE")
        // One answer per question, ever. This is the final guard behind the UI's
        // submitting flag: a timeout and a tap can race, but only the first call
        // can append a submission and therefore only one score applies.
        if (run.submissions.any { it.questionId == item.questionId }) {
            return AnswerOutcome.Failed("DUPLICATE_ANSWER")
        }
        // A tap that lands after the deadline must never beat the clock, even if
        // the 1 Hz UI timer has not fired yet.
        val expired = timedOut || nowMs >= run.deadlineAt
        val chosen = selectedIndices.distinct().sorted()
        if (!expired) {
            if (chosen.isEmpty() || chosen.any { it !in item.options.indices }) {
                return AnswerOutcome.Failed("INVALID_ANSWER")
            }
            if (!item.isMultipleChoice && chosen.size != 1) {
                return AnswerOutcome.Failed("INVALID_ANSWER")
            }
        }
        // Unified QB run: the server judges the submission; the TV only
        // forwards the answer and mirrors the judgement back into the session.
        if (session.cloudRunUid != null) {
            return answerUnified(session, run, item, chosen, expired, nowMs)
        }

        val correct = !expired && chosen.isNotEmpty() && chosen.toSet() == item.correctIndices.toSet()
        // v6 freezes the nominal feedback floor when the answer is recorded, so
        // a later config edit cannot shorten the stay this child already sees.
        // v5 records keep null and use their historical answerDisplaySec.
        val feedbackHoldMs = QuizFeedbackHold.frozenHoldMs(
            correct = correct,
            timedOut = expired,
            extraHoldSec = session.config.feedbackExtraHoldSec,
            originSchemaVersion = session.originSchemaVersion,
        )
        val submission = QuizSubmission(
            questionId = item.questionId,
            selectedIndex = if (expired) null else chosen.firstOrNull(),
            correct = correct,
            timedOut = expired,
            answeredAt = nowMs,
            feedbackHoldMs = feedbackHoldMs,
            selectedIndices = if (expired || !item.isMultipleChoice) emptyList() else chosen,
        )
        // A wrong answer or timeout never ends the round. The child still gets
        // every remaining question, and the score is settled only after the last
        // feedback page closes. This keeps one mistake from throwing away the
        // whole attempt.
        val nextIndex = run.index + 1
        val nextItem = session.items.getOrNull(nextIndex)
        val nextRun = run.copy(
            index = nextIndex,
            correctCount = run.correctCount + if (correct) 1 else 0,
            earnedPoints = run.earnedPoints + if (correct) item.points else 0,
            // The whole next question's time is saved while feedback is open;
            // closeFeedback turns it into a fresh deadline starting then, so
            // reading an explanation never eats the next question's clock.
            feedbackOpen = true,
            feedbackRemainingMs = nextItem?.timeLimitSec?.times(1_000L) ?: 0L,
            submissions = run.submissions + submission,
        )
        val answered = session.copy(run = nextRun, updatedAt = nowMs)
        if (!QuizSessionStore.saveSession(answered)) return AnswerOutcome.Failed("STORAGE")
        // Local bank rows keep the per-question outcome immediately. Cloud runs
        // have no local scope here: the server owns their grading state.
        QuizRecovery.scopeFor(session, PolicyModeCoordinator.state.value.deviceNo)?.let { cacheScope ->
            // Cache rows are stored in the published option order. Map every
            // selected display index, not just the first one.
            val storedIndices = submission.selectedIndices.mapNotNull { displayIndex ->
                if (item.optionOrder.isEmpty()) displayIndex else item.optionOrder.getOrNull(displayIndex)
            }
            val storedIndex = submission.selectedIndex?.let { displayIndex ->
                if (item.optionOrder.isEmpty()) displayIndex else item.optionOrder.getOrNull(displayIndex)
            }
            QuizQuestionCache.writeAnswers(
                session.id,
                cacheScope,
                listOf(
                    QuizQuestionCache.AnswerWrite(
                        cacheId = item.cacheId,
                        questionId = item.questionId,
                        selectedIndex = storedIndex,
                        correct = correct,
                        timedOut = expired,
                        answeredAt = nowMs,
                        selectedIndices = storedIndices,
                    ),
                ),
                nowMs,
            )
        }
        QuizRuntime.refresh()
        return AnswerOutcome.Answered
    }

    /** Display-order selection mirrored from the answer response. */
    private data class DisplaySelection(
        val selectedIndex: Int?,
        val selectedIndices: List<Int>,
    )

    /**
     * Submits one answer to the unified QB run. Correctness, the correct set,
     * the explanation and the per-question seconds all come from the answer
     * response — the TV never grades a cloud run locally. The server also
     * echoes the run's auto-extra prompt, which the group-end dialog reads.
     */
    private fun answerUnified(
        session: QuizSession,
        run: QuizRun,
        item: QuizItem,
        chosen: List<Int>,
        expired: Boolean,
        nowMs: Long,
    ): AnswerOutcome {
        val orderNo = CloudRunClient.orderNoOf(item.questionId)
            ?: return AnswerOutcome.Failed("STATE")
        if (orderNo != run.index + 1) return AnswerOutcome.Failed("STATE")
        val published = chosen.mapNotNull { toPublishedIndex(item, it) }
        if (!expired && published.size != chosen.size) {
            return AnswerOutcome.Failed("STATE")
        }
        val elapsedSec = (
            (item.timeLimitSec * 1_000L - (run.deadlineAt - nowMs).coerceAtLeast(0L))
                .coerceIn(0L, 3_600_000L) / 1_000L
            ).toInt()
        val call = try {
            CloudRunClient.answer(
                session = session,
                orderNo = orderNo,
                choiceIndex = if (expired || item.isMultipleChoice) null else published.first(),
                choiceIndexes = if (expired || !item.isMultipleChoice) null else published,
                elapsedSec = elapsedSec,
            )
        } catch (error: CloudRunClient.RunExpiredException) {
            Log.w(TAG, "unified answer refused: run expired", error)
            return AnswerOutcome.Failed("EXPIRED", "本轮答题已经结束，请返回重新选择关卡")
        } catch (error: QbClient.QbContractException) {
            Log.e(TAG, "unified answer contract failed", error)
            return AnswerOutcome.Failed("CONTRACT")
        } catch (error: QbClient.QbException) {
            Log.w(
                TAG,
                "unified answer refused: http=${error.httpCode} code=${error.apiCode}",
                error,
            )
            return AnswerOutcome.Failed(
                if (error.businessMessage != null) "SERVER_REJECTED" else "NETWORK",
                error.businessMessage,
            )
        } catch (error: IOException) {
            Log.w(TAG, "unified answer failed", error)
            return AnswerOutcome.Failed("NETWORK")
        }
        val result = call.result
        if (result.optString("runUid", "").trim() != session.cloudRunUid) {
            return AnswerOutcome.Failed("CONTRACT")
        }
        if (result.optInt("orderNo", 0) != orderNo) return AnswerOutcome.Failed("CONTRACT")
        val expectedType = if (item.isMultipleChoice) "MULTIPLE" else "SINGLE"
        if (result.optString("questionType", "").trim().uppercase(Locale.ROOT) != expectedType) {
            return AnswerOutcome.Failed("CONTRACT")
        }
        val serverTimedOut = result.optBoolean("timedOut", false)
        val serverCorrect = result.optBoolean("correct", false)
        if (serverTimedOut && serverCorrect) return AnswerOutcome.Failed("CONTRACT")

        val selection = when {
            serverTimedOut -> DisplaySelection(null, emptyList())
            item.isMultipleChoice -> {
                val raw = result.optJSONArray("choiceIndexes")
                    ?: return AnswerOutcome.Failed("CONTRACT")
                val display = LinkedHashSet<Int>()
                for (i in 0 until raw.length()) {
                    display += toDisplayIndex(item, raw.optInt(i, -1))
                        ?: return AnswerOutcome.Failed("CONTRACT")
                }
                val sorted = display.sorted()
                if (sorted.isEmpty()) return AnswerOutcome.Failed("CONTRACT")
                DisplaySelection(sorted.first(), sorted)
            }
            else -> {
                val echo = result.opt("choiceIndex")
                if (echo == null || echo == org.json.JSONObject.NULL) {
                    return AnswerOutcome.Failed("CONTRACT")
                }
                val display = toDisplayIndex(item, result.optInt("choiceIndex", -1))
                    ?: return AnswerOutcome.Failed("CONTRACT")
                DisplaySelection(display, emptyList())
            }
        }
        val correctDisplay = when {
            item.isMultipleChoice -> {
                val raw = result.optJSONArray("correctIndexes")
                    ?: return AnswerOutcome.Failed("CONTRACT")
                val display = (0 until raw.length()).map { i ->
                    toDisplayIndex(item, raw.optInt(i, -1))
                        ?: return AnswerOutcome.Failed("CONTRACT")
                }.distinct().sorted()
                if (display.size !in 2..item.options.size) {
                    return AnswerOutcome.Failed("CONTRACT")
                }
                display
            }
            else -> {
                val echo = result.opt("correctIndex")
                if (echo == null || echo == org.json.JSONObject.NULL) {
                    return AnswerOutcome.Failed("CONTRACT")
                }
                listOf(
                    toDisplayIndex(item, result.optInt("correctIndex", -1))
                        ?: return AnswerOutcome.Failed("CONTRACT"),
                )
            }
        }
        val explanation = if (result.isNull("explanation")) {
            ""
        } else {
            val text = result.optString("explanation", "")
            if (text.length > QUIZ_MAX_EXPLANATION_CHARS) {
                // Display-only fields stay capped so the session survives the
                // store round-trip; the QB contract keeps its own copy.
                Log.w(
                    TAG,
                    "unified explanation truncated: run=${session.cloudRunUid} order=$orderNo",
                )
                text.take(QUIZ_MAX_EXPLANATION_CHARS)
            } else {
                text
            }
        }
        val listenText = if (result.isNull("listenText")) {
            ""
        } else {
            val text = result.optString("listenText", "")
            if (text.length > QUIZ_MAX_LISTEN_TEXT_CHARS) {
                Log.w(TAG, "unified listen text truncated: run=${session.cloudRunUid} order=$orderNo")
                text.take(QUIZ_MAX_LISTEN_TEXT_CHARS)
            } else {
                text
            }
        }
        val rewardSeconds = result.optInt("rewardSeconds", 0)
        val penaltySeconds = result.optInt("penaltySeconds", 0)
        if (rewardSeconds !in 0..QUIZ_DOC_MAX_MAX_EARNED_SECONDS ||
            penaltySeconds !in 0..QUIZ_DOC_MAX_MAX_EARNED_SECONDS ||
            (rewardSeconds > 0 && penaltySeconds > 0)
        ) {
            return AnswerOutcome.Failed("CONTRACT")
        }
        val prompt = if (result.isNull("autoExtraPrompt")) {
            null
        } else {
            result.optJSONObject("autoExtraPrompt")
        }
        val answeredItem = item.copy(
            answerKnown = true,
            answerIndex = correctDisplay.first(),
            answerIndices = if (item.isMultipleChoice) correctDisplay else emptyList(),
            explanation = explanation,
            serverJudged = true,
            listenText = listenText,
        )
        val submission = QuizSubmission(
            questionId = item.questionId,
            selectedIndex = selection.selectedIndex,
            correct = serverCorrect,
            timedOut = serverTimedOut,
            answeredAt = nowMs,
            feedbackHoldMs = QuizFeedbackHold.frozenHoldMs(
                correct = serverCorrect,
                timedOut = serverTimedOut,
                extraHoldSec = session.config.feedbackExtraHoldSec,
                originSchemaVersion = session.originSchemaVersion,
            ),
            selectedIndices = selection.selectedIndices,
            rewardSeconds = rewardSeconds,
            penaltySeconds = penaltySeconds,
        )
        val nextIndex = run.index + 1
        val nextItem = session.items.getOrNull(nextIndex)
        val nextRun = run.copy(
            index = nextIndex,
            correctCount = run.correctCount + if (serverCorrect) 1 else 0,
            earnedPoints = run.earnedPoints + if (serverCorrect) item.points else 0,
            feedbackOpen = true,
            feedbackRemainingMs = nextItem?.timeLimitSec?.times(1_000L) ?: 0L,
            submissions = run.submissions + submission,
        )
        val answered = session.copy(
            items = session.items.toMutableList().also { it[run.index] = answeredItem },
            run = nextRun,
            cloudRunToken = call.credential.token,
            cloudRunTokenExpiresAt = call.credential.tokenExpiresAt,
            cloudAutoExtraPrompt = prompt,
            updatedAt = nowMs,
        )
        if (!QuizSessionStore.saveSession(answered)) return AnswerOutcome.Failed("STORAGE")
        QuizRuntime.refresh()
        return AnswerOutcome.Answered
    }

    /**
     * Closes the answer-feedback page. The next question is resumed only here,
     * after its full saved time is restored. On the last answer this settles the
     * round instead, which is what makes the report appear only after the child
     * has read the final explanation.
     */
    @Synchronized
    fun closeFeedback(nowMs: Long = System.currentTimeMillis()): FeedbackOutcome {
        val state = QuizRuntime.refresh()
        val session = state.session ?: return FeedbackOutcome.Failed("NOT_RUNNING")
        if (session.status != QuizSessionStatus.RUNNING) {
            return FeedbackOutcome.Failed("NOT_RUNNING")
        }
        val run = session.run ?: return FeedbackOutcome.Failed("NOT_RUNNING")
        if (!run.feedbackOpen) return FeedbackOutcome.Failed("STATE")
        val lastSubmission = run.submissions.lastOrNull()
            ?: return FeedbackOutcome.Failed("STATE")
        // Wrong/timeout feedback is a minimum stay, enforced here rather than
        // only by the disabled button so Back or any future caller cannot skip
        // it. Correct answers keep their immediate reward transition.
        if (QuizFeedbackHold.isLocked(lastSubmission, session.config.answerDisplaySec, nowMs)) {
            return FeedbackOutcome.Failed("FEEDBACK_HOLD")
        }

        val nextItem = session.items.getOrNull(run.index)
        if (nextItem != null) {
            val remainingMs = run.feedbackRemainingMs.takeIf { it > 0L }
                ?: (nextItem.timeLimitSec * 1_000L)
            val resumed = session.copy(
                run = run.copy(
                    deadlineAt = nowMs + remainingMs,
                    feedbackOpen = false,
                    feedbackRemainingMs = 0L,
                ),
                updatedAt = nowMs,
            )
            if (!QuizSessionStore.saveSession(resumed)) return FeedbackOutcome.Failed("STORAGE")
            QuizRuntime.refresh()
            return FeedbackOutcome.Resumed
        }

        // The group ended: keep the session RUNNING when another complete group
        // is genuinely useful, so the child can choose. Otherwise settle exactly
        // as before.
        extraPracticeOffer(session, nowMs)?.let { offer ->
            val paused = session.copy(
                run = run.copy(feedbackOpen = false, feedbackRemainingMs = 0L),
                updatedAt = nowMs,
            )
            if (!QuizSessionStore.saveSession(paused)) return FeedbackOutcome.Failed("STORAGE")
            QuizRuntime.refresh()
            PolicyFlowTrace.event(
                "quiz.extra.offer",
                "questions" to session.items.size,
                "threshold" to offer.thresholdSeconds,
                "grant" to offer.grantSeconds,
            )
            return FeedbackOutcome.BatchDone(offer)
        }
        return settleFinished(session, run, lastSubmission, nowMs)
    }

    /**
     * Settles the current group. The group-end dialog calls this for “查看结果”;
     * with extra practice off [closeFeedback] calls it directly, preserving the
     * old report flow.
     */
    @Synchronized
    fun finishBatch(nowMs: Long = System.currentTimeMillis()): FeedbackOutcome {
        val session = QuizRuntime.refresh().session ?: return FeedbackOutcome.Failed("NOT_RUNNING")
        if (session.status != QuizSessionStatus.RUNNING) {
            return FeedbackOutcome.Failed("NOT_RUNNING")
        }
        val run = session.run ?: return FeedbackOutcome.Failed("NOT_RUNNING")
        if (run.feedbackOpen || run.index < session.items.size) {
            return FeedbackOutcome.Failed("STATE")
        }
        val lastSubmission = run.submissions.lastOrNull()
            ?: return FeedbackOutcome.Failed("STATE")
        return settleFinished(session, run, lastSubmission, nowMs)
    }

    private fun settleFinished(
        session: QuizSession,
        run: QuizRun,
        lastSubmission: QuizSubmission,
        nowMs: Long,
    ): FeedbackOutcome {
        // Unified QB run: finish settles on the QB/main-backend side (dispatch
        // included) and the response carries the authoritative earned amounts.
        if (session.cloudRunUid != null) {
            return settleUnified(session, run, lastSubmission, nowMs)
        }
        val config = session.config
        // v6 local rounds use the frozen seconds profile and v5 local rounds the
        // minute engine ([QuizSettlement]); cloud rounds stay backend-authoritative
        // and v2/v3/v4 records keep the legacy fields below.
        val earnedSeconds = QuizSettlement.earnedSeconds(session) ?: when {
            session.originSchemaVersion >= 4 -> {
                if (run.correctCount >= config.minCorrectCount) {
                    min(
                        run.correctCount * config.minutesPerQuestion,
                        min(config.maxEarnedMinutes, QUIZ_MAX_EARNED_MINUTES),
                    ) * 60
                } else {
                    0
                }
            }
            run.correctCount >= config.minCorrectCount -> {
                min(run.earnedPoints * config.minutesPerPoint, config.maxEarnedMinutes) * 60
            }
            else -> 0
        }
        // Old UI and the policy engine still read minutes; v6 seconds are kept
        // separately so a sub-minute payout is never truncated before settlement.
        val earnedMinutes = earnedSeconds / 60
        val settling = session.copy(
            status = QuizSessionStatus.SETTLING,
            run = run.copy(
                earnedMinutes = earnedMinutes,
                earnedSeconds = earnedSeconds,
                feedbackOpen = false,
                feedbackRemainingMs = 0L,
            ),
            updatedAt = nowMs,
        )
        if (!QuizSessionStore.saveSession(settling)) return FeedbackOutcome.Failed("STORAGE")
        QuizRecovery.scopeFor(session, PolicyModeCoordinator.state.value.deviceNo)?.let { cacheScope ->
            QuizQuestionCache.settleRound(
                roundId = session.id,
                scopeKey = cacheScope,
                answers = QuizRecovery.answerWrites(session),
                nowMs = nowMs,
            )
        }
        QuizRuntime.refresh()
        val answeredItem = session.items.firstOrNull {
            it.questionId == lastSubmission.questionId
        } ?: session.items.last()
        return FeedbackOutcome.Finished(
            result(
                answeredItem,
                lastSubmission.correct,
                lastSubmission.timedOut,
                run.correctCount,
                earnedMinutes,
                earnedSeconds,
            ),
        )
    }

    /**
     * Settles the unified QB run. `finish` is idempotent on the server and the
     * whole grant (pool, single-round cap, dispatch) happens there; the TV only
     * stores the amounts the response reports. `waiveMinUnlock` is legal
     * exactly when the server left an auto-extra prompt on the run.
     */
    private fun settleUnified(
        session: QuizSession,
        run: QuizRun,
        lastSubmission: QuizSubmission,
        nowMs: Long,
    ): FeedbackOutcome {
        val waive = session.cloudAutoExtraPrompt != null
        val result = try {
            CloudRunClient.finish(session, waive).result
        } catch (error: CloudRunClient.RunExpiredException) {
            Log.w(TAG, "unified finish refused: run expired", error)
            return FeedbackOutcome.Failed("EXPIRED", "本轮答题已经结束，请返回重新选择关卡")
        } catch (error: QbClient.QbContractException) {
            Log.e(TAG, "unified finish contract failed", error)
            return FeedbackOutcome.Failed("CONTRACT")
        } catch (error: QbClient.QbException) {
            Log.w(
                TAG,
                "unified finish refused: http=${error.httpCode} code=${error.apiCode}",
                error,
            )
            return FeedbackOutcome.Failed(
                "SETTLE_RETRY",
                error.businessMessage ?: "答题结算暂时没有完成，请重试",
            )
        } catch (error: IOException) {
            Log.w(TAG, "unified finish failed", error)
            return FeedbackOutcome.Failed("SETTLE_RETRY", "答题结算暂时没有完成，请重试")
        }
        // Field diagnosis (2026-12-04): the settle response is the only place that distinguishes
        // scored seconds from granted minutes. Log every gate input so a sub-minute round that
        // lands on the report's 返回 button can be followed with `adb logcat -s PolicyFlow`.
        PolicyFlowTrace.event(
            "quiz.settle.result",
            "runUid" to session.cloudRunUid,
            "waive" to waive,
            "earnedMinutes" to result.optInt("earnedMinutes", -1),
            "earnedSeconds" to result.optInt("earnedSeconds", -1),
            "grantedSeconds" to result.optInt("grantedSeconds", -1),
            "pendingSeconds" to result.optInt("pendingSeconds", -1),
            "delivered" to result.optBoolean("delivered", false),
            "minUnlockSeconds" to result.optInt("minUnlockSeconds", -1),
            "maxEarnedSeconds" to result.optInt("maxEarnedSeconds", -1),
            "message" to result.optString("message", ""),
        )
        if (result.optString("runUid", "").trim() != session.cloudRunUid) {
            PolicyFlowTrace.event(
                "quiz.settle.contract",
                "reason" to "RUN_UID",
                "expected" to session.cloudRunUid,
                "actual" to result.optString("runUid", ""),
            )
            return FeedbackOutcome.Failed("CONTRACT")
        }
        val earnedMinutes = result.optInt("earnedMinutes", -1)
        val earnedSeconds = result.optInt("earnedSeconds", -1)
        if (earnedMinutes !in 0..QUIZ_MAX_EARNED_MINUTES ||
            earnedSeconds !in 0..QUIZ_DOC_MAX_MAX_EARNED_SECONDS
        ) {
            PolicyFlowTrace.event(
                "quiz.settle.contract",
                "reason" to "RANGE",
                "earnedMinutes" to earnedMinutes,
                "earnedSeconds" to earnedSeconds,
            )
            return FeedbackOutcome.Failed("CONTRACT")
        }
        val settling = session.copy(
            status = QuizSessionStatus.SETTLING,
            run = run.copy(
                earnedMinutes = earnedMinutes,
                earnedSeconds = earnedSeconds,
                feedbackOpen = false,
                feedbackRemainingMs = 0L,
            ),
            cloudAutoExtraPrompt = null,
            updatedAt = nowMs,
        )
        if (!QuizSessionStore.saveSession(settling)) return FeedbackOutcome.Failed("STORAGE")
        QuizRuntime.refresh()
        val answeredItem = session.items.firstOrNull {
            it.questionId == lastSubmission.questionId
        } ?: session.items.last()
        return FeedbackOutcome.Finished(
            result(
                answeredItem,
                lastSubmission.correct,
                lastSubmission.timedOut,
                run.correctCount,
                earnedMinutes,
                earnedSeconds,
            ),
        )
    }

    /**
     * Appends one fixed-size extra group from the same level and child. A short
     * reserve is rolled back by the cache; a failed session write releases the
     * new rows and leaves the dialog open.
     */
    @Synchronized
    fun appendBatch(nowMs: Long = System.currentTimeMillis()): AppendOutcome {
        val session = QuizRuntime.refresh().session
            ?: return AppendOutcome.Failed("NOT_RUNNING")
        if (session.status != QuizSessionStatus.RUNNING) {
            return AppendOutcome.Failed("NOT_RUNNING")
        }
        val run = session.run ?: return AppendOutcome.Failed("NOT_RUNNING")
        if (run.feedbackOpen || run.index < session.items.size) {
            return AppendOutcome.Failed("STATE")
        }
        if (!session.config.extraPracticeEnabled) return AppendOutcome.Failed("DISABLED")
        // Unified QB run: the server owns the extra-practice pool and the
        // remaining-batch counter; the TV only replays its decision.
        if (session.cloudRunUid != null) {
            return appendUnifiedBatch(session, run, nowMs)
        }
        if (session.items.size + QUIZ_EXTRA_PRACTICE_BATCH > QUIZ_MAX_ITEMS) {
            return AppendOutcome.Failed("LIMIT")
        }
        if (session.source == QbClient.CLOUD_SESSION_SOURCE) {
            return AppendOutcome.Failed("UNSUPPORTED")
        }
        if (session.source != LOCAL_BANK_SESSION_SOURCE || session.originSchemaVersion < 6) {
            return AppendOutcome.Failed("UNSUPPORTED")
        }
        val levelId = session.localLevelId ?: return AppendOutcome.Failed("NO_LEVEL")
        val loaded = when (val result = QuizLevelPackageStore.load(nowMs)) {
            is QuizLevelPackageStore.LoadResult.Ok -> result
            is QuizLevelPackageStore.LoadResult.Unreadable,
            QuizLevelPackageStore.LoadResult.Storage,
            -> return AppendOutcome.Failed("LEVEL_UNAVAILABLE")
        }
        val target = loaded.packages.firstOrNull { it.id == levelId && it.enabled }
            ?: return AppendOutcome.Failed("LEVEL_UNAVAILABLE")
        val reserved = try {
            QuizQuestionCache.reserveExtraForRound(
                level = target,
                count = QUIZ_EXTRA_PRACTICE_BATCH,
                sessionId = session.id,
                existingItems = session.items,
                nowMs = nowMs,
                scopeKey = QuizQuestionCache.LOCAL_SCOPE,
                subjectUserId = session.localSubjectUserId,
            )
        } catch (_: QuizQuestionCache.CacheException) {
            return AppendOutcome.Failed("CACHE_UNAVAILABLE")
        }
        if (reserved.size < QUIZ_EXTRA_PRACTICE_BATCH) {
            return AppendOutcome.Failed("LOCAL_BANK_INSUFFICIENT")
        }
        val published = reserved.map { cached ->
            cached.question.copy(
                cacheId = cached.cacheId,
                sourceKind = cached.sourceKind,
                sourceRef = cached.sourceRef.orEmpty(),
                timeLimitSec = session.config.defaultTimeLimitSec,
                recommendedTimeSec = session.config.defaultTimeLimitSec,
            )
        }
        val batchItems = if (session.config.shuffleOptions) {
            shuffleOptions(published)
        } else {
            published
        }
        val first = batchItems.firstOrNull()
        if (first == null) {
            QuizQuestionCache.release(session.id)
            return AppendOutcome.Failed("LOCAL_BANK_EMPTY")
        }
        val updated = session.copy(
            items = session.items + batchItems,
            run = run.copy(
                deadlineAt = nowMs + first.timeLimitSec * 1_000L,
                feedbackOpen = false,
                feedbackRemainingMs = 0L,
            ),
            updatedAt = nowMs,
        )
        if (!QuizSessionStore.saveSession(updated)) {
            // The first group is already consumed; only the new rows are still
            // RESERVED, so releasing this session cannot strand the bank.
            QuizQuestionCache.release(session.id)
            return AppendOutcome.Failed("STORAGE")
        }
        QuizRuntime.refresh()
        PolicyFlowTrace.event(
            "quiz.extra.append",
            "batch" to batchItems.size,
            "total" to updated.items.size,
        )
        return AppendOutcome.Started
    }

    /**
     * Appends one server-side auto-extra batch to a unified QB run. QB owns the
     * pool and the remaining-batch counter; the response carries the new batch
     * and the next prompt. When the local write fails the server has already
     * added the questions, so the session is rebuilt from the authoritative
     * run state instead of leaving the round on stale items.
     */
    private fun appendUnifiedBatch(
        session: QuizSession,
        run: QuizRun,
        nowMs: Long,
    ): AppendOutcome {
        val prompt = session.cloudAutoExtraPrompt ?: return AppendOutcome.Failed("LIMIT")
        if (!prompt.optBoolean("canContinue", false)) {
            return AppendOutcome.Failed("LIMIT", "加练已达上限，可以按当前已获得的时间解锁")
        }
        // `cloudRunUid` lives in the :policy module, so read it into a local
        // before the null check — a cross-module property never smart-casts.
        val runUid = session.cloudRunUid ?: return AppendOutcome.Failed("CONTRACT")
        val startOrderNo = session.items.size + 1
        val call = try {
            CloudRunClient.autoExtra(session)
        } catch (error: CloudRunClient.RunExpiredException) {
            Log.w(TAG, "unified auto-extra refused: run expired", error)
            return AppendOutcome.Failed("EXPIRED", "本轮答题已经结束，请返回重新选择关卡")
        } catch (error: QbClient.QbContractException) {
            Log.e(TAG, "unified auto-extra contract failed", error)
            return AppendOutcome.Failed("CONTRACT")
        } catch (error: QbClient.QbException) {
            Log.w(
                TAG,
                "unified auto-extra refused: http=${error.httpCode} code=${error.apiCode}",
                error,
            )
            return AppendOutcome.Failed(
                "SERVER_REJECTED",
                error.businessMessage ?: "加练暂时不可用，请重试",
            )
        } catch (error: IOException) {
            Log.w(TAG, "unified auto-extra failed", error)
            return AppendOutcome.Failed("NETWORK")
        }
        val result = call.result
        if (result.optString("runUid", "").trim() != runUid) {
            return AppendOutcome.Failed("CONTRACT")
        }
        if (result.optInt("autoExtraAdded", 0) <= 0) return AppendOutcome.Failed("CONTRACT")
        val runItems = try {
            CloudRunClient.parseItems(result, runUid, startOrderNo)
        } catch (error: QbClient.QbContractException) {
            Log.e(TAG, "unified auto-extra questions are invalid", error)
            return AppendOutcome.Failed("CONTRACT")
        } catch (error: IOException) {
            Log.w(TAG, "unified auto-extra question parsing failed", error)
            return AppendOutcome.Failed("NETWORK")
        }
        if (session.items.size + runItems.items.size > QUIZ_MAX_ITEMS) {
            return AppendOutcome.Failed("LIMIT", "加练题目已经超出本轮上限，请直接结算")
        }
        val newItems = when (val attached = CloudQuizPreparer.attachVisualsNow(runItems)) {
            is CloudQuizPreparer.VisualAttachResult.Ready -> attached.items
            is CloudQuizPreparer.VisualAttachResult.Failed -> {
                Log.w(TAG, "unified auto-extra figure failed: ${attached.reason}")
                return AppendOutcome.Failed("VISUAL", "题目图片下载失败，请检查网络后重试")
            }
        }
        val prepared = if (session.config.shuffleOptions) {
            shuffleUnifiedOptions(newItems)
        } else {
            newItems
        }
        val promptAfter = if (result.isNull("autoExtraPrompt")) {
            null
        } else {
            result.optJSONObject("autoExtraPrompt")
        }
        val appended = session.copy(
            items = session.items + prepared,
            run = run.copy(
                deadlineAt = nowMs + prepared.first().timeLimitSec * 1_000L,
                feedbackOpen = false,
                feedbackRemainingMs = 0L,
            ),
            cloudRunToken = call.credential.token,
            cloudRunTokenExpiresAt = call.credential.tokenExpiresAt,
            cloudAutoExtraPrompt = promptAfter,
            updatedAt = nowMs,
        )
        if (!QuizSessionStore.saveSession(appended)) {
            val healed = healUnifiedFromState(session, nowMs, call.credential) ||
                healUnifiedFromState(session, nowMs, call.credential)
            if (!healed) return AppendOutcome.Failed("STORAGE")
            QuizRuntime.refresh()
            return AppendOutcome.Started
        }
        QuizRuntime.refresh()
        PolicyFlowTrace.event(
            "quiz.extra.append",
            "source" to "CLOUD_RUN",
            "batch" to prepared.size,
            "total" to appended.items.size,
        )
        return AppendOutcome.Started
    }

    /**
     * Rebuilds a unified session from the authoritative QB run state after the
     * local write of a server-side append failed. Answered items keep their
     * already-patched local copy (display option order and selections stay
     * consistent); everything else comes from the run snapshot.
     */
    private fun healUnifiedFromState(
        session: QuizSession,
        nowMs: Long,
        credential: CloudRunClient.Credential?,
    ): Boolean {
        val runUid = session.cloudRunUid ?: return false
        val state = try {
            CloudRunClient.state(session).result
        } catch (error: Exception) {
            Log.e(TAG, "unified state rebuild failed", error)
            return false
        }
        if (state.optString("runUid", "").trim() != runUid) return false
        if (state.optString("status", "").trim() != "IN_PROGRESS") return false
        val runItems = try {
            CloudRunClient.parseItems(state, runUid, 1)
        } catch (error: Exception) {
            Log.e(TAG, "unified state rebuild questions invalid", error)
            return false
        }
        val fresh = when (val attached = CloudQuizPreparer.attachVisualsNow(runItems)) {
            is CloudQuizPreparer.VisualAttachResult.Ready -> attached.items
            is CloudQuizPreparer.VisualAttachResult.Failed -> {
                Log.w(TAG, "unified state rebuild figure failed: ${attached.reason}")
                return false
            }
        }
        val answers = state.optJSONObject("answers")
        val knownItems = session.items.associateBy { it.questionId }
        val knownSubmissions = session.run?.submissions?.associateBy { it.questionId }.orEmpty()
        val submissions = ArrayList<QuizSubmission>(fresh.size)
        val rebuilt = fresh.map { item ->
            val orderNo = CloudRunClient.orderNoOf(item.questionId) ?: return false
            val view = answers?.optJSONObject(orderNo.toString()) ?: return@map item
            val existingItem = knownItems[item.questionId]?.takeIf { it.answerKnown }
            val existingSubmission = knownSubmissions[item.questionId]
            if (existingItem != null && existingSubmission != null) {
                submissions += existingSubmission
                return@map existingItem
            }
            val timedOut = view.optBoolean("timedOut", false)
            val correct = view.optBoolean("correct", false)
            val selection: DisplaySelection
            val correctDisplay: List<Int>
            if (item.isMultipleChoice) {
                val rawChoice = view.optJSONArray("choiceIndexes")
                val chosen = if (rawChoice == null) {
                    emptyList()
                } else {
                    (0 until rawChoice.length()).map { i -> rawChoice.optInt(i, -1) }
                        .filter { it in item.options.indices }
                }.distinct().sorted()
                selection = if (timedOut || chosen.isEmpty()) {
                    DisplaySelection(null, emptyList())
                } else {
                    DisplaySelection(chosen.first(), chosen)
                }
                val rawCorrect = view.optJSONArray("correctIndexes") ?: return false
                correctDisplay = (0 until rawCorrect.length()).map { i ->
                    rawCorrect.optInt(i, -1).takeIf { it in item.options.indices } ?: return false
                }.distinct().sorted()
            } else {
                val index = view.optInt("choiceIndex", -1)
                selection = if (timedOut || index !in item.options.indices) {
                    DisplaySelection(null, emptyList())
                } else {
                    DisplaySelection(index, emptyList())
                }
                val indexCorrect = view.optInt("correctIndex", -1)
                if (indexCorrect !in item.options.indices) return false
                correctDisplay = listOf(indexCorrect)
            }
            submissions += QuizSubmission(
                questionId = item.questionId,
                selectedIndex = selection.selectedIndex,
                correct = correct,
                timedOut = timedOut,
                answeredAt = nowMs,
                feedbackHoldMs = QuizFeedbackHold.frozenHoldMs(
                    correct = correct,
                    timedOut = timedOut,
                    extraHoldSec = session.config.feedbackExtraHoldSec,
                    originSchemaVersion = session.originSchemaVersion,
                ),
                selectedIndices = selection.selectedIndices,
            )
            item.copy(
                answerKnown = true,
                answerIndex = correctDisplay.first(),
                answerIndices = if (item.isMultipleChoice) correctDisplay else emptyList(),
                explanation = view.optString("explanation", "")
                    .take(QUIZ_MAX_EXPLANATION_CHARS),
                serverJudged = true,
                listenText = view.optString("listenText", "")
                    .take(QUIZ_MAX_LISTEN_TEXT_CHARS),
            )
        }
        val nextItem = rebuilt.getOrNull(submissions.size)
        val prompt = if (state.isNull("autoExtraPrompt")) {
            null
        } else {
            state.optJSONObject("autoExtraPrompt")
        }
        val rebuiltRun = QuizRun(
            startedAt = session.run?.startedAt ?: nowMs,
            startedDate = session.run?.startedDate ?: QuizSessionStore.today(nowMs),
            index = submissions.size,
            correctCount = submissions.count { it.correct },
            earnedPoints = submissions.filter { it.correct }.sumOf { submission ->
                rebuilt.firstOrNull { it.questionId == submission.questionId }?.points ?: 0
            },
            deadlineAt = nowMs + (nextItem?.timeLimitSec?.times(1_000L) ?: 0L),
            configVersion = session.run?.configVersion ?: 0L,
            submissions = submissions,
        )
        val healed = session.copy(
            status = QuizSessionStatus.RUNNING,
            items = rebuilt,
            run = rebuiltRun,
            cloudRunToken = credential?.token ?: session.cloudRunToken,
            cloudRunTokenExpiresAt = credential?.tokenExpiresAt
                ?: session.cloudRunTokenExpiresAt,
            cloudAutoExtraPrompt = prompt,
            updatedAt = nowMs,
        )
        Log.w(
            TAG,
            "unified session rebuilt from run state: run=$runUid " +
                "answered=${submissions.size} total=${rebuilt.size}",
        )
        return QuizSessionStore.saveSession(healed)
    }

    /**
     * Null means "settle now". This mirrors the report's arithmetic: the
     * threshold is a score gate, while the single-session cap only limits the
     * usable time, so a threshold above the cap is still reachable.
     */
    fun extraPracticeOffer(
        session: QuizSession,
        nowMs: Long = System.currentTimeMillis(),
    ): ExtraPracticeOffer? {
        val run = session.run ?: return null
        // Unified QB run: the prompt echoed by the server is the only source
        // for the remaining batches, the current score and whether "unlock
        // with what was earned" is legal. No prompt = settle directly.
        if (session.cloudRunUid != null) return unifiedExtraOffer(session)
        if (session.originSchemaVersion < 6) return null
        val cloud = session.source == QbClient.CLOUD_SESSION_SOURCE
        if (cloud) {
            if (session.preparedLevelId == null) return null
        } else {
            if (session.source != LOCAL_BANK_SESSION_SOURCE) return null
            if (session.localLevelId == null) return null
        }
        val profile = session.rewardProfile ?: return null
        val score = QuizScoringV6.score(
            items = session.items,
            submissions = run.submissions,
            profile = profile,
            // Hosted rounds keep the backend-agreed single-session cap. Local
            // rounds let the day's quota do that job, exactly as V61 does.
            applyCap = cloud,
        )
        // The source only supplies the scoring ceiling and the grant projection;
        // the offer itself uses the same gate for local and hosted rounds. A
        // threshold above the scoring ceiling can never be reached, so more
        // questions would not help. A threshold merely above the session cap is
        // still reachable and must keep the dialog.
        val scoringCeiling = if (cloud) {
            profile.maxEarnedSeconds
        } else {
            QUIZ_DOC_MAX_MAX_EARNED_SECONDS
        }
        val projection = if (cloud) {
            LocalPolicyRuntime.QuizGrantProjection(
                grantSeconds = score.earnedSeconds.toLong(),
                capSeconds = profile.maxEarnedSeconds.toLong(),
                quotaRemainingSeconds = null,
            )
        } else {
            PolicyModeCoordinator.localQuizGrantProjection(
                score.earnedSeconds.toLong(),
            ) ?: return null
        }
        // Do not add a source-specific zero-grant stop here: when the threshold
        // is 0 the round is already unlocked, but a below-cap round can still
        // earn time by continuing. Only the shared ceiling decides.
        if (!QuizExtraPracticeGate.canOffer(
                enabled = session.config.extraPracticeEnabled,
                unlockReached = score.unlockReached,
                thresholdSeconds = score.thresholdSeconds,
                scoringCeilingSeconds = scoringCeiling,
                grantSeconds = projection.grantSeconds,
                capSeconds = projection.capSeconds,
                quotaRemainingSeconds = projection.quotaRemainingSeconds,
                fullBatchAvailable = hasFullExtraBatch(session, nowMs),
            )
        ) {
            return null
        }
        return ExtraPracticeOffer(
            thresholdSeconds = score.thresholdSeconds,
            earnedSeconds = score.cappedSeconds,
            grantSeconds = projection.grantSeconds,
            capSeconds = projection.capSeconds,
            quotaRemainingSeconds = projection.quotaRemainingSeconds,
            penaltyPossible = profile.penaltySeconds.easy > 0 ||
                profile.penaltySeconds.medium > 0 ||
                profile.penaltySeconds.hard > 0,
        )
    }

    /**
     * Group-end offer for a unified run, read from the prompt the server
     * echoed with the last answer. The QB contract sets `minUnlockSeconds`
     * equal to `targetSeconds`, so the "unlock now" choice is exactly the
     * waiver `finish` accepts while a prompt is present.
     */
    private fun unifiedExtraOffer(session: QuizSession): ExtraPracticeOffer? {
        val prompt = session.cloudAutoExtraPrompt ?: return null
        val targetSeconds = prompt.optInt("targetSeconds", 0)
        val currentSeconds = prompt.optInt("currentSeconds", 0)
        if (targetSeconds <= 0 || currentSeconds < 0) return null
        return ExtraPracticeOffer(
            thresholdSeconds = prompt.optInt("minUnlockSeconds", targetSeconds),
            earnedSeconds = currentSeconds,
            grantSeconds = currentSeconds.toLong(),
            capSeconds = targetSeconds.toLong(),
            quotaRemainingSeconds = null,
            penaltyPossible = session.rewardProfile?.let { profile ->
                profile.penaltySeconds.easy > 0 ||
                    profile.penaltySeconds.medium > 0 ||
                    profile.penaltySeconds.hard > 0
            } ?: false,
            canContinue = prompt.optBoolean("canContinue", false),
            waiveAvailable = true,
        )
    }

    private fun hasFullExtraBatch(session: QuizSession, nowMs: Long): Boolean {
        if (session.cloudRunUid != null) {
            return session.cloudAutoExtraPrompt?.optBoolean("canContinue", false) == true
        }
        if (session.items.size + QUIZ_EXTRA_PRACTICE_BATCH > QUIZ_MAX_ITEMS) return false
        if (session.source == QbClient.CLOUD_SESSION_SOURCE) return false
        if (session.source != LOCAL_BANK_SESSION_SOURCE) return false
        val levelId = session.localLevelId ?: return false
        val loaded = QuizLevelPackageStore.load(nowMs)
        if (loaded !is QuizLevelPackageStore.LoadResult.Ok) return false
        val target = loaded.packages.firstOrNull { it.id == levelId && it.enabled }
            ?: return false
        val availability = QuizQuestionCache.packageAvailability(
            level = target,
            nowMs = nowMs,
            scopeKey = QuizQuestionCache.LOCAL_SCOPE,
            subjectUserId = session.localSubjectUserId,
            activeSubjectUserId = session.localSubjectUserId,
        )
        return availability.available >= QUIZ_EXTRA_PRACTICE_BATCH
    }

    /**
     * The child confirmed leaving a running round.
     *
     * A unified QB run is cancelled on the server before the local record is
     * dropped, so the next entry starts from the level picker again; only a
     * crash / process death keeps the round resumable. The cancellation runs
     * outside the quiz monitor because [answer] may hold it while talking to
     * the server.
     *
     * A deterministic business refusal (already settled, cancelled elsewhere,
     * wrong family, run gone) means the run cannot be resumed any more, so the
     * stale local record is cleared as well. A transport or storage failure
     * keeps the round and reports [RunningExitResult.Kept]: the server state is
     * unknown and must not be papered over.
     */
    suspend fun exitRunningRound(nowMs: Long = System.currentTimeMillis()): RunningExitResult =
        withContext(Dispatchers.IO) {
            val session = QuizRuntime.state.value.session
                ?: return@withContext RunningExitResult.Cleared
            val runUid = session.cloudRunUid
            if (runUid == null || session.expiresAt <= nowMs) {
                return@withContext if (abandon(nowMs)) {
                    RunningExitResult.Cleared
                } else {
                    RunningExitResult.Kept
                }
            }
            val cancelled = try {
                CloudRunClient.cancelRound(session)
                true
            } catch (error: QbClient.QbException) {
                // HTTP-level failures leave the run's fate unknown; application
                // rejections (HTTP 200 + business code) are deterministic.
                if (error.httpCode in 200..299) {
                    Log.w(TAG, "exit cancel refused: run=$runUid code=${error.apiCode}", error)
                    true
                } else {
                    Log.w(TAG, "exit cancel http failed: run=$runUid http=${error.httpCode}", error)
                    false
                }
            } catch (error: CloudRunClient.RunRejectedException) {
                Log.w(TAG, "exit cancel rejected: run=$runUid message=${error.message}")
                true
            } catch (error: IOException) {
                Log.w(TAG, "exit cancel failed: run=$runUid", error)
                false
            }
            if (!cancelled) return@withContext RunningExitResult.Kept
            clearExitedRound(runUid)
        }

    /**
     * Drops the local record of the round the child just cancelled. Only the
     * same run is cleared: if the session was replaced meanwhile, the newer
     * round is left untouched.
     */
    @Synchronized
    private fun clearExitedRound(runUid: String): RunningExitResult {
        val current = QuizRuntime.state.value.session
        if (current != null && current.cloudRunUid != runUid) {
            Log.w(TAG, "exit clear skipped: session run=${current.cloudRunUid} cancelled=$runUid")
            return RunningExitResult.Cleared
        }
        QuizSpeechPlayer.stop()
        val cleared = QuizSessionStore.clearSession()
        QuizRuntime.refresh()
        PolicyFlowTrace.event("quiz.exit.clear", "run" to runUid, "cleared" to cleared)
        if (!cleared) {
            Log.e(TAG, "exit clear failed: run=$runUid")
            return RunningExitResult.Kept
        }
        return RunningExitResult.Cleared
    }

    /** Clears the round. The next tap starts from the bank again. */
    @Synchronized
    fun abandon(nowMs: Long = System.currentTimeMillis()): Boolean {
        val session = QuizRuntime.state.value.session
        // Unified QB run: the server is the only owner of the round. Leaving
        // an unexpired run keeps it resumable, exactly like the phone putting
        // the quiz away mid-round; only an expired run is cleared locally.
        if (session != null && session.cloudRunUid != null) {
            if (session.expiresAt > nowMs) {
                QuizSpeechPlayer.stop()
                PolicyFlowTrace.event(
                    "quiz.abandon.keep",
                    "run" to session.cloudRunUid,
                    "answered" to (session.run?.submissions?.size ?: 0),
                )
                return false
            }
            val cleared = QuizSessionStore.clearSession()
            QuizRuntime.refresh()
            return cleared
        }
        session?.let {
            val cacheScope = QuizRecovery.scopeFor(it, PolicyModeCoordinator.state.value.deviceNo)
            if (cacheScope != null) {
                // Keep answers already given, return unreached questions to the
                // bank. This is the same rule as a normal finish.
                QuizQuestionCache.settleRound(
                    roundId = it.id,
                    scopeKey = cacheScope,
                    answers = QuizRecovery.answerWrites(it),
                    nowMs = nowMs,
                )
            }
            if (it.source == QbClient.CLOUD_SESSION_SOURCE) {
                // Pre-unified cloud pools must never leak into the next round.
                // Local bank rows stay.
                QuizQuestionCache.clearCloudScopes()
            }
        }
        val cleared = QuizSessionStore.clearSession()
        QuizRuntime.refresh()
        return cleared
    }

    fun remainingSeconds(nowMs: Long = System.currentTimeMillis()): Long {
        val run = QuizRuntime.state.value.session?.run ?: return 0L
        return ((run.deadlineAt - nowMs + 999) / 1_000).coerceAtLeast(0L)
    }

    /**
     * Called by the report screen when the child is ready to continue. SETTLING
     * is first persisted as STARTING so a process death between the policy start
     * and clearing the record can be reconciled on the next launch.
     */
    @Synchronized
    fun completeReview(
        nowMs: Long = System.currentTimeMillis(),
        /**
         * The entertainment app that opened this round, if any. Only a real started session
         * confirms it; the launch happens above the lock screen.
         */
        targetPackage: String? = null,
    ): ReviewOutcome {
        val state = QuizRuntime.refresh()
        val session = state.session ?: return ReviewOutcome.Failed("NOT_READY")
        if (session.status != QuizSessionStatus.SETTLING &&
            session.status != QuizSessionStatus.STARTING &&
            session.status != QuizSessionStatus.START_FAILED
        ) {
            return ReviewOutcome.Failed("STATE")
        }
        val run = session.run ?: return ReviewOutcome.Failed("STATE")
        if (session.status == QuizSessionStatus.START_FAILED) {
            return ReviewOutcome.Failed(run.startErrorCode ?: "NOT_AVAILABLE")
        }
        // A v6 local round may earn seconds that do not fill a whole minute; the
        // payout uses that exact value. Older rounds paid minutes, so derive it.
        val earnedSeconds = if (session.originSchemaVersion >= 6 &&
            !isCloudSession(session)
        ) {
            run.earnedSeconds
        } else {
            run.earnedMinutes * 60
        }
        if (earnedSeconds <= 0) {
            QuizSessionStore.clearSession()
            QuizRuntime.refresh()
            return ReviewOutcome.Cleared
        }

        val recovered = session.status == QuizSessionStatus.STARTING
        if (!recovered) {
            val starting = session.copy(
                status = QuizSessionStatus.STARTING,
                updatedAt = nowMs,
            )
            if (!QuizSessionStore.saveSession(starting)) return ReviewOutcome.Failed("STORAGE")
            // Do not refresh here: the UI is already showing the review, and
            // publishing STARTING would make it try to resume concurrently.
        }

        val startResult = runCatching {
            // V44: a local quiz reward is its own route. Admission caps the value and consumes
            // one quiz count only after the session is established; a recovered STARTING round
            // that finds the session already running gets BUSY and is reconciled below.
            PolicyModeCoordinator.startLocalQuizSession(earnedSeconds.toLong())
        }.getOrElse { SessionStartResult.Rejected(RejectReason.INVALID_COMMAND) }
        return when (startResult) {
            SessionStartResult.Started -> {
                // The session is real: remember the app before the lock screen leaves the
                // composition, because this coroutine is canceled with it.
                QuizLaunchTarget.confirm(targetPackage)
                QuizSessionStore.clearSession()
                QuizRuntime.refresh()
                ReviewOutcome.Started
            }
            // Local quiz reward starts are immediate; a pending remote arm is not a valid
            // outcome for this path, but keep the when exhaustive.
            SessionStartResult.Pending -> {
                QuizSessionStore.saveSession(
                    session.copy(
                        status = QuizSessionStatus.START_FAILED,
                        run = run.copy(startErrorCode = RejectReason.INVALID_COMMAND.name),
                        updatedAt = nowMs,
                    ),
                )
                QuizRuntime.refresh()
                ReviewOutcome.Failed(RejectReason.INVALID_COMMAND.name)
            }
            is SessionStartResult.Rejected -> {
                // A recovered STARTING record with BUSY means the previous
                // process already started the policy session and died before
                // clearing the quiz record. Treat it as success.
                if (recovered && startResult.reason == RejectReason.BUSY) {
                    QuizLaunchTarget.confirm(targetPackage)
                    QuizSessionStore.clearSession()
                    QuizRuntime.refresh()
                    return ReviewOutcome.Started
                }
                val code = startResult.reason.name
                QuizSessionStore.saveSession(
                    session.copy(
                        status = QuizSessionStatus.START_FAILED,
                        run = run.copy(startErrorCode = code),
                        updatedAt = nowMs,
                    ),
                )
                QuizRuntime.refresh()
                ReviewOutcome.Failed(code)
            }
        }
    }

    /** True when the TV is bound and its policy comes from the phone. */
    fun isHosted(): Boolean {
        val policy = PolicyModeCoordinator.state.value
        return policy.mode == PolicyMode.CLOUD &&
            (policy.source == PolicySource.HOSTED || isBoundRedeem(policy))
    }

    private fun isBoundRedeem(policy: PolicyUiState): Boolean =
        policy.mode == PolicyMode.CLOUD &&
            policy.bound &&
            policy.remoteMode == RemotePolicyMode.REDEEM

    /**
     * Settlement follows the round's own source, not the current binding state:
     * binding can change while a local round is still on screen.
     */
    fun isCloudSession(session: QuizSession): Boolean =
        session.source == QbClient.CLOUD_SESSION_SOURCE

    /**
     * Hosted counterpart of [completeReview]. The TV sends only the score and the
     * config version frozen at [start]; the backend recomputes the minutes from the
     * config it owns and dispatches the trusted manual session over MQTT. The
     * unbound path above is untouched: it has no cloud account to settle against.
     *
     * <p>Settlement is idempotent by session id, so a lost response is safe to
     * retry; only a definitive business refusal marks the round failed.
     */
    suspend fun completeReviewHosted(
        nowMs: Long = System.currentTimeMillis(),
        targetPackage: String? = null,
    ): ReviewOutcome {
        PolicyFlowTrace.event("quiz.settle.begin")
        val outcome = hostedReviewMutex.withLock { settleHostedLocked(nowMs, targetPackage) }
        PolicyFlowTrace.event(
            "quiz.settle.result",
            "result" to outcome.logLabel(),
        )
        return outcome
    }

    private suspend fun settleHostedLocked(
        nowMs: Long,
        targetPackage: String?,
    ): ReviewOutcome {
        val state = QuizRuntime.refresh()
        val session = state.session
        if (session == null) {
            PolicyFlowTrace.event("quiz.settle.skip", "reason" to "NO_SESSION")
            return ReviewOutcome.Failed("NOT_READY")
        }
        if (session.status != QuizSessionStatus.SETTLING &&
            session.status != QuizSessionStatus.STARTING &&
            session.status != QuizSessionStatus.START_FAILED
        ) {
            PolicyFlowTrace.event("quiz.settle.skip", "reason" to "STATE", "status" to session.status)
            return ReviewOutcome.Failed("STATE")
        }
        val run = session.run
        if (run == null) {
            PolicyFlowTrace.event("quiz.settle.skip", "reason" to "NO_RUN", "status" to session.status)
            return ReviewOutcome.Failed("STATE")
        }
        if (session.status == QuizSessionStatus.START_FAILED) {
            val code = run.startErrorCode ?: "NOT_AVAILABLE"
            PolicyFlowTrace.event(
                "quiz.settle.skip",
                "reason" to "ALREADY_FAILED",
                "code" to code,
                "detail" to run.startErrorMessage.orEmpty().take(120),
            )
            return ReviewOutcome.Failed(code)
        }
        // Unified QB run: `finish` already settled and dispatched on the
        // backend. This step only starts the granted session; nothing is
        // recomputed or re-sent through the hosted settlement channel.
        if (session.cloudRunUid != null) {
            return completeUnifiedReviewLocked(session, run, nowMs, targetPackage)
        }
        PolicyFlowTrace.event(
            "quiz.settle.state",
            "status" to session.status,
            "correct" to run.correctCount,
            "total" to session.items.size,
            "earnedMinutes" to run.earnedMinutes,
            "earnedSeconds" to run.earnedSeconds,
            "configVersion" to run.configVersion,
        )
        // A v6 round (the QCD profile is frozen at start) can earn less than a
        // whole minute; only a real zero payout skips settlement. Older cloud
        // rounds carry minutes only, so their derived seconds stay the guard.
        val payoutSeconds = if (session.originSchemaVersion >= 6 &&
            session.rewardProfile != null
        ) {
            run.earnedSeconds
        } else {
            run.earnedMinutes * 60
        }
        if (payoutSeconds <= 0) {
            PolicyFlowTrace.event("quiz.settle.skip", "reason" to "NO_EARNED_TIME")
            QuizSessionStore.clearSession()
            QuizRuntime.refresh()
            return ReviewOutcome.Cleared
        }

        val deviceNo = PolicyModeCoordinator.state.value.deviceNo
        if (deviceNo.isBlank()) {
            PolicyFlowTrace.event("quiz.settle.skip", "reason" to "NO_DEVICE_BINDING")
            return ReviewOutcome.Failed("NOT_AVAILABLE")
        }

        if (session.status != QuizSessionStatus.STARTING) {
            val starting = session.copy(status = QuizSessionStatus.STARTING, updatedAt = nowMs)
            if (!QuizSessionStore.saveSession(starting)) return ReviewOutcome.Failed("STORAGE")
        }

        // Cloud settlement is profile-driven: the backend needs the per-question
        // difficulty and outcome, not just the score, to apply the member's
        // difficulty reward/penalty rules. The frozen member id and document
        // revision identify which round this is; the backend still owns the
        // amounts and recomputes them from the current cloud config.
        val itemsById = session.items.associateBy { it.questionId }
        val answers = run.submissions
            .distinctBy { it.questionId }
            .mapNotNull { submission ->
                val item = itemsById[submission.questionId] ?: return@mapNotNull null
                QuizSettlementAnswer(
                    questionId = submission.questionId,
                    difficulty = item.difficulty,
                    correct = submission.correct,
                    timedOut = submission.timedOut,
                )
            }
        val settled = PolicyCloud.settleQuizEarned(
            deviceNo = deviceNo,
            sessionId = session.id,
            totalCount = session.items.size,
            correctCount = run.correctCount,
            configVersion = run.configVersion,
            learnerId = session.cloudMemberId,
            docRevision = session.docRevision.takeIf { it > 0L },
            answers = answers,
        )
        return settled.fold(
            onSuccess = { reward ->
                PolicyFlowTrace.event(
                    "quiz.settle.ok",
                    "correct" to run.correctCount,
                    "total" to session.items.size,
                    "earnedMinutes" to reward.earnedMinutes,
                    "earnedSeconds" to reward.earnedSeconds,
                    "alreadyGranted" to reward.alreadyGranted,
                )
                // The backend dispatches the trusted manual grant over MQTT.
                // Confirm it here so pressing the report's start button enters
                // timing directly instead of returning to the lock screen for
                // a second confirmation. The target is confirmed outside the
                // review composition, which is disposed when the session
                // becomes ACTIVE.
                QuizLaunchTarget.confirm(targetPackage)
                confirmHostedStart()
                QuizSessionStore.clearSession()
                QuizRuntime.refresh()
                ReviewOutcome.Started
            },
            onFailure = { error ->
                PolicyFlowTrace.event(
                    "quiz.settle.fail",
                    "error" to PolicyCloud.errorDetail(error),
                    "retryable" to PolicyCloud.isRetryableSettlement(error),
                )
                val message = PolicyCloud.businessMessage(error)
                when {
                    message != null && PolicyCloud.isRetryableSettlement(error) -> {
                        // Another settlement is in flight; keep the round readable.
                        QuizSessionStore.saveSession(
                            session.copy(status = QuizSessionStatus.SETTLING, updatedAt = nowMs),
                        )
                        QuizRuntime.refresh()
                        ReviewOutcome.Rejected(message)
                    }
                    message != null -> {
                        val code = "SERVER_REJECTED"
                        QuizSessionStore.saveSession(
                            session.copy(
                                status = QuizSessionStatus.START_FAILED,
                                run = run.copy(
                                    startErrorCode = code,
                                    startErrorMessage = message.take(160),
                                ),
                                updatedAt = nowMs,
                            ),
                        )
                        QuizRuntime.refresh()
                        ReviewOutcome.Failed(code)
                    }
                    else -> {
                        // Transport/HTTP failure: the request may or may not have
                        // reached the backend, so retry with the same id is safe.
                        QuizSessionStore.saveSession(
                            session.copy(status = QuizSessionStatus.SETTLING, updatedAt = nowMs),
                        )
                        QuizRuntime.refresh()
                        ReviewOutcome.Failed("SETTLE_RETRY")
                    }
                }
            },
        )
    }

    /**
     * Starts the session granted by the unified QB run. `finish` has already
     * settled and dispatched on the backend, so nothing is recomputed here: a
     * run that earned no whole minute is cleared, otherwise the same start
     * confirmation as the hosted path runs.
     */
    private suspend fun completeUnifiedReviewLocked(
        session: QuizSession,
        run: QuizRun,
        nowMs: Long,
        targetPackage: String?,
    ): ReviewOutcome {
        PolicyFlowTrace.event(
            "quiz.settle.state",
            "source" to "CLOUD_RUN",
            "status" to session.status,
            "correct" to run.correctCount,
            "total" to session.items.size,
            "earnedMinutes" to run.earnedMinutes,
            "earnedSeconds" to run.earnedSeconds,
        )
        if (run.earnedMinutes <= 0) {
            // Diagnosis (2026-12-04): this is the branch that turns the report into 返回 and
            // starts no timer. Keep both amounts on the line so a 30-second score granted as
            // 0 whole minutes is distinguishable from a truly empty round.
            PolicyFlowTrace.event(
                "quiz.settle.skip",
                "reason" to "NO_EARNED_TIME",
                "earnedMinutes" to run.earnedMinutes,
                "earnedSeconds" to run.earnedSeconds,
                "status" to session.status,
            )
            QuizSessionStore.clearSession()
            QuizRuntime.refresh()
            return ReviewOutcome.Cleared
        }
        PolicyFlowTrace.event(
            "quiz.settle.start",
            "earnedMinutes" to run.earnedMinutes,
            "earnedSeconds" to run.earnedSeconds,
            "target" to targetPackage,
        )
        if (session.status != QuizSessionStatus.STARTING) {
            val starting = session.copy(status = QuizSessionStatus.STARTING, updatedAt = nowMs)
            if (!QuizSessionStore.saveSession(starting)) return ReviewOutcome.Failed("STORAGE")
        }
        QuizLaunchTarget.confirm(targetPackage)
        confirmHostedStart()
        QuizSessionStore.clearSession()
        QuizRuntime.refresh()
        return ReviewOutcome.Started
    }

    /**
     * Confirms the hosted grant that this settlement just earned. The backend
     * dispatches the start command over MQTT and normally arms it before the
     * settlement response arrives, but the two channels can race; retry briefly
     * so one press on the report enters timing directly. A definitive rejection
     * is not retried: the lock screen keeps the pending gate for a manual start.
     */
    private suspend fun confirmHostedStart(): Boolean {
        repeat(20) {
            val result = runCatching { PolicyModeCoordinator.startSession() }
                .getOrElse {
                    SessionStartResult.Rejected(RejectReason.INVALID_COMMAND)
                }
            when (result) {
                SessionStartResult.Started -> {
                    PolicyFlowTrace.event("quiz.start.confirm", "result" to "STARTED")
                    return true
                }
                SessionStartResult.Pending -> Unit
                is SessionStartResult.Rejected -> {
                    if (result.reason != RejectReason.INVALID_COMMAND) {
                        PolicyFlowTrace.event(
                            "quiz.start.confirm",
                            "result" to "REJECTED",
                            "reason" to result.reason,
                        )
                        return false
                    }
                }
            }
            delay(100)
        }
        PolicyFlowTrace.event("quiz.start.confirm", "result" to "NO_PENDING")
        return false
    }

    private fun result(
        item: QuizItem,
        correct: Boolean,
        timedOut: Boolean,
        correctCount: Int,
        earnedMinutes: Int,
        earnedSeconds: Int,
    ) = Result(
        correct = correct,
        timedOut = timedOut,
        correctIndex = item.answerIndex,
        explanation = item.explanation,
        correctCount = correctCount,
        earnedMinutes = earnedMinutes,
        earnedSeconds = earnedSeconds,
    )

    private fun shuffleOptions(items: List<QuizItem>): List<QuizItem> = items.map { item ->
        val order = item.options.indices.shuffled()
        val displayIndices = item.correctIndices
            .map { publishedIndex -> order.indexOf(publishedIndex) }
            .sorted()
        item.copy(
            options = order.map { item.options[it] },
            answerIndex = displayIndices.firstOrNull() ?: 0,
            answerIndices = if (item.isMultipleChoice) displayIndices else emptyList(),
            // Display position -> published position, persisted with the session
            // so a process restart cannot lose the cloud upload mapping.
            optionOrder = order,
        )
    }

    /**
     * Shuffles a unified item's options. The answers are withheld until the
     * server judges the submission, so only the option order and the
     * display→published mapping change; answer fields stay empty.
     */
    private fun shuffleUnifiedOptions(items: List<QuizItem>): List<QuizItem> = items.map { item ->
        val order = item.options.indices.shuffled()
        item.copy(
            options = order.map { item.options[it] },
            // Display position -> published position, persisted so answers,
            // judgements and TTS all map back to the QB order.
            optionOrder = order,
        )
    }

    /** Display index → published (QB) index; identity when never shuffled. */
    private fun toPublishedIndex(item: QuizItem, displayIndex: Int): Int? {
        if (displayIndex !in item.options.indices) return null
        if (item.optionOrder.isEmpty()) return displayIndex
        return item.optionOrder.getOrNull(displayIndex)
    }

    /** Published (QB) index → display index; null when it cannot be mapped. */
    private fun toDisplayIndex(item: QuizItem, publishedIndex: Int): Int? {
        if (publishedIndex !in item.options.indices) return null
        if (item.optionOrder.isEmpty()) return publishedIndex
        val display = item.optionOrder.indexOf(publishedIndex)
        return display.takeIf { it in item.options.indices }
    }
}
