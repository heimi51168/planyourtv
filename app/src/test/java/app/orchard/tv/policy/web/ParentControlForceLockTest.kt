package app.orchard.tv.policy.web

import android.os.PowerManager
import com.planyourtv.runtime.LocalPolicyRuntime
import app.orchard.tv.policy.TvRuntimeHost
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.policy.UserConfigPinSettings
import com.planyourtv.web.QuizAccess
import com.planyourtv.policy.GuardStatus
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.RejectReason
import com.planyourtv.policy.SessionStartResult
import com.planyourtv.policy.TvStore
import com.planyourtv.web.ParentControlActions
import com.planyourtv.web.ParentSensitiveAuth
import com.planyourtv.web.ParentWebAccess
import org.json.JSONObject
import org.junit.After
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

/**
 * V62: the Web entry for the LOCAL force lock. The PIN is the confirmation, the requestId
 * retries are idempotent, and no other control may slip through while the lease is active.
 */
@RunWith(RobolectricTestRunner::class)
class ParentControlForceLockTest {
    private val pin = "246810"
    private val videoPackage = "com.example.video"
    private val editor = "test-editor-token"
    private lateinit var app: android.app.Application

    private fun rules() = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekendWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekdayLimitMinutes = 60,
            weekendLimitMinutes = 60,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 5,
        directStartEnabled = true,
        allowedPackages = setOf(videoPackage),
    )

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        LocalPolicyRuntime.setSource(PolicySource.LOCAL)
        PolicyModeCoordinator.debugForceMode(PolicyMode.LOCAL)
        ParentWebAccess.install(app, TvWebHost())
        ParentControlActions.resetForTest()
        ParentSensitiveAuth.resetForTest()
        QuizAccess.onPinReset()
        UserConfigPinSettings.debugResetForTest()
        UserConfigPinSettings.install(app)
        assertTrue(UserConfigPinSettings.setRequired(true))
    }

    @After
    fun tearDown() {
        PolicyModeCoordinator.debugForceMode(PolicyMode.NONE)
        LocalPolicyRuntime.debugResetForTest()
        ParentControlActions.resetForTest()
        ParentSensitiveAuth.resetForTest()
        QuizAccess.onPinReset()
        UserConfigPinSettings.debugResetForTest()
    }

    private fun body(action: String, requestId: String, block: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject()
            .put("action", action)
            .put("requestId", requestId)
            .apply(block)

    private fun handle(
        body: JSONObject,
        nowMs: Long = System.currentTimeMillis(),
        sensitiveToken: String = "",
    ): ParentControlActions.Outcome =
        ParentControlActions.handle(body, editor, nowMs, sensitiveToken)

    private fun forceToken(nowMs: Long = System.currentTimeMillis()): String {
        val result = ParentSensitiveAuth.verify(
            scopeValue = "FORCE_LOCK",
            pin = pin,
            editorToken = editor,
            nowMs = nowMs,
        )
        assertTrue(result is ParentSensitiveAuth.VerifyResult.Ok)
        return (result as ParentSensitiveAuth.VerifyResult.Ok).token
    }

    private fun forceBody(requestId: String, minutes: Int = 30): JSONObject =
        body("FORCE_LOCK", requestId) { put("minutes", minutes) }

    @Test
    fun forceLockNeedsThePinAndAppliesTheRequestedDuration() {
        val missing = handle(forceBody("force-lock-missing-0001", 5))
        assertFalse(missing.ok)
        assertEquals("SENSITIVE_REQUIRED", missing.code)
        assertFalse(LocalPolicyRuntime.state.value.forceLocked)

        val applied = handle(forceBody("force-lock-start-0001", 5), sensitiveToken = forceToken())
        assertTrue(applied.ok)
        assertEquals("FORCE_LOCK_APPLIED", applied.code)
        assertEquals("APPLIED", applied.result)
        assertTrue(LocalPolicyRuntime.state.value.forceLocked)
        assertEquals(5, LocalPolicyRuntime.state.value.forceLockDurationMinutes)
        assertEquals(GuardStatus.ENFORCING, PolicyModeCoordinator.state.value.guardState)
    }

    @Test
    fun invalidDurationIsRejectedBeforeThePinIsChecked() {
        val invalid = handle(forceBody("force-lock-invalid-0001", 4))
        assertFalse(invalid.ok)
        assertEquals("INVALID_DURATION", invalid.code)
        assertFalse(LocalPolicyRuntime.state.value.forceLocked)

        val tooLong = handle(forceBody("force-lock-invalid-0002", 125))
        assertFalse(tooLong.ok)
        assertEquals("INVALID_DURATION", tooLong.code)
    }

    @Test
    fun retryReportsTheAppliedResultAndANewStartIsANoop() {
        val requestId = "force-lock-retry-0001"
        assertEquals(
            "FORCE_LOCK_APPLIED",
            handle(forceBody(requestId, 10), sensitiveToken = forceToken()).code,
        )

        // Same requestId: the cached outcome, no second PIN and no extension.
        val retry = handle(forceBody(requestId, 10))
        assertEquals("FORCE_LOCK_APPLIED", retry.code)
        assertEquals(10, LocalPolicyRuntime.state.value.forceLockDurationMinutes)

        // New requestId while active: valid intent, but the lease is never extended.
        val noop = handle(forceBody("force-lock-retry-0002", 120))
        assertEquals("FORCE_LOCK_NOOP", noop.code)
        assertEquals("NOOP", noop.result)
        assertEquals(10, LocalPolicyRuntime.state.value.forceLockDurationMinutes)
    }

    @Test
    fun cancelNeedsThePinAndReturnsToTheChildLock() {
        assertEquals(
            "FORCE_LOCK_APPLIED",
            handle(forceBody("force-lock-cancel-0001", 30), sensitiveToken = forceToken()).code,
        )

        val missing = handle(body("CANCEL_FORCE_LOCK", "force-lock-cancel-0002"))
        assertFalse(missing.ok)
        assertEquals("SENSITIVE_REQUIRED", missing.code)
        assertTrue(LocalPolicyRuntime.state.value.forceLocked)

        val cancelled = handle(
            body("CANCEL_FORCE_LOCK", "force-lock-cancel-0003"),
            sensitiveToken = forceToken(),
        )
        assertEquals("FORCE_LOCK_CANCELLED", cancelled.code)
        assertFalse(LocalPolicyRuntime.state.value.forceLocked)
        // No session existed, so this is the normal child lock, not a parent override.
        assertTrue(LocalPolicyRuntime.isLockScreen())
        assertEquals(GuardStatus.ENFORCING, LocalPolicyRuntime.state.value.guardState)
    }

    @Test
    fun cancelAfterNaturalExpiryIsANoopWithoutAPin() {
        assertEquals(
            "FORCE_LOCK_APPLIED",
            handle(forceBody("force-lock-expire-0001", 5), sensitiveToken = forceToken()).code,
        )
        assertTrue(LocalPolicyRuntime.cancelForceLock(com.planyourtv.policy.ForceLockEndReason.EXPIRED))

        val noop = handle(body("CANCEL_FORCE_LOCK", "force-lock-expire-0002"))
        assertTrue(noop.ok)
        assertEquals("FORCE_LOCK_CANCEL_NOOP", noop.code)
    }

    @Test
    fun everyOtherControlIsRefusedUnderTheLease() {
        assertEquals(
            "FORCE_LOCK_APPLIED",
            handle(forceBody("force-lock-block-0001", 30), sensitiveToken = forceToken()).code,
        )

        for (action in listOf("TAKE_OVER", "ENTER_CHILD_MODE", "STOP_TIMER")) {
            val refused = handle(body(action, "force-lock-block-$action"))
            assertFalse(action, refused.ok)
            assertEquals(action, "FORCE_LOCKED", refused.code)
        }
        assertEquals(GuardStatus.ENFORCING, LocalPolicyRuntime.state.value.guardState)

        val manual = handle(
            body("START_MANUAL", "force-lock-block-manual-1") { put("minutes", 20) },
        )
        assertFalse(manual.ok)
        assertEquals("FORCE_LOCKED", manual.code)
        assertEquals(PolicyMode.LOCAL, PolicyModeCoordinator.mode)
        assertEquals(
            SessionStartResult.Rejected(RejectReason.FORCE_LOCKED),
            PolicyModeCoordinator.startLocalDirectSession(),
        )
    }

    @Test
    fun statusExposesTheLeaseAndSwitchesTheActionToCancel() {
        val before = ParentControlActions.statusJson()
        assertFalse(before.getJSONObject("forceLock").getBoolean("active"))
        assertTrue(before.getJSONObject("actions").getJSONObject("forceLock").getBoolean("enabled"))
        assertFalse(
            before.getJSONObject("actions").getJSONObject("cancelForceLock").getBoolean("enabled"),
        )

        assertEquals(
            "FORCE_LOCK_APPLIED",
            handle(forceBody("force-lock-status-0001", 30), sensitiveToken = forceToken()).code,
        )

        val status = ParentControlActions.statusJson()
        val lease = status.getJSONObject("forceLock")
        assertTrue(lease.getBoolean("active"))
        assertTrue(lease.getBoolean("canCancel"))
        assertTrue(lease.getBoolean("requiresPin"))
        assertEquals(30, lease.getInt("durationMinutes"))
        assertTrue(lease.getLong("remainingSeconds") > 0L)
        assertTrue(lease.getLong("untilEpochMs") > System.currentTimeMillis())
        assertTrue(status.getBoolean("childModeOn"))

        val actions = status.getJSONObject("actions")
        assertFalse(actions.getJSONObject("forceLock").getBoolean("enabled"))
        assertEquals(
            "ALREADY_FORCE_LOCKED",
            actions.getJSONObject("forceLock").getString("reason"),
        )
        assertTrue(actions.getJSONObject("cancelForceLock").getBoolean("enabled"))
        assertFalse(actions.getJSONObject("takeOver").getBoolean("enabled"))
        assertEquals(
            "FORCE_LOCKED",
            actions.getJSONObject("takeOver").getString("reason"),
        )
    }

    @Test
    fun forceLockIsAvailableWhileTemporarilyUnlocked() {
        LocalPolicyRuntime.beginParentOverride(60_000L)
        assertEquals(GuardStatus.PARENT_OVERRIDE, LocalPolicyRuntime.state.value.guardState)

        val actions = ParentControlActions.statusJson().getJSONObject("actions")
        assertTrue(actions.getJSONObject("forceLock").getBoolean("enabled"))
        assertEquals("OK", actions.getJSONObject("forceLock").getString("reason"))

        val applied = handle(
            forceBody("force-lock-override-0001", 10),
            sensitiveToken = forceToken(),
        )
        assertTrue(applied.ok)
        assertEquals("FORCE_LOCK_APPLIED", applied.code)
        assertTrue(LocalPolicyRuntime.state.value.forceLocked)
        // The stronger lock ends the temporary unlock and never restores it.
        assertEquals(GuardStatus.ENFORCING, LocalPolicyRuntime.state.value.guardState)
        assertFalse(LocalPolicyRuntime.isTemporaryUnlocked())

        val cancelled = handle(
            body("CANCEL_FORCE_LOCK", "force-lock-override-0002"),
            sensitiveToken = forceToken(),
        )
        assertEquals("FORCE_LOCK_CANCELLED", cancelled.code)
        assertEquals(GuardStatus.ENFORCING, LocalPolicyRuntime.state.value.guardState)
        assertFalse(LocalPolicyRuntime.isTemporaryUnlocked())
    }
}