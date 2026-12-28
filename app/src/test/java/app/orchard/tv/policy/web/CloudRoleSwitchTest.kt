package app.orchard.tv.policy.web

import app.orchard.tv.policy.CloudRevertOutcome
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.policy.SwitchExemptAutoRevert
import app.orchard.tv.policy.revertCloudParentToFirstChild
import app.orchard.tv.ui.policy.cloudActiveIsParent
import app.orchard.tv.ui.policy.cloudSwitchRequiresPassword
import com.planyourtv.policy.CloudMember
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicyRuntime
import com.planyourtv.policy.PolicySyncSnapshot
import com.planyourtv.policy.PolicyUiState
import com.planyourtv.policy.RemoteHandoffState
import com.planyourtv.policy.RemotePolicy
import com.planyourtv.policy.RemotePolicyMode
import com.planyourtv.policy.SwitchProtection
import com.planyourtv.policy.TvStore
import org.robolectric.RuntimeEnvironment
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime

/**
 * Cloud switching mirrors the local role rules: a 大果农 (isChild == false) switches without
 * a password, a child needs the target password outside the exemption window, and the end of
 * the window forces an active parent back to the first child account.
 */
@RunWith(RobolectricTestRunner::class)
class CloudRoleSwitchTest {
    private val child = CloudMember(memberId = 101L, name = "孩子", isChild = true)
    private val parent = CloudMember(memberId = 202L, name = "家长", isChild = false)
    private val secondChild = CloudMember(memberId = 303L, name = "二宝", isChild = true)
    private val unknownRole = CloudMember(memberId = 404L, name = "旧成员", isChild = null)

    private fun protectionWindow() = SwitchProtection(
        required = true,
        exemptDays = listOf(1),
        exemptStartMinute = 9 * 60,
        exemptEndMinute = 15 * 60,
    )

    @Test
    fun parentAccountSwitchesAnyAccountWithoutPassword() {
        assertFalse(
            cloudSwitchRequiresPassword(
                policy = SwitchProtection(required = true),
                activeIsParent = true,
                now = LocalDateTime.of(2026, 11, 23, 10, 0),
            ),
        )
        assertFalse(
            cloudSwitchRequiresPassword(
                policy = protectionWindow(),
                activeIsParent = true,
                now = LocalDateTime.of(2026, 11, 23, 16, 0),
            ),
        )
    }

    @Test
    fun childAccountNeedsTargetPasswordOutsideExemptionWindow() {
        assertFalse(
            cloudSwitchRequiresPassword(
                policy = protectionWindow(),
                activeIsParent = false,
                now = LocalDateTime.of(2026, 11, 23, 10, 0),
            ),
        )
        assertTrue(
            cloudSwitchRequiresPassword(
                policy = protectionWindow(),
                activeIsParent = false,
                now = LocalDateTime.of(2026, 11, 23, 15, 0),
            ),
        )
        assertTrue(
            cloudSwitchRequiresPassword(
                policy = SwitchProtection(required = true),
                activeIsParent = false,
                now = LocalDateTime.of(2026, 11, 23, 10, 0),
            ),
        )
    }

    @Test
    fun disabledOrMissingPolicyDoesNotAskForPassword() {
        assertFalse(
            cloudSwitchRequiresPassword(
                policy = SwitchProtection(required = false),
                activeIsParent = false,
                now = LocalDateTime.of(2026, 11, 23, 10, 0),
            ),
        )
        assertFalse(
            cloudSwitchRequiresPassword(
                policy = null,
                activeIsParent = false,
                now = LocalDateTime.of(2026, 11, 23, 10, 0),
            ),
        )
    }

    @Test
    fun activeParentIsDerivedOnlyFromProjectedChildFlag() {
        val members = listOf(child, parent, unknownRole)
        assertTrue(cloudActiveIsParent(members, parent.memberId))
        assertFalse(cloudActiveIsParent(members, child.memberId))
        assertFalse(cloudActiveIsParent(members, unknownRole.memberId))
        assertFalse(cloudActiveIsParent(members, null))
    }

