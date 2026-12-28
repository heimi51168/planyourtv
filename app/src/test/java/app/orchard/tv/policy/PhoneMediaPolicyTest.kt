package app.orchard.tv.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMediaPolicyTest {
    private fun pause(
        pkg: String,
        own: String = "com.planyourtv.phone",
        lockScreen: Boolean = false,
        policyEnabled: Boolean = false,
        blockedInScope: Boolean = false,
        unlimited: Set<String> = emptySet(),
        foregroundPermitted: Boolean = false,
        essential: Boolean = false,
    ): Boolean = PhoneMediaPolicy.shouldPause(
        packageName = pkg,
        ownPackage = own,
        lockScreen = lockScreen,
        policyEnabled = policyEnabled,
        blockedInScope = blockedInScope,
        unlimitedPackages = unlimited,
        foregroundPermitted = foregroundPermitted,
        essential = essential,
    )

    @Test
    fun ownPackageAndEssentialsAreNeverPaused() {
        assertFalse(pause("com.planyourtv.phone", own = "com.planyourtv.phone", lockScreen = true))
        assertFalse(pause("com.android.deskclock", lockScreen = true, essential = true))
        assertFalse(pause("com.android.systemui", policyEnabled = true, blockedInScope = true, essential = true))
    }

    @Test
    fun unlimitedPackagesAreAllowedUnderLockAndActiveScope() {
        assertFalse(pause("com.example.unlimited", lockScreen = true, unlimited = setOf("com.example.unlimited")))
        assertFalse(
            pause(
                "com.example.unlimited",
                policyEnabled = true,
                blockedInScope = true,
                unlimited = setOf("com.example.unlimited"),
            ),
        )
    }

    @Test
    fun lockScreenPausesAnAllowedListPackageWithoutForegroundPermit() {
        // QQ Music in the entertainment list is visible on the lock desktop but needs a quiz
        // unlock before access; a keyguard play press must not play it.
        assertTrue(
            pause(
                "com.tencent.qqmusic",
                lockScreen = true,
                policyEnabled = true,
                blockedInScope = false,
            ),
        )
    }

    @Test
    fun lockScreenAllowsTheStudyAppLaunchedFromItsOwnGrid() {
        assertFalse(
            pause(
                "com.example.study",
                lockScreen = true,
                blockedInScope = true,
                foregroundPermitted = true,
            ),
        )
    }

    @Test
    fun activeRuleScopeFollowsTheForegroundBlockDecision() {
        assertTrue(
            pause(
                "com.tencent.qqmusic",
                policyEnabled = true,
                blockedInScope = true,
            ),
        )
        assertFalse(
            pause(
                "com.example.video",
                policyEnabled = true,
                blockedInScope = false,
            ),
        )
    }

    @Test
    fun lockScreenWinsOverAnInactiveRuleScope() {
        assertTrue(
            pause(
                "com.tencent.qqmusic",
                lockScreen = true,
                policyEnabled = true,
                blockedInScope = false,
            ),
        )
    }

    @Test
    fun parentOverrideOrPolicyOffLeavesEveryPlayerAlone() {
        assertFalse(pause("com.tencent.qqmusic", blockedInScope = true))
        assertFalse(pause("com.tencent.qqmusic", lockScreen = false, policyEnabled = false))
    }
}
