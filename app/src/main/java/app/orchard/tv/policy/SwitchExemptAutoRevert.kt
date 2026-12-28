package app.orchard.tv.policy

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.planyourtv.policy.MemberRole
import com.planyourtv.policy.MemberStatus
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicyRuntime
import com.planyourtv.policy.PolicyUiState
import com.planyourtv.runtime.FamilyHub
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking

/**
 * Switches a parent account back to the default child when the device-wide switch-password
 * exemption window ends.
 *
 * The window lets the parent switch accounts and watch TV without a password while the child
 * is away. Ending the window restores the first (default) child account so a parent who
 * forgets cannot leave the TV on the parent account. Only a parent active member is reverted;
 * other child accounts are left alone. The transition is persisted in its own preferences so
 * a parent left active across a process restart is still restored once the device runs again.
 *
 * LOCAL uses the local roster's member role and [PolicyMode.LOCAL] window; CLOUD uses the
 * garden roster's `isChild == false` (大果农) and the remote policy's [SwitchProtection].
 * The two modes keep separate observations so switching modes never carries a pending revert
 * into the other account system.
 *
 * The check itself is a cheap clock comparison on the caller's tick; the forced switch runs on
 * a single background worker.
 */
internal object SwitchExemptAutoRevert {
    private const val TAG = "SwitchExemptAutoRevert"
    private const val PREFS = "policy_switch_exempt_observe"
    private const val KEY_INSIDE = "inside"
    private const val KEY_PENDING = "pending"
    private const val KEY_MODE = "mode"

    @Volatile private var prefs: SharedPreferences? = null
    private val busy = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "switch-exempt-revert").apply { isDaemon = true }
    }
    private suspend fun defaultCloudSwitch(deviceNo: String, memberId: Long): Result<Unit> =
        PolicyCloud.switchActiveMember(deviceNo, memberId)

    /** Test seam for the cloud active-member request; production always posts to PolicyCloud. */
    internal var cloudSwitch: suspend (String, Long) -> Result<Unit> = ::defaultCloudSwitch

    fun install(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    /** Called every second by the policy watchdog. */
    fun onTick(now: LocalDateTime = LocalDateTime.now()) {
        val loaded = prefs ?: return
        val mode = PolicyModeCoordinator.mode
        val policy = when (mode) {
            PolicyMode.LOCAL -> if (SwitchProtectionSettings.isMigrated()) {
                SwitchProtectionSettings.current()
            } else {
                null
            }
            PolicyMode.CLOUD -> if (PolicyRuntime.state.value.bound) {
                PolicyRuntime.remotePolicy.value?.switchProtection
            } else {
                null
            }
            PolicyMode.NONE -> null
        }
        val inside = policy != null && policy.required && policy.hasExemption &&
            policy.isExemptAt(now.dayOfWeek.value, now.hour * 60 + now.minute)
        val modeName = mode.name
        val storedMode = loaded.getString(KEY_MODE, null)
        if (storedMode != null && storedMode != modeName) {
            // Drop the other account system's observation; a mode switch is not a window end.
            loaded.edit()
                .putString(KEY_MODE, modeName)
                .putBoolean(KEY_INSIDE, inside)
                .putBoolean(KEY_PENDING, false)
                .commit()
            return
        }
        val wasInside = loaded.getBoolean(KEY_INSIDE, false)
        var pending = loaded.getBoolean(KEY_PENDING, false)
        // Removing the window or turning protection off is not a window end: only a window
        // that ended while still configured asks for the forced revert.
        val windowStillConfigured = policy != null && policy.required && policy.hasExemption
        if (wasInside && !inside && windowStillConfigured) pending = true
        if (storedMode == null || inside != wasInside ||
            pending != loaded.getBoolean(KEY_PENDING, false)
        ) {
            // One atomic commit so a crash cannot record the window as left while losing the
            // pending revert flag.
            loaded.edit()
                .putString(KEY_MODE, modeName)
                .putBoolean(KEY_INSIDE, inside)
                .putBoolean(KEY_PENDING, pending)
                .commit()
        }
        if (!pending) return
        if (!busy.compareAndSet(false, true)) return
        worker.execute {
            try {
                val done = when (mode) {
                    PolicyMode.CLOUD -> revertCloudIfParentActive()
                    PolicyMode.LOCAL -> revertLocalIfParentActive()
                    PolicyMode.NONE -> true
                }
                if (done && loaded.getString(KEY_MODE, null) == modeName) {
                    loaded.edit().putBoolean(KEY_PENDING, false).commit()
                }
            } catch (error: Throwable) {
                Log.e(TAG, "exempt-window auto revert failed", error)
            } finally {
                busy.set(false)
            }
        }
    }

    /** Returns true when nothing is left to retry for this pending local revert. */
    private fun revertLocalIfParentActive(): Boolean {
        if (PolicyModeCoordinator.mode != PolicyMode.LOCAL) return true
        val family = FamilyHub.state.value
        if (!family.ready) return false
        val active = family.members.firstOrNull {
            it.userId == family.activeUserId && it.status == MemberStatus.ACTIVE
        } ?: return true
        if (active.role != MemberRole.PARENT) return true
        val target = family.defaultUserId.takeIf { it.isNotBlank() && it != active.userId }
        if (target == null) {
            Log.w(TAG, "no default member to revert to")
            return true
        }
        val result = SubjectSwitcher.forceSwitchTo(target)
        if (result != SubjectSwitcher.Result.OK) {
            Log.w(TAG, "auto revert to default member failed: $result")
            return false
        }
        PolicyRuntime.bringHome()
        Log.i(TAG, "exempt window ended; switched parent back to the default member")
        return true
    }

    /** Returns true when nothing is left to retry for this pending cloud revert. */
    private fun revertCloudIfParentActive(): Boolean {
        if (PolicyModeCoordinator.mode != PolicyMode.CLOUD) return true
        val outcome = revertCloudParentToFirstChild(PolicyRuntime.state.value) { deviceNo, memberId ->
            runBlocking { cloudSwitch(deviceNo, memberId) }
        }
        if (outcome.switched) {
            PolicyRuntime.requestSync()
            PolicyRuntime.bringHome()
        }
        return outcome.settled
    }

    /** Drops the in-process preference handle; tests call [install] again with their context. */
    internal fun resetForTest() {
        prefs = null
        busy.set(false)
        cloudSwitch = ::defaultCloudSwitch
    }
}

