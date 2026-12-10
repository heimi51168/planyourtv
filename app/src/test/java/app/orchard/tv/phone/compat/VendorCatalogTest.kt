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
        assertNull(route.category)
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
                "models":["iQOO 12"],
                "reason":"只屏蔽超级省电入口",
                "manual":["设置 → 电池 → 关闭超级省电"]}},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        val save = VendorCatalog.parse(json).profileFor(PhoneVendor.VIVO).powerSave
        assertEquals(PowerSaveSupport.VERIFIED, save.support)
        assertEquals(listOf("com.bbk.SuperPowerSave"), save.packages)
        assertEquals(listOf("iQOO 12 / OriginOS 4"), save.verifiedOn)
        assertEquals(listOf("iQOO 12"), save.models)
        assertEquals("只屏蔽超级省电入口", save.reason)
        assertEquals(listOf("设置 → 电池 → 关闭超级省电"), save.manualSteps)
    }

    @Test
    fun verifiedPowerSaveIsPinnedToMeasuredModels() {
        val verified = VendorPowerSave(
            support = PowerSaveSupport.VERIFIED,
            packages = listOf("com.example.battery"),
            verifiedOn = listOf("Example 1 / ROM 1"),
            models = listOf("Example 1"),
            reason = null,
            manualSteps = emptyList(),
        )
        assertEquals(PowerSaveSupport.VERIFIED, verified.effectiveSupport("Example 1"))
        assertEquals(PowerSaveSupport.VERIFIED, verified.effectiveSupport(" example 1 "))
        assertEquals(PowerSaveSupport.CANDIDATE, verified.effectiveSupport("Example 2"))
        assertEquals(PowerSaveSupport.CANDIDATE, verified.effectiveSupport(null))

        val candidate = verified.copy(
            support = PowerSaveSupport.CANDIDATE,
            models = emptyList(),
        )
        assertEquals(PowerSaveSupport.CANDIDATE, candidate.effectiveSupport("Example 1"))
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
    fun routeWithoutActionOrComponentIsRejected() {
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
    fun routeCanCarryActionAndComponentTogether() {
        // Honor's account-center jump activity expects its action even with an explicit
        // component; both must survive parsing.
        val route = VendorCatalog.parse(
            catalogWithRoute(
                """{"action":"com.hihonor.id.ACTION_MAIN_SETTINGS","component":"com.hihonor.id/com.hihonor.hnid20.AccountCenter.JumpCenterFromSdkActivity"}""",
            ),
        ).profileFor(PhoneVendor.HONOR).routes.getValue(RouteKey.AUTOSTART)
        assertEquals("com.hihonor.id.ACTION_MAIN_SETTINGS", route.action)
        assertNull(route.packageName)
        assertEquals(
            "com.hihonor.id/com.hihonor.hnid20.AccountCenter.JumpCenterFromSdkActivity",
            route.component,
        )
        assertNull(route.category)
    }

    @Test
    fun categoryIsParsedWithActionAndRejectedWithoutIt() {
        val withAction = VendorCatalog.parse(
            catalogWithRoute(
                """{"action":"com.usercenter.action.activity.firstin","category":"android.intent.category.DEFAULT","component":"com.oplus.account/com.platform.account.userinfo.ui.AcUserCenterActivity"}""",
            ),
        ).profileFor(PhoneVendor.HONOR).routes.getValue(RouteKey.AUTOSTART)
        assertEquals("android.intent.category.DEFAULT", withAction.category)

        val withoutAction = catalogWithRoute(
            """{"component":"com.a/com.a.B","category":"android.intent.category.DEFAULT"}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(withoutAction) }
    }

    @Test
    fun componentRoutesAreValidatedStrictly() {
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

        val verifiedWithoutModel = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"verified","packages":["com.example"],
                "verifiedOn":["Example 1"],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(verifiedWithoutModel) }

        val unsupportedWithModel = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"unsupported","packages":[],"verifiedOn":[],
                "models":["Example 1"],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unsupportedWithModel) }

        val candidateWithModel = """
            {"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "powerSave":{"support":"candidate","packages":["com.example"],"verifiedOn":[],
                "models":["Example 1"],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(candidateWithModel) }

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
                PhoneVendor.LENOVO,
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

        // Account-center screens carried over from the guardian project, measured on the same
        // OEM builds (HyperOS 2 V816, MagicOS, ColorOS PJT110, OriginOS V2309A, ZUI TB350FU).
        assertEquals(
            "com.xiaomi.account/com.xiaomi.account.ui.AccountSettingsActivity",
            catalog.profileFor(PhoneVendor.XIAOMI).routes.getValue(RouteKey.ACCOUNTS).component,
        )
        val honorAccounts = catalog.profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.ACCOUNTS)
        assertEquals("com.hihonor.id.ACTION_MAIN_SETTINGS", honorAccounts.action)
        assertEquals(
            "com.hihonor.id/com.hihonor.hnid20.AccountCenter.JumpCenterFromSdkActivity",
            honorAccounts.component,
        )
        val oppoAccounts = catalog.profileFor(PhoneVendor.OPPO)
            .routes.getValue(RouteKey.ACCOUNTS)
        assertEquals("com.usercenter.action.activity.firstin", oppoAccounts.action)
        assertEquals("android.intent.category.DEFAULT", oppoAccounts.category)
        assertEquals(
            "com.oplus.account/com.platform.account.userinfo.ui.AcUserCenterActivity",
            oppoAccounts.component,
        )
        assertEquals(
            "com.bbk.account/com.bbk.account.activity.AccountMainActivity",
            catalog.profileFor(PhoneVendor.VIVO).routes.getValue(RouteKey.ACCOUNTS).component,
        )
        assertEquals(
            "com.lenovo.lsf/com.lenovo.lsf.lenovoid.ui.AccountSettingActivity",
            catalog.profileFor(PhoneVendor.LENOVO).routes.getValue(RouteKey.ACCOUNTS).component,
        )
        // Huawei account center is not verified yet; the launcher uses the generic settings page.
        assertNull(catalog.profileFor(PhoneVendor.HUAWEI).routes[RouteKey.ACCOUNTS])

        // No shipped profile is verified. On OnePlus LE2110 / ColorOS 14, hiding the battery
        // package did not block the quick-settings super-power-save entry (it starts the stock
        // launcher's SuperPowerSaveModeLauncher), so OPPO is explicitly unsupported and the
        // helper must not act on it. The model pinning stays covered by the synthetic test above.
        val oppoPowerSave = catalog.profileFor(PhoneVendor.OPPO).powerSave
        assertEquals(PowerSaveSupport.UNSUPPORTED, oppoPowerSave.support)
        assertTrue(oppoPowerSave.packages.isEmpty())
        assertTrue(oppoPowerSave.models.isEmpty())
        assertEquals(PowerSaveSupport.UNSUPPORTED, oppoPowerSave.effectiveSupport("LE2110"))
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