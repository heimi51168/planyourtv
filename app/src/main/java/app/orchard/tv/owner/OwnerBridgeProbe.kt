package app.orchard.tv.owner

import android.content.Context
import app.orchard.tv.system.DiagLog

/**
 * A flavor-neutral hook to the phone / guard-only Shizuku client.
 *
 * The standard build has no Shizuku classes, so the shared status page cannot
 * import them directly. The owner bridge provider registers a probe and a
 * service starter when the app process starts; builds without the bridge leave
 * them null and the page hides the row.
 */
object OwnerBridgeProbe {
    enum class State {
        NOT_STARTED,
        PERMISSION_PENDING,
        READY,
    }

    /**
     * Result of restoring preinstalled blocking apps that were uninstalled for user 0.
     * [restored] entries are already installed and forgotten; [failed] entries stay
     * recorded for a later retry. [bridgeUnavailable] means the embedded helper could
     * not be reached, so neither restoration nor rollback may be reported as done.
     */
    data class RemovedAppsRestoreResult(
        val restored: List<OwnerBridgeStatus.RemovedBlockingApp>,
        val failed: List<OwnerBridgeStatus.RemovedBlockingApp>,
        val bridgeUnavailable: Boolean,
    ) {
        val hasFailures: Boolean get() = bridgeUnavailable || failed.isNotEmpty()
    }

    @Volatile
    private var probe: (() -> Boolean?)? = null

    @Volatile
    private var stateProbe: (() -> State?)? = null

    @Volatile
    private var starter: ((Context) -> Unit)? = null

    @Volatile
    private var remover: ((Context, String) -> Unit)? = null

    @Volatile
    private var restorer: ((Context) -> RemovedAppsRestoreResult)? = null

    @Volatile
    private var stopper: ((Context) -> Unit)? = null

    @Volatile
    private var commonStarter: ((Context) -> Unit)? = null

    @Volatile
    private var reauthorizer: ((Context, (() -> Unit)?) -> Unit)? = null

    /**
     * Runs one shell command through the embedded Shizuku server. Used by the vendor
     * compatibility layer to open an account screen that is not exported (Honor's
     * account center is one). Null means the bridge or Shizuku is unavailable.
     */
    @Volatile
    private var shellRunner: ((String) -> Boolean?)? = null

    fun register(
        probe: () -> Boolean?,
        stateProbe: () -> State?,
        starter: (Context) -> Unit,
        remover: (Context, String) -> Unit,
        restorer: (Context) -> RemovedAppsRestoreResult,
        stopper: (Context) -> Unit,
        commonStarter: (Context) -> Unit,
        reauthorizer: (Context, (() -> Unit)?) -> Unit,
        shellRunner: (String) -> Boolean?,
    ) {
        this.probe = probe
        this.stateProbe = stateProbe
        this.starter = starter
        this.remover = remover
        this.restorer = restorer
        this.stopper = stopper
        this.commonStarter = commonStarter
        this.reauthorizer = reauthorizer
        this.shellRunner = shellRunner
    }

    /** True when the embedded Shizuku binder is alive and this app holds its permission. */
    fun shizukuReadyOrNull(): Boolean? = probe?.invoke()

    /**
     * Non-blocking state of the embedded ADB helper for display. Null when this
     * build has no bridge; NOT_STARTED means the computer has not started the
     * embedded server yet, PERMISSION_PENDING means it is running but the app
     * permission has not been granted, READY means layer 1 can run.
     */
    fun shizukuStateOrNull(): State? = stateProbe?.invoke()

    /**
     * True when this build includes the owner bridge at all. The uninstall page
     * uses this to hide the manual keep-alive row on Shizuku builds: the worker
     * pauses and restores the account by itself, and a manual switch would only
     * create a way to leave it off by mistake. Builds without the bridge keep
     * the row as their only manual setup path.
     */
    fun hasBridge(): Boolean = probe != null

