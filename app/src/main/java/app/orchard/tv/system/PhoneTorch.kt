package app.orchard.tv.system

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build

/**
 * The phone's torch for the quick-settings tile. Camera2's setTorchMode needs no camera session;
 * a few OEM camera services still reject it without the CAMERA permission, in which case callers
 * get false and report the failure instead of pretending the torch switched.
 *
 * Only the torches that advertise a flash unit are considered. Nothing here runs on a TV: TV
 * Control Center never builds the phone quick tiles.
 */
object PhoneTorch {
    fun cameraManager(context: Context): CameraManager? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) null
        else context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager

    /** The first camera with a flash unit, or null when the device has no usable torch. */
    fun cameraId(context: Context): String? {
        val cm = cameraManager(context) ?: return null
        return runCatching {
            cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.onFailure { DiagLog.e("torch: camera scan failed", it) }.getOrNull()
    }

    /** Turns the torch on or off; false when the system refused the call. */
    fun setTorch(context: Context, cameraId: String, on: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        val cm = cameraManager(context) ?: return false
        return runCatching {
            cm.setTorchMode(cameraId, on)
            true
        }.onFailure { DiagLog.e("torch: setTorchMode($cameraId, $on) failed", it) }.getOrDefault(false)
    }
}
