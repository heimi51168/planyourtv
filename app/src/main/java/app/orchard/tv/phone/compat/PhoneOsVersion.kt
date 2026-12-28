package app.orchard.tv.phone.compat

import android.os.Build
import java.util.Locale

/** A version profile key: ROM family + major/minor. */
data class VendorVersionSpec(
    val family: String,
    val major: Int,
    val minor: Int = 0,
) {
    val key: String get() = "${family.lowercase(Locale.ROOT)}-$major.$minor"
}

/**
 * The OS version reported by the device and where it came from.
 *
 * ROM family/major come from vendor system properties first, then from the build display. An
 * SDK-to-ROM mapping declared by the vendor catalog is used only when both produce no version;
 * it is explicit data, never an inferred guess. [sdkInt] is always exact and is kept beside the
 * ROM version for Android-version conditions inside capability steps.
 */
data class PhoneOsVersion(
    val family: String?,
    val major: Int?,
    val minor: Int?,
    val sdkInt: Int,
    val raw: String,
    val source: Source,
) {
    val isKnown: Boolean get() = family != null && major != null

    enum class Source { SYSTEM_PROPERTY, DISPLAY, SDK_MAP, UNKNOWN }

    companion object {
        val UNKNOWN = PhoneOsVersion(null, null, null, 0, "", Source.UNKNOWN)

        fun detect(
            vendorId: String?,
            display: String?,
            sdkInt: Int = Build.VERSION.SDK_INT,
            versionProps: List<String> = emptyList(),
            sdkVersions: Map<Int, VendorVersionSpec> = emptyMap(),
            readProperty: (String) -> String? = { SystemPropertyReader.read(it) },
        ): PhoneOsVersion {
            for (prop in versionProps) {
                val value = readProperty(prop)?.trim().orEmpty()
                if (value.isEmpty()) continue
                val parsed = VendorVersion.parse(value)
                if (parsed.family != null && parsed.major != null) {
                    return PhoneOsVersion(
                        parsed.family,
                        parsed.major,
                        parsed.minor,
                        sdkInt,
                        value,
                        Source.SYSTEM_PROPERTY,
                    )
                }
            }
            val shown = display?.trim().orEmpty()
            val parsed = if (shown.isNotEmpty()) VendorVersion.parse(shown) else VendorVersion.UNKNOWN
            if (parsed.family != null && parsed.major != null) {
                return PhoneOsVersion(
                    parsed.family,
                    parsed.major,
                    parsed.minor,
                    sdkInt,
                    shown,
                    Source.DISPLAY,
                )
            }
            sdkVersions[sdkInt]?.let { spec ->
                return PhoneOsVersion(
                    spec.family,
                    spec.major,
                    spec.minor,
                    sdkInt,
                    shown,
                    Source.SDK_MAP,
                )
            }
            return PhoneOsVersion(
                parsed.family,
                parsed.major,
                parsed.minor,
                sdkInt,
                shown,
                if (parsed.family != null) Source.DISPLAY else Source.UNKNOWN,
            )
        }
    }
}

/** Reads a hidden Android system property; null when the platform refuses the lookup. */
internal object SystemPropertyReader {
    fun read(key: String): String? = try {
        val clazz = Class.forName("android.os.SystemProperties")
        val get = clazz.getMethod("get", String::class.java)
        (get.invoke(null, key) as? String)?.takeIf { it.isNotEmpty() }
    } catch (_: Throwable) {
        null
    }
}

/** How the catalog resolved a device version to a profile. */
enum class ProfileMatch { EXACT, NEAREST, BASE, GENERIC, UNKNOWN_VERSION }

/** One version-specific override loaded from `<vendor>/versions/<name>.json`. */
data class VendorVersionProfile(
    val vendor: PhoneVendor,
    val os: VendorVersionSpec,
    val hooksClass: String?,
    val override: VendorProfileOverride,
)

/** Partial profile fields a version file may override; null fields keep the vendor base. */
data class VendorProfileOverride(
    val routes: Map<RouteKey, List<VendorRoute>>? = null,
    val routeManuals: Map<RouteKey, List<VendorManualStep>> = emptyMap(),
    val routeVerifiedOn: Map<RouteKey, List<String>> = emptyMap(),
    val flags: VendorFlags? = null,
    val manual: List<VendorManualStep>? = null,
    val backgroundPopup: VendorBackgroundPopup? = null,
    val powerSave: VendorPowerSave? = null,
    val capabilities: Map<CapabilityId, SetupCapability>? = null,
    val packageRoles: Map<PackageRole, List<String>>? = null,
    val navigation: VendorNavigation? = null,
    val brightness: VendorBrightness? = null,
)

/** The effective profile for a device, with the resolution outcome kept for diagnostics. */
data class ResolvedVendorProfile(
    val profile: VendorProfile,
    val osVersion: PhoneOsVersion,
    val match: ProfileMatch,
    val selectedVersion: VendorVersionSpec? = null,
)