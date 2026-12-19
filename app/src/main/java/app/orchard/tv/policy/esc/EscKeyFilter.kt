package app.orchard.tv.policy.esc

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import app.orchard.tv.ProductTraits
import app.orchard.tv.system.DiagLog
import com.planyourtv.policy.EscBackPolicy

/**
 * A keyboard's Escape as the remote's Back, run inside Home Guard.
 *
 * One accessibility service, one switch: HomeGuardService is the only service the app declares,
 * and this object is the product-owned part of its key path. The guard file carries exactly two
 * calls to it — updateKeyFilter asks wanted() so the key filter comes on while a typing keyboard
 * is attached, and onKeyEvent hands over every filtered key — so an Aerial upgrade re-checks
 * those two lines and nothing else. See doc/AERIAL-MERGE-PLAYBOOK.md §13.
 *
 * Phone shell: no key is ever filtered (HomeGuardService.onKeyEvent returns at its first line),
 * and wanted() is false there too, so a tablet with a Bluetooth keyboard keeps the system's
 * Escape. The rule itself lives in EscBackPolicy so the unit test holds it still across merges.
 */
object EscKeyFilter {
    private const val TAG = "AerialGuard"

    /** Whether a typing keyboard is attached: the one reason Esc has to pass through the filter. */
    fun wanted(service: AccessibilityService): Boolean {
        if (ProductTraits.isPhone) return false
        return runCatching {
            InputDevice.getDeviceIds().any { id ->
                InputDevice.getDevice(id)?.let(::isTypingKeyboard) == true
            }
        }.onFailure { Log.w(TAG, "could not list input devices", it) }.getOrDefault(false)
    }

    /** Escape as Back; every other key, and every key without a typing keyboard, stays the system's. */
    fun onKeyEvent(service: AccessibilityService, event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) return false
        val interactive = (service.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        return when (EscBackPolicy.takeEscape(interactive, event.action == KeyEvent.ACTION_DOWN, event.repeatCount)) {
            EscBackPolicy.Escape.PASS_THROUGH -> false
            EscBackPolicy.Escape.SWALLOW -> true
            EscBackPolicy.Escape.SWALLOW_AND_BACK -> {
                Log.i(TAG, "Escape taken as Back")
                // In the diagnostics too: on TVs whose logcat cannot be read, nothing says
                // whether the key was taken (same reason as the Home Guard diagnostic).
                DiagLog.i("esc: Escape taken as Back")
                if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) Log.w(TAG, "Back was not performed")
                true
            }
        }
    }

    /** A keyboard someone types on; not a virtual one and not a gamepad with a keyboard face. */
    private fun isTypingKeyboard(device: InputDevice): Boolean =
        !device.isVirtual &&
            device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
            // Built-in stand-ins (TCL's sim-kb) are not external; only public from Android 10.
            (Build.VERSION.SDK_INT < 29 || device.isExternal) &&
            !device.supportsSource(InputDevice.SOURCE_GAMEPAD)
}