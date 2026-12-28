package app.orchard.tv.phone.compat

/** Settings screens a vendor profile can route to. The ids are the JSON route keys. */
enum class RouteKey(val id: String) {
    AUTOSTART("autostart"),
    BATTERY("battery"),
    BACKGROUND_POPUP("backgroundPopup"),
    ACCOUNTS("accounts"),

    /** The ordinary system account list (Android's Users & accounts page). */
    USER_ACCOUNTS("userAccounts"),

    /**
     * The phone quick tile's mobile-network / mobile-data settings page. Candidates are implicit
     * settings actions, tried in order; the phone panel picks the first whose resolved screen the
     * child guard allows (Honor MagicOS 8 needs NETWORK_OPERATOR_SETTINGS first because
     * WIRELESS_SETTINGS is redirected to the HWSettings root).
     */
    MOBILE_DATA("mobileData"),

    /** The status page's permission and default-home settings rows. */
    HOME("home"),
    ACCESSIBILITY("accessibility"),
    NOTIFICATION_LISTENER("notificationListener"),
    NOTIFICATIONS("notifications"),
    USAGE_ACCESS("usageAccess"),
    OVERLAY("overlay"),
    INSTALL_APPS("installApps"),

    /** This app's own details page; also the manual fallback for microphone and generic rows. */
    APP_DETAILS("appDetails");

    companion object {
        /** Null for a key the app does not know; the catalog treats that as a data error. */
        fun fromId(id: String): RouteKey? = entries.firstOrNull { it.id == id }
    }
}

/**
 * An exact ROM/SDK range a route or manual step applies to.
 *
 * ROM family and major come from [VendorVersion.parse] or [PhoneOsVersion]. A condition with a
 * family never matches a device whose version carries no family, and a condition with a major
 * bound never matches an unparsable ROM version: there is no "closest version" fallback for a
 * single route condition, and an unmatched route is not tried. SDK bounds are exact and
 * orthogonal (`Build.VERSION.SDK_INT` is always readable).
 */
data class VendorOsCondition(
    val families: Set<String> = emptySet(),
    val majorMin: Int? = null,
    val majorMax: Int? = null,
    val sdkMin: Int? = null,
    val sdkMax: Int? = null,
) {
    fun matches(version: VendorVersion): Boolean {
        if (sdkMin != null || sdkMax != null) return false
        return matchesRom(version.family, version.major)
    }

    /** Same predicate for the device version detected from ROM properties or the SDK map. */
    fun matches(version: PhoneOsVersion): Boolean {
        if (sdkMin != null && version.sdkInt < sdkMin) return false
        if (sdkMax != null && version.sdkInt > sdkMax) return false
        return matchesRom(version.family, version.major)
    }

    private fun matchesRom(familyName: String?, majorValue: Int?): Boolean {
        if (families.isNotEmpty()) {
            val family = familyName ?: return false
            if (families.none { it.equals(family, ignoreCase = true) }) return false
        }
        if (majorMin == null && majorMax == null) return true
        val major = majorValue ?: return false
        if (majorMin != null && major < majorMin) return false
        if (majorMax != null && major > majorMax) return false
        return true
    }
}

/**
 * One candidate settings screen.
 *
 * Candidates are tried in the order the table lists them; the probe re-checks that the screen
 * resolves on this device before the UI offers it. [query] is the string the settings search
 * page expects in its "query" extra. [data] and the values of [extras] may use the tokens
 * `{package}` (this app) and `{popupPermission}` (the profile's
 * [VendorBackgroundPopup.permission]); a candidate that needs a permission the profile does not
 * define is skipped and logged, never started half-filled.
 */
data class VendorRoute(
    val action: String?,
    val packageName: String?,
    val component: String?,
    val category: String? = null,
    val query: String? = null,
    val data: String? = null,
    val extras: Map<String, String> = emptyMap(),
    val os: VendorOsCondition? = null,
)

/**
 * Behaviour that cannot be expressed as an intent.
 *
 * A null flag means "not measured on this vendor yet". The UI must render it as unknown instead
 * of assuming either direction; only a real-device test may set a value.
 */
