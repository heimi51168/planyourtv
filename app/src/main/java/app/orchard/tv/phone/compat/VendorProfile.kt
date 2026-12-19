package app.orchard.tv.phone.compat

/** Settings screens a vendor profile can route to. The ids are the JSON route keys. */
enum class RouteKey(val id: String) {
    AUTOSTART("autostart"),
    BATTERY("battery"),
    BACKGROUND_POPUP("backgroundPopup"),
    ACCOUNTS("accounts");

    companion object {
        /** Null for a key the app does not know; the catalog treats that as a data error. */
        fun fromId(id: String): RouteKey? = entries.firstOrNull { it.id == id }
    }
}

/**
 * An exact ROM range a route or manual step applies to.
 *
 * The family and major version come from [VendorVersion.parse] (the build display string). A
 * condition with a family never matches a device whose display carries no family, and a
 * condition with a major bound never matches an unparsable version: there is no "closest
 * version" fallback, and an unmatched route is not tried.
 */
data class VendorOsCondition(
    val families: Set<String> = emptySet(),
    val majorMin: Int? = null,
    val majorMax: Int? = null,
) {
    fun matches(version: VendorVersion): Boolean {
        if (families.isNotEmpty()) {
            val family = version.family ?: return false
            if (families.none { it.equals(family, ignoreCase = true) }) return false
        }
        if (majorMin == null && majorMax == null) return true
        val major = version.major ?: return false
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
 * [permission] is the vendor permission whose grant state can be read (Huawei exposes one);
 * null leaves the UI at "confirm"/"unreadable". [manual] is the guaranteed path and must not be
 * empty when [required] is [BackgroundPopupRequirement.YES]: the switch has no public API.
 * [verifiedOn] lists the device/ROM combinations the route and permission were measured on.
 */
data class VendorBackgroundPopup(
    val required: BackgroundPopupRequirement,
    val permission: String?,
    val verifiedOn: List<String>,
    val manual: List<VendorManualStep>,
)

/**
 * Everything the app knows about one vendor. Adding a brand normally means adding an entry to
 * `phone-vendors.json`, not a Kotlin class (feasibility §3.3).
 */
data class VendorProfile(
    val vendor: PhoneVendor,
    val match: VendorMatch,
    /** Candidate screens per route key, in table order. */
    val routes: Map<RouteKey, List<VendorRoute>>,
    val flags: VendorFlags,
    /** Steps for routes without their own list (autostart / battery). */
    val manual: List<VendorManualStep>,
    val backgroundPopup: VendorBackgroundPopup,
    val powerSave: VendorPowerSave,
)