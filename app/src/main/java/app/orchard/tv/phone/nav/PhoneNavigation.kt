package app.orchard.tv.phone.nav

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import app.orchard.tv.R
import app.orchard.tv.phone.compat.NavigationSettingValue
import app.orchard.tv.phone.compat.PhoneOsVersion
import app.orchard.tv.phone.compat.SettingsRoute
import app.orchard.tv.phone.compat.ShellCommand
import app.orchard.tv.phone.compat.VendorCatalog
import app.orchard.tv.phone.compat.VendorDevice
import app.orchard.tv.phone.compat.VendorNavigation
import app.orchard.tv.phone.compat.VendorProbe
import app.orchard.tv.phone.setup.ShellRunner

/** The system navigation the phone or tablet is actually using. */
enum class NavigationMode {
    THREE_BUTTON,
    TWO_BUTTON,
    GESTURE,

    /**
     * The ROM did not expose a key this build understands, or reading it failed. The status page
     * must show this as unknown; it is never reported as virtual buttons.
     */
    UNKNOWN,
}

/**
 * The result of one read of the system navigation setting.
 *
 * [source] and [raw] are kept for the diagnostic log and the status row; the UI only decides from
 * [mode]. Writes happen only through [PhoneNavigation.applyThreeButton] using the catalog's
 * `navigation.switch` attempts and a read-back of this state.
 */
data class PhoneNavigationState(
    val mode: NavigationMode,
    /** The setting key that decided [mode], or empty when nothing could be read. */
    val source: String,
    /** The raw value behind [mode], or null when nothing could be read. */
    val raw: String?,
) {
    /** True only for three-button navigation; null when the ROM could not be read. */
    val threeButton: Boolean?
        get() = when (mode) {
            NavigationMode.THREE_BUTTON -> true
            NavigationMode.TWO_BUTTON, NavigationMode.GESTURE -> false
            NavigationMode.UNKNOWN -> null
        }

    companion object {
        fun unknown(raw: String? = null): PhoneNavigationState =
            PhoneNavigationState(NavigationMode.UNKNOWN, "", raw)
    }
}

/**
 * Pure catalog-driven navigation reader (kept outside the Android object so JVM tests can cover
 * every vendor/OS rule without touching system settings).
 */
internal fun readNavigationState(
    navigation: VendorNavigation,
    osVersion: PhoneOsVersion,
    readSetting: (namespace: String, key: String) -> String?,
    readResource: (spec: String) -> String? = { null },
): PhoneNavigationState {
    var lastRaw: String? = null
    for (rule in navigation.reads) {
        if (rule.os != null && !rule.os.matches(osVersion)) continue
        val raw = (if (rule.resource != null) {
            readResource(rule.resource)
        } else {
            readSetting(rule.namespace, rule.key)
        })?.takeIf { it.isNotEmpty() }
        if (rule.onlyIfPresent && raw == null) continue
        if (raw != null) {
            lastRaw = raw
            val mapped = rule.values[raw] ?: rule.values["*"]
            if (mapped != null) {
                return PhoneNavigationState(modeOf(mapped), rule.source, raw)
            }
        }
        if (rule.stopOnUnknown) return PhoneNavigationState.unknown(lastRaw)
    }
    return PhoneNavigationState.unknown(lastRaw)
}

private fun modeOf(value: NavigationSettingValue): NavigationMode = when (value) {
    NavigationSettingValue.THREE_BUTTON -> NavigationMode.THREE_BUTTON
    NavigationSettingValue.TWO_BUTTON -> NavigationMode.TWO_BUTTON
    NavigationSettingValue.GESTURE -> NavigationMode.GESTURE
}

enum class NavigationApplyStatus {
    ALREADY_THREE_BUTTON,
    SWITCHED,
    FAILED,
}

/** Outcome of one catalog-driven attempt to switch to three-button navigation. */
data class NavigationApplyResult(
    val status: NavigationApplyStatus,
    val before: PhoneNavigationState,
    val after: PhoneNavigationState,
    val attempted: Int,
    val rejected: Int,
)

/**
 * Pure catalog-driven switch to three-button navigation.
 *
 * Attempts are tried in catalog order, filtered by their OS condition and optional
 * `ifSettingPresent` precondition. A command counts as applied only when the caller's
 * [runCommand] reports both the command and its mandatory verify as successful and the
 * subsequent [readNavigationState] actually reads back three-button navigation. A candidate
 * that verifies its own read-back but does not change the navigation mode does not stop the
 * remaining candidates; if every candidate is exhausted the last read state is returned as
 * [NavigationApplyStatus.FAILED] without inventing a successful switch.
 */
