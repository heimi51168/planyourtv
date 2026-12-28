package app.orchard.tv.phone.compat

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import app.orchard.tv.system.Brightness
import app.orchard.tv.system.DiagLog
import kotlin.math.roundToInt

/**
 * Phone brightness adjustment. [Brightness] writes the standard settings shared with the TV
 * path; some ROMs also keep the user's auto-brightness choice in a companion Settings.System
 * key and restore it on screen-on (Honor MagicOS 8 / 10, Huawei HarmonyOS 4.2 / EMUI 14.2 —
 * measured on CLK-AN00, NDL-W09 and ELS-AN00; see the `brightness` data in phone-vendors).
 * The resolved vendor's action is applied here after the standard writes, for phone builds only.
 */
object PhoneBrightness {
    private const val TAG = "PhoneBrightness"

    /**
     * Steps brightness one notch like the TV path and applies the resolved vendor's companion
     * setting action. Returns the level to show, or null when the panel cannot be changed.
     */
    fun adjust(context: Context, direction: Int): Float? {
        val level = Brightness.adjust(context, direction)
        if (level == null) {
            DiagLog.i("$TAG brightness adjust unavailable")
            return null
        }
        val resolver = context.contentResolver
        val brightness = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        if (brightness <= 0) {
            DiagLog.i("$TAG screen_brightness could not be read back after the brightness write: $brightness")
            return level
        }
        val manual = Settings.System.getInt(
            resolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        if (!manual) {
            DiagLog.i("$TAG screen_brightness_mode is not manual after the brightness write")
            return level
        }
        val profile = try {
            VendorCompat.resolved(context).profile.brightness
        } catch (error: Throwable) {
            DiagLog.e("$TAG vendor brightness profile could not be resolved", error)
            return level
        } ?: return level
        applyCompanionKey(resolver, profile)
        return level
    }

    /**
     * Sets the screen brightness to [fraction] (0..1) in manual mode, like the system slider
     * does, applies the vendor's companion key and reads the setting back. The level is kept in
     * 1..255 so a drag to the bottom never leaves the screen black. Returns the applied 0..1
     * fraction, or null when the write did not land.
     */
    fun setFraction(context: Context, fraction: Float): Float? {
        val target = (fraction.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
        val resolver = context.contentResolver
        return try {
            val modeOk = Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            )
            val levelOk = Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, target)
            val readMode = Settings.System.getInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                -1,
            )
            val readLevel = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
            if (!modeOk || !levelOk ||
                readMode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL ||
                readLevel <= 0
            ) {
                DiagLog.i(
                    "$TAG brightness write failed: modeOk=$modeOk levelOk=$levelOk " +
                        "readMode=$readMode readLevel=$readLevel target=$target",
                )
                return null
            }
            val profile = try {
                VendorCompat.resolved(context).profile.brightness
            } catch (error: Throwable) {
                DiagLog.e("$TAG vendor brightness profile could not be resolved", error)
                null
            }
            if (profile != null) applyCompanionKey(resolver, profile)
            readLevel / 255f
        } catch (error: Exception) {
            DiagLog.e("$TAG brightness write was rejected", error)
            null
        }
    }

    /**
     * Applies the profile's [BrightnessManualModeAction] and reads the key back. A vendor
     * rejection is logged and never crashes the launcher; the standard writes stay in place.
     */
    internal fun applyCompanionKey(
        resolver: ContentResolver,
        profile: VendorBrightness,
    ) {
        when (profile.manualModeAction) {
            BrightnessManualModeAction.WRITE_ZERO ->
                putInt(resolver, profile.manualModeKey, 0)
            BrightnessManualModeAction.DELETE ->
                clearKey(resolver, profile.manualModeKey)
        }
    }

    private fun putInt(resolver: ContentResolver, key: String, value: Int) {
        try {
            val written = Settings.System.putInt(resolver, key, value)
            val read = Settings.System.getInt(resolver, key, Int.MIN_VALUE)
            if (!written || read != value) {
                DiagLog.i("$TAG setting $key write failed: putInt=$written readback=$read expected=$value")
            }
        } catch (error: Exception) {
            DiagLog.e("$TAG setting $key write was rejected", error)
        }
    }

    private fun clearKey(resolver: ContentResolver, key: String) {
        try {
            val cleared = Settings.System.putString(resolver, key, null)
            val read = Settings.System.getString(resolver, key)
            if (!cleared || read != null) {
                DiagLog.i("$TAG setting $key clear failed: putString=$cleared readback=$read")
            }
        } catch (error: Exception) {
            DiagLog.e("$TAG setting $key clear was rejected", error)
        }
    }
}
