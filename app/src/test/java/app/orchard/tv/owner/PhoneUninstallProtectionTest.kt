package app.orchard.tv.owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUninstallProtectionTest {
    private fun snapshot(level: OwnerStatus.Level) = OwnerStatus.Snapshot(
        level = level,
        ownAccountCount = 0,
        accountsReadable = true,
        otherAccounts = emptyList(),
        otherAccountsReadable = true,
        canEnumerateAllAccounts = true,
        otherAdmins = emptyList(),
        uninstallBlocked = false,
        homeDefault = false,
        revivalSuspended = false,
        safeBootBlocked = null,
    )

    @Test
    fun onlyDeviceOwnerIsEnabled() {
        assertTrue(PhoneUninstallProtection.isEnabled(OwnerStatus.Level.DEVICE_OWNER))
        assertFalse(PhoneUninstallProtection.isEnabled(OwnerStatus.Level.PROFILE_OWNER))
        assertFalse(PhoneUninstallProtection.isEnabled(OwnerStatus.Level.ADMIN))
        assertFalse(PhoneUninstallProtection.isEnabled(OwnerStatus.Level.NONE))
    }

    @Test
    fun profileOwnerAndAdminAreReportedAsDisabled() {
        assertEquals(
            PhoneUninstallProtection.State.DISABLED,
            PhoneUninstallProtection.state(snapshot(OwnerStatus.Level.PROFILE_OWNER), checking = false),
        )
        assertEquals(
            PhoneUninstallProtection.State.DISABLED,
            PhoneUninstallProtection.state(snapshot(OwnerStatus.Level.ADMIN), checking = false),
        )
        assertEquals(
            PhoneUninstallProtection.State.ENABLED,
            PhoneUninstallProtection.state(snapshot(OwnerStatus.Level.DEVICE_OWNER), checking = false),
        )
    }

    @Test
    fun missingSnapshotIsCheckingOrReadFailed() {
        assertEquals(
            PhoneUninstallProtection.State.CHECKING,
            PhoneUninstallProtection.state(null, checking = true),
        )
        assertEquals(
            PhoneUninstallProtection.State.READ_FAILED,
            PhoneUninstallProtection.state(null, checking = false),
        )
    }
}
