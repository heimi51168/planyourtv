package app.orchard.tv.ownerbridge

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.owner.OwnerBridgeStatus
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.compat.CapabilityId
import app.orchard.tv.phone.compat.CapabilityRequirement
import app.orchard.tv.phone.compat.RouteKey
import app.orchard.tv.phone.compat.SettingsRoute
import app.orchard.tv.phone.compat.VendorCatalog
import app.orchard.tv.phone.compat.VendorProbe
import app.orchard.tv.phone.nav.NavigationApplyStatus
import app.orchard.tv.phone.nav.PhoneNavigation
import app.orchard.tv.phone.setup.CapabilityState
import app.orchard.tv.phone.setup.PhoneProvisioner
import app.orchard.tv.phone.setup.ShellResult
import app.orchard.tv.phone.setup.ShellRunner
import app.orchard.tv.system.DiagLog

/**
 * Layer 1 of the Shizuku bridge: the device-side capabilities the installer used to grant
 * over USB ADB.
 *
 * The embedded server is started from the computer. The patched server treats
 * this package as its manager, so the app can run these shell commands without
 * any user-visible Shizuku UI. Layer 1 runs as soon as the server is reachable:
 *
 * - the status page's permission rows turn green without the AI running each
 *   `pm grant` / `appops set` command;
 * - on phone builds every other required capability with verified shell data in
 *   `phone-vendors/` also runs here (for example three-button navigation), each
 *   with its catalog read-back; capabilities without shell data stay on their
 *   route/manual path;
 * - the parent never has to open uninstall protection to get a usable guard.
 *
 * Uninstall protection itself (device/profile owner, uninstall blocking, the
 * vendor quick-settings tile) is layer 2. It starts from the protection page,
 * an explicit owner-setup request, or one bounded automatic attempt scheduled
 * by [startIfReady]; this object's grants never touch accounts or owner state
 * themselves.
 *
 * Failures are not swallowed. Every rejected required grant is written to the
 * protection page's diagnostic log with its command output; optional OEM/API
 * probes are reported in one line. The status page remains the source of truth
 * for whether the system actually applied a grant.
 */
object ShizukuCommonPermissions {
    private const val TAG = "OwnerBridge"
    private const val CHECK_INTERVAL_MS = 5 * 60_000L
    private const val READY_WAIT_MS = 2_000L

    private val checkLock = Any()
    private val grantLock = Any()
    private var lastCheckAt = 0L
    private var checking = false
    private var autoOwnerAttempted = false

    data class Outcome(
        val succeeded: Int,
        val failed: Int,
        val optionalRejected: List<String>,
    ) {
        val ready: Boolean get() = failed == 0
    }

    private class Tally {
        var succeeded = 0
        var failed = 0
        val optional = mutableListOf<String>()
    }

    /**
     * Starts the one-shot service when the binder is already up, at most once
     * per [CHECK_INTERVAL_MS]. Called when the app comes to the foreground so a
     * Shizuku server started outside tools/start_shizuku.sh still gets layer 1.
     *
     * The first ready check in a process also starts one bounded automatic owner
     * attempt (unless the user explicitly exited owner mode or an owner already
     * exists). A conflict is reported and stops instead of holding the user in
     * owner setup; subsequent checks only re-assert the shizuku-grantable
     * capabilities. Phone builds use the phone-vendors catalog; TV builds use
     * their existing TV permission set.
     */
    fun startIfReady(context: Context) {
        synchronized(checkLock) {
            val now = SystemClock.elapsedRealtime()
            if (checking || now - lastCheckAt < CHECK_INTERVAL_MS) return
            checking = true
        }
        val app = context.applicationContext
        Thread(
            {
                var started = false
                try {
                    if (ShizukuOwnerClient.ensureReady(READY_WAIT_MS)) {
                        if (claimAutoOwnerAttempt(app)) {
                            try {
                                OwnerProvisioningService.startAuto(app)
                            } catch (t: Throwable) {
                                synchronized(checkLock) { autoOwnerAttempted = false }
                                throw t
                            }
                        } else {
                            OwnerProvisioningService.startCommon(app)
                        }
                        started = true
                    }
                } catch (t: Throwable) {
                    DiagLog.e("$TAG common-permission check failed", t)
                } finally {
                    synchronized(checkLock) {
                        // Throttle only a check that reached Shizuku; a foreground call while
                        // the server was still starting must not suppress the next retry for
                        // five minutes.
                        if (started) lastCheckAt = SystemClock.elapsedRealtime()
                        checking = false
                    }
                }
            },
            "shizuku-common-check",
        ).apply { isDaemon = true }.start()
    }

