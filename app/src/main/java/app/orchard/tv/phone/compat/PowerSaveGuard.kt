package app.orchard.tv.phone.compat

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import app.orchard.tv.owner.OwnerStatus

/**
 * The readable state of the vendor's super-power-save entry suppression.
 *
 * Only [SUPPRESSED] with [PowerSaveSupport.VERIFIED] is allowed to show green. A package that is
 * disabled but belongs to a candidate profile is factual but unverified, so the UI must keep it
 * grey; a package whose state cannot be read is [UNKNOWN], never green.
 */
enum class PowerSaveState {
    SUPPRESSED,
    PARTIAL,
    VISIBLE,
    UNVERIFIED,
    UNSUPPORTED,
    UNKNOWN,
}

data class PowerSaveReport(
    val state: PowerSaveState,
    val support: PowerSaveSupport?,
    val reason: String?,
    val manualSteps: List<String>,
    val verifiedOn: List<String>,
)

/**
 * Reads whether the vendor packages known to remove the super-power-save entry are hidden or
 * disabled. Read-only: applying or restoring the state is an explicit device-owner or ADB action.
 *
 * A profile with [PowerSaveSupport.CANDIDATE] is never treated as verified. Its target packages
 * may be present and already hidden by an operator; that is reported as [PowerSaveState.SUPPRESSED]
 * but the UI keeps it grey. [PowerSaveSupport.UNSUPPORTED] never reads packages at all.
 */
class PowerSaveGuard(private val context: Context) {
    fun read(): PowerSaveReport {
        val catalog = try {
            VendorCatalog.load(context.assets)
        } catch (e: Exception) {
            Log.e(TAG, "phone-vendors.json could not be read; power-save state is unknown", e)
            return PowerSaveReport(
                state = PowerSaveState.UNKNOWN,
                support = null,
                reason = null,
                manualSteps = emptyList(),
                verifiedOn = emptyList(),
            )
        }
        val device = VendorDevice.current()
        val profile = catalog.profileFor(device.manufacturer, device.brand)
        val powerSave = profile.powerSave
        Log.i(
            TAG,
            "vendor=${profile.vendor.id} manufacturer=${device.manufacturer} brand=${device.brand} " +
                "support=${powerSave.support.id}",
        )
        return when (powerSave.support) {
            PowerSaveSupport.UNSUPPORTED -> report(PowerSaveState.UNSUPPORTED, powerSave)
            PowerSaveSupport.CANDIDATE -> readPackages(
                profile = profile,
                powerSave = powerSave,
                requireVerified = false,
            )
            PowerSaveSupport.VERIFIED -> readPackages(
                profile = profile,
                powerSave = powerSave,
                requireVerified = true,
            )
        }
    }

    private fun readPackages(
        profile: VendorProfile,
        powerSave: VendorPowerSave,
        requireVerified: Boolean,
    ): PowerSaveReport {
        var hidden = 0
        var visible = 0
        var missing = 0
        var unknown = 0
        val details = ArrayList<String>(powerSave.packages.size)
        for (pkg in powerSave.packages) {
            when (val state = packageState(pkg)) {
                PackageState.HIDDEN -> {
                    hidden++
                    details += "$pkg=hidden"
                }
                PackageState.DISABLED -> {
                    hidden++
                    details += "$pkg=disabled"
                }
                PackageState.VISIBLE -> {
                    visible++
                    details += "$pkg=visible"
                }
                PackageState.MISSING -> {
                    missing++
                    details += "$pkg=missing"
                }
                PackageState.UNKNOWN -> {
                    unknown++
                    details += "$pkg=unknown"
                }
            }
        }
        Log.i(
            TAG,
            "vendor=${profile.vendor.id} hidden=$hidden visible=$visible missing=$missing " +
                "unknown=$unknown ${details.joinToString(" ")}",
        )

        val existing = hidden + visible
        val state = when {
            unknown > 0 -> PowerSaveState.UNKNOWN
            existing == 0 -> if (requireVerified) PowerSaveState.UNKNOWN else PowerSaveState.UNVERIFIED
            hidden > 0 && visible == 0 -> PowerSaveState.SUPPRESSED
            hidden > 0 -> PowerSaveState.PARTIAL
            requireVerified -> PowerSaveState.VISIBLE
            else -> PowerSaveState.UNVERIFIED
        }
        return report(state, powerSave)
    }

    /**
     * A package is suppressed when this app's device/profile owner has hidden it, or when the
     * package manager reports it disabled for the user. With no owner role, hidden state cannot be
     * read; disabled state still can, so an ADB-only setup is reported correctly.
     */
    private fun packageState(pkg: String): PackageState {
        val level = OwnerStatus.level(context)
        val owner = level == OwnerStatus.Level.DEVICE_OWNER || level == OwnerStatus.Level.PROFILE_OWNER
        if (owner) {
            val hidden = try {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                dpm.isApplicationHidden(OwnerStatus.component(context), pkg)
            } catch (e: Exception) {
                Log.e(TAG, "isApplicationHidden failed package=$pkg", e)
                return PackageState.UNKNOWN
            }
            if (hidden) return PackageState.HIDDEN
        }

        val setting = try {
            context.packageManager.getApplicationEnabledSetting(pkg)
        } catch (e: PackageManager.NameNotFoundException) {
            return PackageState.MISSING
        } catch (e: Exception) {
            Log.e(TAG, "getApplicationEnabledSetting failed package=$pkg", e)
            return PackageState.UNKNOWN
        }
        return when (setting) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER -> PackageState.DISABLED
            else -> PackageState.VISIBLE
        }
    }

    private fun report(state: PowerSaveState, powerSave: VendorPowerSave): PowerSaveReport =
        PowerSaveReport(
            state = state,
            support = powerSave.support,
            reason = powerSave.reason,
            manualSteps = powerSave.manualSteps,
            verifiedOn = powerSave.verifiedOn,
        )

    private enum class PackageState { HIDDEN, DISABLED, VISIBLE, MISSING, UNKNOWN }

    private companion object {
        const val TAG = "PowerSaveGuard"
    }
}