package app.orchard.tv.owner

import androidx.annotation.StringRes
import app.orchard.tv.R

/**
 * The protection tier shown across the phone and TV uninstall-protection surfaces.
 *
 * Device owner and closed USB/wireless debugging are independent layers:
 * both full = full protection, owner only = enhanced, debugging closed only = basic,
 * neither = no protection. Unknown is shown when the debugging state cannot be read,
 * never guessed into a higher tier.
 */
enum class ProtectionLevel(
    @StringRes val labelRes: Int,
    @StringRes val hintRes: Int,
) {
    NONE(R.string.super_control_status_none, R.string.super_control_none_hint),
    BASIC(R.string.super_control_status_basic, R.string.super_control_basic_hint),
    ENHANCED(R.string.super_control_status_enhanced, R.string.super_control_enhanced_hint),
    FULL(R.string.super_control_status_owner, R.string.super_control_full_hint),
    UNKNOWN(R.string.super_control_status_unknown, R.string.super_control_unknown_hint),
    ;

    companion object {
        fun resolve(ownerLevel: OwnerStatus.Level, usbDebuggingClosed: Boolean?): ProtectionLevel {
            if (usbDebuggingClosed == null) return UNKNOWN
            val deviceOwner = ownerLevel == OwnerStatus.Level.DEVICE_OWNER
            return when {
                deviceOwner && usbDebuggingClosed -> FULL
                deviceOwner -> ENHANCED
                usbDebuggingClosed -> BASIC
                else -> NONE
            }
        }
    }
}