    private fun claimAutoOwnerAttempt(app: Context): Boolean {
        synchronized(checkLock) {
            if (autoOwnerAttempted) return false
            if (OwnerBridgeStatus.isAutoStartSuppressed(app)) return false
            val level = OwnerStatus.level(app)
            val eligible = if (ProductTraits.isPhone) {
                // A phone with residual profile owner / device admin still needs to be
                // upgraded to Device Owner; only Device Owner ends the attempt.
                level != OwnerStatus.Level.DEVICE_OWNER
            } else {
                level == OwnerStatus.Level.NONE
            }
            if (!eligible) return false
            autoOwnerAttempted = true
            return true
        }
    }

    /**
     * Runs layer 1 immediately from an explicit user refresh (bypassing the
     * foreground throttle) and invokes [onFinished] on the worker thread when
     * the attempt completes. When the embedded server is not running this only
     * logs and finishes; the status page reports that state explicitly rather
     * than pretending permissions were granted.
     */
    fun reauthorize(context: Context, onFinished: (() -> Unit)? = null) {
        val app = context.applicationContext
        Thread(
            {
                try {
                    if (ShizukuOwnerClient.ensureReady()) {
                        val outcome = grant(app)
                        if (outcome.ready) {
                            synchronized(checkLock) { lastCheckAt = SystemClock.elapsedRealtime() }
                        }
                    } else {
                        DiagLog.i("$TAG common permissions skipped: Shizuku is not ready")
                    }
                } catch (t: Throwable) {
                    DiagLog.e("$TAG common-permission refresh failed", t)
                } finally {
                    onFinished?.invoke()
                }
            },
            "shizuku-common-refresh",
        ).apply { isDaemon = true }.start()
    }

    /**
     * Grants layer 1. The caller must be on a background thread; every command
     * goes through the embedded Shizuku server and therefore runs as shell.
     */
    fun grant(context: Context): Outcome = synchronized(grantLock) {
        grantLocked(context)
    }

    private fun grantLocked(context: Context): Outcome {
        val app = context.applicationContext
        val pkg = app.packageName
        if (!ShizukuOwnerClient.ensureReady()) {
            DiagLog.i("$TAG common permissions skipped: Shizuku is not ready")
            OwnerBridgeStatus.appendEvent(
                app,
                app.getString(R.string.ownerbridge_log_common_not_ready),
            )
            return Outcome(0, 1, emptyList())
        }

        val declared = declaredPermissions(app)
        if (declared == null) {
            DiagLog.i("$TAG could not read the declared permissions")
            OwnerBridgeStatus.appendEvent(
                app,
                app.getString(R.string.ownerbridge_log_common_manifest_failed),
            )
            return Outcome(0, 1, emptyList())
        }

        val tally = Tally()
        val sdk = Build.VERSION.SDK_INT

        // Declared runtime / signature permissions. A `pm grant` on a permission
        // the manifest does not declare is a hard failure, so the set comes from
        // PackageManager instead of a hardcoded list.
        if (ProductTraits.isPhone) {
            grantPhoneCapabilities(app, tally)
        } else {
            // TV install grants. The TV never asks for POST_NOTIFICATIONS and
            // does not use the phone battery/background bucket policy; TCL-based
            // firmwares need their auto-start ops instead.
            grantDeclared(app, tally, declared, "android.permission.WRITE_SECURE_SETTINGS")
            grantDeclared(app, tally, declared, "android.permission.ACCESS_FINE_LOCATION")
            grantTvAppOps(app, tally, pkg, sdk)
        }

        grantAccessibility(app, tally, pkg)
        grantNotificationListener(app, tally, pkg)
        applyLanStaticIp(app, tally)

        if (tally.optional.isNotEmpty()) {
            OwnerBridgeStatus.appendEvent(
                app,
                app.getString(
                    R.string.ownerbridge_log_common_optional,
                    tally.optional.joinToString(", "),
                ),
            )
        }
        OwnerBridgeStatus.appendEvent(
            app,
            app.getString(
                R.string.ownerbridge_log_common_done,
                tally.succeeded,
                tally.failed,
            ),
        )
        DiagLog.i(
            "$TAG common permissions succeeded=${tally.succeeded} " +
                "failed=${tally.failed} optional=${tally.optional.joinToString(",")}",
        )
        return Outcome(tally.succeeded, tally.failed, tally.optional)
    }

