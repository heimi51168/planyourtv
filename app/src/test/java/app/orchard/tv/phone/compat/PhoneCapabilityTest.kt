package app.orchard.tv.phone.compat

import app.orchard.tv.phone.setup.PhoneProvisioner
import app.orchard.tv.phone.setup.ShellResult
import app.orchard.tv.phone.setup.ShellRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCapabilityTest {
    private val powerSave = """
        "powerSave":{"support":"unsupported","packages":[],"verifiedOn":[],"reason":"not measured"}
    """.trimIndent()
    private val popupNo = """"backgroundPopup":{"required":"no"}"""
    private val generic = """
        {"schemaVersion":3,"id":"generic","match":{"manufacturer":[],"brand":[]},
         "capabilities":{
           "commonPermissions":{
             "required":"yes",
             "state":{"probe":"unknown"},
             "provision":[
               {"os":{"sdkMin":33},"shell":[
                 {"cmd":"pm grant {package} android.permission.POST_NOTIFICATIONS",
                  "verify":"dumpsys package {package} | grep -q granted=true",
                  "declaredPermission":"android.permission.POST_NOTIFICATIONS"}
               ]},
               {"shell":[
                 {"cmd":"appops set {package} WRITE_SETTINGS allow",
                  "verify":"appops get {package} WRITE_SETTINGS | grep -q allow"}
               ]}
             ]
           }
         },
         "packageRoles":{"systemSettings":["com.android.settings"],
                         "childSafeSettingsScreens":["WifiSettingsActivity"],
                         "essentialGallery":["com.android.gallery3d"]},
         $popupNo,$powerSave}
    """.trimIndent()

    private fun os(sdk: Int) = PhoneOsVersion("MagicOS", 10, 0, sdk, "x", PhoneOsVersion.Source.SYSTEM_PROPERTY)

    @Test
    fun shippedCatalogParsesCapabilitiesAndInheritsCommonPermissions() {
        val catalog = VendorCatalog.loadDirectory(java.io.File("src/phone/assets/phone-vendors"))
        val genericCommon = catalog.generic.capabilities.getValue(CapabilityId.COMMON_PERMISSIONS)
        assertEquals(CapabilityRequirement.YES, genericCommon.required)
        assertTrue(genericCommon.provision.any { step -> step.shell.any { it.cmd.contains("appops set") } })
        assertTrue(
            genericCommon.provision.any { step ->
                step.shell.any { it.cmd.contains("android.permission.RECORD_AUDIO") }
            },
        )
        assertTrue(
            genericCommon.provision.any { step ->
                step.shell.any { it.cmd.contains("set-home-activity") }
            },
        )
        assertTrue(
            genericCommon.provision.any { step ->
                step.shell.any { it.cmd.contains("android.app.role.HOME") }
            },
        )
        assertTrue(
            genericCommon.provision.any { step ->
                step.os?.sdkMax == 32 &&
                    step.shell.any { it.cmd.contains("POST_NOTIFICATION allow") } &&
                    step.shell.all { it.optional }
            },
        )
        val honor = catalog.profileFor(PhoneVendor.HONOR)
        assertNotNull(honor.capabilities[CapabilityId.COMMON_PERMISSIONS])
        assertEquals(
            CapabilityRequirement.YES,
            honor.capabilities.getValue(CapabilityId.VOICE_ASSISTANT).required,
        )
        assertEquals(
            CapabilityRequirement.UNKNOWN,
            catalog.generic.capabilities.getValue(CapabilityId.VOICE_ASSISTANT).required,
        )
        // Legacy fields are exposed as capabilities too.
        assertNotNull(honor.capabilities[CapabilityId.AUTOSTART])
        assertNotNull(honor.capabilities[CapabilityId.BACKGROUND_POPUP])
        assertNotNull(honor.capabilities[CapabilityId.DEVICE_OWNER_ACCOUNTS])
        assertNotNull(honor.capabilities[CapabilityId.USER_ACCOUNTS])
        // Legacy powerSave data is derived into the capability model too.
        assertEquals(
            CapabilityRequirement.NO,
            honor.capabilities.getValue(CapabilityId.POWER_SAVE).required,
        )
        val vivoPowerSave = catalog.profileFor(PhoneVendor.VIVO)
            .capabilities.getValue(CapabilityId.POWER_SAVE)
        assertEquals(CapabilityRequirement.UNKNOWN, vivoPowerSave.required)
        assertTrue(vivoPowerSave.provision.any { step -> step.manual.isNotEmpty() })
        assertEquals(
            BackgroundPopupRequirement.YES,
            honor.backgroundPopup.required,
        )
        // Package roles: generic defaults inherited, vendor keywords override nothing generic.
        assertTrue(honor.packageRoles[PackageRole.SYSTEM_SETTINGS].orEmpty().contains("com.android.settings"))
        assertTrue(honor.packageRoles[PackageRole.CHILD_SAFE_SETTINGS_SCREENS].orEmpty().contains("WifiSettingsActivity"))
        assertEquals(listOf("hihonor", "honor", "magicos"), honor.packageRoles[PackageRole.BRAND_PACKAGE_KEYWORDS])
    }

    @Test
    fun directoryCapabilityOverrideAndRoleOverrideMerge() {
        val catalog = VendorCatalog.parseDirectory(
            mapOf(
                "generic.json" to generic,
                "honor/vendor.json" to """
                    {"schemaVersion":3,"id":"honor",
                     "match":{"manufacturer":["honor"],"brand":["honor"]},
                     "backgroundPopup":{"required":"no"},
                     "packageRoles":{"brandPackageKeywords":["hihonor","honor"]},
                     $powerSave}
                """.trimIndent(),
                "honor/versions/magicos-10.json" to """
                    {"schemaVersion":3,"os":{"family":"MagicOS","major":10},
                     "capabilities":{
                       "backgroundPopup":{
                         "required":"yes",
                         "state":{"probe":"permission","permission":"com.huawei.permission.POPUP_BACKGROUND_WINDOW"},
                         "provision":[{"manual":["设置 → 允许"]}],
                         "verifiedOn":["NDL-W09 / MagicOS 10"]
                       }
                     },
                     "packageRoles":{"brandPackageKeywords":["magicos"]}}
                """.trimIndent(),
            ),
        )
        val base = catalog.profileFor(PhoneVendor.HONOR)
        assertNotNull(base.capabilities[CapabilityId.COMMON_PERMISSIONS])
        assertEquals(listOf("hihonor", "honor"), base.packageRoles[PackageRole.BRAND_PACKAGE_KEYWORDS])
        val resolved = catalog.resolve(base, os(36))
        assertEquals(ProfileMatch.EXACT, resolved.match)
        val popup = resolved.profile.capabilities.getValue(CapabilityId.BACKGROUND_POPUP)
        assertEquals(CapabilityRequirement.YES, popup.required)
        assertEquals("com.huawei.permission.POPUP_BACKGROUND_WINDOW", popup.state.permission)
        assertEquals(listOf("NDL-W09 / MagicOS 10"), popup.verifiedOn)
        assertEquals(listOf("magicos"), resolved.profile.packageRoles[PackageRole.BRAND_PACKAGE_KEYWORDS])
        // generic inherited role survives vendor/version override of a different role
        assertEquals(
            listOf("com.android.gallery3d"),
            resolved.profile.packageRoles[PackageRole.ESSENTIAL_GALLERY],
        )
        assertNotNull(resolved.profile.capabilities[CapabilityId.COMMON_PERMISSIONS])
    }

    @Test
    fun invalidCapabilityShapesAreRejected() {
        fun bad(capability: String): Map<String, String> = mapOf(
            "generic.json" to """
                {"schemaVersion":3,"id":"generic","match":{"manufacturer":[],"brand":[]},
                 "capabilities":{"autostart":$capability},$popupNo,$powerSave}
            """.trimIndent(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(bad("""{"required":"yes","provision":[]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"required":"unknown","state":{"probe":"permission"},"provision":[{"manual":["x"]}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"required":"unknown","provision":[{"shell":[{"cmd":"a","verify":"b"}],"manual":["x"]}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"required":"unknown","provision":[{"shell":[{"cmd":"a"}]}]}"""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VendorCatalog.parseDirectory(
                bad("""{"required":"unknown","provision":[{"manual":["x"]}],"bogus":true}"""),
            )
        }
    }

    @Test
    fun provisionShellFiltersBySdkAndDeclaredPermissionAndVerifiesReadBack() {
        val catalog = VendorCatalog.parseDirectory(
            mapOf(
                "generic.json" to generic,
                "honor/vendor.json" to """
                    {"schemaVersion":3,"id":"honor",
                     "match":{"manufacturer":["honor"],"brand":["honor"]},
                     $popupNo,$powerSave}
                """.trimIndent(),
            ),
        )
        val capability = catalog.profileFor(PhoneVendor.HONOR)
            .capabilities.getValue(CapabilityId.COMMON_PERMISSIONS)
        val executed = ArrayList<String>()
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult {
                executed.add(command)
                return ShellResult(command, 0, "ok", "")
            }
        }
        // sdk 32: POST_NOTIFICATIONS step filtered out; WRITE_SETTINGS runs cmd + verify.
        val result = PhoneProvisioner.provisionShell(
            packageName = "com.planyourtv.phone",
            declaredPermissions = setOf("android.permission.POST_NOTIFICATIONS"),
            capabilityId = CapabilityId.COMMON_PERMISSIONS,
            capability = capability,
            osVersion = os(32),
            shellRunner = runner,
        )
        assertEquals(1, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals(
            listOf(
                "appops set com.planyourtv.phone WRITE_SETTINGS allow",
                "appops get com.planyourtv.phone WRITE_SETTINGS | grep -q allow",
            ),
            executed,
        )
    }

    @Test
    fun provisionShellSkipsUndeclaredAndReportsVerifyFailure() {
        val catalog = VendorCatalog.parseDirectory(
            mapOf(
                "generic.json" to generic,
                "honor/vendor.json" to """
                    {"schemaVersion":3,"id":"honor",
                     "match":{"manufacturer":["honor"],"brand":["honor"]},
                     $popupNo,$powerSave}
                """.trimIndent(),
            ),
        )
        val capability = catalog.profileFor(PhoneVendor.HONOR)
            .capabilities.getValue(CapabilityId.COMMON_PERMISSIONS)

        // sdk 36 but POST_NOTIFICATIONS is not declared -> command skipped, WRITE step still runs.
        val skipped = PhoneProvisioner.provisionShell(
            packageName = "pkg",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.COMMON_PERMISSIONS,
            capability = capability,
            osVersion = os(36),
            shellRunner = object : ShellRunner {
                override fun exec(command: String): ShellResult {
                    if (command.startsWith("appops set")) return ShellResult(command, 0, "", "")
                    if (command.contains("grep -q allow")) return ShellResult(command, 0, "", "")
                    error("must not run: $command")
                }
            },
        )
        assertEquals(1, skipped.skipped)
        assertEquals(1, skipped.succeeded)

        val failing = PhoneProvisioner.provisionShell(
            packageName = "pkg",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.COMMON_PERMISSIONS,
            capability = capability,
            osVersion = os(36),
            shellRunner = object : ShellRunner {
                override fun exec(command: String): ShellResult =
                    if (command.startsWith("appops set")) {
                        ShellResult(command, 0, "", "")
                    } else {
                        ShellResult(command, 1, "", "no allow")
                    }
            },
        )
        assertEquals(0, failing.succeeded)
        assertEquals(1, failing.failed)
        assertFalse(failing.ready)
        assertTrue(failing.failures.single().contains("verify exit 1"))
    }

    @Test
    fun honorVoiceAssistantCapabilityDisablesMagicVoiceAndVerifiesReadBack() {
        val catalog = VendorCatalog.loadDirectory(java.io.File("src/phone/assets/phone-vendors"))
        val capability = catalog.profileFor(PhoneVendor.HONOR)
            .capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(CapabilityRequirement.YES, capability.required)
        assertEquals(CapabilityProbeKind.SHELL, capability.state.kind)
        assertEquals("package:com.hihonor.magicvoice", capability.state.expect)
        assertTrue(capability.verifiedOn.isNotEmpty())
        val executed = ArrayList<String>()
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult {
                executed.add(command)
                val stdout = if (command.startsWith("pm list packages -d")) {
                    "package:com.hihonor.magicvoice"
                } else {
                    ""
                }
                return ShellResult(command, 0, stdout, "")
            }
        }
        val result = PhoneProvisioner.provisionShell(
            packageName = "com.planyourtv.phone",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.VOICE_ASSISTANT,
            capability = capability,
            osVersion = os(36),
            shellRunner = runner,
        )
        assertEquals(1, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals(
            listOf(
                "pm disable-user --user 0 com.hihonor.magicvoice",
                "pm list packages -d | grep -q '^package:com\\.hihonor\\.magicvoice$'",
            ),
            executed,
        )
        assertEquals(1, result.manualSteps.size)
    }

    @Test
    fun xiaomiVoiceAssistantCapabilityUninstallsVoicePackagesAndVerifiesReadBack() {
        val catalog = VendorCatalog.loadDirectory(java.io.File("src/phone/assets/phone-vendors"))
        val capability = catalog.profileFor(PhoneVendor.XIAOMI)
            .capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(CapabilityRequirement.YES, capability.required)
        assertEquals(CapabilityProbeKind.SHELL, capability.state.kind)
        assertEquals("removed", capability.state.expect)
        assertTrue(capability.verifiedOn.isNotEmpty())
        val executed = ArrayList<String>()
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult {
                executed.add(command)
                return ShellResult(command, 0, "", "")
            }
        }
        val result = PhoneProvisioner.provisionShell(
            packageName = "com.planyourtv.phone",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.VOICE_ASSISTANT,
            capability = capability,
            osVersion = os(35),
            shellRunner = runner,
        )
        assertEquals(2, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals(
            listOf(
                "pm uninstall -k --user 0 com.miui.voiceassist 2>/dev/null || true",
                "pm list packages -u | grep -q '^package:com\\.miui\\.voiceassist$' && ! pm list packages | grep -q '^package:com\\.miui\\.voiceassist$'",
                "pm uninstall -k --user 0 com.miui.voicetrigger 2>/dev/null || true",
                "pm list packages -u | grep -q '^package:com\\.miui\\.voicetrigger$' && ! pm list packages | grep -q '^package:com\\.miui\\.voicetrigger$'",
            ),
            executed,
        )
        assertEquals(1, result.manualSteps.size)
    }

    @Test
    fun oppoVoiceAssistantCapabilityDisablesBreenoAndWakeupAndVerifiesReadBack() {
        val catalog = VendorCatalog.loadDirectory(java.io.File("src/phone/assets/phone-vendors"))
        val capability = catalog.profileFor(PhoneVendor.OPPO)
            .capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(CapabilityRequirement.YES, capability.required)
        assertEquals(CapabilityProbeKind.SHELL, capability.state.kind)
        assertEquals("both-disabled", capability.state.expect)
        assertTrue(capability.verifiedOn.isNotEmpty())
        val executed = ArrayList<String>()
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult {
                executed.add(command)
                return ShellResult(command, 0, "", "")
            }
        }
        val result = PhoneProvisioner.provisionShell(
            packageName = "com.planyourtv.phone",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.VOICE_ASSISTANT,
            capability = capability,
            osVersion = os(34),
            shellRunner = runner,
        )
        assertEquals(2, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals(
            listOf(
                "pm disable-user --user 0 com.heytap.speechassist",
                "pm list packages -d | grep -q '^package:com\\.heytap\\.speechassist$'",
                "pm disable-user --user 0 com.oplus.ovoicemanager.wakeup",
                "pm list packages -d | grep -q '^package:com\\.oplus\\.ovoicemanager\\.wakeup$'",
            ),
            executed,
        )
        assertEquals(1, result.manualSteps.size)
    }

    @Test
    fun vivoVoiceAssistantCapabilityDisablesCopilotAndVerifiesReadBack() {
        val catalog = VendorCatalog.loadDirectory(java.io.File("src/phone/assets/phone-vendors"))
        val capability = catalog.profileFor(PhoneVendor.VIVO)
            .capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(CapabilityRequirement.YES, capability.required)
        assertEquals(CapabilityProbeKind.SHELL, capability.state.kind)
        assertEquals("package:com.vivo.ai.copilot", capability.state.expect)
        assertTrue(capability.verifiedOn.isNotEmpty())
        val executed = ArrayList<String>()
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult {
                executed.add(command)
                return ShellResult(command, 0, "", "")
            }
        }
        val result = PhoneProvisioner.provisionShell(
            packageName = "com.planyourtv.phone",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.VOICE_ASSISTANT,
            capability = capability,
            osVersion = os(36),
            shellRunner = runner,
        )
        assertEquals(1, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals(
            listOf(
                "pm disable-user --user 0 com.vivo.ai.copilot",
                "pm list packages -d | grep -q '^package:com\\.vivo\\.ai\\.copilot$'",
            ),
            executed,
        )
        assertEquals(2, result.manualSteps.size)
    }

    @Test
    fun huaweiVoiceAssistantCapabilityDisablesVassistantAndVerifiesReadBack() {
        val catalog = VendorCatalog.loadDirectory(java.io.File("src/phone/assets/phone-vendors"))
        val capability = catalog.profileFor(PhoneVendor.HUAWEI)
            .capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(CapabilityRequirement.YES, capability.required)
        assertEquals(CapabilityProbeKind.SHELL, capability.state.kind)
        assertEquals("package:com.huawei.vassistant", capability.state.expect)
        assertTrue(capability.verifiedOn.isNotEmpty())
        val executed = ArrayList<String>()
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult {
                executed.add(command)
                return ShellResult(command, 0, "", "")
            }
        }
        val result = PhoneProvisioner.provisionShell(
            packageName = "com.planyourtv.phone",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.VOICE_ASSISTANT,
            capability = capability,
            osVersion = os(31),
            shellRunner = runner,
        )
        assertEquals(1, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals(
            listOf(
                "pm disable-user --user 0 com.huawei.vassistant",
                "pm list packages -d | grep -q '^package:com\\.huawei\\.vassistant$'",
            ),
            executed,
        )
        assertEquals(1, result.manualSteps.size)
    }

    @Test
    fun lenovoVoiceAssistantCapabilityDisablesLeVoiceAndVerifiesReadBack() {
        val catalog = VendorCatalog.loadDirectory(java.io.File("src/phone/assets/phone-vendors"))
        val capability = catalog.profileFor(PhoneVendor.LENOVO)
            .capabilities.getValue(CapabilityId.VOICE_ASSISTANT)
        assertEquals(CapabilityRequirement.YES, capability.required)
        assertEquals(CapabilityProbeKind.SHELL, capability.state.kind)
        assertEquals("both-disabled", capability.state.expect)
        assertTrue(capability.verifiedOn.isNotEmpty())
        val executed = ArrayList<String>()
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult {
                executed.add(command)
                return ShellResult(command, 0, "", "")
            }
        }
        val result = PhoneProvisioner.provisionShell(
            packageName = "com.planyourtv.phone",
            declaredPermissions = emptySet(),
            capabilityId = CapabilityId.VOICE_ASSISTANT,
            capability = capability,
            osVersion = os(34),
            shellRunner = runner,
        )
        assertEquals(2, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals(
            listOf(
                "pm disable-user --user 0 com.lenovo.levoice_agent",
                "pm list packages -d | grep -q '^package:com\\.lenovo\\.levoice_agent$'",
                "pm disable-user --user 0 com.lenovo.levoice.trigger",
                "pm list packages -d | grep -q '^package:com\\.lenovo\\.levoice\\.trigger$'",
            ),
            executed,
        )
        assertEquals(1, result.manualSteps.size)
    }

    @Test
    fun manualStepsAreReturnedEvenWhenShellSucceeds() {
        val capability = SetupCapability(
            required = CapabilityRequirement.YES,
            provision = listOf(
                CapabilityProvision(
                    shell = listOf(ShellCommand("do-it", "check-it")),
                ),
                CapabilityProvision(
                    manual = listOf("设置 → 允许"),
                ),
            ),
        )
        val result = PhoneProvisioner.provisionShell(
            "pkg",
            emptySet(),
            CapabilityId.BACKGROUND_POPUP,
            capability,
            os(36),
            object : ShellRunner {
                override fun exec(command: String): ShellResult =
                    ShellResult(command, 0, "", "")
            },
        )
        assertEquals(1, result.succeeded)
        assertEquals(listOf("设置 → 允许"), result.manualSteps)
    }
}
