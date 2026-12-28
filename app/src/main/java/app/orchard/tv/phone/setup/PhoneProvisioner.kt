package app.orchard.tv.phone.setup

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import app.orchard.tv.phone.compat.CapabilityId
import app.orchard.tv.phone.compat.CapabilityProbeKind
import app.orchard.tv.phone.compat.CapabilityRequirement
import app.orchard.tv.phone.compat.PhoneOsVersion
import app.orchard.tv.phone.compat.ResolvedVendorProfile
import app.orchard.tv.phone.compat.SetupCapability
import app.orchard.tv.phone.compat.VendorCatalog
import app.orchard.tv.phone.compat.VendorProbe
import app.orchard.tv.phone.nav.PhoneNavigation
import app.orchard.tv.system.DiagLog
import android.util.Log

/** Result of one shell command executed by the provisioner (Shizuku or ADB adapter). */
data class ShellResult(
    val command: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val ok: Boolean get() = exitCode == 0
    val combined: String get() = listOf(stdout, stderr)
        .filter { it.isNotBlank() }
        .joinToString("\n")
        .trim()
}

/** Shell execution seam; production callers adapt ShizukuOwnerClient.exec. */
interface ShellRunner {
    fun exec(command: String): ShellResult?
}

/** Real reading of a capability's grant state; unknown is never reported as granted. */
enum class CapabilityState { GRANTED, DENIED, NOT_REQUIRED, UNKNOWN }

/**
 * Brand-agnostic capability executor.
 *
 * Reads capability records from the resolved vendor/version profile, evaluates their state
 * probes and runs provision shell steps (with mandatory read-back verification). Routes and
 * manual steps are returned for the UI to open/show; this object never invents a local "done"
 * flag for something the system did not confirm.
 */
object PhoneProvisioner {
    private const val TAG = "PhoneProvisioner"

    data class ProvisionResult(
        val capability: CapabilityId,
        val succeeded: Int,
        val failed: Int,
        val skipped: Int,
        val optionalFailed: List<String>,
        val failures: List<String>,
        val manualSteps: List<String>,
        val shellAvailable: Boolean,
    ) {
        val ready: Boolean get() = failed == 0
    }

    fun resolvedProfile(context: Context): ResolvedVendorProfile {
        val app = context.applicationContext
        val probe = VendorProbe(app, VendorCatalog.load(app.assets))
        return probe.resolvedProfileFor()
    }

    fun capability(context: Context, id: CapabilityId): SetupCapability? =
        resolvedProfile(context).profile.capabilities[id]

