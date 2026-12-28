package app.orchard.tv.guard

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.orchard.tv.ProductTraits
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.system.DiagLog

/**
 * The phone shell's keep-alive permissions and grants, in one place for the foreground service,
 * the first-run request and the status page.
 *
 * Device-owner states come from [OwnerStatus]; vendor auto-start switches are not readable in any
 * reliable way, so they live in the vendor catalog's settings routes instead.
 */
object KeepAlive {
    private const val PREFS = "guard_keepalive"
    private const val KEY_BRING_BACK_ATTEMPT_AT = "bringBack.attemptAt"
    private const val KEY_BRING_BACK_SUCCESS_AT = "bringBack.successAt"

    /** A resume this soon after an attempt is that attempt succeeding; later ones are manual. */
    private const val BRING_BACK_GRACE_MS = 10_000L

    /** Older evidence is no longer attributed; the row must not stay yellow forever. */
    private const val BRING_BACK_EVIDENCE_MS = 24 * 60 * 60_000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * PHONE-SEAM: the guard just asked Android to open the shell from the background.
     *
     * On several ROMs that start is dropped without an exception when the vendor pop-up switch
     * is off. Recording the attempt is the only way to report that honestly: the switch itself
     * has no readable state on those vendors.
     */
    fun noteBringBackAttempt(context: Context) {
        if (!ProductTraits.isPhone) return
        prefs(context).edit()
            .putLong(KEY_BRING_BACK_ATTEMPT_AT, System.currentTimeMillis())
            .apply()
    }

    /** Called from every resume; a resume inside [BRING_BACK_GRACE_MS] marks the attempt good. */
    fun noteForeground(context: Context) {
        if (!ProductTraits.isPhone) return
        val prefs = prefs(context)
        val attempt = prefs.getLong(KEY_BRING_BACK_ATTEMPT_AT, 0L)
        if (attempt == 0L) return
        val now = System.currentTimeMillis()
        if (now >= attempt && now - attempt <= BRING_BACK_GRACE_MS) {
            prefs.edit().putLong(KEY_BRING_BACK_SUCCESS_AT, now).apply()
        }
    }

    /**
     * True when the latest bring-back attempt was followed by no resume: the system dropped the
     * start. Null until the guard has tried at least once, and false once the evidence is a day
     * old so a single failure does not stay on the page forever.
     */
    fun bringBackBlocked(context: Context): Boolean? {
        if (!ProductTraits.isPhone) return null
        val prefs = prefs(context)
        val attempt = prefs.getLong(KEY_BRING_BACK_ATTEMPT_AT, 0L)
        if (attempt == 0L) return null
        if (System.currentTimeMillis() - attempt > BRING_BACK_EVIDENCE_MS) return false
        return attempt > prefs.getLong(KEY_BRING_BACK_SUCCESS_AT, 0L)
    }
    /**
     * Whether this app may post notifications. Android 13+ gates it with the runtime permission;
     * some ROMs (Huawei EMUI 14 / Android 12) backport that permission, and every version also has
     * the app-op that the system notification toggle flips. Both must be allowed; otherwise a
     * manually disabled toggle would still read as on.
     */
    fun notificationsGranted(context: Context): Boolean {
        val hasRuntimePermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ||
            runCatching {
                context.packageManager.getPermissionInfo(
                    Manifest.permission.POST_NOTIFICATIONS,
                    0,
                )
            }.isSuccess
        if (hasRuntimePermission &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /**
     * A device owner may grant its own runtime permissions without a dialog. Returns whether the
     * permission is granted afterwards; a failure is logged with its real cause and leaves the
     * normal request in the activity to run.
     */
    fun grantNotificationsAsOwner(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        if (notificationsGranted(context)) return true
        if (OwnerStatus.level(context) != OwnerStatus.Level.DEVICE_OWNER) return false
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val result = runCatching {
            dpm.setPermissionGrantState(
                OwnerStatus.component(context),
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            )
        }.getOrElse {
            DiagLog.e("device owner could not grant the notification permission", it)
            return false
        }
        DiagLog.i("device owner notification grant result=$result")
        return notificationsGranted(context)
    }

    /** False when the system may still freeze or kill the process under Doze restrictions. */
    fun batteryExempt(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)
    }
}