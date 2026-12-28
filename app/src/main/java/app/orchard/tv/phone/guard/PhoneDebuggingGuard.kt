package app.orchard.tv.phone.guard

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import app.orchard.tv.owner.OwnerStatus

/**
 * Turns off the system debugging channels (USB debugging and, on Android 11+, wireless
 * debugging) once uninstall protection is active. The two standard global settings are
 * the only place an ADB client can be let in; closing them stops an AI assistant or shell
 * client from reaching the device over ADB while the owner role keeps the app protected.
 *
 * Only closing is supported here: reopening follows the system path (tap Build number
 * seven times, Developer options). Writes go through DevicePolicyManager.setGlobalSetting
 * when this app is the device owner (both keys are on the platform global-setting
 * allowlist) and through Settings.Global.putInt with WRITE_SECURE_SETTINGS otherwise.
 * Every write is read back; a mismatch throws instead of reporting success.
 */
object PhoneDebuggingGuard {
    private const val TAG = "PhoneDebuggingGuard"
    private const val KEY_ADB_WIFI_ENABLED = "adb_wifi_enabled"

    data class State(
        val usbEnabled: Boolean?,
        val wirelessEnabled: Boolean?,
        val closed: Boolean?,
    )

    fun read(context: Context): State {
        val resolver = context.contentResolver
        val usb = try {
            Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0) != 0
        } catch (t: Throwable) {
            Log.w(TAG, "could not read ${Settings.Global.ADB_ENABLED}", t)
            null
        }
        val wireless = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Settings.Global.getInt(resolver, KEY_ADB_WIFI_ENABLED, 0) != 0
            } catch (t: Throwable) {
                Log.w(TAG, "could not read $KEY_ADB_WIFI_ENABLED", t)
                null
            }
        } else {
            null
        }
        val closed = when {
            usb == null -> null
            usb -> false
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> true
            wireless == null -> null
            else -> !wireless
        }
        return State(usb, wireless, closed)
    }

    @Throws(IllegalStateException::class, SecurityException::class)
    fun close(context: Context) {
        val keys = buildList {
            add(Settings.Global.ADB_ENABLED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(KEY_ADB_WIFI_ENABLED)
        }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val admin = OwnerStatus.component(context)
        if (dpm != null && dpm.isDeviceOwnerApp(context.packageName)) {
            // setGlobalSetting rejects settings outside the platform allowlist by throwing;
            // the final read-back below is the check that both keys actually became 0.
            for (key in keys) {
                dpm.setGlobalSetting(admin, key, "0")
            }
        } else {
            for (key in keys) {
                Settings.Global.putInt(context.contentResolver, key, 0)
            }
        }
        val state = read(context)
        if (state.closed != true) {
            throw IllegalStateException(
                "Debugging is still enabled: usb=${state.usbEnabled} wireless=${state.wirelessEnabled}",
            )
        }
        Log.i(TAG, "debugging closed usb=${state.usbEnabled} wireless=${state.wirelessEnabled}")
    }
}
