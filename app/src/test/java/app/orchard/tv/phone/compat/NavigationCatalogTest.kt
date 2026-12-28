package app.orchard.tv.phone.compat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationCatalogTest {
    private val powerSave = """
        "powerSave":{"support":"unsupported","packages":[],"verifiedOn":[],"reason":"not measured"}
    """.trimIndent()
    private val popupNo = """"backgroundPopup":{"required":"no"}"""
    private val genericNavigation = """
        "navigation":{
          "reads":[{"setting":"secure:navigation_mode","values":{"0":"threeButton","1":"twoButton","2":"gesture"}}],
          "switch":[{"setting":"secure:navigation_mode","value":"0"}],
          "route":{"candidates":[{"action":"android.settings.SETTINGS"}]},
          "manual":["generic manual"]
        }
    """.trimIndent()

    private fun catalog(): VendorCatalog = VendorCatalog.loadDirectory(File("src/phone/assets/phone-vendors"))

    @Test
    fun shippedCatalogCarriesNavigationDataAndCapability() {
        val catalog = catalog()
        val generic = catalog.generic
        assertNotNull(generic.navigation)
        val genericNav = generic.navigation!!
        assertEquals("secure:navigation_mode", "${genericNav.reads.single().namespace}:${genericNav.reads.single().key}")
        assertEquals("android.settings.SETTINGS", genericNav.route.single().action)
        val genericCap = generic.capabilities.getValue(CapabilityId.NAVIGATION_MODE)
        assertEquals(CapabilityRequirement.YES, genericCap.required)
        assertEquals(CapabilityProbeKind.NAVIGATION, genericCap.state.kind)

        val honor = catalog.profileFor(PhoneVendor.HONOR)
        val honorNav = honor.navigation!!
        assertEquals(2, honorNav.reads.size)
        assertTrue(honorNav.switch.first().command().cmd.contains("cmd overlay enable-exclusive"))
        assertEquals("android.settings.APP_SEARCH_SETTINGS", honorNav.route.first().action)
        assertEquals(2, honorNav.route.size)

        // Huawei's settings search activity opens an empty page for the query extra; its manual
        // route must be the settings home instead, as measured on BTK-W00 / EMUI 14.2 (device 4).
        val huaweiNav = catalog.profileFor(PhoneVendor.HUAWEI).navigation!!
        assertEquals(listOf("android.settings.SETTINGS"), huaweiNav.route.map { it.action })
        assertEquals(
            CapabilityProbeKind.NAVIGATION,
            honor.capabilities.getValue(CapabilityId.NAVIGATION_MODE).state.kind,
        )

        val lenovo = catalog.profileFor(PhoneVendor.LENOVO)
        val lenovoNav = lenovo.navigation!!
        assertEquals(
            "android:integer/config_navBarInteractionMode",
            lenovoNav.reads.first().resource,
        )
        assertEquals("", "${lenovoNav.reads.first().namespace}${lenovoNav.reads.first().key}")
        assertEquals(
            "secure:navigation_mode",
            "${lenovoNav.reads[1].namespace}:${lenovoNav.reads[1].key}",
        )
        assertEquals(
            "cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton",
            lenovoNav.switch.single().command().cmd,
        )
        // ZUI ignores the AOSP key; the override replaces reads/switch and keeps the generic
        // settings route and manual step.
        assertEquals("android.settings.SETTINGS", lenovoNav.route.single().action)
        assertEquals(genericNav.manual, lenovoNav.manual)

        val vivo = catalog.profileFor(PhoneVendor.VIVO)
        val vivoNav = vivo.navigation!!
        assertEquals(3, vivoNav.reads.size)
        assertEquals("secure:navigation_gesture_on", vivoNav.switch.first().ifSettingPresent)
        assertEquals(3, vivoNav.switch.size)
        assertEquals("OriginOS", vivoNav.switch[1].os?.families?.single())

        // ColorOS ignores writes to navigation_mode; hide_navigationbar_enable is the live key,
        // while the settings route stays inherited from generic.
        val oppoNav = catalog.profileFor(PhoneVendor.OPPO).navigation!!
        assertEquals(
            "secure:hide_navigationbar_enable",
            "${oppoNav.reads.first().namespace}:${oppoNav.reads.first().key}",
        )
        assertTrue(oppoNav.reads.first().stopOnUnknown)
        assertEquals(
            "secure:navigation_mode",
            "${oppoNav.reads[1].namespace}:${oppoNav.reads[1].key}",
        )
        assertEquals(
            "settings put secure hide_navigationbar_enable 0",
            oppoNav.switch.single().command().cmd,
        )
        assertEquals("android.settings.SETTINGS", oppoNav.route.single().action)
        assertTrue(oppoNav.manual.any { it.text.contains("系统导航方式") })
    }

    @Test
    fun versionNavigationOverrideReplacesReadsAndSwitch() {
        val catalog = VendorCatalog.parseDirectory(
            mapOf(
                "generic.json" to """
                    {"schemaVersion":3,"id":"generic","match":{"manufacturer":[],"brand":[]},
                     $popupNo,$powerSave,$genericNavigation}
                """.trimIndent(),
                "honor/vendor.json" to """
                    {"schemaVersion":3,"id":"honor","match":{"manufacturer":["honor"],"brand":["honor"]},
                     $popupNo,$powerSave}
                """.trimIndent(),
                "honor/versions/magicos-10.json" to """
                    {"schemaVersion":3,"os":{"family":"MagicOS","major":10},
                     "navigation":{
                       "reads":[{"setting":"secure:new_mode","values":{"7":"threeButton"}}],
                       "switch":[{"setting":"secure:new_mode","value":"7"}]
                     }}
                """.trimIndent(),
            ),
        )
        val base = catalog.profileFor(PhoneVendor.HONOR)
        assertEquals("secure:navigation_mode", "${base.navigation!!.reads.single().namespace}:${base.navigation!!.reads.single().key}")
        val os = PhoneOsVersion("MagicOS", 10, 0, 36, "x", PhoneOsVersion.Source.DISPLAY)
        val resolved = catalog.resolve(base, os)
        val nav = resolved.profile.navigation!!
        assertEquals("secure:new_mode", "${nav.reads.single().namespace}:${nav.reads.single().key}")
        assertEquals("7", nav.switch.single().settingValue)
        // Route/manual not overridden by the version file inherit the generic defaults.
        assertEquals("android.settings.SETTINGS", nav.route.single().action)
        val cap = resolved.profile.capabilities.getValue(CapabilityId.NAVIGATION_MODE)
        assertTrue(cap.provision.any { step -> step.shell.any { it.cmd.contains("secure new_mode 7") } })
    }

    @Test
    fun invalidNavigationShapesAreRejected() {
        fun bad(navigation: String): Map<String, String> = mapOf(
            "generic.json" to """
                {"schemaVersion":3,"id":"generic","match":{"manufacturer":[],"brand":[]},
                 $popupNo,$powerSave,"navigation":$navigation}
            """.trimIndent(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"reads":[{"setting":"secure:navigation_mode","values":{"0":"threeButton"}}],
                       "switch":[{"setting":"secure:navigation_mode","value":"0"}],"bogus":true}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"reads":[{"setting":"secure:navigation_mode","values":{"0":"sideways"}}],
                       "switch":[{"setting":"secure:navigation_mode","value":"0"}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"reads":[{"setting":"vendor:navigation_mode","values":{"0":"threeButton"}}],
                       "switch":[{"setting":"secure:navigation_mode","value":"0"}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"reads":[{"setting":"secure:navigation_mode","values":{"0":"threeButton"}}],
                       "switch":[{"shell":{"cmd":"a","verify":"b"},"setting":"secure:navigation_mode","value":"0"}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"reads":[{"setting":"secure:navigation_mode","values":{"0":"threeButton"}}],
                       "switch":[{"shell":{"cmd":"a"}}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"reads":[{"setting":"secure:navigation_mode","values":{"0":"threeButton"}}],
                       "switch":[{"setting":"secure:navigation_mode","value":"0;reboot"}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"reads":[{"setting":"secure:navigation_mode","values":{"0":"threeButton"}}],
                       "switch":[{"setting":"secure:navigation_mode","value":"0"}],
                       "route":{"candidates":[]}}"""),
            )
        }
    }
}