    /** Evaluates the capability's state probe against the real system state. */
    fun evaluateState(
        context: Context,
        capability: SetupCapability,
        osVersion: PhoneOsVersion? = null,
        shellRunner: ShellRunner? = null,
    ): CapabilityState {
        if (capability.required == CapabilityRequirement.NO) {
            return CapabilityState.NOT_REQUIRED
        }
        val app = context.applicationContext
        val probe = capability.state
        return when (probe.kind) {
            CapabilityProbeKind.PERMISSION -> {
                val permission = probe.permission ?: return CapabilityState.UNKNOWN
                try {
                    app.packageManager.getPermissionInfo(permission, 0)
                } catch (_: PackageManager.NameNotFoundException) {
                    Log.i(TAG, "probe permission $permission is not defined on this ROM")
                    return CapabilityState.UNKNOWN
                }
                if (ContextCompat.checkSelfPermission(app, permission) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    CapabilityState.GRANTED
                } else {
                    CapabilityState.DENIED
                }
            }
            CapabilityProbeKind.APPOPS -> {
                val op = probe.appOp ?: return CapabilityState.UNKNOWN
                val manager = app.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                if (manager == null) {
                    DiagLog.i("$TAG app ops service missing for probe $op")
                    return CapabilityState.UNKNOWN
                }
                val mode = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        manager.unsafeCheckOpNoThrow(op, Process.myUid(), app.packageName)
                    } else {
                        @Suppress("DEPRECATION")
                        manager.checkOpNoThrow(op, Process.myUid(), app.packageName)
                    }
                } catch (t: Throwable) {
                    DiagLog.e("$TAG app operation $op could not be read", t)
                    return CapabilityState.UNKNOWN
                }
                when (mode) {
                    AppOpsManager.MODE_ALLOWED -> CapabilityState.GRANTED
                    AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED ->
                        CapabilityState.DENIED
                    else -> CapabilityState.UNKNOWN
                }
            }
            CapabilityProbeKind.SETTING -> {
                val spec = probe.setting ?: return CapabilityState.UNKNOWN
                val separator = spec.indexOf(':')
                if (separator <= 0) return CapabilityState.UNKNOWN
                val namespace = spec.substring(0, separator)
                val key = spec.substring(separator + 1)
                val value = when (namespace) {
                    "secure" -> Settings.Secure.getString(app.contentResolver, key)
                    "global" -> Settings.Global.getString(app.contentResolver, key)
                    "system" -> Settings.System.getString(app.contentResolver, key)
                    else -> null
                }
                val expect = probe.expect ?: return CapabilityState.UNKNOWN
                if (value == null) CapabilityState.UNKNOWN
                else if (value == expect) CapabilityState.GRANTED
                else CapabilityState.DENIED
            }
            CapabilityProbeKind.SHELL -> {
                val runner = shellRunner ?: return CapabilityState.UNKNOWN
                val command = substitute(probe.shell ?: return CapabilityState.UNKNOWN, app.packageName)
                val expect = probe.expect ?: return CapabilityState.UNKNOWN
                val result = runner.exec(command) ?: return CapabilityState.UNKNOWN
                if (result.ok && result.combined.contains(expect)) {
                    CapabilityState.GRANTED
                } else {
                    CapabilityState.DENIED
                }
            }
            CapabilityProbeKind.NAVIGATION -> when (PhoneNavigation.read(app).threeButton) {
                true -> CapabilityState.GRANTED
                false -> CapabilityState.DENIED
                null -> CapabilityState.UNKNOWN
            }
            CapabilityProbeKind.API, CapabilityProbeKind.HOOK, CapabilityProbeKind.UNKNOWN ->
                CapabilityState.UNKNOWN
        }
    }

    /** Runs [id]'s provision shell steps through [shellRunner] for the device described by [context]. */
    fun provision(
        context: Context,
        id: CapabilityId,
        shellRunner: ShellRunner?,
    ): ProvisionResult? {
        val app = context.applicationContext
        val resolved = resolvedProfile(app)
        val capability = resolved.profile.capabilities[id] ?: return null
        val result = provisionShell(
            packageName = app.packageName,
            declaredPermissions = declaredPermissions(app),
            capabilityId = id,
            capability = capability,
            osVersion = resolved.osVersion,
            shellRunner = shellRunner,
        )
        Log.i(
            TAG,
            "provision ${id.id}: succeeded=${result.succeeded} failed=${result.failed} " +
                "skipped=${result.skipped} optionalFailed=${result.optionalFailed.size}",
        )
        return result
    }

    /**
     * Pure provisioner core (unit-testable without Android):
     * filters steps by [osVersion], skips commands whose declared permission is absent, runs
     * each command and requires its read-back verify command to exit 0. Failures are reported,
     * never swallowed; [ProvisionResult.manualSteps] always carries the matching manual path.
     */
    fun provisionShell(
        packageName: String,
        declaredPermissions: Set<String>,
        capabilityId: CapabilityId,
        capability: SetupCapability,
        osVersion: PhoneOsVersion,
        shellRunner: ShellRunner?,
    ): ProvisionResult {
        var succeeded = 0
        var failed = 0
        var skipped = 0
        val optionalFailed = ArrayList<String>()
        val failures = ArrayList<String>()
        val manualSteps = ArrayList<String>()
        for (step in capability.provision) {
            if (step.os != null && !step.os.matches(osVersion)) continue
            for (text in step.manual) {
                manualSteps.add(text)
            }
            for (command in step.shell) {
                val requiredPermission = command.declaredPermission
                if (requiredPermission != null && requiredPermission !in declaredPermissions) {
                    skipped++
                    continue
                }
                val cmd = substitute(command.cmd, packageName)
                val verify = substitute(command.verify, packageName)
                val label = "${capabilityId.id}: $cmd"
                if (shellRunner == null) {
                    val detail = "shell unavailable"
                    failures.add("$label ($detail)")
                    failed++
                    continue
                }
                val result = try {
                    shellRunner.exec(cmd)
                } catch (t: Throwable) {
                    failures.add("$label (threw: ${t.message ?: t.javaClass.simpleName})")
                    failed++
                    continue
                }
                if (result == null || !result.ok) {
                    val detail = result?.let {
                        "exit ${it.exitCode}: ${it.combined.ifBlank { "(no output)" }}"
                    } ?: "no shell process"
                    if (command.optional) {
                        optionalFailed.add(label)
                    } else {
                        failures.add("$label ($detail)")
                        failed++
                    }
                    continue
                }
                val check = try {
                    shellRunner.exec(verify)
                } catch (t: Throwable) {
                    val detail = "verify threw: ${t.message ?: t.javaClass.simpleName}"
                    if (command.optional) {
                        optionalFailed.add(label)
                    } else {
                        failures.add("$label ($detail)")
                        failed++
                    }
                    continue
                }
                if (check == null || !check.ok) {
                    val detail = check?.let {
                        "verify exit ${it.exitCode}: ${it.combined.ifBlank { "(no output)" }}"
                    } ?: "no shell process for verify"
                    if (command.optional) {
                        optionalFailed.add(label)
                    } else {
                        failures.add("$label ($detail)")
                        failed++
                    }
                    continue
                }
                succeeded++
            }
        }
        return ProvisionResult(
            capability = capabilityId,
            succeeded = succeeded,
            failed = failed,
            skipped = skipped,
            optionalFailed = optionalFailed,
            failures = failures,
            manualSteps = manualSteps,
            shellAvailable = shellRunner != null,
        )
    }

    private fun substitute(template: String, packageName: String): String =
        template.replace("{package}", packageName)

    private fun declaredPermissions(context: Context): Set<String> = try {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        info.requestedPermissions?.toSet().orEmpty()
    } catch (t: Throwable) {
        DiagLog.e("$TAG could not read declared permissions", t)
        emptySet()
    }
}