    /**
     * Phone layer 1 runs the shipped `commonPermissions` capability from
     * `phone-vendors/` so the app and tools/install_phone.sh share the same shell data,
     * then applies the other required phone capabilities that declare verified shell steps
     * (navigation mode first, because it is a catalog ordered switch rather than a linear
     * grant). A missing capability or catalog is an explicit failure, never a hardcoded
     * fallback.
     */
    private fun grantPhoneCapabilities(context: Context, tally: Tally) {
        val runner = object : ShellRunner {
            override fun exec(command: String): ShellResult? =
                ShizukuOwnerClient.exec(command)?.let {
                    ShellResult(it.command, it.exitCode, it.stdout, it.stderr)
                }
        }
        val common = try {
            PhoneProvisioner.provision(context, CapabilityId.COMMON_PERMISSIONS, runner)
        } catch (t: Throwable) {
            DiagLog.e("$TAG commonPermissions capability could not run", t)
            null
        }
        if (common == null) {
            tally.failed++
            appendFailure(context, "commonPermissions", "capability is missing from phone-vendors")
        } else {
            tally.succeeded += common.succeeded
            tally.failed += common.failed
            tally.optional += common.optionalFailed
            for (failure in common.failures) {
                appendFailure(context, "commonPermissions", failure)
            }
        }

        applyNavigationCapability(context, runner, tally)
        applyRemainingShellCapabilities(context, runner, tally)
        appendRouteDiagnostics(context)
    }

