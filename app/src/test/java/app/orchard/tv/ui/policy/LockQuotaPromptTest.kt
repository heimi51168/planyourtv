package app.orchard.tv.ui.policy

import com.planyourtv.policy.LocalDayGroup
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicyUiState
import com.planyourtv.policy.UnlockRoutePlan
import com.planyourtv.policy.UnlockRoutePlanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two plain quota prompts that replace the unlock UI (2026-12-20):
 * - entertainment exhausted -> one "entertainment time is used up" prompt;
 * - study exhausted -> one "study time is used up" prompt.
 * Both are pure predicates so the Compose surface only renders their outcome.
 */
class LockQuotaPromptTest {
    private val noon = 12 * 60 * 60

    private fun rules(
        quotaMinutes: Int? = 60,
        windows: List<LocalTimeWindow> = listOf(LocalTimeWindow(0, 24 * 60)),
    ) = LocalRules(
        dayGroups = listOf(
            LocalDayGroup(
                days = (1..7).toList(),
                studyDailyLimitMinutes = null,
                entertainmentWindows = windows,
                entertainmentDailyLimitMinutes = quotaMinutes,
            ),
        ),
        studyPackages = setOf("com.example.study"),
        studyEarnEnabled = true,
    )

    private fun plan(
        rules: LocalRules,
        usedSeconds: Long = 0L,
    ): UnlockRoutePlan = UnlockRoutePlanner.plan(
        rules = rules,
        usedSeconds = usedSeconds,
        date = "2026-12-20",
        dayOfWeek = 7,
        secondOfDay = noon,
    )

    @Test
    fun noPlanNeverPrompts() {
        assertFalse(entertainmentQuotaUsedUp(null))
    }

    @Test
    fun unlimitedQuotaNeverPrompts() {
        assertFalse(entertainmentQuotaUsedUp(plan(rules(quotaMinutes = null))))
    }

    @Test
    fun remainingEntertainmentQuotaNeverPrompts() {
        assertFalse(entertainmentQuotaUsedUp(plan(rules(), usedSeconds = 30 * 60L)))
    }

    @Test
    fun exhaustedEntertainmentQuotaPrompts() {
        assertTrue(entertainmentQuotaUsedUp(plan(rules(), usedSeconds = 60 * 60L)))
    }

    @Test
    fun aClosedWindowKeepsItsOwnExplanation() {
        // Quota is gone too, but "outside the available window" is the existing, more precise
        // explanation; the pure quota prompt must not replace it.
        val closed = rules(quotaMinutes = 60, windows = listOf(LocalTimeWindow(0, 60)))
        assertTrue(plan(closed, usedSeconds = 60 * 60L).outsideWindow)
        assertFalse(entertainmentQuotaUsedUp(plan(closed, usedSeconds = 60 * 60L)))
    }

    @Test
    fun studyQuotaPredicateFollowsThePublishedLedger() {
        assertFalse(studyQuotaUsedUp(PolicyUiState(studyLimitUnlimited = true)))
        assertFalse(
            studyQuotaUsedUp(
                PolicyUiState(studyLimitUnlimited = false, studyRemainingSeconds = 60L),
            ),
        )
        assertTrue(
            studyQuotaUsedUp(
                PolicyUiState(studyLimitUnlimited = false, studyRemainingSeconds = 0L),
            ),
        )
    }
}