package app.orchard.tv.system

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import app.orchard.tv.phone.compat.PhoneBrightness

/**
 * Absolute brightness and media-volume controls for the phone child quick panel. Normal apps
 * cannot toggle Wi-Fi, mobile data or Bluetooth directly (Android 10+), so those rows open their
 * child-safe settings pages; brightness and volume are written here and read back to verify.
 * Every read and write fails explicitly (null) instead of guessing a value.
 */
object PhoneQuickControls {
    private const val TAG = "PhoneQuickControls"

    /** Current screen brightness as 0..1, or null when the setting cannot be read. */
    fun brightness(context: Context): Float? = runCatching {
        val value = Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS,
            -1,
        )
        if (value < 0) null else value.coerceIn(0, 255) / 255f
    }.onFailure { DiagLog.e("quick panel: brightness read failed", it) }.getOrNull()

    /** Sets the brightness to [fraction] (0..1); returns the applied 0..1 or null on failure. */
    fun setBrightness(context: Context, fraction: Float): Float? =
        PhoneBrightness.setFraction(context, fraction)

    /** Current media volume (level, max, mute state). */
    fun volume(context: Context): VolumeStatus = SystemProbe.volume(context)

    /** Sets the media volume step (clamped to 0..max) and verifies the read-back. */
    fun setVolumeStep(context: Context, step: Int): VolumeStatus? {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        return try {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = step.coerceIn(0, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            val read = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (read != target) {
                Log.e(TAG, "quick panel: volume read-back mismatch expected=$target read=$read")
                return null
            }
            SystemProbe.volume(context)
        } catch (error: Exception) {
            DiagLog.e("quick panel: volume write failed", error)
            null
        }
    }
}
