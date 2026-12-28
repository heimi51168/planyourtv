package app.orchard.tv.phone.guard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat

/** Permission checks shared by the phone status page and the uninstall-protection page. */
object PhonePermissionChecks {
    fun micGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun installAllowed(context: Context): Boolean =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            true
        } else {
            context.packageManager.canRequestPackageInstalls()
        }

    /** System USB debugging switch; unreadable counts as off so the page still prompts. */
    fun usbDebuggingEnabled(context: Context): Boolean = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) != 0
    } catch (t: Throwable) {
        Log.w("PhonePermissionChecks", "could not read USB debugging state", t)
        false
    }
}
