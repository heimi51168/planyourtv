package app.orchard.tv.phone.compat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorCatalogTest {
    private val powerSave = """
        "powerSave": {"support":"unsupported","packages":[],"verifiedOn":[],"reason":"not measured"}
    """.trimIndent()

    private val minimal = """
        {
          "vendors": [
            {
              "id": "xiaomi",
              "match": { "manufacturer": ["xiaomi"], "brand": ["redmi"] },
              "routes": {
                "autostart": { "action": "com.miui.securitycenter.AUTOSTART" }
              },
              "flags": { "resetsAccessibilityOnBoot": true },
              "manual": ["设置 → 授权管理 → 自启动"],
              $powerSave
            },
            {
              "id": "generic",
              "match": { "manufacturer": [], "brand": [] },
              $powerSave
            }
          ]
        }
    """.trimIndent()

    @Test
    fun manufacturerAndBrandSelectTheSameProfile() {
        val catalog = VendorCatalog.parse(minimal)
        assertEquals(PhoneVendor.XIAOMI, catalog.profileFor("Xiaomi", "unknown").vendor)
        assertEquals(PhoneVendor.XIAOMI, catalog.profileFor("unknown", "REDMI").vendor)
        assertEquals(PhoneVendor.XIAOMI, catalog.profileFor(" Xiaomi ", null).vendor)
    }

    @Test
    fun unknownDeviceStaysGenericInsteadOfNearestVendor() {
        val catalog = VendorCatalog.parse(minimal)
        assertEquals(PhoneVendor.GENERIC, catalog.profileFor("Nothing", "Nothing").vendor)
        assertEquals(PhoneVendor.GENERIC, catalog.profileFor(null, null).vendor)
        assertEquals(PhoneVendor.GENERIC, catalog.profileFor("", "").vendor)
    }

    @Test
    fun routeAndFlagsAreParsedExactly() {
        val xiaomi = VendorCatalog.parse(minimal).profileFor(PhoneVendor.XIAOMI)
        val route = xiaomi.routes.getValue(RouteKey.AUTOSTART)
        assertEquals("com.miui.securitycenter.AUTOSTART", route.action)
        assertNull(route.packageName)
        assertNull(route.component)
        assertEquals(true, xiaomi.flags.resetsAccessibilityOnBoot)
        assertNull(xiaomi.flags.requiresBackgroundPopup)
        assertEquals(listOf("设置 → 授权管理 → 自启动"), xiaomi.manualSteps)
    }

    @Test
    fun powerSaveProfileIsParsedExactly() {
        val json = """
            {"vendors":[
              {"id":"vivo","match":{"manufacturer":["vivo"],"brand":[]},
               "powerSave":{"support":"verified",
                "packages":["com.bbk.SuperPowerSave"],
                "verifiedOn":["iQOO 12 / OriginOS 4"],
                "reason":"只屏蔽超级省电入口",
                "manual":["设置 → 电池 → 关闭超级省电"]}},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        val save = VendorCatalog.parse(json).profileFor(PhoneVendor.VIVO).powerSave
        assertEquals(PowerSaveSupport.VERIFIED, save.support)
        assertEquals(listOf("com.bbk.SuperPowerSave"), save.packages)
        assertEquals(listOf("iQOO 12 / OriginOS 4"), save.verifiedOn)
        assertEquals("只屏蔽超级省电入口", save.reason)
        assertEquals(listOf("设置 → 电池 → 关闭超级省电"), save.manualSteps)
    }

    @Test
    fun missingGenericProfileIsRejected() {
        val json = """{"vendors":[{"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},$powerSave}]}"""
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun genericProfileMustNotMatchAnything() {
        val json = """{"vendors":[{"id":"generic","match":{"manufacturer":["xiaomi"],"brand":[]},$powerSave}]}"""
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun duplicateVendorIsRejected() {
        val json = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun unknownVendorIdIsRejected() {
        val json = """
            {"vendors":[
              {"id":"oneplus","match":{"manufacturer":["oneplus"],"brand":[]},$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun unknownRouteKeyIsRejected() {
        val json = """
            {"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "routes":{"autostar":{"action":"x"}},$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun routeWithoutActionIsRejected() {
        val json = """
            {"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "routes":{"autostart":{"package":"com.miui.securitycenter"}},$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun routeCanTargetAnExplicitComponent() {
        val json = """
            {"vendors":[
              {"id":"honor","match":{"manufacturer":["honor"],"brand":[]},
               "routes":{"autostart":{"component":"com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"}},$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        val route = VendorCatalog.parse(json).profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.AUTOSTART)
        assertNull(route.action)
        assertNull(route.packageName)
        assertEquals(
            "com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            route.component,
        )
    }

    @Test
    fun componentRoutesAreValidatedStrictly() {
        val both = catalogWithRoute("""{"action":"x","component":"com.a/com.a.B"}""")
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(both) }

        val withPackage = catalogWithRoute("""{"component":"com.a/com.a.B","package":"com.a"}""")
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(withPackage) }

        val notAClass = catalogWithRoute("""{"component":"StartupNormalAppListActivity"}""")
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(notAClass) }
    }

    @Test
    fun flagMustBeABooleanAndKnown() {
        val wrongType = """
            {"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "flags":{"resetsAccessibilityOnBoot":"true"},$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(wrongType) }

        val unknownFlag = """
            {"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "flags":{"alwaysKillService":true},$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unknownFlag) }
    }

    @Test
    fun powerSaveIsRequiredAndStrict() {
        val missing = """{"vendors":[{"id":"generic","match":{"manufacturer":[],"brand":[]}}]}"""
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(missing) }

        val unknownSupport = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"maybe","packages":[],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unknownSupport) }

        val unsupportedWithPackage = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"unsupported","packages":["com.example"],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unsupportedWithPackage) }

        val verifiedWithoutDevice = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"verified","packages":["com.example"],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(verifiedWithoutDevice) }

        val candidateWithoutReason = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"candidate","packages":["com.example"],"verifiedOn":[]}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(candidateWithoutReason) }

        val duplicatePackage = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"candidate","packages":["com.example","com.example"],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(duplicatePackage) }
    }

    @Test
    fun unknownTopLevelKeyIsRejected() {
        val json = """
            {"version":1,"vendors":[{"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun invalidJsonIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse("{") }
    }

    @Test
    fun shippedCatalogCoversTheFirstVendorWave() {
        val file = File("src/phone/assets/phone-vendors.json")
        assertTrue("missing ${file.absolutePath}", file.isFile)
        val catalog = VendorCatalog.parse(file.readText())
        assertEquals(
            listOf(
                PhoneVendor.XIAOMI,
                PhoneVendor.HONOR,
                PhoneVendor.HUAWEI,
                PhoneVendor.OPPO,
                PhoneVendor.VIVO,
                PhoneVendor.GENERIC,
            ),
            catalog.vendors,
        )
        assertTrue(catalog.generic.routes.isEmpty())
        assertNull(catalog.generic.flags.resetsAccessibilityOnBoot)
        assertNull(catalog.generic.flags.requiresBackgroundPopup)
        assertTrue(catalog.generic.manualSteps.isEmpty())
        assertEquals(PowerSaveSupport.UNSUPPORTED, catalog.generic.powerSave.support)

        // Measured on Honor NDL-W09 (MagicOS 10): the startup action opens a disambiguation
        // chooser, so the profile pins the screen; Settings search needs the package filter.
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        assertEquals(
            "com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            honor.routes.getValue(RouteKey.AUTOSTART).component,
        )
        assertEquals(
            "com.android.settings",
            honor.routes.getValue(RouteKey.BACKGROUND_POPUP).packageName,
        )

        // Only measured profiles may be verified. The first wave has no verified power-save
        // profile: the package lists copied from the guardian project still need PlanYourTV tests.
        assertEquals(
            PowerSaveSupport.CANDIDATE,
            catalog.profileFor(PhoneVendor.OPPO).powerSave.support,
        )
        assertEquals(
            listOf("com.oplus.battery", "com.oplus.powermanager"),
            catalog.profileFor(PhoneVendor.OPPO).powerSave.packages,
        )
        assertEquals(
            PowerSaveSupport.CANDIDATE,
            catalog.profileFor(PhoneVendor.VIVO).powerSave.support,
        )
        assertEquals(
            listOf("com.bbk.SuperPowerSave"),
            catalog.profileFor(PhoneVendor.VIVO).powerSave.packages,
        )
        assertEquals(
            PowerSaveSupport.UNSUPPORTED,
            catalog.profileFor(PhoneVendor.XIAOMI).powerSave.support,
        )
        assertEquals(
            PowerSaveSupport.UNSUPPORTED,
            catalog.profileFor(PhoneVendor.HONOR).powerSave.support,
        )
        assertEquals(
            PowerSaveSupport.UNSUPPORTED,
            catalog.profileFor(PhoneVendor.HUAWEI).powerSave.support,
        )
    }

    private fun catalogWithRoute(route: String) = """
        {"vendors":[
          {"id":"honor","match":{"manufacturer":["honor"],"brand":[]},
           "routes":{"autostart":$route},$powerSave},
          {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
        ]}
    """.trimIndent()
}