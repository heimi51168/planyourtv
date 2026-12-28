package app.orchard.tv.ui.policy

import com.planyourtv.policy.PolicyUiState
import com.planyourtv.policy.UnlockRouteReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The focus intro must count exactly what the started round will run: the smaller of the
 * remaining window and the day's study quota. A round shorter than the reward threshold cannot
 * pay the reward, so the intro must not promise a reward countdown it will never reach
 * (2026-12-20).
 */
class StudyIntroPlanTest {
    @Test
    fun aQuotaBelowTheRewardThresholdCountsTheRoundItself() {
        val plan = studyIntroPlan(
            PolicyUiState(
                studyLimitUnlimited = false,
                studyRemainingSeconds = 5 * 60L,
                windowRemainingSeconds = 24 * 60 * 60L,
                studyEarnStudyMinutes = 20,
            ),
        )

        assertEquals(5 * 60L, plan.clockSeconds)
        assertFalse(plan.rewardCountdown)
    }

    @Test
    fun aQuotaThatReachesTheThresholdCountsDownToTheReward() {
        val plan = studyIntroPlan(
            PolicyUiState(
                studyLimitUnlimited = false,
                studyRemainingSeconds = 30 * 60L,
                windowRemainingSeconds = 24 * 60 * 60L,
                studyEarnStudyMinutes = 20,
            ),
        )

        assertEquals(20 * 60L, plan.clockSeconds)
        assertTrue(plan.rewardCountdown)
    }

    @Test
    fun anUnlimitedQuotaCountsDownToTheRewardWithinTheWindow() {
        val plan = studyIntroPlan(
            PolicyUiState(
                studyLimitUnlimited = true,
                studyRemainingSeconds = 0L,
                windowRemainingSeconds = 60 * 60L,
                studyEarnStudyMinutes = 20,
            ),
        )

        assertEquals(20 * 60L, plan.clockSeconds)
        assertTrue(plan.rewardCountdown)
    }

    @Test
    fun aBlockedRewardRouteCountsTheRoundEvenWithEnoughAllowance() {
        val plan = studyIntroPlan(
            PolicyUiState(
                studyLimitUnlimited = true,
                windowRemainingSeconds = 60 * 60L,
                studyEarnStudyMinutes = 20,
                studyRewardBlockedReason = UnlockRouteReason.QUOTA_EXHAUSTED,
            ),
        )

        assertEquals(60 * 60L, plan.clockSeconds)
        assertFalse(plan.rewardCountdown)
    }

    @Test
    fun theRemainingWindowAlsoCapsTheRound() {
        val plan = studyIntroPlan(
            PolicyUiState(
                studyLimitUnlimited = false,
                studyRemainingSeconds = 30 * 60L,
                windowRemainingSeconds = 10 * 60L,
                studyEarnStudyMinutes = 20,
            ),
        )

        assertEquals(10 * 60L, plan.clockSeconds)
        assertFalse(plan.rewardCountdown)
    }
}