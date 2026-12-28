package app.orchard.tv.phone.setup

import app.orchard.tv.phone.compat.PhoneVendor
import app.orchard.tv.phone.compat.VendorCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAutostartAutoConfigTest {
    private val catalog = VendorCatalog.loadDirectory(File("src/phone/assets/phone-vendors"))
    private val huawei = catalog.profileFor(PhoneVendor.HUAWEI)
    private val honor = catalog.profileFor(PhoneVendor.HONOR)

    private fun signals(
        owner: Boolean = true,
        background: Boolean = true,
        accessibility: Boolean = true,
        battery: Boolean = true,
    ) = PhoneAutostartAutoConfig.Signals(
        ownerActive = owner,
        backgroundRunAllowed = background,
        accessibilityActive = accessibility,
        batteryExempt = battery,
    )

    @Test
    fun huaweiProfileOptsIntoAutoConfiguredAutostart() {
        assertEquals(true, huawei.flags.autostartAutoConfigured)
        assertNull(honor.flags.autostartAutoConfigured)
    }

    @Test
    fun huaweiIsConfiguredOnlyWhenEveryGrantIsLive() {
        assertTrue(PhoneAutostartAutoConfig.isConfigured(huawei, signals()))
        assertFalse(PhoneAutostartAutoConfig.isConfigured(huawei, signals(owner = false)))
        assertFalse(PhoneAutostartAutoConfig.isConfigured(huawei, signals(background = false)))
        assertFalse(PhoneAutostartAutoConfig.isConfigured(huawei, signals(accessibility = false)))
        assertFalse(PhoneAutostartAutoConfig.isConfigured(huawei, signals(battery = false)))
    }

    @Test
    fun honorStaysOnManualPathUntilItsProfileIsMeasured() {
        assertFalse(PhoneAutostartAutoConfig.isConfigured(honor, signals()))
    }
}