internal fun applyNavigationState(
    navigation: VendorNavigation,
    osVersion: PhoneOsVersion,
    readSetting: (namespace: String, key: String) -> String?,
    readResource: (spec: String) -> String? = { null },
    runCommand: (ShellCommand) -> Boolean,
    pause: () -> Unit = {},
): NavigationApplyResult {
    fun current(): PhoneNavigationState =
        readNavigationState(navigation, osVersion, readSetting, readResource)

    val before = current()
    if (before.mode == NavigationMode.THREE_BUTTON) {
        return NavigationApplyResult(
            NavigationApplyStatus.ALREADY_THREE_BUTTON,
            before,
            before,
            0,
            0,
        )
    }

    var attempted = 0
    var rejected = 0
    for (attempt in navigation.switch) {
        if (attempt.os != null && !attempt.os.matches(osVersion)) continue
        val condition = attempt.ifSettingPresent
        if (condition != null) {
            val separator = condition.indexOf(':')
            if (separator <= 0) {
                rejected++
                continue
            }
            val namespace = condition.substring(0, separator)
            val key = condition.substring(separator + 1)
            val present = readSetting(namespace, key)
            if (present.isNullOrEmpty()) continue
        }
        attempted++
        val accepted = runCatching { runCommand(attempt.command()) }.getOrDefault(false)
        if (!accepted) {
            rejected++
            continue
        }
        pause()
        var after = current()
        var extraReads = 0
        while (after.mode != NavigationMode.THREE_BUTTON && extraReads < 4) {
            pause()
            after = current()
            extraReads++
        }
        if (after.mode == NavigationMode.THREE_BUTTON) {
            return NavigationApplyResult(
                NavigationApplyStatus.SWITCHED,
                before,
                after,
                attempted,
                rejected,
            )
        }
    }

    return NavigationApplyResult(
        NavigationApplyStatus.FAILED,
        before,
        current(),
        attempted,
        rejected,
    )
}

/**
 * Reads the navigation mode on phones and tablets, switches it to virtual buttons through the
 * same catalog data and shell runner the installer uses, and points a parent at the system page
 * for manual fallback.
 *
 * Every vendor/ROM difference lives in the `navigation` block of `phone-vendors/`. Shell writes
 * are executed by Shizuku (or the ADB installer); any platform rejection is reported explicitly.
 * Some ROMs ignore a plain settings write (Honor measured on NDL-W09 / MagicOS 10 ignores the
 * AOSP key), so this object never guesses a successful switch: an unreadable or unrecognised
 * value stays [NavigationMode.UNKNOWN] and the status page offers the resolved settings route.
 *
 * TV flavors must not call this; their navigation is not part of the product shell.
 */
object PhoneNavigation {
    private const val TAG = "PhoneNavigation"

    /** Honor's settings search page; measured on NDL-W09 (MagicOS 10), also used for the pop-up route. */
    private const val SEARCH_SETTINGS_ACTION = "android.settings.APP_SEARCH_SETTINGS"
    private const val SEARCH_QUERY_EXTRA = "query"

    fun read(context: Context, log: Boolean = true): PhoneNavigationState {
        val device = VendorDevice.current()
        return try {
            val app = context.applicationContext
            val probe = VendorProbe(app, VendorCatalog.load(app.assets))
            val resolved = probe.resolvedProfileFor(device)
            val navigation = resolved.profile.navigation
            val state = if (navigation == null) {
                if (log) Log.w(TAG, "vendor ${resolved.profile.vendor.id} has no navigation catalog data")
                PhoneNavigationState.unknown()
            } else {
                readNavigationState(
                    navigation,
                    resolved.osVersion,
                    readSetting = { namespace, key -> readSetting(app, namespace, key) },
                    readResource = { spec -> readResource(app, spec) },
                )
            }
            if (log) {
                Log.i(
                    TAG,
                    "navigation mode=${state.mode} source=${state.source} raw=${state.raw} " +
                        "vendor=${resolved.profile.vendor.id} match=${resolved.match} " +
                        "manufacturer=${device.manufacturer} brand=${device.brand} " +
                        "display=${device.display}",
                )
            }
            state
        } catch (e: Exception) {
            // An unreadable setting is an explicit unknown for the status row; it must not be
            // mistaken for "already on virtual buttons".
            Log.e(
                TAG,
                "navigation mode could not be read on " +
                    "${device.manufacturer}/${device.brand}/${device.display}",
                e,
            )
            PhoneNavigationState.unknown()
        }
    }

