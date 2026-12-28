package app.orchard.tv.phone.compat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorBrightnessCatalogTest {
    private val catalog: VendorCatalog =
        VendorCatalog.loadDirectory(File("src/phone/assets/phone-vendors"))

    private fun os(family: String, major: Int): PhoneOsVersion = PhoneOsVersion(
        family = family,
        major = major,
        minor = 0,
        sdkInt = 34,
        raw = "${family}_${major}.0.0",
        source = PhoneOsVersion.Source.SYSTEM_PROPERTY,
    )

    private val powerSave =
        """"powerSave":{"support":"unsupported","packages":[],"verifiedOn":[],"reason":"not measured"}"""
    private val generic =
        """{"schemaVersion":3,"id":"generic","match":{"manufacturer":[],"brand":[]},"backgroundPopup":{"required":"no"},$powerSave}"""

    private fun catalogWith(extra: String): VendorCatalog = VendorCatalog.parseDirectory(
        mapOf(
            "generic.json" to generic,
            "honor/vendor.json" to """
                {"schemaVersion":3,"id":"honor",
                 "match":{"manufacturer":["honor"],"brand":["honor"]},
                 "backgroundPopup":{"required":"no"},$powerSave,$extra}
            """.trimIndent(),
        ),
    )

    @Test
    fun shippedHonorMagicOs8ClearsAndMagicOs10WritesTheCompanionPreferenceToZero() {
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.HONOR), os("MagicOS", 8))
        assertEquals(ProfileMatch.EXACT, resolved.match)
        val brightness = resolved.profile.brightness!!
        assertEquals("screen_brightness_mode_value", brightness.manualModeKey)
        assertEquals(BrightnessManualModeAction.DELETE, brightness.manualModeAction)
        assertTrue(brightness.verifiedOn.any { it.contains("CLK-AN00") })
        // MagicOS 10 carries the same companion key, measured on NDL-W09 (2026-12-26).
        val magicOs10 = catalog.resolve(catalog.profileFor(PhoneVendor.HONOR), os("MagicOS", 10))
        assertEquals(ProfileMatch.EXACT, magicOs10.match)
        val brightness10 = magicOs10.profile.brightness!!
        assertEquals("screen_brightness_mode_value", brightness10.manualModeKey)
        assertEquals(BrightnessManualModeAction.WRITE_ZERO, brightness10.manualModeAction)
        assertTrue(brightness10.verifiedOn.any { it.contains("NDL-W09") })
        assertNull(catalog.generic.brightness)
    }

    @Test
    fun shippedHuaweiClearsTheCompanionPreference() {
        val resolved = catalog.resolve(
            catalog.profileFor(PhoneVendor.HUAWEI),
            PhoneOsVersion.UNKNOWN,
        )
        val brightness = resolved.profile.brightness!!
        assertEquals("hw_screen_brightness_mode_value", brightness.manualModeKey)
        assertEquals(BrightnessManualModeAction.DELETE, brightness.manualModeAction)
        assertTrue(brightness.verifiedOn.any { it.contains("ELS-AN00") })
        assertNull(catalog.profileFor(PhoneVendor.XIAOMI).brightness)
        assertNull(catalog.profileFor(PhoneVendor.VIVO).brightness)
        assertNull(catalog.profileFor(PhoneVendor.OPPO).brightness)
    }

    @Test
    fun brightnessNeedsASystemKeyAnActionAndMeasuredEvidence() {
        val valid = """
            "brightness":{"manualModeSetting":"system:screen_brightness_mode_value",
              "manualModeAction":"write-zero","verifiedOn":["CLK-AN00"]}
        """.trimIndent()
        assertEquals(
            BrightnessManualModeAction.WRITE_ZERO,
            catalogWith(valid).profileFor(PhoneVendor.HONOR).brightness!!.manualModeAction,
        )

        val secure = """
            "brightness":{"manualModeSetting":"secure:screen_brightness_mode_value",
              "manualModeAction":"write-zero","verifiedOn":["CLK-AN00"]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { catalogWith(secure) }

        val noEvidence = """
            "brightness":{"manualModeSetting":"system:screen_brightness_mode_value",
              "manualModeAction":"write-zero","verifiedOn":[]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { catalogWith(noEvidence) }

        val missingAction = """
            "brightness":{"manualModeSetting":"system:screen_brightness_mode_value",
              "verifiedOn":["CLK-AN00"]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { catalogWith(missingAction) }

        val badAction = """
            "brightness":{"manualModeSetting":"system:screen_brightness_mode_value",
              "manualModeAction":"write-1","verifiedOn":["CLK-AN00"]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { catalogWith(badAction) }

        val unknown = """
            "brightness":{"manualModeSetting":"system:a","manualModeAction":"delete",
              "verifiedOn":["x"],"extra":1}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { catalogWith(unknown) }
    }

    @Test
    fun versionProfileOverridesBrightness() {
        val catalog = VendorCatalog.parseDirectory(
            mapOf(
                "generic.json" to generic,
                "honor/vendor.json" to """
                    {"schemaVersion":3,"id":"honor",
                     "match":{"manufacturer":["honor"],"brand":["honor"]},
                     "backgroundPopup":{"required":"no"},$powerSave}
                """.trimIndent(),
                "honor/versions/magicos-8.json" to """
                    {"schemaVersion":3,"os":{"family":"MagicOS","major":8},
                     "brightness":{"manualModeSetting":"system:screen_brightness_mode_value",
                       "manualModeAction":"delete","verifiedOn":["CLK-AN00"]}}
                """.trimIndent(),
            ),
        )
        val base = catalog.profileFor(PhoneVendor.HONOR)
        assertNull(base.brightness)
        val resolved = catalog.resolve(base, os("MagicOS", 8))
        assertEquals("screen_brightness_mode_value", resolved.profile.brightness!!.manualModeKey)
        assertEquals(BrightnessManualModeAction.DELETE, resolved.profile.brightness!!.manualModeAction)
    }
}
