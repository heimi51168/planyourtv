package app.orchard.tv.phone.compat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VendorSettingsLaunchFlagTest {
    private val catalog: VendorCatalog =
        VendorCatalog.loadDirectory(File("src/phone/assets/phone-vendors"))

    @Test
    fun shippedXiaomiMarksSettingsActionsOpenInMultiPane() {
        assertEquals(
            true,
            catalog.profileFor(PhoneVendor.XIAOMI).flags.settingsActionsOpenInMultiPane,
        )
        assertNull(catalog.profileFor(PhoneVendor.HONOR).flags.settingsActionsOpenInMultiPane)
        assertNull(catalog.profileFor(PhoneVendor.GENERIC).flags.settingsActionsOpenInMultiPane)
    }

    @Test
    fun shippedLenovoZui16MarksSettingsActionsOpenInMultiPane() {
        val lenovo = catalog.profileFor(PhoneVendor.LENOVO)
        // Only the ZUI 16 version profile carries the flag; the base profile does not.
        assertNull(lenovo.flags.settingsActionsOpenInMultiPane)
        val zui16 = PhoneOsVersion(
            family = "ZUI",
            major = 16,
            minor = 0,
            sdkInt = 34,
            raw = "TB350FU_CN_OPEN_USER_V1_U_ZUI_16.0.702_ST_241207",
            source = PhoneOsVersion.Source.DISPLAY,
        )
        val resolved = catalog.resolve(lenovo, zui16)
        assertEquals(ProfileMatch.EXACT, resolved.match)
        assertEquals(true, resolved.profile.flags.settingsActionsOpenInMultiPane)
        val unknown = catalog.resolve(lenovo, PhoneOsVersion.UNKNOWN)
        assertNull(unknown.profile.flags.settingsActionsOpenInMultiPane)
    }
}
