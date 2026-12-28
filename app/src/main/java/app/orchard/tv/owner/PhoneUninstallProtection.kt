package app.orchard.tv.owner

/**
 * Phone-only uninstall protection state.
 *
 * Only Device Owner can suspend other apps (the process killer is gated on it), so
 * Profile Owner and Device Admin never count as enabled on phones. Their roles remain
 * in [OwnerStatus] only for cleanup and for the TV flows, which are unchanged.
 */
internal object PhoneUninstallProtection {
    enum class State { CHECKING, READ_FAILED, ENABLED, DISABLED }

    fun isEnabled(level: OwnerStatus.Level): Boolean =
        level == OwnerStatus.Level.DEVICE_OWNER

    fun state(snapshot: OwnerStatus.Snapshot?, checking: Boolean): State = when {
        snapshot == null -> if (checking) State.CHECKING else State.READ_FAILED
        isEnabled(snapshot.level) -> State.ENABLED
        else -> State.DISABLED
    }
}
