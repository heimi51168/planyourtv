package app.orchard.tv.phone.guard

import app.orchard.tv.owner.OwnerStatus

/**
 * Decides when the uninstall-protection page offers to turn USB debugging off.
 *
 * Only a device owner gets the prompt (profile owner never does), only when debugging is
 * still open, and only once per device-owner grant. The user can postpone and use the card
 * below as the manual entry, which keeps ADB available for screen mirroring/recording.
 */
object PhoneDebuggingPrompt {
    fun shouldShow(
        level: OwnerStatus.Level,
        debuggingClosed: Boolean?,
        alreadyShown: Boolean,
        otherRequiredReady: Boolean = true,
    ): Boolean =
        otherRequiredReady &&
            level == OwnerStatus.Level.DEVICE_OWNER &&
            debuggingClosed == false &&
            !alreadyShown
}