data class VendorFlags(
    val resetsAccessibilityOnBoot: Boolean? = null,
    /**
     * Whether this ROM trims an excluded own task when a floating window opens from Recents
     * (Honor MagicOS 10, NDL-W09: `finish-imm:recent-task-trimmed`). Measured only where a real
     * device proved it; null means not measured and callers treat it as false (hide the task).
     */
    val recentTasksTrimExcluded: Boolean? = null,
    /**
     * Whether this ROM's autostart screen hides the app once the guard's own setup is active
     * (Huawei EMUI 14.2 / BTK-W00 measured, 2026-12-23: Shizuku layer 1 + Device Owner hides
     * PlanYourTV from 应用启动管理). The status page may then show the measured keep-alive
     * grants as configured instead of sending the parent to search for a missing entry. Null
     * means not measured; never assumed for another brand.
     */
    val autostartAutoConfigured: Boolean? = null,
    /**
     * Whether this vendor keeps a separate developer-options switch that gates USB debugging.
     * vivo/iQOO store it in `vivo_development_show`; other vendors do not need a separate check
     * because enabling USB debugging already requires developer options.
     */
    val requiresDeveloperOptions: Boolean? = null,
    /**
     * Whether this vendor requires its separate "disable permission monitoring" switch before
     * shell grants work (OPPO / realme / OnePlus ColorOS `disable_permission_monitoring`,
     * measured on OPD2301 / ColorOS 14 / Android 14, device 29). Null on other vendors.
     */
    val requiresDisablePermissionMonitoring: Boolean? = null,
    /**
     * Whether implicit Settings action launches are wrapped by the ROM in a multi-pane host
     * (Xiaomi Pad Activity Embedding measured on 23046RP50C / HyperOS 3.0.7, device 10,
     * 2026-12-24: Wi-Fi / Bluetooth actions open DeepLinkHomepageActivity next to the page).
     * When true the phone quick tile starts the resolved page component directly without the
     * action, clearing any old Settings task, so it opens as a standalone full-screen page.
     * Null means not measured; never assumed for another brand.
     */
    val settingsActionsOpenInMultiPane: Boolean? = null,
)

/** Case-insensitive manufacturer/brand sets from the catalog. Empty sets never match. */
data class VendorMatch(
    val manufacturers: Set<String>,
    val brands: Set<String>,
) {
    fun matches(manufacturer: String?, brand: String?): Boolean {
        val normalizedManufacturer = manufacturer?.trim()?.lowercase().orEmpty()
        val normalizedBrand = brand?.trim()?.lowercase().orEmpty()
        return (normalizedManufacturer.isNotEmpty() && normalizedManufacturer in manufacturers) ||
            (normalizedBrand.isNotEmpty() && normalizedBrand in brands)
    }
}

/**
 * How far a vendor's super-power-save entry suppression has been measured.
 *
 * [VERIFIED] is the only state the app or the ADB helper may act on. [CANDIDATE] records package
 * names copied from a real device but not yet re-measured for PlanYourTV, and [UNSUPPORTED] is an
 * explicit "do not touch" for a vendor whose dedicated package is unknown or whose only known
 * package is a system manager that must stay enabled.
 */
enum class PowerSaveSupport(val id: String) {
    VERIFIED("verified"),
    CANDIDATE("candidate"),
    UNSUPPORTED("unsupported");

