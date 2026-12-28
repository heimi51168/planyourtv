package app.orchard.tv.phone.setup

import android.content.Context
import android.os.Build
import app.orchard.tv.BuildConfig
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.compat.CapabilityId
import app.orchard.tv.phone.compat.PackageRole
import app.orchard.tv.phone.compat.ProfileMatch
import app.orchard.tv.phone.compat.RouteKey
import app.orchard.tv.phone.compat.SettingsRoute
import app.orchard.tv.phone.compat.SetupCapability
import app.orchard.tv.phone.compat.VendorCatalog
import app.orchard.tv.phone.compat.VendorProbe
import app.orchard.tv.phone.nav.PhoneNavigation

/**
 * Builds the plain-text adaptation report used for PR evidence and field debugging.
 *
 * Every value comes from the real device and the resolved vendor catalog; nothing is
 * synthesized to look green. Capability states use the same probes as the provisioner,
 * so an unreadable probe is printed as unknown.
 */
object PhoneAdaptationReport {
    fun build(context: Context): String {
        val app = context.applicationContext
        val resolved = PhoneProvisioner.resolvedProfile(app)
        val profile = resolved.profile
        val os = resolved.osVersion
        val out = StringBuilder()
        out.appendLine("PlanYourTV phone adaptation report")
        out.appendLine(
            "device: manufacturer=${Build.MANUFACTURER} brand=${Build.BRAND} " +
                "model=${Build.MODEL} androidSdk=${Build.VERSION.SDK_INT} " +
                "display=${Build.DISPLAY}",
        )
        out.appendLine(
            "vendor: id=${profile.vendor.id} match=${resolved.match} " +
                "selectedVersion=${resolved.selectedVersion?.key ?: "-"}",
        )
        out.appendLine(
            "os: family=${os.family ?: "UNKNOWN"} major=${os.major ?: "-"} " +
                "minor=${os.minor ?: "-"} sdk=${os.sdkInt} source=${os.source} raw=${os.raw}",
        )
        out.appendLine(
            "build: mode=${BuildConfig.TV_BUILD_MODE} " +
                "allowGrantedPermissionJump=${BuildConfig.ALLOW_GRANTED_PERMISSION_JUMP}",
        )
        if (resolved.match == ProfileMatch.UNKNOWN_VERSION) {
            out.appendLine("note: OS version not recognized; no version profile was guessed")
        }
        val navigation = PhoneNavigation.read(app)
        out.appendLine(
            "navigation: mode=${navigation.mode} " +
                "source=${navigation.source.ifEmpty { "-" }} raw=${navigation.raw ?: "-"}",
        )
        out.appendLine(
            "owner: level=${OwnerStatus.level(app)} " +
                "safeBootBlocked=${OwnerStatus.safeBootBlocked(app) ?: "unknown"}",
        )
        out.appendLine("capabilities:")
        val missing = CapabilityId.entries.filter { profile.capabilities[it] == null }
        for (id in CapabilityId.entries) {
            val capability = profile.capabilities[id] ?: continue
            out.appendLine("  - ${id.id}: ${describe(app, capability)}")
        }
        if (missing.isNotEmpty()) {
            out.appendLine("  absent: ${missing.joinToString(",") { it.id }}")
        }
        out.appendLine("routes:")
        val probe = VendorProbe(app, VendorCatalog.load(app.assets))
        for (key in RouteKey.entries) {
            val route = probe.resolve(profile, key)
            val target = when (route) {
                is SettingsRoute.Available -> listOfNotNull(
                    route.intent.action,
                    route.intent.component?.flattenToString(),
                    route.intent.`package`,
                ).joinToString(";").ifEmpty { "-" }
                is SettingsRoute.Unavailable -> "unavailable(${route.reason})"
            }
            val manual = probe.manualSteps(profile, key).size
            val verified = profile.routeVerifiedOn[key]?.joinToString("; ") ?: "-"
            out.appendLine(
                "  - ${key.id}: target=$target manual=$manual verifiedOn=$verified",
            )
        }
        out.appendLine("packageRoles:")
        for (role in PackageRole.entries) {
            val values = profile.packageRoles[role].orEmpty()
            if (values.isNotEmpty()) {
                out.appendLine("  ${role.id}=${values.joinToString(",")}")
            }
        }
        return out.toString().trimEnd()
    }

    private fun describe(context: Context, capability: SetupCapability): String {
        val steps = capability.provision
        val shell = steps.sumOf { it.shell.size }
        val route = steps.count { it.route != null }
        val manual = steps.sumOf { it.manual.size }
        val state = PhoneProvisioner.evaluateState(context, capability, null, null)
        val verified = capability.verifiedOn.joinToString("; ").ifEmpty { "-" }
        return "required=${capability.required.id} state=${state.name.lowercase()} " +
            "provision(shell=$shell route=$route manual=$manual) verifiedOn=$verified"
    }
}