    /**
     * Records which status-page routes resolved on this device, and for every unavailable route
     * appends the catalog manual steps to the owner log. This is the AI-facing diagnostic trail
     * when an automatic grant leaves a row pending: it shows whether the failure was the capability
     * itself or a route this ROM does not expose. Only logs; never changes permissions or UI.
     */
    private fun appendRouteDiagnostics(context: Context) {
        try {
            val resolved = PhoneProvisioner.resolvedProfile(context)
            val probe = VendorProbe(context, VendorCatalog.load(context.assets))
            for (key in RouteKey.entries) {
                val route = probe.resolve(resolved.profile, key)
                val steps = probe.manualSteps(resolved.profile, key)
                when (route) {
                    is SettingsRoute.Available -> {
                        val intent = route.intent
                        DiagLog.i(
                            "$TAG route ${key.id} available action=${intent.action ?: "-"} " +
                                "component=${intent.component?.flattenToShortString() ?: "-"} " +
                                "package=${intent.`package` ?: "-"}",
                        )
                    }
                    is SettingsRoute.Unavailable -> {
                        DiagLog.i(
                            "$TAG route ${key.id} unavailable reason=${route.reason} " +
                                "manual=${steps.size}",
                        )
                        if (steps.isNotEmpty()) {
                            OwnerBridgeStatus.appendEvent(
                                context,
                                context.getString(
                                    R.string.ownerbridge_log_route_manual,
                                    key.id,
                                    route.reason.name,
                                    steps.joinToString(" / "),
                                ),
                            )
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            DiagLog.e("$TAG route diagnostics could not run", t)
        }
    }

    /**
     * Navigation is an ordered "try until one reads back as three-button" switch, so it cannot
     * be executed as a linear list of independent shell steps. It still uses the shared
     * `navigation.switch` catalog and requires read-back confirmation.
     */
    private fun applyNavigationCapability(
        context: Context,
        runner: ShellRunner,
        tally: Tally,
    ) {
        val result = try {
            PhoneNavigation.applyThreeButton(context, runner)
        } catch (t: Throwable) {
            DiagLog.e("$TAG navigationMode capability could not run", t)
            null
        }
        if (result == null) {
            tally.failed++
            appendFailure(context, "navigationMode", "navigation switch failed to run")
            return
        }
        when (result.status) {
            NavigationApplyStatus.ALREADY_THREE_BUTTON -> {
                DiagLog.i("$TAG navigationMode already three-button")
            }
            NavigationApplyStatus.SWITCHED -> {
                tally.succeeded++
                DiagLog.i("$TAG navigationMode switched to three-button")
            }
            NavigationApplyStatus.FAILED -> {
                tally.failed++
                appendFailure(
                    context,
                    "navigationMode",
                    "not confirmed (before=${result.before.mode} after=${result.after.mode} " +
                        "attempted=${result.attempted} rejected=${result.rejected})",
                )
            }
        }
    }

    /**
     * Runs every remaining capability that is explicitly required and carries shell steps in the
     * catalog. Unknown/candidate capabilities, capabilities without shell steps and manual-only
     * capabilities are intentionally left on their route/manual path.
     */
    private fun applyRemainingShellCapabilities(
        context: Context,
        runner: ShellRunner,
        tally: Tally,
    ) {
        val resolved = try {
            PhoneProvisioner.resolvedProfile(context)
        } catch (t: Throwable) {
            DiagLog.e("$TAG phone-vendors profile could not be resolved", t)
            tally.failed++
            appendFailure(context, "phone-vendors", "catalog could not be resolved")
            return
        }
        for ((id, capability) in resolved.profile.capabilities) {
            if (id == CapabilityId.COMMON_PERMISSIONS || id == CapabilityId.NAVIGATION_MODE) continue
            if (capability.required != CapabilityRequirement.YES) continue
            if (capability.provision.none { step -> step.shell.isNotEmpty() }) continue
            val state = try {
                PhoneProvisioner.evaluateState(context, capability, resolved.osVersion, runner)
            } catch (t: Throwable) {
                DiagLog.e("$TAG ${id.id} state could not be evaluated", t)
                CapabilityState.UNKNOWN
            }
            if (state == CapabilityState.GRANTED) {
                DiagLog.i("$TAG ${id.id} already granted")
                continue
            }
            val result = try {
                PhoneProvisioner.provision(context, id, runner)
            } catch (t: Throwable) {
                DiagLog.e("$TAG ${id.id} capability could not run", t)
                null
            }
            if (result == null) {
                tally.failed++
                appendFailure(context, id.id, "capability is missing from phone-vendors")
                continue
            }
            tally.succeeded += result.succeeded
            tally.failed += result.failed
            tally.optional += result.optionalFailed
            for (failure in result.failures) {
                appendFailure(context, id.id, failure)
            }
        }
    }

    /**
     * Fixes the current Wi-Fi network to a static IPv4 configuration as part of layer 1 for
     * both phone and TV builds. The helper reads back the saved Wi-Fi config; only a matching
     * read-back is reported as applied, and an already-static matching config is left alone.
     */
    private fun applyLanStaticIp(context: Context, tally: Tally) {
        val result = try {
            LanStaticIp.configure(context)
        } catch (t: Throwable) {
            DiagLog.e("$TAG staticIp could not run", t)
            LanStaticIp.Result.Failed(t.message ?: t.javaClass.simpleName)
        }
        when (result) {
            is LanStaticIp.Result.Applied -> {
                tally.succeeded++
                DiagLog.i("$TAG staticIp applied ip=${result.ip}")
                OwnerBridgeStatus.appendEvent(
                    context,
                    context.getString(R.string.ownerbridge_log_static_ip_applied, result.ip),
                )
            }
            is LanStaticIp.Result.AlreadyStatic -> {
                DiagLog.i("$TAG staticIp already static ip=${result.ip}")
            }
            is LanStaticIp.Result.Skipped -> {
                DiagLog.i("$TAG staticIp skipped: ${result.reason}")
                OwnerBridgeStatus.appendEvent(
                    context,
                    context.getString(R.string.ownerbridge_log_static_ip_skipped),
                )
            }
            is LanStaticIp.Result.Unsupported -> {
                DiagLog.i("$TAG staticIp unsupported: ${result.reason}")
                OwnerBridgeStatus.appendEvent(
                    context,
                    context.getString(R.string.ownerbridge_log_static_ip_unsupported),
                )
            }
            is LanStaticIp.Result.Failed -> {
                tally.failed++
                DiagLog.i("$TAG staticIp failed: ${result.detail}")
                OwnerBridgeStatus.appendEvent(
                    context,
                    context.getString(R.string.ownerbridge_log_static_ip_failed),
                )
            }
        }
    }

    private fun appendFailure(context: Context, label: String, detail: String) {
        DiagLog.i("$TAG required grant failed: $label ($detail)")
        OwnerBridgeStatus.appendEvent(
            context,
            context.getString(R.string.ownerbridge_log_common_failed, label, detail),
        )
    }

    private fun grantTvAppOps(context: Context, tally: Tally, pkg: String, sdk: Int) {
        runRequired(context, tally, "WRITE_SETTINGS app-op", "appops set $pkg WRITE_SETTINGS allow")
        runRequired(context, tally, "GET_USAGE_STATS app-op", "appops set $pkg GET_USAGE_STATS allow")
        // Android 5 only knows the legacy op name; newer TVs accept the standard one above.
        runOptional(
            context,
            tally,
            "android:get_usage_stats",
            "appops set $pkg android:get_usage_stats allow",
        )
        runRequired(
            context,
            tally,
            "SYSTEM_ALERT_WINDOW app-op",
            "appops set $pkg SYSTEM_ALERT_WINDOW allow",
        )
        runRequired(
            context,
            tally,
            "REQUEST_INSTALL_PACKAGES app-op",
            "appops set $pkg REQUEST_INSTALL_PACKAGES allow",
        )
        if (sdk >= 33) {
            runOptional(
                context,
                tally,
                "ACCESS_RESTRICTED_SETTINGS",
                "appops set $pkg ACCESS_RESTRICTED_SETTINGS allow",
            )
        }
        // TCL/FFALCON and some other TV firmwares gate auto-start behind these ops.
        // Other firmwares reject the unknown names; that is expected and reported as optional.
        for (op in listOf("APP_AUTO_START", "APP_ASSOC_START", "AUTO_START", "ASSOC_START")) {
            runOptional(context, tally, op, "appops set $pkg $op allow")
        }
    }

    private fun declaredPermissions(context: Context): Set<String>? =
        try {
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS,
            )
            info.requestedPermissions?.toSet().orEmpty()
        } catch (t: Throwable) {
            DiagLog.e("$TAG could not read requested permissions", t)
            null
        }

    private fun grantDeclared(
        context: Context,
        tally: Tally,
        declared: Set<String>,
        permission: String,
    ) {
        if (permission !in declared) {
            // Not part of this flavor's manifest: nothing to grant, not a failure.
            DiagLog.i("$TAG $permission is not declared; skipping")
            return
        }
        runRequired(
            context,
            tally,
            permission,
            "pm grant ${context.packageName} $permission",
        )
    }

    private fun runRequired(context: Context, tally: Tally, label: String, command: String) {
        // Every command is a separate Shizuku shell process. A rejection or a
        // transport error is recorded here and the next command still runs.
        val result = runCatching { ShizukuOwnerClient.exec(command) }.getOrElse { error ->
            DiagLog.e("$TAG required grant threw: $label", error)
            null
        }
        if (result?.ok == true) {
            tally.succeeded++
            return
        }
        tally.failed++
        val detail = when {
            result == null -> "no shell process"
            else -> "exit ${result.exitCode}: ${result.combined.ifBlank { "(no output)" }}"
        }
        DiagLog.i("$TAG required grant failed: $label ($detail)")
        OwnerBridgeStatus.appendEvent(
            context,
            context.getString(R.string.ownerbridge_log_common_failed, label, detail),
        )
    }

    private fun runOptional(context: Context, tally: Tally, label: String, command: String) {
        val result = runCatching { ShizukuOwnerClient.exec(command) }.getOrElse { error ->
            DiagLog.e("$TAG optional grant threw: $label", error)
            null
        }
        if (result?.ok != true) {
            tally.optional.add(label)
            DiagLog.i("$TAG optional grant rejected: $label (exit ${result?.exitCode ?: -1})")
        }
    }

    private fun grantAccessibility(context: Context, tally: Tally, pkg: String) {
        val component = "$pkg/app.orchard.tv.guard.HomeGuardService"
        appendSecureList(context, tally, "accessibility services", "enabled_accessibility_services", component)
        runRequired(
            context,
            tally,
            "accessibility_enabled",
            "settings put secure accessibility_enabled 1",
        )
        val enabled = readSetting("secure", "accessibility_enabled")
        if (enabled != "1") {
            // The write above may have been rejected even with exit 0 on some ROMs.
            tally.failed++
            OwnerBridgeStatus.appendEvent(
                context,
                context.getString(
                    R.string.ownerbridge_log_common_failed,
                    "accessibility_enabled read-back",
                    enabled ?: "read failed",
                ),
            )
        }
    }

    private fun grantNotificationListener(context: Context, tally: Tally, pkg: String) {
        val component = "$pkg/app.orchard.tv.guard.RevivalListener"
        // Android 8+ authorizes notification listeners through this command; older
        // bridges write the secure list directly. Try both and verify the list, which
        // is what the system reads on every Android this bridge supports.
        val allow = ShizukuOwnerClient.exec("cmd notification allow_listener $component")
        if (allow?.ok != true) {
            DiagLog.i("$TAG cmd notification allow_listener rejected: ${allow?.combined}")
        }
        appendSecureList(context, tally, "notification listeners", "enabled_notification_listeners", component)
    }

    private fun appendSecureList(
        context: Context,
        tally: Tally,
        label: String,
        key: String,
        component: String,
    ) {
        val current = readSetting("secure", key)
        if (current == null) {
            tally.failed++
            OwnerBridgeStatus.appendEvent(
                context,
                context.getString(
                    R.string.ownerbridge_log_common_failed,
                    label,
                    "could not read settings",
                ),
            )
            return
        }
        val parts = current.split(':').map { it.trim() }.filter { it.isNotEmpty() }
        if (component in parts) {
            tally.succeeded++
            return
        }
        val updated = (parts + component).joinToString(":")
        val write = ShizukuOwnerClient.exec(
            "settings put secure $key ${shellQuote(updated)}",
        )
        if (write?.ok != true) {
            tally.failed++
            val detail = write?.let { "exit ${it.exitCode}: ${it.combined.ifBlank { "(no output)" }}" }
                ?: "no shell process"
            OwnerBridgeStatus.appendEvent(
                context,
                context.getString(R.string.ownerbridge_log_common_failed, label, detail),
            )
            return
        }
        val readBack = readSetting("secure", key)
        if (readBack != null && component in readBack.split(':')) {
            tally.succeeded++
        } else {
            tally.failed++
            OwnerBridgeStatus.appendEvent(
                context,
                context.getString(
                    R.string.ownerbridge_log_common_failed,
                    "$label read-back",
                    readBack ?: "read failed",
                ),
            )
        }
    }

    /** Returns null on a failed read; null/empty setting becomes "". */
    private fun readSetting(namespace: String, key: String): String? {
        val result = ShizukuOwnerClient.exec("settings get $namespace $key") ?: return null
        if (!result.ok) return null
        val value = result.stdout.trim().removeSuffix("\r")
        return if (value == "null") "" else value
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"
}