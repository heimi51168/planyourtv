package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorVersionTest {
    @Test
    fun parsesKnownRomFamilies() {
        assertEquals("HyperOS", VendorVersion.parse("Xiaomi HyperOS 2.0.5.0.VNCCNXM").family)
        assertEquals(2, VendorVersion.parse("Xiaomi HyperOS 2.0.5.0.VNCCNXM").major)
        assertEquals("MIUI", VendorVersion.parse("MIUI 14.0.8").family)
        assertEquals(14, VendorVersion.parse("MIUI 14.0.8").major)
        assertEquals("ColorOS", VendorVersion.parse("ColorOS15.0.2").family)
        assertEquals(15, VendorVersion.parse("ColorOS15.0.2").major)
        assertEquals("One UI", VendorVersion.parse("One UI 6.1").family)
        assertEquals(6, VendorVersion.parse("One UI 6.1").major)
        assertEquals("Funtouch", VendorVersion.parse("Funtouch OS 14").family)
        assertEquals("MagicOS", VendorVersion.parse("MagicOS 9.0").family)
    }

    @Test
    fun parsesMinorAndUnderscoreSeparatedVersion() {
        val magic = VendorVersion.parse("MagicOS_10.0.0")
        assertEquals("MagicOS", magic.family)
        assertEquals(10, magic.major)
        assertEquals(0, magic.minor)
        val hyper = VendorVersion.parse("HyperOS 2.0.5.0.VNCCNXM")
        assertEquals(2, hyper.major)
        assertEquals(0, hyper.minor)
    }

    @Test
    fun parsesFamilyAfterUnderscoreSeparator() {
        // Lenovo ZUI embeds the family after an underscore inside the build id; the boundary
        // before the family treats '_' as a separator, not part of an identifier.
        val zui = VendorVersion.parse("TB350FU_CN_OPEN_USER_V1_U_ZUI_16.0.702_ST_241207")
        assertEquals("ZUI", zui.family)
        assertEquals(16, zui.major)
        assertEquals(0, zui.minor)
        // Existing OEM strings keep their parse results.
        assertEquals("HyperOS", VendorVersion.parse("Xiaomi HyperOS 2.0.5.0.VNCCNXM").family)
        assertEquals(2, VendorVersion.parse("Xiaomi HyperOS 2.0.5.0.VNCCNXM").major)
        assertEquals("MIUI", VendorVersion.parse("MIUI 14.0.8").family)
        assertEquals(14, VendorVersion.parse("MIUI 14.0.8").major)
    }

    @Test
    fun unrecognisedBuildIsUnknownButKeepsRawText() {
        val version = VendorVersion.parse("Kernel 5.10.101")
        assertNull(version.family)
        assertNull(version.major)
        assertFalse(version.isKnown)
        assertEquals("Kernel 5.10.101", version.raw)
    }

    @Test
    fun missingBuildIsTheSharedUnknownValue() {
        assertEquals(VendorVersion.UNKNOWN, VendorVersion.parse(null))
        assertEquals(VendorVersion.UNKNOWN, VendorVersion.parse("   "))
        assertEquals("", VendorVersion.UNKNOWN.raw)
    }

    @Test
    fun knownFamilyWithoutNumberIsStillKnown() {
        val version = VendorVersion.parse("HyperOS")
        assertTrue(version.isKnown)
        assertNull(version.major)
    }
}