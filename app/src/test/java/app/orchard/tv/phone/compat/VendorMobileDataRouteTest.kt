package app.orchard.tv.phone.compat

import app.orchard.tv.system.PhoneNetworkControls
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorMobileDataRouteTest {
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

    private fun actions(profile: VendorProfile, osVersion: PhoneOsVersion): List<String> =
        PhoneNetworkControls.mobileDataCandidates(profile, osVersion)

    @Test
    fun genericCandidatesKeepWirelessFirst() {
        assertEquals(
            listOf(
                "android.settings.WIRELESS_SETTINGS",
                "android.settings.NETWORK_OPERATOR_SETTINGS",
            ),
            actions(catalog.generic, PhoneOsVersion.UNKNOWN),
        )
    }

    @Test
    fun xiaomiBasePrefersNetworkOperatorSettings() {
        // Redmi Pad 23078RKD5C (21): WIRELESS_SETTINGS opens 更多连接
        // (Settings$WirelessSettingsActivity), while NETWORK_OPERATOR_SETTINGS opens the
        // 移动网络 page (Settings$MobileNetworkActivity -> com.android.phone MobileNetworkSettings).
        val resolved = catalog.resolve(
            catalog.profileFor(PhoneVendor.XIAOMI),
            os("HyperOS", 3),
        )
        assertEquals(
            listOf(
                "android.settings.NETWORK_OPERATOR_SETTINGS",
                "android.settings.WIRELESS_SETTINGS",
            ),
            actions(resolved.profile, resolved.osVersion),
        )
        assertTrue(
            resolved.profile.routeManuals.getValue(RouteKey.MOBILE_DATA).isNotEmpty(),
        )
        assertTrue(
            resolved.profile.routeVerifiedOn.getValue(RouteKey.MOBILE_DATA)
                .any { it.contains("23078RKD5C") },
        )
    }

    @Test
    fun huaweiBasePrefersNetworkOperatorSettingsOverWirelessSettings() {
        // ELS-AN00 (52): WIRELESS_SETTINGS actually opens HWSettings home, while
        // NETWORK_OPERATOR_SETTINGS opens the mobile-network page with 移动数据. The OS string
        // does not parse to a version family, so the brand base profile itself must carry it.
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.HUAWEI), PhoneOsVersion.UNKNOWN)
        assertEquals(ProfileMatch.UNKNOWN_VERSION, resolved.match)
        assertEquals(
            listOf(
                "android.settings.NETWORK_OPERATOR_SETTINGS",
                "android.settings.WIRELESS_SETTINGS",
            ),
            actions(resolved.profile, resolved.osVersion),
        )
        assertTrue(
            resolved.profile.routeManuals.getValue(RouteKey.MOBILE_DATA).isNotEmpty(),
        )
        assertTrue(
            resolved.profile.routeVerifiedOn.getValue(RouteKey.MOBILE_DATA)
                .any { it.contains("ELS-AN00") },
        )
    }

    @Test
    fun honorMagicOs8PrefersNetworkOperatorSettings() {
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.HONOR), os("MagicOS", 8))
        assertEquals(ProfileMatch.EXACT, resolved.match)
        assertEquals(
            listOf(
                "android.settings.NETWORK_OPERATOR_SETTINGS",
                "android.settings.WIRELESS_SETTINGS",
            ),
            actions(resolved.profile, resolved.osVersion),
        )
        assertTrue(
            resolved.profile.routeManuals.getValue(RouteKey.MOBILE_DATA).isNotEmpty(),
        )
        assertTrue(
            resolved.profile.routeVerifiedOn.getValue(RouteKey.MOBILE_DATA)
                .any { it.contains("CLK-AN00") },
        )
    }

    @Test
    fun honorMagicOs10KeepsGenericOrder() {
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.HONOR), os("MagicOS", 10))
        assertEquals(ProfileMatch.EXACT, resolved.match)
        assertEquals(
            listOf(
                "android.settings.WIRELESS_SETTINGS",
                "android.settings.NETWORK_OPERATOR_SETTINGS",
            ),
            actions(resolved.profile, resolved.osVersion),
        )
    }
}
