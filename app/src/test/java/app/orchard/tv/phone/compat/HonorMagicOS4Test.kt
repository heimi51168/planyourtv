package app.orchard.tv.phone.compat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HonorMagicOS4Test {
    private val catalog = VendorCatalog.loadDirectory(File("src/phone/assets/phone-vendors"))

    private fun os(family: String, major: Int): PhoneOsVersion = PhoneOsVersion(
        family = family,
        major = major,
        minor = 0,
        sdkInt = 29,
        raw = "${family}_${major}.0.0",
        source = PhoneOsVersion.Source.SYSTEM_PROPERTY,
    )

    @Test
    fun magicOs4IsIdentifiedFromTheHonorSdkMapWhenThePropertyHasNoFamily() {
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val detected = PhoneOsVersion.detect(
            vendorId = "honor",
            display = "AGM3-W09HN 4.0.0.250(C00E210R6P3)",
            sdkInt = 29,
            versionProps = honor.versionProps,
            sdkVersions = honor.sdkVersions,
            readProperty = { key -> if (key == "ro.build.version.magic") "4.0" else null },
        )
        assertEquals("MagicOS", detected.family)
        assertEquals(4, detected.major)
        assertEquals(PhoneOsVersion.Source.SDK_MAP, detected.source)
        val resolved = catalog.resolve(honor, detected)
        assertEquals(ProfileMatch.EXACT, resolved.match)
        assertEquals(4, resolved.selectedVersion!!.major)
    }

    @Test
    fun shippedMagicOs4UsesTheBrandBaseHook() {
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val resolved = catalog.resolve(honor, os("MagicOS", 4))
        assertEquals(ProfileMatch.EXACT, resolved.match)
        assertEquals(
            "app.orchard.tv.phone.vendor.honor.HonorVendorHooks",
            resolved.profile.hooksClass,
        )
        assertTrue(
            VendorCompat.instantiate(resolved.profile.hooksClass!!) is
                app.orchard.tv.phone.vendor.honor.HonorVendorHooks,
        )
    }

    @Test
    fun magicOs4VoiceAssistantDisablesTheHuaweiEraPackage() {
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val cap = catalog.resolve(honor, os("MagicOS", 4))
            .profile.capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(CapabilityRequirement.YES, cap.required)
        assertEquals("pm list packages -d", cap.state.shell)
        assertEquals("package:com.huawei.vassistant", cap.state.expect)
        val shell = cap.provision.first { it.shell.isNotEmpty() }.shell.single()
        assertEquals("pm disable-user --user 0 com.huawei.vassistant", shell.cmd)
        assertTrue(shell.verify.contains("com\\.huawei\\.vassistant"))
        // MagicOS 8 keeps the MagicVoice package from the brand base.
        val magic8 = catalog.resolve(honor, os("MagicOS", 8))
            .profile.capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(
            "pm disable-user --user 0 com.hihonor.magicvoice",
            magic8.provision.first { it.shell.isNotEmpty() }.shell.single().cmd,
        )
    }

    @Test
    fun magicOs4UserAccountsRouteOpensSettingsWithManualStep() {
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val resolved = catalog.resolve(honor, os("MagicOS", 4))
        val routes = resolved.profile.routes.getValue(RouteKey.USER_ACCOUNTS)
        assertEquals(1, routes.size)
        assertEquals("android.settings.SETTINGS", routes.single().action)
        assertEquals(
            listOf("设置 → 账户"),
            resolved.profile.routeManuals.getValue(RouteKey.USER_ACCOUNTS).map { it.text },
        )
    }

    @Test
    fun magicOs4ClearsTheHuaweiStyleBrightnessCompanionKey() {
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val brightness = catalog.resolve(honor, os("MagicOS", 4)).profile.brightness!!
        assertEquals("hw_screen_brightness_mode_value", brightness.manualModeKey)
        assertEquals(BrightnessManualModeAction.DELETE, brightness.manualModeAction)
        // MagicOS 8 keeps its own measured key; MagicOS 10 has the same key, measured on NDL-W09.
        assertEquals(
            "screen_brightness_mode_value",
            catalog.resolve(honor, os("MagicOS", 8)).profile.brightness!!.manualModeKey,
        )
        val magic10 = catalog.resolve(honor, os("MagicOS", 10)).profile.brightness!!
        assertEquals("screen_brightness_mode_value", magic10.manualModeKey)
        assertEquals(BrightnessManualModeAction.WRITE_ZERO, magic10.manualModeAction)
    }

    @Test
    fun magicOs4NavBarGeometryNoLongerNeedsAVersionHook() {
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val resolved = catalog.resolve(honor, os("MagicOS", 4))
        assertEquals(
            "app.orchard.tv.phone.vendor.honor.HonorVendorHooks",
            resolved.profile.hooksClass,
        )
    }
}
