package app.orchard.tv.phone.setup

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.compat.VendorProfile

/**
 * Whether the guard's own automatic setup already supplies the keep-alive grants that the
 * vendor autostart page would otherwise be opened for.
 *
 * Only vendors whose catalog profile explicitly opts in with `flags.autostartAutoConfigured`
 * are considered (Huawei EMUI 14.2 / BTK-W00 measured, 2026-12-23: after Shizuku layer 1 plus
 * Device Owner the ROM hid PlanYourTV from App launch management). Other brands keep the normal
 * manual guidance until measured; adding one is a data change only.
 *
 * Every signal is read from the live system on each refresh; a stored owner flag or a partially
 * applied setup is never enough to paint the row green.
 */
object PhoneAutostartAutoConfig {
    private const val TAG = "PhoneAutostartAutoConfig"
    private const val OP_RUN_IN_BACKGROUND = "android:run_in_background"
    private const val OP_RUN_ANY_IN_BACKGROUND = "android:run_any_in_background"

    data class Signals(
        val ownerActive: Boolean,
        val backgroundRunAllowed: Boolean,
        val accessibilityActive: Boolean,
        val batteryExempt: Boolean,
    )

    fun isConfigured(profile: VendorProfile, signals: Signals): Boolean =
        profile.flags.autostartAutoConfigured == true &&
            signals.ownerActive &&
            signals.backgroundRunAllowed &&
            signals.accessibilityActive &&
            signals.batteryExempt

    fun isConfigured(
        context: Context,
        profile: VendorProfile,
        health: GuardHealth?,
        ownerLevel: OwnerStatus.Level,
    ): Boolean {
        if (profile.flags.autostartAutoConfigured != true) return false
        return isConfigured(
            profile,
            Signals(
                ownerActive = ownerLevel == OwnerStatus.Level.DEVICE_OWNER,
                backgroundRunAllowed = backgroundRunAllowed(context),
                accessibilityActive = health?.accessibilityOn == true && health.guardListed,
                batteryExempt = health?.batteryExempt == true,
            ),
        )
    }

    /** Both background app-ops are checked; an unreadable op is logged and not treated as allowed. */
    private fun backgroundRunAllowed(context: Context): Boolean {
        val manager = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        if (manager == null) {
            Log.w(TAG, "app ops service missing; autostart is not treated as auto-configured")
            return false
        }
        val uid = Process.myUid()
        val pkg = context.packageName
        fun mode(op: String): Int? = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                manager.unsafeCheckOpNoThrow(op, uid, pkg)
            } else {
                @Suppress("DEPRECATION")
                manager.checkOpNoThrow(op, uid, pkg)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "could not read app op $op; autostart is not treated as auto-configured", t)
            null
        }
        return mode(OP_RUN_IN_BACKGROUND) == AppOpsManager.MODE_ALLOWED &&
            mode(OP_RUN_ANY_IN_BACKGROUND) == AppOpsManager.MODE_ALLOWED
    }
}