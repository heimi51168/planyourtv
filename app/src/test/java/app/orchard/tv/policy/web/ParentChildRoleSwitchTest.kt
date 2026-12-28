package app.orchard.tv.policy.web

import android.app.Application
import app.orchard.tv.policy.SwitchExemptAutoRevert
import app.orchard.tv.policy.SwitchProtectionSettings
import app.orchard.tv.policy.TvRuntimeHost
import app.orchard.tv.policy.PolicyModeCoordinator
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.MemberRole
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.SessionState
import com.planyourtv.policy.SwitchProtection
import com.planyourtv.policy.TvStore
import com.planyourtv.quiz.QuizHost
import com.planyourtv.quiz.QuizHostHolder
import com.planyourtv.quiz.QuizQuestionCache
import com.planyourtv.quiz.QuizRuntime
import com.planyourtv.quiz.QuizSessionStore
import com.planyourtv.runtime.FamilyHub
import com.planyourtv.runtime.LocalPolicyRuntime
import com.planyourtv.web.ParentCenterActions
import com.planyourtv.web.ParentWebAccess
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDateTime

/**
 * Local role switching: a parent's "unlimited all" account is forced back to the default child
 * when the switch-password exemption window ends, even while a session is active.
 */
@RunWith(RobolectricTestRunner::class)
class ParentChildRoleSwitchTest {
    private val pin = "246810"
    private lateinit var app: Application

    private object LocalQuizHost : QuizHost {
        override fun mode(): PolicyMode = PolicyMode.LOCAL
        override fun parentPageInUse(): Boolean = false
    }

    private fun rules() = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekendWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekdayLimitMinutes = 60,
            weekendLimitMinutes = 60,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 0,
        allowedPackages = emptySet(),
    )

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        SwitchProtectionSettings.debugResetForTest()
        SwitchExemptAutoRevert.resetForTest()
        assertTrue(TvStore.init(app))
        QuizHostHolder.install(LocalQuizHost)
        QuizQuestionCache.initForTest(app, "parent_child_role_switch_test.db")
        QuizSessionStore.clearSession()
        LocalPolicyRuntime.debugResetForTest()
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        PolicyModeCoordinator.debugForceMode(PolicyMode.LOCAL)
        ParentWebAccess.install(app, TvWebHost())
        ParentCenterActions.install(app)
        SwitchProtectionSettings.install(app)
        SwitchExemptAutoRevert.install(app)
    }

    @After
    fun tearDown() {
        SwitchExemptAutoRevert.resetForTest()
        SwitchProtectionSettings.debugResetForTest()
        ParentCenterActions.stop()
        ParentWebAccess.stop()
        PolicyModeCoordinator.debugForceMode(PolicyMode.NONE)
        LocalPolicyRuntime.debugResetForTest()
        QuizSessionStore.clearSession()
        QuizRuntime.refresh()
    }

    @Test
    fun endingTheExemptionWindowForcesAnActiveParentBackToTheDefaultChild() {
        val added = ParentCenterActions.addMember(
            JSONObject()
                .put("name", "家长")
                .put("role", "PARENT")
                .put("avatarPreset", "boy")
                .put("switchPin", "246811"),
        )
        assertTrue(added.ok)
        val family = FamilyHub.state.value
        val defaultUserId = family.defaultUserId
        val parent = family.members.first { it.displayName == "家长" }
        assertEquals(MemberRole.PARENT, parent.role)

        assertTrue(
            SwitchProtectionSettings.setPolicy(
                SwitchProtection(
                    required = true,
                    exemptDays = listOf(1),
                    exemptStartMinute = 9 * 60,
                    exemptEndMinute = 15 * 60,
                ),
            ),
        )
        assertEquals(FamilyHub.ActivateResult.OK, FamilyHub.activate(parent.userId))
        LocalPolicyRuntime.reloadActiveSubject()
        assertEquals(parent.userId, FamilyHub.state.value.activeUserId)

        // The parent is actively watching when the window ends; the forced switch must end the
        // session instead of waiting for the idle switch gate.
        LocalPolicyRuntime.debugStartSession(120)
        assertEquals(SessionState.ACTIVE, LocalPolicyRuntime.state.value.sessionState)

        // 2026-11-23 is a Monday: inside the window first, then after the end.
        SwitchExemptAutoRevert.onTick(LocalDateTime.of(2026, 11, 23, 10, 0))
        SwitchExemptAutoRevert.onTick(LocalDateTime.of(2026, 11, 23, 15, 0))

        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline &&
            FamilyHub.state.value.activeUserId == parent.userId
        ) {
            Thread.sleep(20)
        }
        assertEquals(defaultUserId, FamilyHub.state.value.activeUserId)
        assertEquals(SessionState.IDLE, LocalPolicyRuntime.state.value.sessionState)
    }

    @Test
    fun endingTheExemptionWindowLeavesAnActiveChildAlone() {
        val family = FamilyHub.state.value
        val defaultUserId = family.defaultUserId
        assertTrue(
            SwitchProtectionSettings.setPolicy(
                SwitchProtection(
                    required = true,
                    exemptDays = listOf(1),
                    exemptStartMinute = 9 * 60,
                    exemptEndMinute = 15 * 60,
                ),
            ),
        )
        SwitchExemptAutoRevert.onTick(LocalDateTime.of(2026, 11, 23, 10, 0))
        SwitchExemptAutoRevert.onTick(LocalDateTime.of(2026, 11, 23, 15, 0))
        Thread.sleep(150)
        assertEquals(defaultUserId, FamilyHub.state.value.activeUserId)
    }
}
