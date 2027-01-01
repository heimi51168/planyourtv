package app.orchard.tv.guard

import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.nav.NavigationMode
import app.orchard.tv.phone.nav.PhoneNavigationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardStatusEvaluatorTest {
    private fun healthy(
        homeDefault: Boolean? = true,
        guardRunning: Boolean = true,
        selfHeal: Boolean = true,
        revival: Boolean? = true,
        usageAccess: Boolean? = true,
        overlay: Boolean? = true,
        notifications: Boolean? = true,
        batteryExempt: Boolean? = true,
        foregroundService: Boolean? = true,
        navigating: Boolean = true,
    ) = GuardHealth(
        homeDefault = homeDefault,
        accessibilityOn = true,
        guardListed = true,
        guardRunning = guardRunning,
        selfHeal = selfHeal,
        revival = revival,
        usageAccess = usageAccess,
        overlay = overlay,
        selfHealApplicable = false,
        notifications = notifications,
        batteryExempt = batteryExempt,
        foregroundService = foregroundService,
        navigation = PhoneNavigationState(
            mode = if (navigating) NavigationMode.THREE_BUTTON else NavigationMode.GESTURE,
            source = "test",
            raw = "0",
        ),
    )

    @Test
    fun phoneIsGreenOnlyWhenEveryRequiredItemAndDeviceOwnerAndDebuggingClosedAreOn() {
        val ok = GuardStatusEvaluator.evaluate(
            phone = true,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
            installAllowed = true,
            micGranted = true,
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.OK, ok.kind)

        val debuggingOn = GuardStatusEvaluator.evaluate(
            phone = true,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
            installAllowed = true,
            micGranted = true,
            debuggingClosed = false,
        )
        assertEquals(GuardStatusKind.WARN, debuggingOn.kind)
        assertEquals(1, debuggingOn.issueCount)

        val noOwner = GuardStatusEvaluator.evaluate(
            phone = true,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.PROFILE_OWNER,
            installAllowed = true,
            micGranted = true,
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.WARN, noOwner.kind)
        assertEquals(1, noOwner.issueCount)

        val missingExtra = GuardStatusEvaluator.evaluate(
            phone = true,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
            installAllowed = false,
            micGranted = false,
            debuggingClosed = false,
        )
        assertEquals(GuardStatusKind.WARN, missingExtra.kind)
        assertEquals(3, missingExtra.issueCount)
    }

    @Test
    fun phoneUnknownStatesAreNeverGreen() {
        val unknownDebug = GuardStatusEvaluator.evaluate(
            phone = true,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
            installAllowed = true,
            micGranted = true,
            debuggingClosed = null,
        )
        assertEquals(GuardStatusKind.UNKNOWN, unknownDebug.kind)

        val unknownHealth = GuardStatusEvaluator.evaluate(
            phone = true,
            health = healthy(revival = null),
            ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
            installAllowed = true,
            micGranted = true,
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.UNKNOWN, unknownHealth.kind)

        val unknownOverlay = GuardStatusEvaluator.evaluate(
            phone = true,
            health = healthy(overlay = null),
            ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
            installAllowed = true,
            micGranted = true,
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.UNKNOWN, unknownOverlay.kind)
    }

    @Test
    fun tvRequiresClosedDebuggingButNotDeviceOwner() {
        val ok = GuardStatusEvaluator.evaluate(
            phone = false,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.NONE,
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.OK, ok.kind)

        val profileOwner = GuardStatusEvaluator.evaluate(
            phone = false,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.PROFILE_OWNER,
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.OK, profileOwner.kind)

        val phoneOnlyChecksIgnored = GuardStatusEvaluator.evaluate(
            phone = false,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.NONE,
            installAllowed = false,
            micGranted = false,
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.OK, phoneOnlyChecksIgnored.kind)

        val debuggingOn = GuardStatusEvaluator.evaluate(
            phone = false,
            health = healthy(),
            ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
            debuggingClosed = false,
        )
        assertEquals(GuardStatusKind.WARN, debuggingOn.kind)
        assertEquals(1, debuggingOn.issueCount)

        val missingOverlay = GuardStatusEvaluator.evaluate(
            phone = false,
            health = healthy(overlay = false),
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.WARN, missingOverlay.kind)
        assertEquals(1, missingOverlay.issueCount)

        val unknownDebug = GuardStatusEvaluator.evaluate(
            phone = false,
            health = healthy(),
            debuggingClosed = null,
        )
        assertEquals(GuardStatusKind.UNKNOWN, unknownDebug.kind)

        val unknownOverlay = GuardStatusEvaluator.evaluate(
            phone = false,
            health = healthy(overlay = null),
            debuggingClosed = true,
        )
        assertEquals(GuardStatusKind.UNKNOWN, unknownOverlay.kind)
    }

    @Test
    fun repairCheckingAndUnknownHealthMapToTheirStates() {
        assertEquals(
            GuardStatusKind.REPAIRING,
            GuardStatusEvaluator.evaluate(
                phone = true,
                health = healthy(),
                repairing = true,
            ).kind,
        )
        assertEquals(
            GuardStatusKind.CHECKING,
            GuardStatusEvaluator.evaluate(
                phone = true,
                health = null,
                checking = true,
            ).kind,
        )
        assertEquals(
            GuardStatusKind.UNKNOWN,
            GuardStatusEvaluator.evaluate(
                phone = true,
                health = null,
                checking = false,
            ).kind,
        )
    }

    @Test
    fun otherRequiredReadyGatesClosingDebugging() {
        assertTrue(
            GuardStatusEvaluator.otherRequiredReady(
                phone = true,
                health = healthy(),
                ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
                installAllowed = true,
                micGranted = true,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.otherRequiredReady(
                phone = true,
                health = healthy(),
                ownerLevel = OwnerStatus.Level.NONE,
                installAllowed = true,
                micGranted = true,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.otherRequiredReady(
                phone = true,
                health = healthy(revival = false),
                ownerLevel = OwnerStatus.Level.DEVICE_OWNER,
                installAllowed = true,
                micGranted = true,
            ),
        )
        assertTrue(
            GuardStatusEvaluator.otherRequiredReady(
                phone = false,
                health = healthy(),
            ),
        )
        assertFalse(
            GuardStatusEvaluator.otherRequiredReady(
                phone = false,
                health = healthy(guardRunning = false),
            ),
        )
    }

    @Test
    fun autoDebugClosePromptOnlyWhenEverythingElseIsReadyAndDebuggingIsOpen() {
        assertTrue(
            GuardStatusEvaluator.shouldAutoPromptDebugClose(
                otherRequiredReady = true,
                debuggingClosed = false,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.shouldAutoPromptDebugClose(
                otherRequiredReady = true,
                debuggingClosed = true,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.shouldAutoPromptDebugClose(
                otherRequiredReady = true,
                debuggingClosed = null,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.shouldAutoPromptDebugClose(
                otherRequiredReady = false,
                debuggingClosed = false,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.shouldAutoPromptDebugClose(
                otherRequiredReady = true,
                debuggingClosed = false,
                checking = true,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.shouldAutoPromptDebugClose(
                otherRequiredReady = true,
                debuggingClosed = false,
                repairing = true,
            ),
        )
        assertFalse(
            GuardStatusEvaluator.shouldAutoPromptDebugClose(
                otherRequiredReady = true,
                debuggingClosed = false,
                busy = true,
            ),
        )
    }
}
