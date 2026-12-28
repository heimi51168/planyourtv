package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorResolutionTest {
    private val powerSave = """
        "powerSave":{"support":"unsupported","packages":[],"verifiedOn":[],"reason":"not measured"}
    """.trimIndent()

    private val generic = """
        {"schemaVersion":3,"id":"generic","match":{"manufacturer":[],"brand":[]},
         "backgroundPopup":{"required":"no"},$powerSave}
    """.trimIndent()

    private fun xiaomiBase(hooksClass: String? = null): String {
        val hooks = hooksClass?.let { """"hooksClass":"$it",""" }.orEmpty()
        return """
            {"schemaVersion":3,"id":"xiaomi",
             "match":{"manufacturer":["xiaomi"],"brand":["redmi"]},
             $hooks
             "routes":{"autostart":{"candidates":[{"action":"base.AUTOSTART"}]}},
             "manual":["base manual"],
             "backgroundPopup":{"required":"yes","manual":["base manual"]},
             $powerSave}
        """.trimIndent()
    }

    private fun versionJson(os: String, extra: String): String = """
        {"schemaVersion":3,"os":$os,$extra}
    """.trimIndent()

    private fun catalog(vararg docs: Pair<String, String>): VendorCatalog {
        val map = linkedMapOf(
            "generic.json" to generic,
            "xiaomi/vendor.json" to xiaomiBase(),
        )
        map.putAll(docs)
        return VendorCatalog.parseDirectory(map)
    }

    private fun os(family: String?, major: Int?, minor: Int? = 0, sdk: Int = 36) =
        PhoneOsVersion(family, major, minor, sdk, "test", PhoneOsVersion.Source.DISPLAY)

    @Test
    fun exactVersionProfileWins() {
        val catalog = catalog(
            "xiaomi/versions/hyperos-2.json" to versionJson(
                """{"family":"HyperOS","major":2}""",
                """"manual":["v2 manual"]""",
            ),
            "xiaomi/versions/hyperos-3.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"manual":["v3 manual"]""",
            ),
        )
        val base = catalog.profileFor(PhoneVendor.XIAOMI)
        val resolved = catalog.resolve(base, os("HyperOS", 2))
        assertEquals(ProfileMatch.EXACT, resolved.match)
        assertEquals(VendorVersionSpec("HyperOS", 2), resolved.selectedVersion)
        assertEquals(listOf("v2 manual"), resolved.profile.manual.map { it.text })
    }

    @Test
    fun newerHyperOsUsesNearestExistingVersion() {
        val catalog = catalog(
            "xiaomi/versions/hyperos-3.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"manual":["v3 manual"]""",
            ),
        )
        val base = catalog.profileFor(PhoneVendor.XIAOMI)
        val resolved = catalog.resolve(base, os("HyperOS", 4))
        assertEquals(ProfileMatch.NEAREST, resolved.match)
        assertEquals(VendorVersionSpec("HyperOS", 3), resolved.selectedVersion)
        assertEquals(listOf("v3 manual"), resolved.profile.manual.map { it.text })
    }

    @Test
    fun olderHyperOsWithOnlyNewerProfileUsesThatProfileAsNearest() {
        val catalog = catalog(
            "xiaomi/versions/hyperos-3.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"manual":["v3 manual"]""",
            ),
        )
        val base = catalog.profileFor(PhoneVendor.XIAOMI)
        val resolved = catalog.resolve(base, os("HyperOS", 2))
        assertEquals(ProfileMatch.NEAREST, resolved.match)
        assertEquals(VendorVersionSpec("HyperOS", 3), resolved.selectedVersion)
    }

    @Test
    fun distanceTiePrefersLowerVersion() {
        val catalog = catalog(
            "xiaomi/versions/hyperos-1.json" to versionJson(
                """{"family":"HyperOS","major":1}""",
                """"manual":["v1 manual"]""",
            ),
            "xiaomi/versions/hyperos-3.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"manual":["v3 manual"]""",
            ),
        )
        val base = catalog.profileFor(PhoneVendor.XIAOMI)
        val resolved = catalog.resolve(base, os("HyperOS", 2))
        assertEquals(ProfileMatch.NEAREST, resolved.match)
        assertEquals(VendorVersionSpec("HyperOS", 1), resolved.selectedVersion)
    }

    @Test
    fun unknownOrOtherFamilyVersionStaysOnBrandBase() {
        val catalog = catalog(
            "xiaomi/versions/miui-14.json" to versionJson(
                """{"family":"MIUI","major":14}""",
                """"manual":["miui manual"]""",
            ),
        )
        val base = catalog.profileFor(PhoneVendor.XIAOMI)
        val unknown = catalog.resolve(base, PhoneOsVersion.UNKNOWN)
        assertEquals(ProfileMatch.UNKNOWN_VERSION, unknown.match)
        assertNull(unknown.selectedVersion)
        assertEquals(base, unknown.profile)

        val otherFamily = catalog.resolve(base, os("HyperOS", 3))
        assertEquals(ProfileMatch.BASE, otherFamily.match)
        assertNull(otherFamily.selectedVersion)
        assertEquals(base, otherFamily.profile)
    }

    @Test
    fun genericProfileNeverResolvesAVersionProfile() {
        val catalog = catalog(
            "generic/versions/none.json" to versionJson(
                """{"family":"Android","major":16}""",
                """"manual":["must not be used"]""",
            ),
        )
        val resolved = catalog.resolve(catalog.generic, os("Android", 16))
        assertEquals(ProfileMatch.GENERIC, resolved.match)
        assertNull(resolved.selectedVersion)
    }

    @Test
    fun genericRoutesAreInheritedAndVersionOverridesRouteManuals() {
        val genericWithRoutes = """
            {"schemaVersion":3,"id":"generic","match":{"manufacturer":[],"brand":[]},
             "routes":{
               "battery":{"candidates":[{"action":"generic.BATTERY"}],
                 "manual":["generic battery"],"verifiedOn":["generic"]},
               "appDetails":{"candidates":[{"action":"generic.DETAILS"}],
                 "manual":["generic details"]}
             },
             "backgroundPopup":{"required":"no"},$powerSave}
        """.trimIndent()
        val vendorWithRoute = """
            {"schemaVersion":3,"id":"xiaomi",
             "match":{"manufacturer":["xiaomi"],"brand":["redmi"]},
             "routes":{
               "battery":{"candidates":[{"action":"base.BATTERY"}]},
               "autostart":{"candidates":[{"action":"base.AUTOSTART"}]}
             },
             "backgroundPopup":{"required":"yes","manual":["popup manual"]},$powerSave}
        """.trimIndent()
        val catalog = VendorCatalog.parseDirectory(
            mapOf(
                "generic.json" to genericWithRoutes,
                "xiaomi/vendor.json" to vendorWithRoute,
                "xiaomi/versions/hyperos-3.json" to versionJson(
                    """{"family":"HyperOS","major":3}""",
                    """"routes":{"battery":{
                       "candidates":[{"action":"v3.BATTERY"}],
                       "manual":["v3 battery"],"verifiedOn":["v3"]}}""",
                ),
            ),
        )
        val base = catalog.profileFor(PhoneVendor.XIAOMI)
        assertEquals("base.BATTERY", base.routes.getValue(RouteKey.BATTERY).single().action)
        assertEquals(listOf("generic battery"), base.routeManuals.getValue(RouteKey.BATTERY).map { it.text })
        assertEquals(listOf("generic"), base.routeVerifiedOn.getValue(RouteKey.BATTERY))
        assertEquals("generic.DETAILS", base.routes.getValue(RouteKey.APP_DETAILS).single().action)
        assertEquals(
            listOf("generic details"),
            base.routeManuals.getValue(RouteKey.APP_DETAILS).map { it.text },
        )

        val v3 = catalog.resolve(base, os("HyperOS", 3)).profile
        assertEquals("v3.BATTERY", v3.routes.getValue(RouteKey.BATTERY).single().action)
        assertEquals(listOf("v3 battery"), v3.routeManuals.getValue(RouteKey.BATTERY).map { it.text })
        assertEquals(listOf("v3"), v3.routeVerifiedOn.getValue(RouteKey.BATTERY))
        assertEquals(base.routes.getValue(RouteKey.AUTOSTART), v3.routes.getValue(RouteKey.AUTOSTART))
        assertEquals(base.routes.getValue(RouteKey.APP_DETAILS), v3.routes.getValue(RouteKey.APP_DETAILS))
        assertEquals(
            listOf("generic details"),
            v3.routeManuals.getValue(RouteKey.APP_DETAILS).map { it.text },
        )
    }

    @Test
    fun versionOverrideMergesRoutesAndInheritsUnspecifiedFields() {
        val catalog = catalog(
            "xiaomi/vendor.json" to xiaomiBase("app.x.BaseHooks"),
            "xiaomi/versions/hyperos-3.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"hooksClass":"app.x.V3Hooks",
                 "routes":{"autostart":{"candidates":[{"action":"v3.AUTOSTART"}]}}""",
            ),
            "xiaomi/versions/hyperos-2.json" to versionJson(
                """{"family":"HyperOS","major":2}""",
                """"routes":{"autostart":{"candidates":[{"action":"v2.AUTOSTART"}]}}""",
            ),
        )
        val base = catalog.profileFor(PhoneVendor.XIAOMI)
        val v3 = catalog.resolve(base, os("HyperOS", 3)).profile
        assertEquals("app.x.V3Hooks", v3.hooksClass)
        assertEquals("v3.AUTOSTART", v3.routes.getValue(RouteKey.AUTOSTART).single().action)
        assertEquals(listOf("base manual"), v3.manual.map { it.text })
        assertEquals(base.backgroundPopup, v3.backgroundPopup)

        val v2 = catalog.resolve(base, os("HyperOS", 2)).profile
        assertEquals("app.x.BaseHooks", v2.hooksClass)
        assertEquals("v2.AUTOSTART", v2.routes.getValue(RouteKey.AUTOSTART).single().action)
    }

    @Test
    fun directoryParsesIdsMatchHooksAndVersionProps() {
        val catalog = catalog(
            "xiaomi/vendor.json" to xiaomiBase("app.x.XiaomiHooks"),
            "xiaomi/versions/hyperos-3.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"manual":["v3 manual"]""",
            ),
        )
        val xiaomi = catalog.profileFor(PhoneVendor.XIAOMI)
        assertEquals(PhoneVendor("xiaomi"), xiaomi.vendor)
        assertEquals("app.x.XiaomiHooks", xiaomi.hooksClass)
        assertEquals(1, catalog.versionsFor(PhoneVendor.XIAOMI).size)
        assertEquals(PhoneVendor.XIAOMI, xiaomi.vendor)
    }

    @Test
    fun openSourceContributorCanAddANewVendorByDataOnly() {
        val catalog = VendorCatalog.parseDirectory(
            mapOf(
                "generic.json" to generic,
                "oneplus/vendor.json" to """
                    {"schemaVersion":3,"id":"oneplus",
                     "match":{"manufacturer":["oneplus"],"brand":["oneplus"]},
                     "backgroundPopup":{"required":"no"},$powerSave}
                """.trimIndent(),
            ),
        )
        val profile = catalog.profileFor("OnePlus", "OnePlus")
        assertEquals("oneplus", profile.vendor.id)
        assertEquals(PhoneVendor("oneplus"), catalog.profileFor(PhoneVendor("oneplus")).vendor)
    }

    @Test
    fun versionPropsAndSdkMapAreParsedStrictly() {
        val vendor = """
            {"schemaVersion":3,"id":"honor",
             "match":{"manufacturer":["honor"],"brand":["honor"]},
             "hooksClass":"app.x.HonorHooks",
             "versionProps":["ro.build.version.magic","msc.config.magic.version"],
             "sdkVersions":{"36":{"family":"MagicOS","major":10},"35":{"family":"MagicOS","major":9,"minor":1}},
             "backgroundPopup":{"required":"no"},$powerSave}
        """.trimIndent()
        val catalog = VendorCatalog.parseDirectory(
            mapOf("generic.json" to generic, "honor/vendor.json" to vendor),
        )
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        assertEquals(
            listOf("ro.build.version.magic", "msc.config.magic.version"),
            honor.versionProps,
        )
        assertEquals(VendorVersionSpec("MagicOS", 10), honor.sdkVersions.getValue(36))
        assertEquals(VendorVersionSpec("MagicOS", 9, 1), honor.sdkVersions.getValue(35))
        assertEquals("app.x.HonorHooks", honor.hooksClass)
    }

    @Test
    fun invalidSdkMapIsRejected() {
        val vendor = """
            {"schemaVersion":3,"id":"honor",
             "match":{"manufacturer":["honor"],"brand":["honor"]},
             "sdkVersions":{"abc":{"family":"MagicOS","major":10}},
             "backgroundPopup":{"required":"no"},$powerSave}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(mapOf("generic.json" to generic, "honor/vendor.json" to vendor))
        }
        val missingMajor = """
            {"schemaVersion":3,"id":"honor",
             "match":{"manufacturer":["honor"],"brand":["honor"]},
             "sdkVersions":{"36":{"family":"MagicOS"}},
             "backgroundPopup":{"required":"no"},$powerSave}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                mapOf("generic.json" to generic, "honor/vendor.json" to missingMajor),
            )
        }
    }

    @Test
    fun directoryValidationRejectsInconsistentFiles() {
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(mapOf("xiaomi/vendor.json" to xiaomiBase()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                mapOf(
                    "generic.json" to generic,
                    "xiaomi/vendor.json" to xiaomiBase("app.x.Hooks"),
                    "xiaomi/versions/hyperos-3b.json" to versionJson(
                        """{"family":"HyperOS","major":3}""",
                        """"manual":["one"]""",
                    ),
                    "scalars/versions/dup.json" to versionJson(
                        """{"family":"HyperOS","major":3}""",
                        """"manual":["two"]""",
                    ),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                mapOf(
                    "generic.json" to generic,
                    "xiaomi/vendor.json" to xiaomiBase(),
                    "xiaomi/versions/bad.json" to versionJson(
                        """{"family":"HyperOS","major":3}""",
                        """"manual":["one"],"unexpected":true""",
                    ),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                mapOf(
                    "generic.json" to generic,
                    "xiaomi/vendor.json" to xiaomiBase(),
                    "unknown.json" to generic,
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                mapOf(
                    "generic.json" to generic,
                    "xiaomi/vendor.json" to xiaomiBase(),
                    "oneplus/vendor.json" to """
                        {"schemaVersion":3,"id":"oneplus",
                         "match":{"manufacturer":["oneplus"],"brand":[]},
                         "backgroundPopup":{"required":"no"},$powerSave}
                    """.trimIndent(),
                    "redmi/vendor.json" to """
                        {"schemaVersion":3,"id":"redmi",
                         "match":{"manufacturer":["xiaomi"],"brand":[]},
                         "backgroundPopup":{"required":"no"},$powerSave}
                    """.trimIndent(),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                mapOf(
                    "generic.json" to generic,
                    "xiaomi/vendor.json" to xiaomiBase(),
                    "xiaomi/versions/bad.json" to """
                        {"schemaVersion":3,"os":{"family":"HyperOS","major":3},
                         "routes":{"autostart":{"candidates":[{"action":"x","os":{"sdkMin":35,"sdkMax":33}}]}}}
                    """.trimIndent(),
                ),
            )
        }
    }

    @Test
    fun duplicateVersionProfileIsRejected() {
        val docs = mapOf(
            "generic.json" to generic,
            "xiaomi/vendor.json" to xiaomiBase(),
            "xiaomi/versions/hyperos-3-a.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"manual":["one"]""",
            ),
            "xiaomi/versions/hyperos-3-b.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                """"manual":["two"]""",
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(docs)
        }
    }

    @Test
    fun versionFileRequiresAtLeastOneOverrideOrHook() {
        val docs = mapOf(
            "generic.json" to generic,
            "xiaomi/vendor.json" to xiaomiBase(),
            "xiaomi/versions/hyperos-3.json" to versionJson(
                """{"family":"HyperOS","major":3}""",
                "",
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(docs)
        }
    }

    @Test
    fun sdkConditionIsExactAndOrthogonalToRomConditions() {
        val condition = VendorOsCondition(sdkMin = 33)
        assertTrue(condition.matches(PhoneOsVersion("MagicOS", 10, 0, 33, "x", PhoneOsVersion.Source.DISPLAY)))
        assertFalse(condition.matches(PhoneOsVersion("MagicOS", 10, 0, 32, "x", PhoneOsVersion.Source.DISPLAY)))
        assertFalse(condition.matches(VendorVersion.parse("MagicOS 10")))
        val bounded = VendorOsCondition(sdkMin = 33, sdkMax = 35, families = setOf("MagicOS"), majorMin = 9)
        assertTrue(bounded.matches(PhoneOsVersion("MagicOS", 9, 0, 34, "x", PhoneOsVersion.Source.DISPLAY)))
        assertFalse(bounded.matches(PhoneOsVersion("MagicOS", 10, 0, 36, "x", PhoneOsVersion.Source.DISPLAY)))
        assertFalse(bounded.matches(PhoneOsVersion("ColorOS", 9, 0, 34, "x", PhoneOsVersion.Source.DISPLAY)))
        assertFalse(bounded.matches(PhoneOsVersion.UNKNOWN))
    }
}