private const val AUTO_REVERT_LOG_TAG = "SwitchExemptAutoRevert"

internal data class CloudRevertOutcome(
    val settled: Boolean,
    val switched: Boolean = false,
)

/**
 * Reverts an active cloud parent (大果农) to the first allowed child account when the
 * exemption window ends. The backend already orders children first, so the first
 * `isChild == true` row is the default child. An older backend that does not project
 * [com.planyourtv.policy.CloudMember.isChild] leaves the account untouched.
 */
internal fun revertCloudParentToFirstChild(
    state: PolicyUiState,
    switchActiveMember: (String, Long) -> Result<Unit>,
): CloudRevertOutcome {
    if (!state.bound) return CloudRevertOutcome(settled = true)
    if (state.deviceNo.isBlank()) return CloudRevertOutcome(settled = false)
    val activeId = state.cloudActiveMemberId ?: return CloudRevertOutcome(settled = false)
    if (state.cloudMembers.isEmpty()) return CloudRevertOutcome(settled = false)
    val active = state.cloudMembers.firstOrNull { it.memberId == activeId }
    if (active == null) {
        Log.w(AUTO_REVERT_LOG_TAG, "active cloud member not in roster; skipping auto revert: $activeId")
        return CloudRevertOutcome(settled = true)
    }
    if (active.isChild != false) return CloudRevertOutcome(settled = true)
    val target = state.cloudMembers.firstOrNull { it.isChild == true && it.memberId != activeId }
    if (target == null) {
        Log.w(AUTO_REVERT_LOG_TAG, "no cloud child member to revert to")
        return CloudRevertOutcome(settled = true)
    }
    val result = switchActiveMember(state.deviceNo, target.memberId)
    if (result.isFailure) {
        Log.w(AUTO_REVERT_LOG_TAG, "cloud auto revert failed", result.exceptionOrNull())
        return CloudRevertOutcome(settled = false)
    }
    Log.i(AUTO_REVERT_LOG_TAG, "exempt window ended; switched cloud parent back to the first child member")
    return CloudRevertOutcome(settled = true, switched = true)
}
