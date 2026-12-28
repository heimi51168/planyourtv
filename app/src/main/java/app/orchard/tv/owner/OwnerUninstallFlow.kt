package app.orchard.tv.owner

import android.content.Context
import app.orchard.tv.R

/**
 * Shared uninstall-exit flow for the status check pages and the protection page.
 *
 * Before the owner role is cleared, preinstalled apps that were uninstalled for user 0
 * while acquiring the role are restored. A restore failure stops the exit so the owner
 * role stays in place and the user can retry; nothing is reported as restored unless the
 * package manager read-back confirmed it.
 */
object OwnerUninstallFlow {
    fun restoreRemovedBlockingApps(context: Context): OwnerBridgeProbe.RemovedAppsRestoreResult =
        OwnerBridgeProbe.restoreRemovedBlockingApps(context)

    fun exitForUninstall(context: Context): OwnerBridgeProbe.RemovedAppsRestoreResult {
        val restore = restoreRemovedBlockingApps(context)
        if (restore.hasFailures) return restore
        OwnerBridgeStatus.setAutoStartSuppressed(context, true)
        OwnerBridgeProbe.stopProvisioning(context)
        OwnerStatus.clearOwner(context)
        return restore
    }

    fun restoreFailureMessage(
        context: Context,
        result: OwnerBridgeProbe.RemovedAppsRestoreResult,
    ): String? {
        if (!result.hasFailures) return null
        val names = result.failed.joinToString(", ") { it.label.ifBlank { it.packageName } }
        return if (result.bridgeUnavailable) {
            context.getString(R.string.uninstall_restore_failed_bridge, names)
        } else {
            context.getString(R.string.uninstall_restore_failed_apps, names)
        }
    }

    fun restoredNames(result: OwnerBridgeProbe.RemovedAppsRestoreResult): String =
        result.restored.joinToString(", ") { it.label.ifBlank { it.packageName } }
}