    /**
     * Asks the bridge to re-assert layer 1 (the common adb-only permissions)
     * when Shizuku is already running. This runs off the caller's thread and is
     * throttled by the bridge; a build without the bridge does nothing.
     */
    fun startCommonPermissions(context: Context) {
        val start = commonStarter ?: return
        try {
            start(context)
        } catch (t: Throwable) {
            DiagLog.e("OwnerBridgeProbe could not start the common-permission service", t)
        }
    }

    /**
     * Runs layer 1 immediately, bypassing the foreground throttle, then invokes
     * [onFinished] on a worker thread. Returns false when this build has no bridge.
     */
    fun reauthorizeCommonPermissions(context: Context, onFinished: (() -> Unit)? = null): Boolean {
        val refresh = reauthorizer ?: return false
        return try {
            refresh(context, onFinished)
            true
        } catch (t: Throwable) {
            DiagLog.e("OwnerBridgeProbe could not re-authorize the common permissions", t)
            onFinished?.invoke()
            false
        }
    }

    /**
     * Starts an explicit component with `am start -n` through Shizuku. Returns true on
     * success, false when the command ran but did not start it, and null when the
     * bridge/Shizuku is unavailable. Must be called off the main thread.
     */
    fun startComponentViaShell(component: String): Boolean? {
        val run = shellRunner ?: return null
        return try {
            run("am start -n $component")
        } catch (t: Throwable) {
            DiagLog.e("OwnerBridgeProbe could not run the shell launch", t)
            null
        }
    }

    /**
     * Starts the one-shot owner worker from the status page. Returns false for a
     * build without the bridge, or when Android refuses to start the service
     * (for example a background-start restriction). The caller reports the
     * failure in the diagnostic log instead of pretending setup is running.
     */
    fun startProvisioning(context: Context): Boolean {
        val start = starter ?: return false
        return try {
            start(context)
            true
        } catch (t: Throwable) {
            DiagLog.e("OwnerBridgeProbe could not start the owner service", t)
            false
        }
    }

    /**
     * Asks the owner worker to uninstall one app whose account blocks owner
     * setup. The service re-reads the account list and refuses packages that are
     * no longer present or belong to this app. Preinstalled system apps are
     * allowed and recorded for restoration when the owner protection is cleared.
     */
    fun removeBlockingApp(context: Context, packageName: String): Boolean {
        val remove = remover ?: return false
        return try {
            remove(context, packageName)
            true
        } catch (t: Throwable) {
            DiagLog.e("OwnerBridgeProbe could not request the blocking-app removal", t)
            false
        }
    }

    /**
     * Restores preinstalled apps recorded after a successful user-scoped uninstall.
     * Must be called off the main thread. An empty record list succeeds without
     * touching Shizuku; otherwise a missing helper is reported explicitly instead of
     * pretending the apps came back.
     */
    fun restoreRemovedBlockingApps(context: Context): RemovedAppsRestoreResult {
        val removed = OwnerBridgeStatus.readRemovedBlockingApps(context)
        if (removed.isEmpty()) {
            return RemovedAppsRestoreResult(emptyList(), emptyList(), bridgeUnavailable = false)
        }
        val restore = restorer
            ?: return RemovedAppsRestoreResult(emptyList(), removed, bridgeUnavailable = true)
        return try {
            restore(context)
        } catch (t: Throwable) {
            DiagLog.e("OwnerBridgeProbe could not restore the removed blocking apps", t)
            RemovedAppsRestoreResult(emptyList(), removed, bridgeUnavailable = false)
        }
    }

    /**
     * Stops the running owner worker. The exit action uses this before clearing
     * the owner role; otherwise the worker keeps polling and can acquire a role
     * again in the middle of the exit.
     */
    fun stopProvisioning(context: Context): Boolean {
        val stop = stopper ?: return false
        return try {
            stop(context)
            true
        } catch (t: Throwable) {
            DiagLog.e("OwnerBridgeProbe could not stop the owner service", t)
            false
        }
    }
}