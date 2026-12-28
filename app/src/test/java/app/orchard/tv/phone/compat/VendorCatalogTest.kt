package app.orchard.tv.phone.compat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorCatalogTest {
    private val powerSave = """
        "powerSave": {"support":"unsupported","packages":[],"verifiedOn":[],"reason":"not measured"}
    """.trimIndent()

    private val popupYes = """
        "backgroundPopup": {"required":"yes","manual":["设置 → 允许"]}
    """.trimIndent()

    private val popupNo = """
        "backgroundPopup": {"required":"no"}
    """.trimIndent()

    private val minimal = """
        {
          "schemaVersion": 2,
          "vendors": [
            {
              "id": "xiaomi",
              "match": { "manufacturer": ["xiaomi"], "brand": ["redmi"] },
              "routes": {
                "autostart": {
                  "candidates": [
                    { "action": "com.miui.securitycenter.AUTOSTART" }
                  ]
                }
              },
              "flags": { "resetsAccessibilityOnBoot": true },
              "manual": ["设置 → 授权管理 → 自启动"],
              $popupYes,
              $powerSave
            },
            {
              "id": "generic",
              "match": { "manufacturer": [], "brand": [] },
              $popupNo,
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
        val route = xiaomi.routes.getValue(RouteKey.AUTOSTART).single()
        assertEquals("com.miui.securitycenter.AUTOSTART", route.action)
        assertNull(route.packageName)
        assertNull(route.component)
        assertNull(route.category)
        assertNull(route.query)
        assertNull(route.data)
        assertTrue(route.extras.isEmpty())
        assertNull(route.os)
        assertEquals(true, xiaomi.flags.resetsAccessibilityOnBoot)
        assertEquals(listOf("设置 → 授权管理 → 自启动"), xiaomi.manual.map { it.text })
        assertEquals(BackgroundPopupRequirement.YES, xiaomi.backgroundPopup.required)
    }

    @Test
    fun candidatesKeepTableOrderAndRomConditions() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"honor","match":{"manufacturer":["honor"],"brand":[]},
               "routes":{"backgroundPopup":{"candidates":[
                 {"action":"android.settings.APP_SEARCH_SETTINGS","query":"后台弹出界面",
                  "os":{"family":["MagicOS"],"majorMin":7,"majorMax":10}},
                 {"action":"android.settings.APPLICATION_DETAILS_SETTINGS","data":"package:{package}"}
               ]}},
               $popupYes,
               $powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        val routes = VendorCatalog.parse(json).profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.BACKGROUND_POPUP)
        assertEquals(2, routes.size)
        assertEquals("后台弹出界面", routes[0].query)
        assertEquals(setOf("MagicOS"), routes[0].os?.families)
        assertEquals(7, routes[0].os?.majorMin)
        assertEquals("package:{package}", routes[1].data)
        assertNull(routes[1].os)
    }

    @Test
    fun extrasKeepTheirTemplates() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"huawei","match":{"manufacturer":["huawei"],"brand":[]},
               "routes":{"backgroundPopup":{"candidates":[
                 {"action":"android.intent.action.MANAGE_APP_PERMISSION",
                  "component":"com.a/com.a.B",
                  "extras":{"android.intent.extra.PACKAGE_NAME":"{package}",
                            "android.intent.extra.PERMISSION_NAME":"{popupPermission}"}}
               ]}},
               "backgroundPopup":{"required":"yes",
                 "permission":"com.huawei.permission.POPUP_BACKGROUND_WINDOW",
                 "manual":["设置 → 允许"]},
               $powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        val popup = VendorCatalog.parse(json).profileFor(PhoneVendor.HUAWEI).backgroundPopup
        assertEquals("com.huawei.permission.POPUP_BACKGROUND_WINDOW", popup.permission)
        val extras = VendorCatalog.parse(json).profileFor(PhoneVendor.HUAWEI)
            .routes.getValue(RouteKey.BACKGROUND_POPUP).single().extras
        assertEquals("{package}", extras.getValue("android.intent.extra.PACKAGE_NAME"))
        assertEquals("{popupPermission}", extras.getValue("android.intent.extra.PERMISSION_NAME"))
    }

    @Test
    fun osConditionMatchesOnlyKnownFamiliesAndMajors() {
        val magicOs = VendorVersion.parse("MagicOS 10.0.0")
        val condition = VendorOsCondition(setOf("MagicOS"), majorMin = 7, majorMax = 10)
        assertTrue(condition.matches(magicOs))
        assertFalse(condition.matches(VendorVersion.parse("ColorOS 14")))
        assertFalse(condition.matches(VendorVersion.UNKNOWN))
        assertFalse(VendorOsCondition(majorMin = 7).matches(VendorVersion.UNKNOWN))
        assertTrue(VendorOsCondition().matches(VendorVersion.UNKNOWN))
    }

    @Test
    fun manualStepsCanCarryRomConditions() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "manual":[
                 {"text":"MagicOS 10: 设置 → 权限","os":{"family":["MagicOS"],"majorMin":10}},
                 "通用步骤"
               ],
               $popupNo,$powerSave}
            ]}
        """.trimIndent()
        val manual = VendorCatalog.parse(json).generic.manual
        assertEquals(2, manual.size)
        assertEquals("MagicOS 10: 设置 → 权限", manual[0].text)
        assertEquals(setOf("MagicOS"), manual[0].os?.families)
        assertEquals(10, manual[0].os?.majorMin)
        assertNull(manual[1].os)
    }

    @Test
    fun powerSaveProfileIsParsedExactly() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"vivo","match":{"manufacturer":["vivo"],"brand":[]},
               $popupNo,
               "powerSave":{"support":"verified",
                "packages":["com.bbk.SuperPowerSave"],
                "verifiedOn":["iQOO 12 / OriginOS 4"],
                "models":["iQOO 12"],
                "reason":"只屏蔽超级省电入口",
                "manual":["设置 → 电池 → 关闭超级省电"]}},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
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
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},$popupYes,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun genericProfileMustNotMatchAnything() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":["xiaomi"],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun duplicateVendorIsRejected() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun malformedVendorIdIsRejected() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"bad id","match":{"manufacturer":["bad"],"brand":[]},$popupNo,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun unknownRouteKeyIsRejected() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "routes":{"autostar":{"candidates":[{"action":"x"}]}},$popupYes,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun routeWithoutActionOrComponentIsRejected() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "routes":{"autostart":{"candidates":[{"package":"com.miui.securitycenter"}]}},
               $popupYes,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun emptyCandidatesAreRejected() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "routes":{"autostart":{"candidates":[]}},$popupYes,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun routeCanTargetAnExplicitComponent() {
        val json = """
            {"schemaVersion":2,"vendors":[
              {"id":"honor","match":{"manufacturer":["honor"],"brand":[]},
               "routes":{"autostart":{"candidates":[
                 {"component":"com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"}
               ]}},$popupYes,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        val route = VendorCatalog.parse(json).profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.AUTOSTART).single()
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
        val route = parseSingleCandidate(
            """{"action":"com.hihonor.id.ACTION_MAIN_SETTINGS","component":"com.hihonor.id/com.hihonor.hnid20.AccountCenter.JumpCenterFromSdkActivity"}""",
        )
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
        val withAction = parseSingleCandidate(
            """{"action":"com.usercenter.action.activity.firstin","category":"android.intent.category.DEFAULT","component":"com.oplus.account/com.platform.account.userinfo.ui.AcUserCenterActivity"}""",
        )
        assertEquals("android.intent.category.DEFAULT", withAction.category)

        val withoutAction = catalogWithCandidate(
            """{"component":"com.a/com.a.B","category":"android.intent.category.DEFAULT"}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(withoutAction) }
    }

    @Test
    fun queryIsOnlyValidWithAction() {
        val json = catalogWithCandidate(
            """{"component":"com.a/com.a.B","query":"后台弹出界面"}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun componentRoutesAreValidatedStrictly() {
        val withPackage = catalogWithCandidate(
            """{"component":"com.a/com.a.B","package":"com.a"}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(withPackage) }

        val notAClass = catalogWithCandidate("""{"component":"StartupNormalAppListActivity"}""")
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(notAClass) }
    }

    @Test
    fun extrasMustBeNonEmptyStrings() {
        val emptyValue = catalogWithCandidate(
            """{"action":"a.B","extras":{"android.intent.extra.PACKAGE_NAME":""}}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(emptyValue) }

        val wrongType = catalogWithCandidate(
            """{"action":"a.B","extras":{"android.intent.extra.PACKAGE_NAME":1}}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(wrongType) }
    }

    @Test
    fun osConditionMustBeExact() {
        val empty = catalogWithCandidate("""{"action":"a.B","os":{}}""")
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(empty) }

        val inverted = catalogWithCandidate(
            """{"action":"a.B","os":{"majorMin":10,"majorMax":7}}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(inverted) }

        val unknownKey = catalogWithCandidate(
            """{"action":"a.B","os":{"family":"MagicOS","build":1}}""",
        )
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unknownKey) }
    }

    @Test
    fun popupRequirementIsStrict() {
        val missing = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(missing) }

        val unknown = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "backgroundPopup":{"required":"maybe"},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unknown) }

        val yesWithoutManual = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},
               "backgroundPopup":{"required":"yes"},$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(yesWithoutManual)
        }
    }

    @Test
    fun flagMustBeABooleanAndKnown() {
        val wrongType = """
            {"schemaVersion":2,"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "flags":{"resetsAccessibilityOnBoot":"true"},$popupYes,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(wrongType) }

        val unknownFlag = """
            {"schemaVersion":2,"vendors":[
              {"id":"xiaomi","match":{"manufacturer":["xiaomi"],"brand":[]},
               "flags":{"alwaysKillService":true},$popupYes,$powerSave},
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unknownFlag) }
    }

    @Test
    fun powerSaveIsRequiredAndStrict() {
        val missing = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(missing) }

        val unknownSupport = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"maybe","packages":[],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(unknownSupport) }

        val unsupportedWithPackage = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"unsupported","packages":["com.example"],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(unsupportedWithPackage)
        }

        val verifiedWithoutDevice = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"verified","packages":["com.example"],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(verifiedWithoutDevice)
        }

        val verifiedWithoutModel = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"verified","packages":["com.example"],
                "verifiedOn":["Example 1"],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(verifiedWithoutModel)
        }

        val unsupportedWithModel = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"unsupported","packages":[],"verifiedOn":[],
                "models":["Example 1"],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(unsupportedWithModel)
        }

        val candidateWithModel = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"candidate","packages":["com.example"],"verifiedOn":[],
                "models":["Example 1"],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(candidateWithModel)
        }

        val candidateWithoutReason = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"candidate","packages":["com.example"],"verifiedOn":[]}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(candidateWithoutReason)
        }

        val duplicatePackage = """
            {"schemaVersion":2,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,
               "powerSave":{"support":"candidate","packages":["com.example","com.example"],"verifiedOn":[],"reason":"x"}}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parse(duplicatePackage)
        }
    }

    @Test
    fun unknownTopLevelKeyIsRejected() {
        val json = """
            {"version":1,"vendorList":[{"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(json) }
    }

    @Test
    fun schemaVersionIsRequiredAndExact() {
        val missing = """
            {"vendors":[{"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(missing) }

        val wrong = """
            {"schemaVersion":1,"vendors":[
              {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
            ]}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse(wrong) }
    }

    @Test
    fun invalidJsonIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { VendorCatalog.parse("{") }
    }

    @Test
    fun shippedCatalogCoversTheFirstVendorWave() {
        val dir = File("src/phone/assets/phone-vendors")
        assertTrue("missing ${dir.absolutePath}", dir.isDirectory)
        val catalog = VendorCatalog.loadDirectory(dir)
        assertEquals(
            listOf(
                PhoneVendor.GENERIC,
                PhoneVendor("google"),
                PhoneVendor.HONOR,
                PhoneVendor.HUAWEI,
                PhoneVendor.LENOVO,
                PhoneVendor.OPPO,
                PhoneVendor("samsung"),
                PhoneVendor.VIVO,
                PhoneVendor.XIAOMI,
            ),
            catalog.vendors,
        )
        val genericRoutes = catalog.generic.routes
        assertEquals(
            setOf(
                RouteKey.HOME,
                RouteKey.ACCESSIBILITY,
                RouteKey.NOTIFICATION_LISTENER,
                RouteKey.NOTIFICATIONS,
                RouteKey.BATTERY,
                RouteKey.USAGE_ACCESS,
                RouteKey.OVERLAY,
                RouteKey.INSTALL_APPS,
                RouteKey.APP_DETAILS,
                RouteKey.MOBILE_DATA,
            ),
            genericRoutes.keys,
        )
        assertEquals(
            "android.settings.ACCESSIBILITY_SETTINGS",
            genericRoutes.getValue(RouteKey.ACCESSIBILITY).single().action,
        )
        assertEquals(
            "android.settings.MANAGE_UNKNOWN_APP_SOURCES",
            genericRoutes.getValue(RouteKey.INSTALL_APPS).first().action,
        )
        assertTrue(catalog.generic.routeManuals.getValue(RouteKey.INSTALL_APPS).isNotEmpty())
        // Every shipped brand with no override inherits the generic fallback routes.
        val xiaomi = catalog.profileFor(PhoneVendor.XIAOMI)
        assertEquals(genericRoutes.getValue(RouteKey.BATTERY), xiaomi.routes.getValue(RouteKey.BATTERY))
        assertEquals(genericRoutes.getValue(RouteKey.HOME), xiaomi.routes.getValue(RouteKey.HOME))
        val huaweiBase = catalog.profileFor(PhoneVendor.HUAWEI)
        assertEquals(
            genericRoutes.getValue(RouteKey.INSTALL_APPS),
            huaweiBase.routes.getValue(RouteKey.INSTALL_APPS),
        )
        assertEquals(
            genericRoutes.getValue(RouteKey.APP_DETAILS),
            catalog.profileFor(PhoneVendor.LENOVO).routes.getValue(RouteKey.APP_DETAILS),
        )
        // Brand override replaces candidates; the generic manual stays when the brand omits one.
        val honorNotifications = catalog.profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.NOTIFICATIONS)
        assertEquals(
            "com.hihonor.systemmanager/com.hihonor.systemmanager.notificationmanager.NotificationManagmentActivity",
            honorNotifications.first().component,
        )
        assertTrue(
            catalog.profileFor(PhoneVendor.HONOR).routeManuals.containsKey(RouteKey.NOTIFICATIONS),
        )
        assertNull(catalog.generic.flags.resetsAccessibilityOnBoot)
        assertTrue(catalog.generic.manual.isEmpty())
        assertEquals(
            BackgroundPopupRequirement.NO,
            catalog.generic.backgroundPopup.required,
        )
        assertTrue(catalog.generic.backgroundPopup.manual.isNotEmpty())
        assertEquals(PowerSaveSupport.UNSUPPORTED, catalog.generic.powerSave.support)

        // Measured on Honor NDL-W09 (MagicOS 10): the startup action opens a disambiguation
        // chooser, so the profile pins the screen; Settings search needs the query extra.
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        assertEquals(
            "app.orchard.tv.phone.vendor.honor.HonorVendorHooks",
            honor.hooksClass,
        )
        assertEquals(
            listOf("ro.build.version.magic", "msc.config.magic.version"),
            honor.versionProps,
        )
        assertTrue(
            VendorCompat.instantiate(honor.hooksClass!!) is app.orchard.tv.phone.vendor.honor.HonorVendorHooks,
        )
        val vivoHooks = catalog.profileFor(PhoneVendor.VIVO).hooksClass
        assertEquals("app.orchard.tv.phone.vendor.vivo.VivoVendorHooks", vivoHooks)
        assertTrue(
            VendorCompat.instantiate(vivoHooks!!) is app.orchard.tv.phone.vendor.vivo.VivoVendorHooks,
        )
        val huaweiHooks = catalog.profileFor(PhoneVendor.HUAWEI).hooksClass
        assertEquals("app.orchard.tv.phone.vendor.huawei.HuaweiVendorHooks", huaweiHooks)
        assertTrue(
            VendorCompat.instantiate(huaweiHooks!!) is app.orchard.tv.phone.vendor.huawei.HuaweiVendorHooks,
        )
        assertEquals(true, catalog.profileFor(PhoneVendor.VIVO).flags.requiresDeveloperOptions)
        assertEquals(
            true,
            catalog.profileFor(PhoneVendor.OPPO).flags.requiresDisablePermissionMonitoring,
        )
        assertNull(catalog.profileFor(PhoneVendor.HUAWEI).flags.requiresDisablePermissionMonitoring)
        assertEquals(
            "com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            honor.routes.getValue(RouteKey.AUTOSTART).single().component,
        )
        val honorPopup = honor.routes.getValue(RouteKey.BACKGROUND_POPUP)
        assertEquals("com.android.settings", honorPopup.first().packageName)
        assertEquals("后台弹出界面", honorPopup.first().query)
        assertEquals(setOf("MagicOS"), honorPopup.first().os?.families)
        assertEquals(10, honorPopup.first().os?.majorMin)
        // Measured on CLK-AN00 / MagicOS 8.0 (Android 14): this ROM has no 后台弹出界面 page;
        // the overlay special access is what actually lets the guard start itself from the
        // background (self-test passes with it, is blocked without it), so the row opens it.
        assertEquals(
            "android.settings.action.MANAGE_OVERLAY_PERMISSION",
            honorPopup[1].action,
        )
        assertEquals("package:{package}", honorPopup[1].data)
        assertNull(honorPopup[1].os)
        assertEquals(
            "android.settings.APPLICATION_DETAILS_SETTINGS",
            honorPopup[2].action,
        )

        // Measured on ELS-AN00 / HarmonyOS 4.2 (device 52) and BTK-W00 / EMUI 14.2 (device 4):
        // the app-details page is the exported path to the switch. Huawei's
        // POPUP_BACKGROUND_WINDOW permission is granted=true even when the system-manager switch
        // is off, and adb has no readable popup state, so the profile must leave it UNKNOWN.
        val huawei = catalog.profileFor(PhoneVendor.HUAWEI)
        assertEquals(
            "com.huawei.systemmanager/com.huawei.systemmanager.mainscreen.MainScreenActivity",
            huawei.routes.getValue(RouteKey.AUTOSTART).single().component,
        )
        assertNull(huawei.backgroundPopup.permission)
        assertEquals(BackgroundPopupRequirement.YES, huawei.backgroundPopup.required)
        assertTrue(huawei.backgroundPopup.manual.isNotEmpty())
        val huaweiPopup = huawei.capabilities.getValue(CapabilityId.BACKGROUND_POPUP)
        assertEquals(CapabilityRequirement.YES, huaweiPopup.required)
        assertEquals(CapabilityProbeKind.UNKNOWN, huaweiPopup.state.kind)
        assertEquals(
            "android.settings.APPLICATION_DETAILS_SETTINGS",
            huawei.routes.getValue(RouteKey.BACKGROUND_POPUP).single().action,
        )

        // Measured on V2162A / OriginOS 4 (device 53): the permission-manager page is exported
        // without a permission and lists 后台弹出界面 under its 权限 tab; the popup list itself
        // (StartBgActivityControlActivity) needs the system-only ACCESS permission, and the
        // grant is not readable, so the row stays on "需确认" with the app-details page as fallback.
        val vivo = catalog.profileFor(PhoneVendor.VIVO)
        assertEquals(
            "com.iqoo.secure.BGSTARTUPMANAGER",
            vivo.routes.getValue(RouteKey.AUTOSTART).first().action,
        )
        // Re-checked on V2162A / OriginOS 4 (device 53, 2026-12-15): the startup page lists one
        // switch per app and shows 开机启动/后台启动 beside PlanYourTV once the switch is on.
        assertTrue(vivo.manual.any { it.text.contains("开机启动") })
        val vivoPopup = vivo.routes.getValue(RouteKey.BACKGROUND_POPUP)
        assertEquals("com.iqoo.secure.PERMISSION_MANAGER", vivoPopup.first().action)
        assertEquals("com.vivo.permissionmanager", vivoPopup.first().packageName)
        assertEquals("android.settings.APPLICATION_DETAILS_SETTINGS", vivoPopup.last().action)
        assertEquals(BackgroundPopupRequirement.YES, vivo.backgroundPopup.required)
        assertNull(vivo.backgroundPopup.permission)
        assertTrue(vivo.backgroundPopup.verifiedOn.isNotEmpty())

        // Account-center screens carried over from the guardian project, measured on the same
        // OEM builds (HyperOS 2 V816, MagicOS, ColorOS PJT110, OriginOS V2309A, ZUI TB350FU).
        assertEquals(
            "com.xiaomi.account/com.xiaomi.account.ui.AccountSettingsActivity",
            catalog.profileFor(PhoneVendor.XIAOMI)
                .routes.getValue(RouteKey.ACCOUNTS).single().component,
        )
        val honorAccounts = catalog.profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.ACCOUNTS).single()
        assertEquals("com.hihonor.id.ACTION_MAIN_SETTINGS", honorAccounts.action)
        assertEquals(
            "com.hihonor.id/com.hihonor.hnid20.AccountCenter.JumpCenterFromSdkActivity",
            honorAccounts.component,
        )
        // Measured on Honor NDL-W09 (MagicOS 10): SYNC_SETTINGS opens
        // Settings$UserAndAccountDashboardActivity (the 账户 page); SETTINGS stays as the
        // resolve fallback for variants without that activity.
        val honorUserAccounts = catalog.profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.USER_ACCOUNTS)
        assertEquals("android.settings.SYNC_SETTINGS", honorUserAccounts.first().action)
        assertEquals("android.settings.SETTINGS", honorUserAccounts.last().action)
        // Measured on Huawei ELS-AN00 (52, HarmonyOS 4.2): SETTINGS and SYNC_SETTINGS both land
        // on HWSettings; USER_SETTINGS opens Settings$UserSettingsActivity (the 用户 page with
        // owner / ordinary users / guest) directly and stays exported.
        val huaweiUserAccounts = catalog.profileFor(PhoneVendor.HUAWEI)
            .routes.getValue(RouteKey.USER_ACCOUNTS)
        assertEquals("android.settings.USER_SETTINGS", huaweiUserAccounts.first().action)
        assertEquals("android.settings.SETTINGS", huaweiUserAccounts.last().action)
        assertTrue(
            catalog.profileFor(PhoneVendor.HUAWEI).routeVerifiedOn.getValue(RouteKey.USER_ACCOUNTS)
                .any { it.contains("ELS-AN00") },
        )
        val oppoAccounts = catalog.profileFor(PhoneVendor.OPPO)
            .routes.getValue(RouteKey.ACCOUNTS).single()
        // Measured on PJT110 / ColorOS 16 (device 13): the startup row opens the app-details
        // page, and 耗电管理 now offers a three-way choice whose 完全允许后台行为 is the grant.
        val oppoAutostart = catalog.profileFor(PhoneVendor.OPPO)
            .routes.getValue(RouteKey.AUTOSTART).single()
        assertEquals("android.settings.APPLICATION_DETAILS_SETTINGS", oppoAutostart.action)
        assertEquals("package:{package}", oppoAutostart.data)
        assertTrue(
            catalog.profileFor(PhoneVendor.OPPO).manual.any { it.text.contains("耗电管理") },
        )
        assertEquals("com.usercenter.action.activity.firstin", oppoAccounts.action)
        assertEquals("android.intent.category.DEFAULT", oppoAccounts.category)
        assertEquals(
            "com.oplus.account/com.platform.account.userinfo.ui.AcUserCenterActivity",
            oppoAccounts.component,
        )
        assertEquals(
            "com.bbk.account/com.bbk.account.activity.AccountMainActivity",
            catalog.profileFor(PhoneVendor.VIVO)
                .routes.getValue(RouteKey.ACCOUNTS).single().component,
        )
        assertEquals(
            "com.lenovo.lsf/com.lenovo.lsf.lenovoid.ui.AccountSettingActivity",
            catalog.profileFor(PhoneVendor.LENOVO)
                .routes.getValue(RouteKey.ACCOUNTS).single().component,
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
        assertEquals(
            BackgroundPopupRequirement.UNKNOWN,
            catalog.profileFor(PhoneVendor.LENOVO).backgroundPopup.required,
        )
    }

    private fun parseSingleCandidate(candidate: String): VendorRoute =
        VendorCatalog.parse(catalogWithCandidate(candidate))
            .profileFor(PhoneVendor.HONOR)
            .routes.getValue(RouteKey.AUTOSTART)
            .single()

    private fun catalogWithCandidate(candidate: String) = """
        {"schemaVersion":2,"vendors":[
          {"id":"honor","match":{"manufacturer":["honor"],"brand":[]},
           "routes":{"autostart":{"candidates":[$candidate]}},$popupYes,$powerSave},
          {"id":"generic","match":{"manufacturer":[],"brand":[]},$popupNo,$powerSave}
        ]}
    """.trimIndent()
}