    /**
     * Switches to three-button navigation through the resolved vendor catalog using [runner]
     * (Shizuku shell). Success is only returned after the settings read-back confirms it.
     */
    fun applyThreeButton(context: Context, runner: ShellRunner): NavigationApplyResult {
        val device = VendorDevice.current()
        return try {
            val app = context.applicationContext
            val probe = VendorProbe(app, VendorCatalog.load(app.assets))
            val resolved = probe.resolvedProfileFor(device)
            val navigation = resolved.profile.navigation ?: run {
                Log.w(TAG, "vendor ${resolved.profile.vendor.id} has no navigation catalog data")
                val unknown = PhoneNavigationState.unknown()
                return NavigationApplyResult(
                    NavigationApplyStatus.FAILED,
                    unknown,
                    unknown,
                    0,
                    0,
                )
            }
            val result = applyNavigationState(
                navigation = navigation,
                osVersion = resolved.osVersion,
                readSetting = { namespace, key -> readSetting(app, namespace, key) },
                readResource = { spec -> readResource(app, spec) },
                runCommand = { command ->
                    val cmd = substitutePackage(command.cmd, app.packageName)
                    val verify = substitutePackage(command.verify, app.packageName)
                    val output = runner.exec(cmd)
                    if (output?.ok != true) {
                        Log.w(
                            TAG,
                            "navigation command rejected exit=${output?.exitCode ?: -1} " +
                                "output=${output?.combined?.take(200).orEmpty()}",
                        )
                        false
                    } else {
                        runner.exec(verify)?.ok == true
                    }
                },
                pause = {
                    try {
                        Thread.sleep(300)
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                },
            )
            Log.i(
                TAG,
                "navigation apply status=${result.status} attempted=${result.attempted} " +
                    "rejected=${result.rejected} before=${result.before.mode} " +
                    "after=${result.after.mode} vendor=${resolved.profile.vendor.id} " +
                    "manufacturer=${device.manufacturer} brand=${device.brand} " +
                    "display=${device.display}",
            )
            result
        } catch (e: Exception) {
            Log.e(
                TAG,
                "navigation switch failed on " +
                    "${device.manufacturer}/${device.brand}/${device.display}",
                e,
            )
            val unknown = PhoneNavigationState.unknown()
            NavigationApplyResult(NavigationApplyStatus.FAILED, unknown, unknown, 0, 0)
        }
    }

    private fun substitutePackage(template: String, packageName: String): String =
        template.replace("{package}", packageName)

    /**
     * The system page a parent can use to switch navigation manually.
     *
     * Route candidates, their order and ROM conditions come from the vendor catalog; a candidate
     * that does not resolve is logged and the next one is tried. A generic route is never
     * invented when every candidate fails.
     */
    fun settingsIntent(context: Context): Intent? {
        val device = VendorDevice.current()
        return try {
            val app = context.applicationContext
            val probe = VendorProbe(app, VendorCatalog.load(app.assets))
            val resolved = probe.resolvedProfileFor(device)
            when (val route = probe.resolveNavigation(resolved.profile, device)) {
                is SettingsRoute.Available -> {
                    val intent = route.intent
                    if (intent.action == SEARCH_SETTINGS_ACTION &&
                        !intent.hasExtra(SEARCH_QUERY_EXTRA)
                    ) {
                        intent.putExtra(
                            SEARCH_QUERY_EXTRA,
                            context.getString(R.string.cc_status_navigation_query),
                        )
                    }
                    intent
                }
                is SettingsRoute.Unavailable -> {
                    Log.w(
                        TAG,
                        "navigation settings route unavailable reason=${route.reason} " +
                            "vendor=${resolved.profile.vendor.id} " +
                            "manufacturer=${device.manufacturer}/${device.brand} " +
                            "manual=${route.manualSteps.size}",
                    )
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(
                TAG,
                "navigation settings route could not be resolved on " +
                    "${device.manufacturer}/${device.brand}/${device.display}",
                e,
            )
            null
        }
    }

    private fun readSetting(context: Context, namespace: String, key: String): String? = try {
        when (namespace) {
            "secure" -> Settings.Secure.getString(context.contentResolver, key)
            "global" -> Settings.Global.getString(context.contentResolver, key)
            "system" -> Settings.System.getString(context.contentResolver, key)
            else -> {
                Log.e(TAG, "navigation read has unknown settings namespace '$namespace'")
                null
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "navigation setting $namespace:$key could not be read", e)
        null
    }

    /**
     * Reads an overlaid integer resource (`package:type/name`, e.g. ZUI's
     * `android:integer/config_navBarInteractionMode`). Vendors like Lenovo ZUI ignore the AOSP
     * `secure navigation_mode` key and switch navigation through the RRO overlay; the effective
     * framework resource is then the only truthful source. [android.content.Context.getResources]
     * carries the process's overlay paths; `Resources.getSystem()` does not and always returns
     * the framework default (measured on Lenovo TB350FU / ZUI 16). An unreadable resource is
     * logged and returns null so the next catalog rule can decide.
     */
    private fun readResource(context: Context, spec: String): String? = try {
        val colon = spec.indexOf(':')
        val slash = spec.indexOf('/', colon + 1)
        if (colon <= 0 || slash <= colon + 1 || slash >= spec.length - 1) {
            Log.e(TAG, "navigation resource '$spec' is not package:type/name")
            null
        } else {
            val pkg = spec.substring(0, colon)
            val type = spec.substring(colon + 1, slash)
            val name = spec.substring(slash + 1)
            val resources = if (pkg == "android") {
                context.resources
            } else {
                context.packageManager.getResourcesForApplication(pkg)
            }
            val id = resources.getIdentifier(name, type, pkg)
            if (id == 0) {
                Log.w(TAG, "navigation resource $spec not found")
                null
            } else {
                resources.getInteger(id).toString()
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "navigation resource $spec could not be read", e)
        null
    }
}
