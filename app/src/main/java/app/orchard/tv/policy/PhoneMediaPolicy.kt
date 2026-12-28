package app.orchard.tv.policy

/**
 * Phone-only media playback authorization, shared by [LockAudioGate] and unit tests.
 *
 * The child guard's authorization does not depend on which surface is in front: a locked child
 * desktop (or a keyguard media card) and an active rule scope use the same policy facts. The
 * app's own audio, essential system apps and the current unlimited set are always allowed; a
 * package holding the lock desktop's one-shot foreground permit (its study round app) is allowed
 * too. Otherwise an active lock blocks every other package, and an active rule scope blocks the
 * packages the foreground guard blocks. Outside both states (parent override, policy off) no
 * package is paused.
 */
internal object PhoneMediaPolicy {
    fun shouldPause(
        packageName: String,
        ownPackage: String,
        lockScreen: Boolean,
        policyEnabled: Boolean,
        blockedInScope: Boolean,
        unlimitedPackages: Set<String>,
        foregroundPermitted: Boolean,
        essential: Boolean,
    ): Boolean {
        if (packageName.isEmpty() || packageName == ownPackage) return false
        if (essential) return false
        if (packageName in unlimitedPackages) return false
        if (foregroundPermitted) return false
        if (lockScreen) return true
        if (policyEnabled) return blockedInScope
        return false
    }
}
