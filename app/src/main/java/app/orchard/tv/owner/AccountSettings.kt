package app.orchard.tv.owner

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.util.Locale
import app.orchard.tv.ProductTraits
import app.orchard.tv.phone.compat.RouteKey
import app.orchard.tv.phone.compat.SettingsRoute
import app.orchard.tv.phone.compat.VendorCatalog
import app.orchard.tv.phone.compat.VendorProbe
import app.orchard.tv.system.SystemProbe

/**
 * Opens the system account settings screen from the uninstall-protection page.
 *
 * Device-owner setup refuses to run while user 0 has any account, and the in-app keep-alive
 * account is one of them, so the page has to take the parent straight to the screen where the
 * accounts can be reviewed. Every branch says exactly which screen opened; nothing is launched
 * as a guess and a failed launch is reported instead of being swallowed.
 */
object AccountSettings {
    private const val TAG = "AccountSettings"

    sealed interface Result {
        /** The system account screen itself opened. */
        data object AccountsPage : Result

        /** General settings opened; the parent still has to navigate to the account entry. */
        data object SystemSettings : Result

        /** The firmware hides its account list; the caller must show the manual steps. */
        data object ManualOnly : Result

        data class Failed(val cause: Throwable?) : Result
    }

    /**
     * Result of one explicit account entry on the uninstall-protection page.
     *
     * The system-account row first opens the phone maker's account center. When that center is
     * unavailable or refuses to start, the system account page opens instead so the parent can
     * still verify the account state by hand; [OpenedSystemAccounts] makes that switch explicit
     * to the caller, which shows a note. A failed fallback is still reported as [Failed].
     */
    sealed interface EntryResult {
        data object Opened : EntryResult

        /** The vendor center was unavailable; the system account page opened instead. */
        data object OpenedSystemAccounts : EntryResult

        /** The account list could not be located; general Settings was opened instead. */
        data object OpenedSettings : EntryResult

        /** The firmware hides its account list; the page must show the manual steps. */
        data object ManualOnly : EntryResult

        data class Failed(val cause: Throwable?) : EntryResult
    }

    /**
     * True when ACTION_SYNC_SETTINGS resolves to HWSettings, which opens the wrong page. The
     * real account dashboard on Huawei is not exported, so no third-party app can open it.
     */
    private fun hidesAccountScreen(context: Context, intent: Intent): Boolean {
        val resolved = context.packageManager.resolveActivity(intent, 0)?.activityInfo
            ?: return true
        return !resolved.exported || !looksLikeAccountScreen(resolved.name)
    }

    /**
     * Huawei answers ACTION_SYNC_SETTINGS with HWSettings, and some older Honor builds
     * answer a "普通用户账号" page that only switches device users. Both are account-ish
     * enough to resolve, so the activity name has to look like a real account list before
     * the generic action is used. Honor MagicOS 10 resolves it to
     * Settings$UserAndAccountDashboardActivity (the 账户 page), which the vendor table
     * routes to explicitly.
     */
    private fun looksLikeAccountScreen(activityName: String): Boolean {
        val name = activityName.lowercase(Locale.ROOT)
        return name.contains("account") || name.contains("syncsettings")
    }

    /** Whether the uninstall page should switch its account row to the manual-steps copy. */
    fun needsManualAccountSteps(context: Context): Boolean =
        hidesAccountScreen(context, Intent(Settings.ACTION_SYNC_SETTINGS))

    /**
     * Whether the ordinary-user row on the uninstall page will only land on general Settings.
     * Mirrors [openPhoneSystemAccounts] without launching: a direct measured route such as
     * Huawei's USER_SETTINGS (the 用户 page with owner/guest users) is a real destination and
     * keeps the normal hint, while SETTINGS / a hidden SYNC_SETTINGS fallback needs manual steps.
     */
    fun needsManualUserAccountSteps(context: Context): Boolean {
        if (!ProductTraits.isPhone) return false
        val probe = try {
            VendorProbe(context, VendorCatalog.load(context.assets))
        } catch (e: Exception) {
            Log.e(TAG, "phone vendor catalog could not be read for the user-account hint", e)
            return false
        }
        val profile = probe.profileFor()
        return when (val route = probe.resolve(profile, RouteKey.USER_ACCOUNTS)) {
            is SettingsRoute.Available -> when (route.intent.action) {
                Settings.ACTION_SETTINGS -> true
                Settings.ACTION_SYNC_SETTINGS -> {
                    val resolved = context.packageManager.resolveActivity(route.intent, 0)?.activityInfo
                    resolved == null || !resolved.exported || !looksLikeAccountScreen(resolved.name)
                }
                else -> false
            }
            is SettingsRoute.Unavailable ->
                hidesAccountScreen(context, Intent(Settings.ACTION_SYNC_SETTINGS))
        }
    }

