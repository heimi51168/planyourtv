package app.orchard.tv.ownerbridge

import android.os.Build
import app.orchard.tv.owner.OwnerBridgeProbe
import app.orchard.tv.owner.OwnerBridgeProbe.State
import app.orchard.tv.owner.OwnerBridgeStatus
import rikka.shizuku.ShizukuProvider

/**
 * The Shizuku binder receiver.
 *
 * The official provider's library declares minSdk 23 while the TV app still
 * supports Android 5.0. Below Android 7.0 the provider reports success without
 * running the library's Sui setup; the owner bridge is unsupported there and
 * its service stops before using it. Returning true (not false) matters: a
 * provider whose onCreate returns false makes the app fail to start.
 */
class OwnerBridgeShizukuProvider : ShizukuProvider() {
    override fun onCreate(): Boolean {
        // Stage the one-command starter in external files. Do it before the provider
        // can receive a binder so a fresh install has it by the time Status Check opens.
        context?.applicationContext?.let { OwnerBridgePayload.prepareAsync(it) }
        OwnerBridgeProbe.register(
            probe = {
                // The page should turn green as soon as the externally started server
                // is reachable. The patched server auto-grants the request; waiting a
                // few seconds here is fine because the page reads this on its IO poll.
                if (Build.VERSION.SDK_INT >= 24) ShizukuOwnerClient.ensureReady() else false
            },
            stateProbe = {
                when {
                    Build.VERSION.SDK_INT < 24 -> State.NOT_STARTED
                    !ShizukuOwnerClient.available() -> State.NOT_STARTED
                    ShizukuOwnerClient.permitted() -> State.READY
                    else -> State.PERMISSION_PENDING
                }
            },
            starter = { context ->
                if (Build.VERSION.SDK_INT >= 24) {
                    OwnerProvisioningService.start(context)
                }
            },
            remover = { context, packageName ->
                if (Build.VERSION.SDK_INT >= 24) {
                    OwnerProvisioningService.requestRemoveApp(context, packageName)
                }
            },
            restorer = { context ->
                if (Build.VERSION.SDK_INT >= 24) {
                    OwnerBlockingAppRestore.restore(context)
                } else {
                    OwnerBridgeProbe.RemovedAppsRestoreResult(
                        restored = emptyList(),
                        failed = OwnerBridgeStatus.readRemovedBlockingApps(context),
                        bridgeUnavailable = true,
                    )
                }
            },
            stopper = { context ->
                OwnerProvisioningService.stop(context)
            },
            commonStarter = { context ->
                if (Build.VERSION.SDK_INT >= 24) {
                    ShizukuCommonPermissions.startIfReady(context)
                }
            },
            reauthorizer = { context, onFinished ->
                if (Build.VERSION.SDK_INT >= 24) {
                    ShizukuCommonPermissions.reauthorize(context, onFinished)
                } else {
                    onFinished?.invoke()
                }
            },
            shellRunner = { command ->
                if (Build.VERSION.SDK_INT < 24 || !ShizukuOwnerClient.ensureReady()) {
                    null
                } else {
                    val result = ShizukuOwnerClient.exec(command)
                    val text = result?.combined.orEmpty()
                    result?.ok == true &&
                        text.contains("Starting") &&
                        !text.contains("Error") &&
                        !text.contains("Exception")
                }
            },
        )
        if (Build.VERSION.SDK_INT < 24) return true
        return super.onCreate()
    }
}