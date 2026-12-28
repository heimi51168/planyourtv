package app.orchard.tv.phone.compat

/** Capability ids shared by the vendor catalog, setup executor and status page. */
enum class CapabilityId(val id: String) {
    COMMON_PERMISSIONS("commonPermissions"),
    AUTOSTART("autostart"),
    BACKGROUND_POPUP("backgroundPopup"),
    DEVICE_OWNER_ACCOUNTS("deviceOwnerAccounts"),
    USER_ACCOUNTS("userAccounts"),
    NAVIGATION_MODE("navigationMode"),
    POWER_SAVE("powerSave"),
    VOICE_ASSISTANT("voiceAssistant");

    companion object {
        fun fromId(id: String): CapabilityId? = entries.firstOrNull { it.id == id }
    }
}

/** Whether a vendor needs the capability; [UNKNOWN] means not measured yet. */
enum class CapabilityRequirement(val id: String) {
    YES("yes"),
    NO("no"),
    UNKNOWN("unknown");

    companion object {
        fun fromId(id: String): CapabilityRequirement? = entries.firstOrNull { it.id == id }
    }
}

/** How the capability's grant state can be read; no readable probe is [UNKNOWN]. */
enum class CapabilityProbeKind(val id: String) {
    PERMISSION("permission"),
    APPOPS("appops"),
    SETTING("setting"),
    SHELL("shell"),
    NAVIGATION("navigation"),
    API("api"),
    HOOK("hook"),
    UNKNOWN("unknown");

    companion object {
        fun fromId(id: String): CapabilityProbeKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * State probe declaration. The executor only reports a real reading; an unreadable probe stays
 * unknown and the UI must not paint it green.
 */
data class CapabilityProbe(
    val kind: CapabilityProbeKind,
    val permission: String? = null,
    val appOp: String? = null,
    val setting: String? = null,
    val shell: String? = null,
    val expect: String? = null,
)

/**
 * One shell command plus its mandatory read-back verification.
 *
 * [optional] failures are logged and listed but do not make the capability fail. [declaredPermission]
 * skips the step on flavors/builds whose manifest does not declare that permission.
 */
data class ShellCommand(
    val cmd: String,
    val verify: String,
    val optional: Boolean = false,
    val declaredPermission: String? = null,
)

/** One ordered provisioning step; exactly one of [shell], [route], [manual] is populated. */
data class CapabilityProvision(
    val os: VendorOsCondition? = null,
    val shell: List<ShellCommand> = emptyList(),
    val route: VendorRoute? = null,
    val manual: List<String> = emptyList(),
)

/**
 * A vendor capability (permission, autostart, background pop-up, account page ...).
 *
 * [provision] steps are tried in order; route candidates are resolved and opened by the UI,
 * shell steps are executed by the Shizuku/ADB provisioner, and [manual] always remains as the
 * documented path for the user. [verifiedOn] records measured devices/ROMs.
 */
data class SetupCapability(
    val required: CapabilityRequirement,
    val state: CapabilityProbe = CapabilityProbe(CapabilityProbeKind.UNKNOWN),
    val provision: List<CapabilityProvision> = emptyList(),
    val verifiedOn: List<String> = emptyList(),
)