    companion object {
        fun fromId(id: String): PowerSaveSupport? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Vendor-specific super-power-save facts.
 *
 * [packages] are the packages whose hidden/disabled state removes the vendor's super-power-save
 * entry. [verifiedOn] is a human-readable list of the device/ROM combinations that were measured;
 * it must be non-empty for [PowerSaveSupport.VERIFIED]. [models] pins a verified profile to the
 * exact `Build.MODEL` values that were measured, so another model of the same brand stays
 * read-only. [reason] explains a candidate or unsupported profile to the user without exposing
 * package names, and [manualSteps] is the fallback path that needs no ADB.
 */
data class VendorPowerSave(
    val support: PowerSaveSupport,
    val packages: List<String>,
    val verifiedOn: List<String>,
    val models: List<String>,
    val reason: String?,
    val manualSteps: List<String>,
) {
    /**
     * The support level that applies to [model]. A verified profile is only verified on the
     * measured models; every other model of the same vendor falls back to the read-only
     * candidate behaviour instead of acting on an unmeasured package list.
     */
    fun effectiveSupport(model: String?): PowerSaveSupport {
        if (support != PowerSaveSupport.VERIFIED) return support
        val normalized = model?.trim().orEmpty()
        return if (normalized.isNotEmpty() &&
            models.any { it.equals(normalized, ignoreCase = true) }
        ) {
            PowerSaveSupport.VERIFIED
        } else {
            PowerSaveSupport.CANDIDATE
        }
    }
}

/**
 * Whether the vendor needs its background-pop-up switch.
 *
 * [NO] is an explicit measured "the ROM has no such switch"; [UNKNOWN] means the vendor has not
 * been measured and the UI must ask the parent to confirm instead of claiming either way.
 */
enum class BackgroundPopupRequirement(val id: String) {
    YES("yes"),
    NO("no"),
    UNKNOWN("unknown");

    companion object {
        fun fromId(id: String): BackgroundPopupRequirement? =
            entries.firstOrNull { it.id == id }
    }
}

/**
 * What the app can read about the background-pop-up grant.
 *
 * [GRANTED] and [DENIED] are only reported when the profile names a vendor permission whose
 * state is really readable; everything else stays [UNKNOWN] rather than guessing.
 */
enum class BackgroundPopupState {
    GRANTED,
    DENIED,
    NOT_REQUIRED,
    UNKNOWN,
}

/** One manual step, optionally limited to a ROM range. */
data class VendorManualStep(val text: String, val os: VendorOsCondition? = null)

/**
 * Everything the app knows about the background-pop-up switch.
 *
 * [permission] is an optional vendor permission whose grant state must actually match the
 * ROM's popup switch; Huawei's permission is auto-granted and does not, so it stays null and the
 * UI shows "confirm"/"unreadable". [manual] is the guaranteed path and must not be empty when
 * [required] is [BackgroundPopupRequirement.YES]: the switch has no public API.
 * [verifiedOn] lists the device/ROM combinations the route and permission were measured on.
 */
data class VendorBackgroundPopup(
    val required: BackgroundPopupRequirement,
    val permission: String?,
    val verifiedOn: List<String>,
    val manual: List<VendorManualStep>,
)

/** The three navigation states the vendor settings keys map to. */
enum class NavigationSettingValue(val id: String) {
    THREE_BUTTON("threeButton"),
    TWO_BUTTON("twoButton"),
    GESTURE("gesture");

    companion object {
        fun fromId(id: String): NavigationSettingValue? = entries.firstOrNull { it.id == id }
    }
}

/**
 * One ordered navigation-state read rule.
 *
 * The reader tries rules in order; each rule reads either a settings entry (`namespace:key`) or
 * an overlaid system resource (`resource`, `package:type/name`, e.g. ZUI's navigation mode RRO
 * over `android:integer/config_navBarInteractionMode`) and maps its raw value via [values] (an
 * exact key or the `"*"` default). An unreadable or unmapped value moves to the next rule unless
 * [stopOnUnknown] marks this rule as authoritative for the matching OS range.
 */
data class NavigationReadRule(
    val namespace: String,
    val key: String,
    val values: Map<String, NavigationSettingValue>,
    val os: VendorOsCondition? = null,
    val onlyIfPresent: Boolean = false,
    val stopOnUnknown: Boolean = false,
    /** Overlaid system resource `package:type/name`; when set [namespace]/[key] are empty. */
    val resource: String? = null,
) {
    val source: String get() = resource ?: "$namespace $key"
}

/**
 * One ordered navigation switch attempt.
 *
 * Exactly one variant is populated: [shell] (an explicit command with read-back verification,
 * e.g. an RRO overlay) or [setting]/[settingValue] (a `settings put` with a value read-back).
 * Attempts are tried in order until one verifies; conditions narrow the platforms they apply to.
 */
data class NavigationSwitchAttempt(
    val os: VendorOsCondition? = null,
    val ifSettingPresent: String? = null,
    val shell: ShellCommand? = null,
    val settingNamespace: String? = null,
    val settingKey: String? = null,
    val settingValue: String? = null,
) {
    /** Shell command plus mandatory read-back for this attempt. */
    fun command(): ShellCommand = shell ?: ShellCommand(
        cmd = "settings put $settingNamespace $settingKey $settingValue",
        verify = "settings get $settingNamespace $settingKey | grep -q '^$settingValue$'",
    )
}

/** Data-driven navigation reads, switch attempts, manual route and settings route candidates. */
data class VendorNavigation(
    val reads: List<NavigationReadRule>,
    val switch: List<NavigationSwitchAttempt>,
    val route: List<VendorRoute> = emptyList(),
    val manual: List<VendorManualStep> = emptyList(),
    val verifiedOn: List<String> = emptyList(),
)

/** What to do with the ROM's companion auto-brightness preference to make manual mode stick. */
enum class BrightnessManualModeAction(val wireValue: String) {
    /** Write 0 (manual), for ROMs that accept the app write (Honor MagicOS 10). */
    WRITE_ZERO("write-zero"),
    /**
     * Clear the key (write null), for ROMs whose brightness restore skips the preference when
     * it is absent. Huawei rejects app writes to its saved-level key
     * (`hw_screen_temp_brightness`), but clearing `hw_screen_brightness_mode_value` makes
     * `Notifier.resumeSystemBrightness` return before restoring either mode or level. Honor
     * MagicOS 8 behaves the same way: writing 0 keeps auto-brightness off but still restores
     * the saved level, while clearing `screen_brightness_mode_value` skips the restore.
     */
    DELETE("delete"),
    ;

    companion object {
        fun fromWire(value: String): BrightnessManualModeAction? =
            values().firstOrNull { it.wireValue == value }
    }
}

/**
 * Companion Settings.System key some ROMs keep beside the AOSP brightness settings.
 *
 * Honor MagicOS 8 (CLK-AN00, measured 2026-12-28), Honor MagicOS 10 (NDL-W09, measured
 * 2026-12-26) and Huawei HarmonyOS 4.2 / EMUI 14.2 (ELS-AN00, measured 2026-12-24) restore
 * `screen_brightness_mode` from a companion auto-brightness preference on screen-on; Honor
 * MagicOS 8 and Huawei also restore the saved brightness level from it. Writing only
 * SCREEN_BRIGHTNESS_MODE and SCREEN_BRIGHTNESS there is undone by the ROM. A null
 * [VendorProfile.brightness] keeps the standard path and only measured brands carry the keys.
 */
data class VendorBrightness(
    /** Settings.System key holding the user's auto-brightness choice. */
    val manualModeKey: String,
    val manualModeAction: BrightnessManualModeAction,
    val verifiedOn: List<String> = emptyList(),
)

/**
 * Everything the app knows about one vendor. Adding a brand normally means adding files under
 * `app/src/phone/assets/phone-vendors/<id>/`, not a Kotlin class.
 */
data class VendorProfile(
    val vendor: PhoneVendor,
    val match: VendorMatch,
    /** Candidate screens per route key, in table order. */
    val routes: Map<RouteKey, List<VendorRoute>>,
    /** Per-route manual steps; route keys without an entry fall back to the legacy fields. */
    val routeManuals: Map<RouteKey, List<VendorManualStep>> = emptyMap(),
    /** Per-route verified-on evidence (device / ROM / SDK), never invented. */
    val routeVerifiedOn: Map<RouteKey, List<String>> = emptyMap(),
    val flags: VendorFlags,
    /** Steps for routes without their own list (autostart / battery). */
    val manual: List<VendorManualStep>,
    val backgroundPopup: VendorBackgroundPopup,
    val powerSave: VendorPowerSave,
    /** Reflective class implementing [VendorHooks]; null means [VendorHooks.NONE]. */
    val hooksClass: String? = null,
    /** Vendor system properties read for the ROM version, in order (e.g. Honor). */
    val versionProps: List<String> = emptyList(),
    /** Explicit verified SDK_INT -> ROM version mapping used only when no ROM version is read. */
    val sdkVersions: Map<Int, VendorVersionSpec> = emptyMap(),
    /** Capability definitions (legacy routes/manual/backgroundPopup are derived into these). */
    val capabilities: Map<CapabilityId, SetupCapability> = emptyMap(),
    /** Semantic package roles (generic defaults merged with vendor/version overrides). */
    val packageRoles: Map<PackageRole, List<String>> = emptyMap(),
    /** Data-driven three-button navigation reads/switch and settings route. */
    val navigation: VendorNavigation? = null,
    /** Vendor companion brightness keys; null means the standard AOSP keys are sufficient. */
    val brightness: VendorBrightness? = null,
)