package app.orchard.tv.phone.guard

import app.orchard.tv.owner.OwnerStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDebuggingPromptTest {
    private fun show(
        level: OwnerStatus.Level,
        closed: Boolean? = false,
        alreadyShown: Boolean = false,
        otherRequiredReady: Boolean = true,
    ): Boolean = PhoneDebuggingPrompt.shouldShow(level, closed, alreadyShown, otherRequiredReady)

    @Test
    fun onlyDeviceOwnerWithOpenDebuggingGetsThePrompt() {
        assertTrue(show(OwnerStatus.Level.DEVICE_OWNER))
        assertFalse(show(OwnerStatus.Level.PROFILE_OWNER))
        assertFalse(show(OwnerStatus.Level.ADMIN))
        assertFalse(show(OwnerStatus.Level.NONE))
    }

    @Test
    fun closedOrUnknownDebuggingDoesNotPrompt() {
        assertFalse(show(OwnerStatus.Level.DEVICE_OWNER, closed = true))
        assertFalse(show(OwnerStatus.Level.DEVICE_OWNER, closed = null))
    }

    @Test
    fun promptOnlyOncePerDeviceOwnerGrant() {
        assertFalse(show(OwnerStatus.Level.DEVICE_OWNER, alreadyShown = true))
    }

    @Test
    fun promptWaitsUntilOtherRequiredItemsAreReady() {
        assertFalse(show(OwnerStatus.Level.DEVICE_OWNER, otherRequiredReady = false))
    }
}
