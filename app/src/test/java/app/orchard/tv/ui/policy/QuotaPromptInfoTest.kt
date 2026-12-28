package app.orchard.tv.ui.policy

import app.orchard.tv.R
import com.planyourtv.policy.PolicyUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The two "quota used up" prompts carry the day's configured limit and the settings path so a
 * correctly enforced quota is not read as a bug (2026-12-20).
 */
class QuotaPromptInfoTest {
    @Test
    fun theEntertainmentPromptCarriesTheDaysLimitAndLocalGuide() {
        val info = quotaPromptInfo(
            R.string.policy_prompt_entertainment_used_up,
            PolicyUiState(dailyLimitSeconds = 2 * 60L),
            hosted = false,
        )

        assertEquals(2, info?.limitMinutes)
        assertEquals(R.string.policy_prompt_entertainment_quota_used, info?.quotaRes)
        assertEquals(R.string.policy_prompt_entertainment_guide_local, info?.guideRes)
    }

    @Test
    fun theStudyPromptCarriesTheStudyLimitAndRemoteGuide() {
        val info = quotaPromptInfo(
            R.string.policy_prompt_study_used_up,
            PolicyUiState(studyDailyLimitSeconds = 5 * 60L, deviceName = "客厅电视"),
            hosted = true,
        )

        assertEquals(5, info?.limitMinutes)
        assertEquals(R.string.policy_prompt_study_quota_used, info?.quotaRes)
        assertEquals(R.string.policy_prompt_study_guide_remote, info?.guideRes)
        // The hosted guide names the actual screen so the parent can find it in Screen guard.
        assertEquals("客厅电视", info?.deviceName)
    }

    @Test
    fun theLocalGuideNeverCarriesADeviceName() {
        val info = quotaPromptInfo(
            R.string.policy_prompt_entertainment_used_up,
            PolicyUiState(dailyLimitSeconds = 60L, deviceName = "客厅电视"),
            hosted = false,
        )

        assertEquals("", info?.deviceName)
    }

    @Test
    fun otherPromptsKeepThePlainLayout() {
        assertNull(
            quotaPromptInfo(
                R.string.policy_route_count_exhausted,
                PolicyUiState(dailyLimitSeconds = 60L),
                hosted = false,
            ),
        )
    }
}