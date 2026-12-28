package app.orchard.tv.phone.nav

import app.orchard.tv.phone.compat.PhoneOsVersion
import app.orchard.tv.phone.compat.PhoneVendor
import app.orchard.tv.phone.compat.VendorCatalog
import app.orchard.tv.phone.compat.VendorProfile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNavigationTest {
    private val catalog = VendorCatalog.loadDirectory(File("src/phone/assets/phone-vendors"))

    private fun os(
        family: String?,
        major: Int?,
        sdk: Int = 36,
        minor: Int? = 0,
    ) = PhoneOsVersion(family, major, minor, sdk, "test", PhoneOsVersion.Source.DISPLAY)

    private fun read(
        profile: VendorProfile,
        osVersion: PhoneOsVersion,
        settings: Map<String, String>,
        resources: Map<String, String> = emptyMap(),
    ): PhoneNavigationState {
        val resolved = catalog.resolve(profile, osVersion)
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for ${profile.vendor.id}")
        return readNavigationState(
            navigation,
            resolved.osVersion,
            readSetting = { namespace, key -> settings["$namespace:$key"] },
            readResource = { spec -> resources[spec] },
        )
    }

    @Test
    fun honorMapsVendorValuesThenFallsBackToGestureSetting() {
        val honor = catalog.profileFor(app.orchard.tv.phone.compat.PhoneVendor.HONOR)
        val magicOs10 = os("MagicOS", 10)
        val three = read(honor, magicOs10, mapOf("secure:navigation_mode" to "201"))
        assertEquals(NavigationMode.THREE_BUTTON, three.mode)
        assertEquals("secure navigation_mode", three.source)
        assertEquals("201", three.raw)

        val gesture = read(honor, magicOs10, mapOf("secure:navigation_mode" to "105"))
        assertEquals(NavigationMode.GESTURE, gesture.mode)

        val fallback = read(
            honor,
            magicOs10,
            mapOf("secure:navigation_mode" to "3", "secure:secure_gesture_navigation" to "0"),
        )
        assertEquals(NavigationMode.THREE_BUTTON, fallback.mode)
        assertEquals("secure secure_gesture_navigation", fallback.source)

        val unknown = read(honor, magicOs10, mapOf("secure:secure_gesture_navigation" to "9"))
        assertEquals(NavigationMode.UNKNOWN, unknown.mode)
        assertNull(unknown.threeButton)
    }

    @Test
    fun huaweiReadsSecureGestureNavigationBeforeStaleNavigationMode() {
        val huawei = catalog.profileFor(PhoneVendor.HUAWEI)
        val emui14 = os("EMUI", 14, sdk = 31)

        val gesture = read(
            huawei,
            emui14,
            mapOf(
                "secure:navigation_mode" to "201",
                "secure:secure_gesture_navigation" to "1",
            ),
        )
        assertEquals(NavigationMode.GESTURE, gesture.mode)
        assertEquals("secure secure_gesture_navigation", gesture.source)
        assertEquals("1", gesture.raw)

        val three = read(
            huawei,
            emui14,
            mapOf(
                "secure:navigation_mode" to "201",
                "secure:secure_gesture_navigation" to "0",
            ),
        )
        assertEquals(NavigationMode.THREE_BUTTON, three.mode)
        assertEquals("secure secure_gesture_navigation", three.source)

        val unknown = read(
            huawei,
            emui14,
            mapOf(
                "secure:navigation_mode" to "0",
                "secure:secure_gesture_navigation" to "9",
            ),
        )
        assertEquals(NavigationMode.UNKNOWN, unknown.mode)
        assertNull(unknown.threeButton)
    }

    @Test
    fun huaweiSwitchWritesSecureGestureNavigationAndConfirmsReadBack() {
        val emui14 = os("EMUI", 14, sdk = 31)
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.HUAWEI), emui14)
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for huawei")
        val settings = mutableMapOf(
            "secure:navigation_mode" to "201",
            "secure:secure_gesture_navigation" to "1",
        )
        val commands = ArrayList<String>()
        val result = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { namespace, key -> settings["$namespace:$key"] },
            runCommand = { command ->
                commands.add(command.cmd)
                if (command.cmd == "settings put secure secure_gesture_navigation 0") {
                    settings["secure:secure_gesture_navigation"] = "0"
                    true
                } else {
                    false
                }
            },
        )
        assertEquals(NavigationApplyStatus.SWITCHED, result.status)
        assertEquals(1, result.attempted)
        assertEquals(0, result.rejected)
        assertEquals(listOf("settings put secure secure_gesture_navigation 0"), commands)
        assertEquals(NavigationMode.GESTURE, result.before.mode)
        assertEquals(NavigationMode.THREE_BUTTON, result.after.mode)
    }

    @Test
    fun xiaomiReadsGlobalKeyBeforeAospMirror() {
        val xiaomi = catalog.profileFor(app.orchard.tv.phone.compat.PhoneVendor.XIAOMI)
        val hyper = os("HyperOS", 3)
        val gesture = read(xiaomi, hyper, mapOf("global:force_fsg_nav_bar" to "1"))
        assertEquals(NavigationMode.GESTURE, gesture.mode)
        assertEquals("global force_fsg_nav_bar", gesture.source)

        val mirror = read(xiaomi, hyper, mapOf("secure:navigation_mode" to "0"))
        assertEquals(NavigationMode.THREE_BUTTON, mirror.mode)
        assertEquals("secure navigation_mode", mirror.source)
    }

    @Test
    fun vivoLegacyKeyRulesFollowOriginOsVersionAndPresence() {
        val vivo = catalog.profileFor(app.orchard.tv.phone.compat.PhoneVendor.VIVO)
        val originOs4 = os("OriginOS", 4)
        assertEquals(
            NavigationMode.THREE_BUTTON,
            read(vivo, originOs4, mapOf("secure:navigation_gesture_on" to "0")).mode,
        )
        assertEquals(
            NavigationMode.GESTURE,
            read(vivo, originOs4, mapOf("secure:navigation_gesture_on" to "1")).mode,
        )
        // OriginOS 4 never falls through to navigation_mode when the legacy key is absent.
        val origin4Absent = read(vivo, originOs4, mapOf("secure:navigation_mode" to "0"))
        assertEquals(NavigationMode.UNKNOWN, origin4Absent.mode)

        val originOs5 = os("OriginOS", 5)
        val legacyPresent = read(
            vivo,
            originOs5,
            mapOf("secure:navigation_gesture_on" to "0", "secure:navigation_mode" to "2"),
        )
        assertEquals(NavigationMode.THREE_BUTTON, legacyPresent.mode)
        assertEquals("secure navigation_gesture_on", legacyPresent.source)
        val aosp = read(vivo, originOs5, mapOf("secure:navigation_mode" to "2"))
        assertEquals(NavigationMode.GESTURE, aosp.mode)
        assertEquals("secure navigation_mode", aosp.source)

        // Unknown ROM family still uses the legacy key when it exists, otherwise AOSP.
        val unknownLegacy = read(vivo, os(null, null), mapOf("secure:navigation_gesture_on" to "0"))
        assertEquals(NavigationMode.THREE_BUTTON, unknownLegacy.mode)
        val unknownAosp = read(vivo, os(null, null), mapOf("secure:navigation_mode" to "0"))
        assertEquals(NavigationMode.THREE_BUTTON, unknownAosp.mode)
        assertEquals("secure navigation_mode", unknownAosp.source)
    }

    @Test
    fun lenovoReadsOverlaidNavigationResourceBeforeStaleSetting() {
        val lenovo = catalog.profileFor(PhoneVendor.LENOVO)
        val zui16 = os("ZUI", 16, sdk = 34)
        val resource = mapOf("android:integer/config_navBarInteractionMode" to "2")
        val gesture = read(
            lenovo,
            zui16,
            settings = mapOf("secure:navigation_mode" to "0"),
            resources = resource,
        )
        assertEquals(NavigationMode.GESTURE, gesture.mode)
        assertEquals("android:integer/config_navBarInteractionMode", gesture.source)
        assertEquals("2", gesture.raw)

        val three = read(
            lenovo,
            zui16,
            settings = mapOf("secure:navigation_mode" to "2"),
            resources = mapOf("android:integer/config_navBarInteractionMode" to "0"),
        )
        assertEquals(NavigationMode.THREE_BUTTON, three.mode)
        assertEquals("android:integer/config_navBarInteractionMode", three.source)

        val fallback = read(lenovo, zui16, settings = mapOf("secure:navigation_mode" to "0"))
        assertEquals(NavigationMode.THREE_BUTTON, fallback.mode)
        assertEquals("secure navigation_mode", fallback.source)
    }

    @Test
    fun lenovoSwitchesNavigationOverlayAndConfirmsThroughResourceReadBack() {
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.LENOVO), os("ZUI", 16, sdk = 34))
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for lenovo")
        assertEquals(
            "cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton",
            navigation.switch.single().command().cmd,
        )
        assertTrue(navigation.switch.single().command().verify.contains("cmd overlay list"))

        val resources = mutableMapOf("android:integer/config_navBarInteractionMode" to "2")
        val commands = ArrayList<String>()
        val result = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            // A stale AOSP key must not mask the truthful overlaid resource on ZUI.
            readSetting = { _, _ -> "0" },
            readResource = { spec -> resources[spec] },
            runCommand = { command ->
                commands.add(command.cmd)
                if (command.cmd ==
                    "cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton"
                ) {
                    resources["android:integer/config_navBarInteractionMode"] = "0"
                    true
                } else {
                    false
                }
            },
        )
        assertEquals(NavigationApplyStatus.SWITCHED, result.status)
        assertEquals(1, result.attempted)
        assertEquals(0, result.rejected)
        assertEquals(NavigationMode.GESTURE, result.before.mode)
        assertEquals(NavigationMode.THREE_BUTTON, result.after.mode)
        assertEquals(
            listOf(
                "cmd overlay enable-exclusive --category " +
                    "com.android.internal.systemui.navbar.threebutton",
            ),
            commands,
        )
    }

    @Test
    fun genericNavigationIsInheritedByVendorsWithoutOwnRules() {
        val samsung = catalog.profileFor(PhoneVendor.SAMSUNG)
        assertEquals(
            NavigationMode.TWO_BUTTON,
            read(samsung, os("One UI", 6), mapOf("secure:navigation_mode" to "1")).mode,
        )
        assertEquals(
            NavigationMode.UNKNOWN,
            read(samsung, os("One UI", 6), emptyMap()).mode,
        )
    }

    @Test
    fun oppoReadsHideNavigationBarEnableInsteadOfStaleNavigationMode() {
        val oppo = catalog.profileFor(PhoneVendor.OPPO)
        val colorOs14 = os("ColorOS", 14, sdk = 34)

        // Measured on OPD2301 / ColorOS 14: gesture mode keeps navigation_mode at the stale
        // "0" written by the generic rule while hide_navigationbar_enable stays at 3.
        val gesture = read(
            oppo,
            colorOs14,
            mapOf(
                "secure:navigation_mode" to "0",
                "secure:hide_navigationbar_enable" to "3",
            ),
        )
        assertEquals(NavigationMode.GESTURE, gesture.mode)
        assertEquals("secure hide_navigationbar_enable", gesture.source)
        assertEquals("3", gesture.raw)
        assertEquals(
            NavigationMode.GESTURE,
            read(oppo, colorOs14, mapOf("secure:hide_navigationbar_enable" to "2")).mode,
        )
        assertEquals(
            NavigationMode.THREE_BUTTON,
            read(oppo, colorOs14, mapOf("secure:hide_navigationbar_enable" to "0")).mode,
        )
        assertEquals(
            NavigationMode.THREE_BUTTON,
            read(oppo, colorOs14, mapOf("secure:hide_navigationbar_enable" to "1")).mode,
        )

        val unknown = read(
            oppo,
            colorOs14,
            mapOf(
                "secure:navigation_mode" to "0",
                "secure:hide_navigationbar_enable" to "9",
            ),
        )
        assertEquals(NavigationMode.UNKNOWN, unknown.mode)
        assertNull(unknown.threeButton)
    }

    @Test
    fun oppoSwitchesByWritingHideNavigationBarEnableAndConfirmsReadBack() {
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.OPPO), os("ColorOS", 14, sdk = 34))
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for oppo")
        val settings = mutableMapOf(
            "secure:navigation_mode" to "0",
            "secure:hide_navigationbar_enable" to "3",
        )
        val commands = ArrayList<String>()
        val result = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { namespace, key -> settings["$namespace:$key"] },
            runCommand = { command ->
                commands.add(command.cmd)
                if (command.cmd == "settings put secure hide_navigationbar_enable 0") {
                    settings["secure:hide_navigationbar_enable"] = "0"
                    true
                } else {
                    false
                }
            },
        )
        assertEquals(NavigationApplyStatus.SWITCHED, result.status)
        assertEquals(NavigationMode.GESTURE, result.before.mode)
        assertEquals(NavigationMode.THREE_BUTTON, result.after.mode)
        assertEquals(listOf("settings put secure hide_navigationbar_enable 0"), commands)

        // A command that reports success without changing the live key must not count as applied.
        val unchanged = mutableMapOf(
            "secure:navigation_mode" to "0",
            "secure:hide_navigationbar_enable" to "3",
        )
        val failed = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { namespace, key -> unchanged["$namespace:$key"] },
            runCommand = { true },
        )
        assertEquals(NavigationApplyStatus.FAILED, failed.status)
        assertEquals(NavigationMode.GESTURE, failed.after.mode)
    }

    @Test
    fun applyThreeButtonTriesNextHonorAttemptUntilReadBackConfirms() {
        val resolved = catalog.resolve(catalog.profileFor(PhoneVendor.HONOR), os("MagicOS", 10))
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for honor")
        val settings = mutableMapOf("secure:navigation_mode" to "105")
        val commands = ArrayList<String>()
        val result = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { namespace, key -> settings["$namespace:$key"] },
            runCommand = { command ->
                commands.add(command.cmd)
                when {
                    command.cmd.contains("--category com.android.internal.systemui.navbar.threebutton") ->
                        false
                    command.cmd.contains("--category com.android.internal.navigation_bar_mode") -> {
                        settings["secure:navigation_mode"] = "201"
                        true
                    }
                    else -> false
                }
            },
        )
        assertEquals(NavigationApplyStatus.SWITCHED, result.status)
        assertEquals(2, result.attempted)
        assertEquals(1, result.rejected)
        assertEquals(NavigationMode.GESTURE, result.before.mode)
        assertEquals(NavigationMode.THREE_BUTTON, result.after.mode)
        assertEquals(2, commands.size)
    }

    @Test
    fun applyUsesVivoLegacyConditionOnlyWhenSettingPresent() {
        val resolved = catalog.resolve(
            catalog.profileFor(PhoneVendor.VIVO),
            os("OriginOS", 5),
        )
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for vivo")

        val absentSettings = mutableMapOf("secure:navigation_mode" to "2")
        val absentCommands = ArrayList<String>()
        val absent = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { namespace, key -> absentSettings["$namespace:$key"] },
            runCommand = { command ->
                absentCommands.add(command.cmd)
                if (command.cmd == "settings put secure navigation_mode 0") {
                    absentSettings["secure:navigation_mode"] = "0"
                    true
                } else {
                    false
                }
            },
        )
        assertEquals(NavigationApplyStatus.SWITCHED, absent.status)
        assertEquals(1, absent.attempted)
        assertEquals(0, absent.rejected)
        assertEquals(listOf("settings put secure navigation_mode 0"), absentCommands)

        val presentSettings = mutableMapOf(
            "secure:navigation_gesture_on" to "1",
            "secure:navigation_mode" to "2",
        )
        val presentCommands = ArrayList<String>()
        val present = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { namespace, key -> presentSettings["$namespace:$key"] },
            runCommand = { command ->
                presentCommands.add(command.cmd)
                if (command.cmd == "settings put secure navigation_gesture_on 0") {
                    presentSettings["secure:navigation_gesture_on"] = "0"
                    true
                } else {
                    false
                }
            },
        )
        assertEquals(NavigationApplyStatus.SWITCHED, present.status)
        assertEquals(1, present.attempted)
        assertEquals(1, presentCommands.size)
        assertEquals("settings put secure navigation_gesture_on 0", presentCommands.single())
    }

    @Test
    fun applyThreeButtonReportsFailureWithLastReadStateWhenAllCandidatesRejected() {
        val resolved = catalog.resolve(
            catalog.profileFor(PhoneVendor.XIAOMI),
            os("HyperOS", 3),
        )
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for xiaomi")
        val settings = mutableMapOf("global:force_fsg_nav_bar" to "1")
        val result = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { namespace, key -> settings["$namespace:$key"] },
            runCommand = { false },
        )
        assertEquals(NavigationApplyStatus.FAILED, result.status)
        assertEquals(1, result.attempted)
        assertEquals(1, result.rejected)
        assertEquals(NavigationMode.GESTURE, result.before.mode)
        assertEquals(NavigationMode.GESTURE, result.after.mode)
    }

    @Test
    fun applyThreeButtonIsNoOpWhenAlreadyThreeButton() {
        val resolved = catalog.resolve(
            catalog.profileFor(PhoneVendor.GENERIC),
            os(null, null),
        )
        val navigation = resolved.profile.navigation
            ?: throw AssertionError("missing navigation for generic")
        val commands = ArrayList<String>()
        val result = applyNavigationState(
            navigation = navigation,
            osVersion = resolved.osVersion,
            readSetting = { _, _ -> "0" },
            runCommand = {
                commands.add(it.cmd)
                true
            },
        )
        assertEquals(NavigationApplyStatus.ALREADY_THREE_BUTTON, result.status)
        assertEquals(0, result.attempted)
        assertEquals(0, commands.size)
    }
}
