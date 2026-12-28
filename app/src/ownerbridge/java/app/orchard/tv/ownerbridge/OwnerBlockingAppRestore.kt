package app.orchard.tv.ownerbridge

import android.content.Context
import app.orchard.tv.R
import app.orchard.tv.owner.OwnerBridgeProbe
import app.orchard.tv.owner.OwnerBridgeStatus
import app.orchard.tv.system.DiagLog

/**
 * Restores preinstalled blocking apps that were uninstalled for user 0 while acquiring
 * the owner role. Every outcome is read back from the package manager; a missing helper,
 * a failed command, or a package that does not come back is reported as a failure and
 * keeps its record for a later retry.
 */
internal object OwnerBlockingAppRestore {
    private const val TAG = "OwnerBridge"

    fun restore(
        context: Context,
        ensureReady: () -> Boolean = { ShizukuOwnerClient.ensureReady() },
        exec: (String) -> ShizukuOwnerClient.ShellResult? = { ShizukuOwnerClient.exec(it) },
    ): OwnerBridgeProbe.RemovedAppsRestoreResult {
        val removed = OwnerBridgeStatus.readRemovedBlockingApps(context)
        if (removed.isEmpty()) {
            return OwnerBridgeProbe.RemovedAppsRestoreResult(emptyList(), emptyList(), false)
        }
        if (!ensureReady()) {
            OwnerBridgeStatus.appendEvent(
                context,
                context.getString(R.string.ownerbridge_log_restore_unavailable),
            )
            return OwnerBridgeProbe.RemovedAppsRestoreResult(
                restored = emptyList(),
                failed = removed,
                bridgeUnavailable = true,
            )
        }
        val restored = mutableListOf<OwnerBridgeStatus.RemovedBlockingApp>()
        val failed = mutableListOf<OwnerBridgeStatus.RemovedBlockingApp>()
        for (app in removed) {
            if (!OwnerBridgeStatus.isValidPackageName(app.packageName)) {
                failed += app
                OwnerBridgeStatus.appendEvent(
                    context,
                    context.getString(
                        R.string.ownerbridge_log_restore_failed,
                        app.label,
                        app.packageName,
                    ),
                )
                continue
            }
            OwnerBridgeStatus.appendEvent(
                context,
                context.getString(
                    R.string.ownerbridge_log_restore_app,
                    app.label,
                    app.packageName,
                ),
            )
            val restoredOk = when (val installed = isInstalledForUser0(app.packageName, exec)) {
                true -> true
                false -> installExisting(app.packageName, exec) &&
                    isInstalledForUser0(app.packageName, exec) == true
                null -> false
            }
            if (restoredOk) {
                OwnerBridgeStatus.removeRemovedBlockingApp(context, app.packageName)
                OwnerBridgeStatus.appendEvent(
                    context,
                    context.getString(
                        R.string.ownerbridge_log_restore_success,
                        app.label,
                        app.packageName,
                    ),
                )
                restored += app
            } else {
                OwnerBridgeStatus.appendEvent(
                    context,
                    context.getString(
                        R.string.ownerbridge_log_restore_failed,
                        app.label,
                        app.packageName,
                    ),
                )
                failed += app
            }
        }
        return OwnerBridgeProbe.RemovedAppsRestoreResult(restored, failed, false)
    }

    private fun installExisting(
        packageName: String,
        exec: (String) -> ShizukuOwnerClient.ShellResult?,
    ): Boolean {
        val primary = exec("cmd package install-existing --user 0 $packageName")
        if (primary?.ok == true) return true
        DiagLog.i("$TAG cmd package install-existing failed for $packageName exit=${primary?.exitCode}")
        val fallback = exec("pm install-existing --user 0 $packageName")
        if (fallback?.ok == true) return true
        DiagLog.i("$TAG pm install-existing failed for $packageName exit=${fallback?.exitCode}")
        return false
    }

    private fun isInstalledForUser0(
        packageName: String,
        exec: (String) -> ShizukuOwnerClient.ShellResult?,
    ): Boolean? {
        val result = exec("pm list packages --user 0 $packageName") ?: return null
        if (!result.ok) return null
        return result.stdout.lineSequence().any { it.trim() == "package:$packageName" }
    }
}
