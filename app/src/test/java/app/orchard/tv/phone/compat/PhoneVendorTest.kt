package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneVendorTest {
    @Test
    fun idsRoundTrip() {
        PhoneVendor.entries.forEach { vendor ->
            assertEquals(vendor, PhoneVendor.fromId(vendor.id))
        }
    }

    @Test
    fun idsAreUnique() {
        val ids = PhoneVendor.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun unknownIdIsNotGuessed() {
        assertNull(PhoneVendor.fromId("oneplus"))
        assertNull(PhoneVendor.fromId(""))
    }
}