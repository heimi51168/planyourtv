package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneOsVersionTest {
    @Test
    fun versionPropertyWinsOverDisplay() {
        val detected = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "NDL-W09 10.0.0.153(C00E135R102P2)",
            sdkInt = 36,
            versionProps = listOf("ro.build.version.magic", "msc.config.magic.version"),
            readProperty = { key ->
                when (key) {
                    "ro.build.version.magic" -> "MagicOS_10.0.0"
                    else -> "10.0"
                }
            },
        )
        assertEquals("MagicOS", detected.family)
        assertEquals(10, detected.major)
        assertEquals(0, detected.minor)
        assertEquals(36, detected.sdkInt)
        assertEquals(PhoneOsVersion.Source.SYSTEM_PROPERTY, detected.source)
        assertEquals("MagicOS_10.0.0", detected.raw)
        assertTrue(detected.isKnown)
    }

    @Test
    fun firstParseablePropertyWinsOverLaterOnes() {
        val detected = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "ColorOS 15",
            sdkInt = 35,
            versionProps = listOf("empty.prop", "numeric.prop", "second.prop"),
            readProperty = { key ->
                when (key) {
                    "empty.prop" -> ""
                    "numeric.prop" -> "10.0"
                    "second.prop" -> "MagicOS 9.1"
                    else -> null
                }
            },
        )
        assertEquals("MagicOS", detected.family)
        assertEquals(9, detected.major)
        assertEquals(1, detected.minor)
        assertEquals(PhoneOsVersion.Source.SYSTEM_PROPERTY, detected.source)
    }

    @Test
    fun displayIsUsedWhenPropertiesDoNotYieldARomVersion() {
        val detected = PhoneOsVersion.detect(
            vendorId = "xiaomi",
            display = "Xiaomi HyperOS 2.0.5.0.VNCCNXM",
            sdkInt = 35,
            versionProps = listOf("empty.prop"),
            readProperty = { null },
        )
        assertEquals("HyperOS", detected.family)
        assertEquals(2, detected.major)
        assertEquals(0, detected.minor)
        assertEquals(35, detected.sdkInt)
        assertEquals(PhoneOsVersion.Source.DISPLAY, detected.source)
    }

    @Test
    fun lenovoDisplayYieldsZui16() {
        val detected = PhoneOsVersion.detect(
            vendorId = "lenovo",
            display = "TB350FU_CN_OPEN_USER_V1_U_ZUI_16.0.702_ST_241207",
            sdkInt = 34,
            readProperty = { null },
        )
        assertEquals("ZUI", detected.family)
        assertEquals(16, detected.major)
        assertEquals(0, detected.minor)
        assertEquals(34, detected.sdkInt)
        assertEquals(PhoneOsVersion.Source.DISPLAY, detected.source)
        assertTrue(detected.isKnown)
    }

    @Test
    fun sdkMapIsOnlyUsedWhenRomVersionCannotBeRead() {
        val map = mapOf(36 to VendorVersionSpec("MagicOS", 10))
        val mapped = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "NDL-W09 10.0.0.153",
            sdkInt = 36,
            versionProps = listOf("prop"),
            sdkVersions = map,
            readProperty = { null },
        )
        assertEquals("MagicOS", mapped.family)
        assertEquals(10, mapped.major)
        assertEquals(PhoneOsVersion.Source.SDK_MAP, mapped.source)
        assertEquals(36, mapped.sdkInt)

        val displayWins = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "MagicOS 9.0",
            sdkInt = 36,
            versionProps = listOf("prop"),
            sdkVersions = map,
            readProperty = { null },
        )
        assertEquals("MagicOS", displayWins.family)
        assertEquals(9, displayWins.major)
        assertEquals(PhoneOsVersion.Source.DISPLAY, displayWins.source)

        val propertyWins = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "NDL-W09 10.0.0.153",
            sdkInt = 36,
            versionProps = listOf("prop"),
            sdkVersions = map,
            readProperty = { "MagicOS 8.0" },
        )
        assertEquals(8, propertyWins.major)
        assertEquals(PhoneOsVersion.Source.SYSTEM_PROPERTY, propertyWins.source)
    }

    @Test
    fun unknownSdkDoesNotGuessAnUnmappedVersion() {
        val detected = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "NDL-W09 10.0.0.153",
            sdkInt = 34,
            versionProps = listOf("prop"),
            sdkVersions = mapOf(36 to VendorVersionSpec("MagicOS", 10)),
            readProperty = { null },
        )
        assertFalse(detected.isKnown)
        assertNull(detected.family)
        assertNull(detected.major)
        assertEquals(PhoneOsVersion.Source.UNKNOWN, detected.source)
    }

    @Test
    fun familyWithoutMajorStaysUnknownForProfileSelection() {
        val detected = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "MagicOS",
            sdkInt = 36,
            readProperty = { null },
        )
        assertEquals("MagicOS", detected.family)
        assertNull(detected.major)
        assertFalse(detected.isKnown)
        assertEquals(PhoneOsVersion.Source.DISPLAY, detected.source)
    }
}