    fun open(context: Context): Result =
        if (ProductTraits.isPhone) openPhone(context) else openTv(context)

    /**
     * Opens the phone maker's own account center.
     *
     * The route is resolved from the shipped vendor table and never from the account state: a
     * logged-out account is exactly when the parent still needs the screen to verify by hand.
     * The route comes only from the brand compatibility table. When it is missing, cannot start,
     * or the vendor bridge closes itself immediately (handled by the caller), general Settings
     * opens instead and the switch is reported as [EntryResult.OpenedSettings] so the page can
     * explain it. A catalog read failure stays a [EntryResult.Failed]: that is a broken app
     * asset, not a device adaptation issue.
     */
    fun openVendorAccountCenter(context: Context): EntryResult {
        if (!ProductTraits.isPhone) {
            Log.i(TAG, "the TV has no vendor account center; opening the system account page")
            return openSystemAccounts(context)
        }
        val probe = try {
            VendorProbe(context, VendorCatalog.load(context.assets))
        } catch (e: Exception) {
            Log.e(TAG, "phone vendor catalog could not be read", e)
            return EntryResult.Failed(e)
        }
        val profile = probe.profileFor()
        when (val route = probe.resolve(profile, RouteKey.ACCOUNTS)) {
            is SettingsRoute.Available -> {
                // Parent-control parity: an OEM account center can be non-exported even though
                // PackageManager resolves it. Shizuku's shell can start the explicit component;
                // the in-app startActivity remains the no-shell path.
                val component = route.intent.component?.flattenToString()
                if (component != null) {
                    when (OwnerBridgeProbe.startComponentViaShell(component)) {
                        true -> {
                            Log.i(TAG, "started vendor account center via shell: $component")
                            return EntryResult.Opened
                        }
                        false -> Log.w(
                            TAG,
                            "shell could not start the vendor account center: $component",
                        )
                        null -> Log.i(TAG, "shell launch unavailable; trying startActivity")
                    }
                }
                if (probe.start(route.intent)) return EntryResult.Opened
                Log.w(
                    TAG,
                    "vendor ${profile.vendor.id} account center refused to start; " +
                        "opening Settings",
                )
            }
            is SettingsRoute.Unavailable -> Log.i(
                TAG,
                "vendor ${profile.vendor.id} has no account route (${route.reason}); " +
                    "opening Settings",
            )
        }
        return openGeneralSettings(context)
    }

    /**
     * Opens the TV's own settings app. On a TV the maker's account center is the settings app, so
     * the system-account row goes here while the ordinary-account row goes to the account list.
     */
    fun openSystemSettings(context: Context): EntryResult = try {
        SystemProbe.startSettingsIntent(context, SystemProbe.settingsIntent(context))
        EntryResult.Opened
    } catch (e: Exception) {
        Log.e(TAG, "the TV settings app could not be opened", e)
        EntryResult.Failed(e)
    }

