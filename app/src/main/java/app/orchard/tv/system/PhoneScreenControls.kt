package app.orchard.tv.system

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.Surface
import android.view.WindowManager

/**
 * The system switches the phone/tablet Control Center owns when the quick-settings shade is
 * unavailable (child mode with a device owner). These are ordinary Settings.System values; the
 * phone flavor has WRITE_SETTINGS granted by the install / Shizuku path. Reads never throw.
 */
object PhoneScreenControls {
    /** False when the ROM has not granted the WRITE_SETTINGS app op to this app. */
    fun canWrite(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(context)

    /**
     * True when the system is set to keep the current rotation (auto-rotate off), or null when
     * the value cannot be read.
     */
    fun rotationLocked(context: Context): Boolean? = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 0
    }.getOrNull()

    /**
     * Locks the display to its current rotation, or returns it to sensor rotation.
     *
     * Locking writes USER_ROTATION first: turning auto-rotate off with a stale landscape
     * USER_ROTATION is what made the portrait tablet flip to landscape before. The sensor switch
     * is only written after that value lands, so a refused write cannot leave the display on a
     * stale orientation. Returns whether the system accepted every needed write.
     */
    fun setRotationLocked(context: Context, locked: Boolean): Boolean {
        val resolver = context.contentResolver
        return runCatching {
            if (locked) {
                val rotation = displayRotation(context)
                if (!Settings.System.putInt(resolver, Settings.System.USER_ROTATION, rotation)) {
                    return@runCatching false
                }
                Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            } else {
                // Keep the current rotation as the fallback while the sensor takes over, so a
                // ROM that briefly applies USER_ROTATION does not jump first.
                Settings.System.putInt(resolver, Settings.System.USER_ROTATION, displayRotation(context))
                Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 1)
            }
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(context: Context): Int =
        (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation
            ?: Surface.ROTATION_0
}