    @Test
    fun cloudRevertSwitchesParentToFirstAllowedChild() {
        val calls = mutableListOf<Pair<String, Long>>()
        val outcome = revertCloudParentToFirstChild(
            state = cloudState(
                activeMemberId = parent.memberId,
                members = listOf(child, parent, secondChild),
            ),
        ) { deviceNo, memberId ->
            calls += deviceNo to memberId
            Result.success(Unit)
        }
        assertEquals(CloudRevertOutcome(settled = true, switched = true), outcome)
        assertEquals(listOf("device-1" to child.memberId), calls)
    }

    @Test
    fun cloudRevertLeavesActiveChildAndUnknownRoleAlone() {
        val calls = mutableListOf<Pair<String, Long>>()
        val switch: (String, Long) -> Result<Unit> = { deviceNo, memberId ->
            calls += deviceNo to memberId
            Result.success(Unit)
        }
        val childOutcome = revertCloudParentToFirstChild(
            cloudState(activeMemberId = child.memberId, members = listOf(child, parent)),
            switch,
        )
        assertEquals(CloudRevertOutcome(settled = true, switched = false), childOutcome)
        val unknownOutcome = revertCloudParentToFirstChild(
            cloudState(activeMemberId = unknownRole.memberId, members = listOf(unknownRole, child)),
            switch,
        )
        assertEquals(CloudRevertOutcome(settled = true, switched = false), unknownOutcome)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun cloudRevertWithoutChildSettlesAndFailedSwitchRetries() {
        val noChild = revertCloudParentToFirstChild(
            cloudState(activeMemberId = parent.memberId, members = listOf(parent)),
        ) { _, _ -> Result.success(Unit) }
        assertEquals(CloudRevertOutcome(settled = true, switched = false), noChild)

        val failed = revertCloudParentToFirstChild(
            cloudState(activeMemberId = parent.memberId, members = listOf(child, parent)),
        ) { _, _ -> Result.failure(IllegalStateException("network")) }
        assertEquals(CloudRevertOutcome(settled = false, switched = false), failed)
    }

    @Test
    fun endingCloudExemptionWindowRevertsActiveParentToFirstChildThroughObserver() {
        val app = RuntimeEnvironment.getApplication()
        val calls = Collections.synchronizedList(mutableListOf<Pair<String, Long>>())
        SwitchExemptAutoRevert.resetForTest()
        TvStore.init(app)
        PolicyRuntime.start(app, active = true)
        try {
            PolicyRuntime.debugUnbind()
            PolicyRuntime.onCloudBound()
            PolicyRuntime.onCloudMembers(
                PolicySyncSnapshot(
                    grant = null,
                    remotePolicy = null,
                    activeMemberId = parent.memberId,
                    members = listOf(child, parent, secondChild),
                ),
            )
            PolicyRuntime.onRemotePolicy(
                RemotePolicy(
                    mode = RemotePolicyMode.RULE,
                    handoffState = RemoteHandoffState.DONE,
                    configVersion = 1L,
                    appliedVersion = 1L,
                    appliedMode = RemotePolicyMode.RULE,
                    supportsUnifiedPolicy = true,
                    rules = LocalRules(),
                    switchProtection = protectionWindow(),
                ),
            )
            PolicyModeCoordinator.debugForceMode(PolicyMode.CLOUD)
            SwitchExemptAutoRevert.install(app)
            SwitchExemptAutoRevert.cloudSwitch = { deviceNo, memberId ->
                calls += deviceNo to memberId
                Result.success(Unit)
            }

            SwitchExemptAutoRevert.onTick(LocalDateTime.of(2026, 11, 23, 10, 0))
            SwitchExemptAutoRevert.onTick(LocalDateTime.of(2026, 11, 23, 15, 0))

            val deadline = System.currentTimeMillis() + 5_000L
            while (calls.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
            }
            assertEquals(1, calls.size)
            assertEquals(child.memberId, calls.single().second)
            assertTrue(calls.single().first.isNotBlank())
        } finally {
            SwitchExemptAutoRevert.resetForTest()
            PolicyModeCoordinator.debugForceMode(PolicyMode.NONE)
            PolicyRuntime.debugUnbind()
        }
    }

    private fun cloudState(
        activeMemberId: Long?,
        members: List<CloudMember>,
    ) = PolicyUiState(
        bound = true,
        deviceNo = "device-1",
        cloudActiveMemberId = activeMemberId,
        cloudMembers = members,
    )
}
