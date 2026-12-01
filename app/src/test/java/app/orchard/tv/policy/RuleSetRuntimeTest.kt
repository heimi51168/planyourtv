package app.orchard.tv.policy

import android.os.PowerManager
import com.planyourtv.policy.Activation
import com.planyourtv.policy.LocalRuleSet
import com.planyourtv.policy.LocalRuleSets
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalSharedAppScope
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.LockReason
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.TvStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The runtime keeps one materialized [LocalRules] for the executor. Applying a stored manual set
 * replaces that snapshot, while rewriting it with identical content must neither bump the epoch
 * nor disturb the running configuration.
 */
@RunWith(RobolectricTestRunner::class)
class RuleSetRuntimeTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"

    private fun state() = LocalPolicyRuntime.state.value

    private fun allDayGroups(limitMinutes: Int?) = LocalRules.fromLegacyWeekdayWeekend(
        weekdayWindows = listOf(LocalTimeWindow(0, 24 * 60)),
        weekendWindows = listOf(LocalTimeWindow(0, 24 * 60)),
        weekdayLimitMinutes = limitMinutes,
        weekendLimitMinutes = limitMinutes,
    )

    private fun rules() = LocalRules(
        dayGroups = allDayGroups(60),
        sessionLimitMinutes = 20,
        restMinutes = 5,
        allowedPackages = setOf(videoPackage),
    )

    private fun sets(
        manual: LocalRuleSet = LocalRuleSet(
            dayGroups = allDayGroups(120),
            sessionLimitMinutes = 30,
            restMinutes = 0,
        ),
    ) = LocalRuleSets(
        manual = manual,
        shared = LocalSharedAppScope(allowedPackages = setOf(videoPackage)),
    )

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        LocalPolicyRuntime.setSource(PolicySource.HOSTED)
        LocalPolicyRuntime.activate()
    }

    @Test
    fun applyingTheStoredManualSetUpdatesTheExecutor() {
        val stored = sets()
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(stored, 1L))

        assertEquals(Activation.MANUAL, state().activation)
        assertEquals(120, LocalPolicyRuntime.currentRules!!.autoDailyLimitMinutes)
        assertEquals(0, LocalPolicyRuntime.currentRules!!.restMinutes)
        assertEquals(stored, LocalPolicyRuntime.currentRuleSets)
    }

    @Test
    fun rewritingTheSameSetDoesNotBumpTheEpoch() {
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(sets(), 1L))
        val appliedEpoch = state().policyEpoch

        // A cloud mirror or a web write may repeat the stored set; unchanged content must not
        // invalidate the grants and pending confirmations of the current configuration.
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(sets(), 2L))

        assertEquals(appliedEpoch, state().policyEpoch)
        assertEquals(120, LocalPolicyRuntime.currentRules!!.autoDailyLimitMinutes)
    }

    @Test
    fun aRestEditDuringASessionAppliesToItsSettlement() {
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 10), 1L))
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(5 * 60L))
        repeat(5) { LocalPolicyRuntime.onTick() }

        // The parent shortens the rest while the child is still watching. The settlement at
        // the end of this very session reads the new value instead of the one it started with.
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 2), 2L))
        assertTrue(LocalPolicyRuntime.endSessionByUser())

        assertEquals(120L, state().restRemainingSeconds)
        assertEquals(LockReason.RESTING, state().lockReason)
    }

    @Test
    fun aRestEditWhileRestingReanchorsTheRunningBreak() {
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 10), 1L))
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(5 * 60L))
        repeat(5) { LocalPolicyRuntime.onTick() }
        assertTrue(LocalPolicyRuntime.endSessionByUser())
        assertEquals(600L, state().restRemainingSeconds)

        // A longer value extends the countdown from the same session end; it never restarts it.
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 20), 2L))
        assertEquals(1200L, state().restRemainingSeconds)
        assertEquals(LockReason.RESTING, state().lockReason)

        // A shorter value shortens the countdown.
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 1), 3L))
        assertEquals(60L, state().restRemainingSeconds)

        // Zero ends the break at once and the child may start again.
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 0), 4L))
        assertEquals(0L, state().restRemainingSeconds)
        assertEquals(LockReason.MANUAL_WAITING, state().lockReason)
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(60L))
    }

    @Test
    fun aLaterEditDoesNotResurrectASettledBreak() {
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 10), 1L))
        assertEquals(SessionStartResult.Started, LocalPolicyRuntime.startManualSession(5 * 60L))
        repeat(5) { LocalPolicyRuntime.onTick() }
        assertTrue(LocalPolicyRuntime.endSessionByUser())

        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 0), 2L))
        assertEquals(0L, state().restRemainingSeconds)

        // The break is over; raising the value again must not invent a new one.
        assertTrue(LocalPolicyRuntime.setRuleSetsWithVersion(manualSet(restMinutes = 30), 3L))
        assertEquals(0L, state().restRemainingSeconds)
        assertEquals(LockReason.MANUAL_WAITING, state().lockReason)
    }

    private fun manualSet(restMinutes: Int) = LocalRuleSets(
        manual = LocalRuleSet(
            dayGroups = allDayGroups(120),
            sessionLimitMinutes = 30,
            restMinutes = restMinutes,
        ),
        shared = LocalSharedAppScope(allowedPackages = setOf(videoPackage)),
    )

    @Test
    fun anUnusableSetIsRejectedWithoutTouchingTheExecutor() {
        val before = LocalPolicyRuntime.currentRules

        assertFalse(
            LocalPolicyRuntime.setRuleSetsWithVersion(
                sets(
                    manual = LocalRuleSet(
                        dayGroups = allDayGroups(120).map {
                            it.copy(entertainmentWindows = emptyList())
                        },
                    ),
                ),
                1L,
            ),
        )

        assertEquals(before, LocalPolicyRuntime.currentRules)
    }
}