    /**
     * Opens the TV maker's account and security page for the "系统账号" row.
     *
     * Xiaomi TV settings has a measured account page (see
     * [SystemProbe.accountSettingsIntent]); firmware without one gets general Settings, reported
     * as [EntryResult.OpenedSettings] so the page can tell the parent where to continue. A route
     * that resolves but refuses to start stays [EntryResult.Failed]; it is not hidden behind a
     * different destination.
     */
    fun openTvVendorAccountCenter(context: Context): EntryResult {
        val intent = SystemProbe.accountSettingsIntent(context)
        if (intent == null) {
            Log.i(TAG, "no measured TV account page; opening general Settings")
            return openGeneralSettings(context)
        }
        return try {
            context.startActivity(intent)
            Log.i(TAG, "opened TV account settings ${intent.component}")
            EntryResult.Opened
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "TV account settings ${intent.component} did not start", e)
            EntryResult.Failed(e)
        } catch (e: SecurityException) {
            Log.e(TAG, "TV account settings ${intent.component} refused to start", e)
            EntryResult.Failed(e)
        }
    }

    /**
     * Opens the ordinary system account list.
     *
     * The vendor compatibility table gets the first chance through
     * [RouteKey.USER_ACCOUNTS]. Without a measured route the generic
     * ACTION_SYNC_SETTINGS is used only when it really resolves to an account screen;
     * Huawei / Honor answer it with HWSettings or a users page that is not the account
     * list, so those firmware families go straight to general Settings. If even
     * Settings cannot be opened, the page falls back to the manual dialog.
     */
    fun openSystemAccounts(context: Context): EntryResult =
        if (ProductTraits.isPhone) openPhoneSystemAccounts(context) else openTvSystemAccounts(context)

    private fun openPhoneSystemAccounts(context: Context): EntryResult {
        val probe = try {
            VendorProbe(context, VendorCatalog.load(context.assets))
        } catch (e: Exception) {
            Log.e(TAG, "phone vendor catalog could not be read", e)
            return EntryResult.Failed(e)
        }
        val profile = probe.profileFor()
        when (val route = probe.resolve(profile, RouteKey.USER_ACCOUNTS)) {
            is SettingsRoute.Available -> {
                if (route.intent.action == Settings.ACTION_SETTINGS) {
                    // The brand table deliberately sends this row to Settings when the ROM's
                    // account list cannot be located (Huawei; older Honor builds).
                    return openGeneralSettings(context)
                }
                if (route.intent.action == Settings.ACTION_SYNC_SETTINGS) {
                    // Some Honor builds resolve SYNC_SETTINGS to HWSettings instead of the
                    // account dashboard. Only open it when the target still looks like the
                    // account list; otherwise the generic Settings destination is honest.
                    val resolved = context.packageManager.resolveActivity(route.intent, 0)?.activityInfo
                    if (resolved == null || !resolved.exported || !looksLikeAccountScreen(resolved.name)) {
                        Log.w(
                            TAG,
                            "vendor ${profile.vendor.id} SYNC_SETTINGS resolves to " +
                                "${resolved?.name ?: "nothing"}, not an account list; opening Settings",
                        )
                        return openGeneralSettings(context)
                    }
                }
                if (probe.start(route.intent)) {
                    Log.i(TAG, "opened the vendor user-account route for ${profile.vendor.id}")
                    return EntryResult.Opened
                }
                Log.w(TAG, "vendor ${profile.vendor.id} user-account route refused to start")
            }
            is SettingsRoute.Unavailable -> Log.i(
                TAG,
                "vendor ${profile.vendor.id} has no user-account route (${route.reason})",
            )
        }

        val sync = Intent(Settings.ACTION_SYNC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!hidesAccountScreen(context, sync)) {
            val resolved = context.packageManager.resolveActivity(sync, 0)?.activityInfo
            if (resolved != null && resolved.exported && looksLikeAccountScreen(resolved.name)) {
                return try {
                    context.startActivity(sync)
                    Log.i(
                        TAG,
                        "opened the system account screen ${resolved.packageName}/${resolved.name}",
                    )
                    EntryResult.Opened
                } catch (e: ActivityNotFoundException) {
                    Log.e(TAG, "account screen ${resolved.packageName}/${resolved.name} did not start", e)
                    EntryResult.Failed(e)
                } catch (e: SecurityException) {
                    Log.e(TAG, "account screen ${resolved.packageName}/${resolved.name} refused to start", e)
                    EntryResult.Failed(e)
                }
            }
            if (resolved != null) {
                Log.i(
                    TAG,
                    "ACTION_SYNC_SETTINGS resolves to ${resolved.packageName}/${resolved.name}, " +
                        "which is not an account list",
                )
            }
        }
        return openGeneralSettings(context)
    }

    private fun openTvSystemAccounts(context: Context): EntryResult {
        val sync = Intent(Settings.ACTION_SYNC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = context.packageManager.resolveActivity(sync, 0)?.activityInfo
        if (resolved == null) {
            Log.i(TAG, "no screen answers ${Settings.ACTION_SYNC_SETTINGS}")
            return EntryResult.Failed(null)
        }
        if (!resolved.exported) {
            Log.e(
                TAG,
                "account screen ${resolved.packageName}/${resolved.name} is not exported",
            )
            return EntryResult.Failed(SecurityException("account screen is not exported"))
        }
        return try {
            context.startActivity(sync)
            Log.i(TAG, "opened the system account screen ${resolved.packageName}/${resolved.name}")
            EntryResult.Opened
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "account screen ${resolved.packageName}/${resolved.name} did not start", e)
            EntryResult.Failed(e)
        } catch (e: SecurityException) {
            Log.e(TAG, "account screen ${resolved.packageName}/${resolved.name} refused to start", e)
            EntryResult.Failed(e)
        }
    }

    private fun openGeneralSettings(context: Context): EntryResult {
        val settings = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = context.packageManager.resolveActivity(settings, 0)?.activityInfo
        if (resolved == null || !resolved.exported) {
            Log.i(TAG, "general Settings is not reachable; manual steps required")
            return EntryResult.ManualOnly
        }
        return try {
            context.startActivity(settings)
            Log.i(TAG, "opened general Settings ${resolved.packageName}/${resolved.name}")
            EntryResult.OpenedSettings
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "general Settings did not start", e)
            EntryResult.Failed(e)
        } catch (e: SecurityException) {
            Log.e(TAG, "general Settings refused to start", e)
            EntryResult.Failed(e)
        }
    }

    /**
     * AOSP TvSettings exposes its AccountActivity for ACTION_SYNC_SETTINGS, so a TV usually lands
     * on accounts directly. Firmware whose settings app lacks that screen gets its own settings
     * app (including the vendor-specific entries SystemState knows) instead.
     */
    private fun openTv(context: Context): Result {
        val sync = Intent(Settings.ACTION_SYNC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = context.packageManager.resolveActivity(sync, 0)?.activityInfo
        if (resolved != null && resolved.exported) {
            return try {
                context.startActivity(sync)
                Log.i(TAG, "opened the TV account screen ${resolved.packageName}/${resolved.name}")
                Result.AccountsPage
            } catch (e: ActivityNotFoundException) {
                Log.e(TAG, "account screen ${resolved.packageName}/${resolved.name} did not start", e)
                Result.Failed(e)
            } catch (e: SecurityException) {
                Log.e(TAG, "account screen ${resolved.packageName}/${resolved.name} refused to start", e)
                Result.Failed(e)
            }
        }
        Log.i(TAG, "no TV screen answers ${Settings.ACTION_SYNC_SETTINGS}; opening the settings app")
        return try {
            SystemProbe.startSettingsIntent(context, SystemProbe.settingsIntent(context))
            Result.SystemSettings
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "the TV settings app did not start", e)
            Result.Failed(e)
        } catch (e: SecurityException) {
            Log.e(TAG, "the TV settings app refused to start", e)
            Result.Failed(e)
        }
    }

    /**
     * A measured vendor account center is used when the shipped table has one. Huawei has no
     * verified route yet and the generic Android page then opens; a table that cannot be read is
     * reported, never treated as "no route".
     */
    private fun openPhone(context: Context): Result {
        val probe = try {
            VendorProbe(context, VendorCatalog.load(context.assets))
        } catch (e: Exception) {
            Log.e(TAG, "phone vendor catalog could not be read", e)
            return Result.Failed(e)
        }
        val profile = probe.profileFor()
        when (val route = probe.resolve(profile, RouteKey.ACCOUNTS)) {
            is SettingsRoute.Available -> {
                if (probe.start(route.intent)) return Result.AccountsPage
                return Result.Failed(null)
            }
            is SettingsRoute.Unavailable -> Log.i(
                TAG,
                "vendor ${profile.vendor.id} has no account route (${route.reason}); " +
                    "opening the generic account page",
            )
        }

        val sync = Intent(Settings.ACTION_SYNC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolvedSync = context.packageManager.resolveActivity(sync, 0)?.activityInfo
        if (!hidesAccountScreen(context, sync) &&
            resolvedSync != null &&
            resolvedSync.exported &&
            looksLikeAccountScreen(resolvedSync.name)
        ) {
            return launch(context, sync, Result.AccountsPage)
        }

        // The account list could not be located (or the firmware answers with an unrelated
        // users page). General Settings is the safe destination; the parent can search for
        // 用户和账户 there.
        val settings = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (startable(context, settings)) return launch(context, settings, Result.SystemSettings)

        Log.e(
            TAG,
            "no account or settings screen resolves on ${Build.MANUFACTURER} ${Build.MODEL}",
        )
        return Result.ManualOnly
    }

    private fun startable(context: Context, intent: Intent): Boolean {
        val info = context.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return false
        return info.exported
    }

    private fun launch(context: Context, intent: Intent, result: Result): Result = try {
        context.startActivity(intent)
        Log.i(TAG, "opened ${intent.action}")
        result
    } catch (e: ActivityNotFoundException) {
        Log.e(TAG, "no activity starts ${intent.action}", e)
        Result.Failed(e)
    } catch (e: SecurityException) {
        Log.e(TAG, "the activity for ${intent.action} refused to start", e)
        Result.Failed(e)
    }
}