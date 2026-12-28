package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class VendorRecentTaskFlagTest {
    private fun catalog(): VendorCatalog =
        VendorCatalog.loadDirectory(File("src/phone/assets/phone-vendors"))

    private fun os(family: String, major: Int) =
        PhoneOsVersion(family, major, 0, 36, "test", PhoneOsVersion.Source.DISPLAY)

    @Test
    fun shippedHonorMagicOs10MarksTheTrimWorkaround() {
        val catalog = catalog()
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val magic10 = catalog.resolve(honor, os("MagicOS", 10))
        assertEquals(ProfileMatch.EXACT, magic10.match)
        assertEquals(true, magic10.profile.flags.recentTasksTrimExcluded)
    }

    @Test
    fun magicOs8DoesNotBorrowTheMagicOs10Workaround() {
        val catalog = catalog()
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        // CLK-AN00 (MagicOS 8.0.0): an explicit version file keeps the nearest-version rule
        // from borrowing the MagicOS 10 trim workaround.
        val magic8 = catalog.resolve(honor, os("MagicOS", 8))
        assertEquals(ProfileMatch.EXACT, magic8.match)
        assertEquals(false, magic8.profile.flags.recentTasksTrimExcluded)
    }

    @Test
    fun otherVersionsAndVendorsDoNotGetTheWorkaround() {
        val catalog = catalog()
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        // No MagicOS 9 file: nearest tie prefers the lower version, which is the false one.
        val magic9 = catalog.resolve(honor, os("MagicOS", 9))
        assertEquals(ProfileMatch.NEAREST, magic9.match)
        assertEquals(false, magic9.profile.flags.recentTasksTrimExcluded)
        val vivo = catalog.profileFor(PhoneVendor.VIVO)
        assertNull(catalog.resolve(vivo, os("OriginOS", 5)).profile.flags.recentTasksTrimExcluded)
    }

    @Test
    fun versionFileOverridesOnlyTheFlagFromTheBrandBase() {
        val catalog = catalog()
        val base = catalog.profileFor(PhoneVendor.HONOR)
        val resolved = catalog.resolve(base, os("MagicOS", 10)).profile
        assertEquals(base.hooksClass, resolved.hooksClass)
        assertEquals(base.navigation, resolved.navigation)
        assertEquals(base.packageRoles, resolved.packageRoles)
    }
}