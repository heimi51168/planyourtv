package app.orchard.tv.policy

import android.app.Application
import android.os.PowerManager
import app.orchard.tv.ui.policy.entertainmentQuotaUsedUp
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalRuleSets
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicyEndReason
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.RuntimeLedger
import com.planyourtv.policy.RuntimeSnapshot
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.SettledSessionSnapshot
import com.planyourtv.policy.TvStore
import com.planyourtv.runtime.FamilyHub
import com.planyourtv.runtime.LocalPolicyRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate

/**
 * 2026-12-31: the daily entertainment quota is charged per settled session in whole minutes
 * (a partial minute rounds up), the same unit the orchard bills. That keeps LOCAL and HOSTED on
 * one architecture: when the quota is used up the local plan reports zero remaining seconds and
 * the standalone "entertainment time is used up" prompt replaces the unlock choice card.
 */
@RunWith(RobolectricTestRunner::class)
class QuotaMinuteSettlementTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"
    private lateinit var app: Application

    private fun rules(quotaMinutes: Int = 1) = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekendWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekdayLimitMinutes = quotaMinutes,
            weekendLimitMinutes = quotaMinutes,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 0,
        allowedPackages = setOf(videoPackage),
    )

    private fun state() = LocalPolicyRuntime.state.value

    private fun powerManager() = shadowOf(app.getSystemService(PowerManager::class.java))

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        powerManager().setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        LocalPolicyRuntime.setSource(PolicySource.LOCAL)
        LocalPolicyRuntime.activate()
    }

    private fun restartProcess() {
        LocalPolicyRuntime.debugSimulateProcessRestart()
        powerManager().setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        LocalPolicyRuntime.setSource(PolicySource.LOCAL)
        LocalPolicyRuntime.activate()
    }

    @Test
    fun aPartialMinuteBillsAsAWholeMinuteAndTriggersTheQuotaPrompt() {
        // One-minute daily quota: a 10-second session consumes the whole day.
        assertTrue(
            LocalPolicyRuntime.startManualSession(10 * 60L) is SessionStartResult.Started,
        )
        repeat(10) { LocalPolicyRuntime.onTick() }
        assertTrue(LocalPolicyRuntime.endSessionByUser())

        assertEquals(60L, state().dailyUsedSeconds)
        val plan = state().unlockRoutePlan
        assertEquals(0L, plan?.quotaRemainingSeconds)
        assertTrue(entertainmentQuotaUsedUp(plan))
    }

    @Test
    fun hostedModeChargesAndPromptsExactlyLikeLocalMode() {
        assertTrue(LocalPolicyRuntime.enterHostedMode(LocalRuleSets.from(rules()), 1L, 113L))
        LocalPolicyRuntime.activate()

        assertTrue(
            LocalPolicyRuntime.startManualSession(10 * 60L) is SessionStartResult.Started,
        )
        repeat(10) { LocalPolicyRuntime.onTick() }
        assertTrue(LocalPolicyRuntime.endSessionByUser())

        assertEquals(60L, state().dailyUsedSeconds)
        val plan = state().unlockRoutePlan
        assertEquals(0L, plan?.quotaRemainingSeconds)
        assertTrue(entertainmentQuotaUsedUp(plan))
    }

    @Test
    fun legacySettledSessionsAreUpgradedToWholeMinuteChargesOnce() {
        val today = LocalDate.now().toString()
        val saved = RuntimeSnapshot(
            ledger = RuntimeLedger(
                days = mapOf(today to 30L),
                settled = mapOf(
                    "rule-legacy" to SettledSessionSnapshot(
                        consumedSeconds = 30L,
                        endedAtEpochMs = System.currentTimeMillis() - 60_000L,
                        reason = PolicyEndReason.USER_EXIT,
                        usageDate = today,
                    ),
                ),
            ),
        )
        assertTrue(FamilyHub.saveActiveRuntime(saved, null))

        restartProcess()
        assertEquals(60L, state().dailyUsedSeconds)

        // The upgraded entry is marked charged, so a second restore cannot add the delta again.
        restartProcess()
        assertEquals(60L, state().dailyUsedSeconds)
    }
}
