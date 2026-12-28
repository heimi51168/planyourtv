package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneVendorTest {
    @Test
    fun idsRoundTrip() {
        PhoneVendor.BUILT_IN.forEach { vendor ->
            assertEquals(vendor, PhoneVendor.fromId(vendor.id))
        }
    }

    @Test
    fun idsAreUnique() {
        val ids = PhoneVendor.BUILT_IN.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun validNewVendorSlugIsAcceptedForDataOnlyContributions() {
        assertEquals(PhoneVendor("oneplus"), PhoneVendor.fromId("OnePlus"))
        assertEquals(PhoneVendor("realme"), PhoneVendor.fromId(" realme "))
    }

    @Test
    fun invalidIdIsRejectedWithoutGuessing() {
        assertNull(PhoneVendor.fromId(""))
        assertNull(PhoneVendor.fromId("   "))
        assertNull(PhoneVendor.fromId("bad id"))
        assertNull(PhoneVendor.fromId("oneplus!"))
        assertNull(PhoneVendor.fromId("../honor"))
    }
}