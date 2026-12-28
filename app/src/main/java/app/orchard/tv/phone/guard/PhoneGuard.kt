package app.orchard.tv.phone.guard

import android.accessibilityservice.AccessibilityService
import app.orchard.tv.phone.compat.PackageRole
import app.orchard.tv.phone.compat.PhonePackageRoles
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.system.SystemProbe

/**
 * Phone guard facade for policy questions shared by window enforcement and recent tasks.
 *
 * Callers inject service facts (which package is an app / stock home / study app allowed to
 * stay); this object owns the single capability + policy decision so HomeGuardService does not
 * duplicate it.
 */
object PhoneGuard {
    fun isBlockedWindowPackage(
        service: AccessibilityService,
        pkg: String,
        isApp: (String) -> Boolean,
        isStockHome: (String) -> Boolean,
        studyAppMayStay: (String) -> Boolean,
    ): Boolean {
        if (pkg == service.packageName) return false
        if (!isApp(pkg)) return false
        if (PhonePackageRoles.has(service, PackageRole.BOUNDARY_EXCLUDED, pkg)) return false
        if (isStockHome(pkg)) return false
        if (SystemProbe.isSettingsApp(service, pkg)) return false
        if (PolicyModeCoordinator.isChildModeExclusive(pkg)) return true
        if (PolicyModeCoordinator.isLockScreen()) {
            return !studyAppMayStay(pkg)
        }
        return PolicyModeCoordinator.isEnabled() &&
            PolicyModeCoordinator.shouldBlock(service, pkg)
    }
}