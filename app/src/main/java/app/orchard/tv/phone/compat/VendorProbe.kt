package app.orchard.tv.phone.compat

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Build facts that pick a profile. Read from the device, never inferred from a model name:
 * profile selection uses manufacturer/brand only, while [model] pins an already-verified
 * power-save profile to the exact models that were measured.
 */
data class VendorDevice(
    val manufacturer: String?,
    val brand: String?,
    val display: String?,
    val model: String? = null,
) {
    val version: VendorVersion get() = VendorVersion.parse(display)

    companion object {
        fun current(): VendorDevice = VendorDevice(
            manufacturer = android.os.Build.MANUFACTURER,
            brand = android.os.Build.BRAND,
            display = android.os.Build.DISPLAY,
            model = android.os.Build.MODEL,
        )
    }
}

/**
 * Picks a [VendorProfile] and resolves its settings routes against this device.
 *
 * A route is only [SettingsRoute.Available] when the package manager really resolves it, after
 * ROM conditions and candidate order. Every failure is logged with manufacturer/model/build/
 * action and returned as [SettingsRoute.Unavailable] together with the profile's manual steps;
 * nothing is silently skipped and no other vendor's route is tried.
 */
class VendorProbe(
    private val context: Context,
    private val catalog: VendorCatalog,
) {
    private val packageManager = context.packageManager

    fun profileFor(device: VendorDevice = VendorDevice.current()): VendorProfile {
        val profile = catalog.profileFor(device.manufacturer, device.brand)
        Log.i(
            TAG,
            "vendor=${profile.vendor.id} manufacturer=${device.manufacturer} " +
                "brand=${device.brand} version=${device.version.family ?: "UNKNOWN"}",
        )
        return profile
    }

    fun resolve(
        profile: VendorProfile,
        key: RouteKey,
        device: VendorDevice = VendorDevice.current(),
    ): SettingsRoute {
        val candidates = profile.routes[key]
        if (candidates == null) {
            return unavailable(profile, key, device, UnavailableReason.NO_PROFILE_ROUTE, null)
        }
        val applicable = candidates.filter { it.os == null || it.os.matches(device.version) }
        if (applicable.isEmpty()) {
            return unavailable(profile, key, device, UnavailableReason.NO_PROFILE_ROUTE, null)
        }
        for (candidate in applicable) {
            val intent = buildIntent(profile, candidate) ?: continue
            if (packageManager.resolveActivity(intent, 0) == null) {
                Log.w(
                    TAG,
                    "route ${key.id} candidate does not resolve vendor=${profile.vendor.id} " +
                        "action=${candidate.action ?: "-"} component=${candidate.component ?: "-"} " +
                        "package=${candidate.packageName ?: "-"} " +
                        "display=${device.display ?: "-"}",
                )
                continue
            }
            return SettingsRoute.Available(intent)
        }
        return unavailable(profile, key, device, UnavailableReason.ROUTE_NOT_RESOLVABLE, null)
    }

    /**
     * Launches a resolved route. Returns false (and logs the action/package) when the screen is
     * gone or refuses a foreign caller by the time the parent taps it; the caller then shows the
     * manual steps instead of crashing.
     */
    fun start(intent: Intent): Boolean = try {
        context.startActivity(
            Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    } catch (e: ActivityNotFoundException) {
        Log.e(
            TAG,
            "settings route did not launch action=${intent.action} package=${intent.`package`}",
            e,
        )
        false
    } catch (e: SecurityException) {
        // A resolved OEM screen can still refuse a foreign caller. Report it like any other
        // unavailable route so the UI can show the manual path instead of crashing.
        Log.e(
            TAG,
            "settings route is not exported action=${intent.action} package=${intent.`package`}",
            e,
        )
        false
    }

    /** Steps for [key], limited to the ROM ranges that match this device. */
    fun manualSteps(
        profile: VendorProfile,
        key: RouteKey,
        device: VendorDevice = VendorDevice.current(),
    ): List<String> = stepsFor(profile, key).filter {
        it.os == null || it.os.matches(device.version)
    }.map { it.text }

    /**
     * Reads the background-pop-up grant where the profile names a permission for it.
     *
     * [BackgroundPopupState.UNKNOWN] covers both "the profile has no readable permission" and
     * "this ROM does not define it"; the caller must not render either as off. A missing
     * permission is a measured fact of the ROM, not an error, and is logged at info level.
     */
    fun backgroundPopupState(profile: VendorProfile): BackgroundPopupState {
        if (profile.backgroundPopup.required == BackgroundPopupRequirement.NO) {
            return BackgroundPopupState.NOT_REQUIRED
        }
        val permission = profile.backgroundPopup.permission ?: return BackgroundPopupState.UNKNOWN
        return try {
            packageManager.getPermissionInfo(permission, 0)
            val state = if (ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                BackgroundPopupState.GRANTED
            } else {
                BackgroundPopupState.DENIED
            }
            Log.i(TAG, "popup permission $permission read as ${state.name.lowercase()}")
            state
        } catch (e: PackageManager.NameNotFoundException) {
            Log.i(TAG, "popup permission $permission is not defined on this ROM")
            BackgroundPopupState.UNKNOWN
        } catch (e: Exception) {
            Log.e(TAG, "popup permission $permission could not be read", e)
            BackgroundPopupState.UNKNOWN
        }
    }

    private fun stepsFor(profile: VendorProfile, key: RouteKey): List<VendorManualStep> =
        if (key == RouteKey.BACKGROUND_POPUP) profile.backgroundPopup.manual else profile.manual

    private fun buildIntent(profile: VendorProfile, route: VendorRoute): Intent? {
        val intent = Intent()
        route.action?.let(intent::setAction)
        if (route.component != null) {
            val component = ComponentName.unflattenFromString(route.component)
            if (component == null) {
                Log.e(TAG, "route component is not package/class: ${route.component}")
                return null
            }
            intent.component = component
        } else {
            route.packageName?.let(intent::setPackage)
        }
        route.category?.let(intent::addCategory)
        route.query?.let { intent.putExtra(SEARCH_QUERY_EXTRA, it) }
        route.data?.let { template ->
            val data = substitute(profile, template) ?: return null
            intent.data = Uri.parse(data)
        }
        for ((name, template) in route.extras) {
            val value = substitute(profile, template) ?: return null
            intent.putExtra(name, value)
        }
        return intent
    }

    /** Fills the table's tokens; an unknown popup permission makes the whole candidate unusable. */
    private fun substitute(profile: VendorProfile, template: String): String? {
        var value = template.replace(PACKAGE_TOKEN, context.packageName)
        if (value.contains(POPUP_PERMISSION_TOKEN)) {
            val permission = profile.backgroundPopup.permission
            if (permission == null) {
                Log.w(TAG, "route templates {popupPermission} but the profile defines none")
                return null
            }
            value = value.replace(POPUP_PERMISSION_TOKEN, permission)
        }
        return value
    }

    private fun unavailable(
        profile: VendorProfile,
        key: RouteKey,
        device: VendorDevice,
        reason: UnavailableReason,
        route: VendorRoute?,
    ): SettingsRoute.Unavailable {
        Log.w(
            TAG,
            "route ${key.id} unavailable reason=$reason vendor=${profile.vendor.id} " +
                "manufacturer=${device.manufacturer} model=${device.model} " +
                "display=${device.display} action=${route?.action ?: "-"} " +
                "package=${route?.packageName ?: "-"}",
        )
        return SettingsRoute.Unavailable(reason, manualSteps(profile, key, device))
    }

    private companion object {
        const val TAG = "PhoneVendorProbe"
        const val SEARCH_QUERY_EXTRA = "query"
        const val PACKAGE_TOKEN = "{package}"
        const val POPUP_PERMISSION_TOKEN = "{popupPermission}"
    }
}