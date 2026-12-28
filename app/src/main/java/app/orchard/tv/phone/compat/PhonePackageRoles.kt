package app.orchard.tv.phone.compat

import android.content.Context
import android.os.Build

/** Semantic package roles declared by `phone-vendors/` instead of Kotlin brand tables. */
enum class PackageRole(val id: String) {
    STOCK_LAUNCHERS("stockLaunchers"),
    SYSTEM_SETTINGS("systemSettings"),
    ESSENTIAL_WHITELIST("essentialWhitelist"),
    CHILD_SAFE_SETTINGS_SCREENS("childSafeSettingsScreens"),
    CHILD_SAFE_SETTINGS_HOSTS("childSafeSettingsHosts"),
    BOUNDARY_EXCLUDED("boundaryExcluded"),
    RECENT_TASKS_HOSTS("recentTasksHosts"),
    ESSENTIAL_DIALER("essentialDialer"),
    ESSENTIAL_SMS("essentialSms"),
    ESSENTIAL_GALLERY("essentialGallery"),
    ESSENTIAL_ALARM("essentialAlarm"),
    ESSENTIAL_CAMERA("essentialCamera"),
    ESSENTIAL_CALENDAR("essentialCalendar"),
    BRAND_PACKAGE_KEYWORDS("brandPackageKeywords");

    companion object {
        fun fromId(id: String): PackageRole? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Read-only package-role lookup backed by the resolved vendor profile.
 *
 * The profile is resolved lazily per process and cached; a catalog error is logged and thrown
 * rather than swapped for an empty role set. TV builds never call this object (the phone-vendors
 * assets exist only in the phone flavor).
 */
object PhonePackageRoles {
    private const val TAG = "PhonePackageRoles"

    private data class Cached(val key: String, val profile: VendorProfile)

    @Volatile
    private var cached: Cached? = null

    private fun buildKey(): String =
        "${Build.MANUFACTURER}|${Build.BRAND}|${Build.DISPLAY}|${Build.VERSION.SDK_INT}"

    fun profile(context: Context): VendorProfile {
        val key = buildKey()
        cached?.takeIf { it.key == key }?.profile?.let { return it }
        synchronized(this) {
            cached?.takeIf { it.key == key }?.profile?.let { return it }
            val app = context.applicationContext
            val catalog = VendorCatalog.load(app.assets)
            val probe = VendorProbe(app, catalog)
            val profile = probe.profileFor()
            android.util.Log.i(
                TAG,
                "package roles resolved vendor=${profile.vendor.id} " +
                    "roles=${profile.packageRoles.keys.joinToString()}",
            )
            cached = Cached(key, profile)
            return profile
        }
    }

    fun roles(context: Context, role: PackageRole): Set<String> =
        profile(context).packageRoles[role].orEmpty().toSet()

    fun has(context: Context, role: PackageRole, packageName: String): Boolean =
        packageName in roles(context, role)

    internal fun reset() {
        cached = null
    }
}