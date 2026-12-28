package app.orchard.tv.system

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import app.orchard.tv.ProductTraits
import app.orchard.tv.phone.compat.PackageRole
import app.orchard.tv.phone.compat.PhoneOsVersion
import app.orchard.tv.phone.compat.PhonePackageRoles
import app.orchard.tv.phone.compat.RouteKey
import app.orchard.tv.phone.compat.VendorCompat
import app.orchard.tv.phone.compat.VendorProfile

/**
 * Which connectivity entries a phone's child panel has a system page for, and which system
 * settings pages the child guard lets through.
 *
 * A tablet without a radio, or a phone with no SIM, gets no mobile-data row at all: a row that
 * cannot do anything is worse than no row. Reads never throw.
 */
object PhoneNetworkControls {
    fun hasWifi(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)

    fun hasBluetooth(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)

    /**
     * Telephony hardware plus a SIM the system can use. A missing permission or an unreadable
     * state leaves the row out rather than showing a page that cannot do anything.
     */
    fun hasMobileData(context: Context): Boolean {
        val pm = context.packageManager
        val telephony = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) ||
            pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_GSM) ||
            pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_CDMA)
        if (!telephony) return false
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return false
        val state = runCatching { tm.simState }.onFailure {
            DiagLog.e("SIM state read failed", it)
        }.getOrNull() ?: return false
        return state == TelephonyManager.SIM_STATE_READY ||
            state == TelephonyManager.SIM_STATE_PIN_REQUIRED ||
            state == TelephonyManager.SIM_STATE_PUK_REQUIRED ||
            state == TelephonyManager.SIM_STATE_NETWORK_LOCKED
    }

    /**
     * The system settings visit the child panel opened, if any. Settings' SubSettings hosts
     * pages reached from a connectivity screen (Wi-Fi network detail, advanced Wi-Fi options)
     * and is not a safe screen on its own, so it is allowed only while this visit is active.
     */
    private data class ChildSettingsVisit(
        val pkg: String,
        val startedAt: Long,
        var lastSeenAt: Long,
        var seenSettings: Boolean = false,
        var hostLogged: Boolean = false,
    )

    @Volatile private var childSettingsVisit: ChildSettingsVisit? = null

    /**
     * Called by the phone child panel right before it opens one of the connectivity settings
     * pages. Records the resolved package so a host window of the same Settings package can be
     * recognised during this visit; no other entry gets that host pass.
     */
    fun beginChildSettingsVisit(context: Context, action: String) {
        if (!ProductTraits.isPhone) return
        val info = context.packageManager.resolveActivity(Intent(action), 0)?.activityInfo
        if (info == null) {
            childSettingsVisit = null
            DiagLog.i("child settings visit: $action resolves to no activity")
            return
        }
        val now = SystemClock.elapsedRealtime()
        childSettingsVisit = ChildSettingsVisit(info.packageName, now, now)
        DiagLog.i("child settings visit opened: ${info.packageName}/${info.name} for $action")
    }

    /**
     * Called by the guard for every activity brought to the front. Leaving the settings package
     * after its page was seen ends the visit, so a later Settings launch cannot reuse the pass.
     */
    fun noteForeground(pkg: String) {
        val visit = childSettingsVisit ?: return
        if (!visit.seenSettings || pkg == visit.pkg) return
        childSettingsVisit = null
        DiagLog.i("child settings visit ended: foreground $pkg")
    }

    private fun noteVisitSeen(pkg: String, now: Long) {
        val visit = childSettingsVisit ?: return
        if (visit.pkg != pkg) return
        visit.lastSeenAt = now
        visit.seenSettings = true
    }

    internal fun resetChildSettingsVisitForTest() {
        childSettingsVisit = null
    }

    /**
     * Intent for a connectivity quick tile. On ROMs whose catalog flag
     * [app.orchard.tv.phone.compat.VendorFlags.settingsActionsOpenInMultiPane] is true, the
     * action itself is what wraps Settings into a multi-pane host; the resolved page component
     * is started directly instead, without the action and with a cleared task, so it opens as
     * a standalone page. Other ROMs keep the ordinary action intent.
     */
    fun childSettingsIntent(context: Context, action: String): Intent =
        settingsPageIntent(
            context,
            action,
            ProductTraits.isPhone &&
                VendorCompat.flags(context).settingsActionsOpenInMultiPane == true,
        )

    internal fun settingsPageIntent(context: Context, action: String, explicitPage: Boolean): Intent {
        if (!explicitPage) {
            return Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val info = context.packageManager.resolveActivity(Intent(action), 0)?.activityInfo
            ?: throw IllegalStateException("settings action $action resolves to no activity")
        return Intent()
            .setComponent(ComponentName(info.packageName, info.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    /**
     * The compact connectivity pages the phone child panel opens directly. Wi-Fi, Bluetooth and
     * the mobile-network pages list devices and networks but expose no app management. Full
     * Settings and the per-app data-usage pages stay blocked, so none of these is an uninstall
     * door. Phone only; a TV lock panel never opens them.
     *
     * A host activity declared by [PackageRole.CHILD_SAFE_SETTINGS_HOSTS] (Settings'
     * SubSettings, which hosts the Wi-Fi network-detail and advanced pages) is allowed only
     * inside an active visit the child panel started for the same package; it is never safe
     * on its own.
     */
    fun isChildSafeSettingsScreen(context: Context, pkg: String, cls: String): Boolean {
        if (!ProductTraits.isPhone) return false
        if (!PhonePackageRoles.has(context, PackageRole.SYSTEM_SETTINGS, pkg)) return false
        val now = SystemClock.elapsedRealtime()
        if (PhonePackageRoles.roles(context, PackageRole.CHILD_SAFE_SETTINGS_SCREENS)
                .any { cls.endsWith(it) }
        ) {
            noteVisitSeen(pkg, now)
            return true
        }
        if (!PhonePackageRoles.roles(context, PackageRole.CHILD_SAFE_SETTINGS_HOSTS)
                .any { cls.endsWith(it) }
        ) {
            return false
        }
        val visit = childSettingsVisit ?: return false
        if (visit.pkg != pkg) return false
        if (!visit.seenSettings && now - visit.startedAt > CHILD_SETTINGS_HOST_GRACE_MS) {
            // A host that never brought its child-safe page is not a settings page we opened.
            childSettingsVisit = null
            return false
        }
        if (now - visit.startedAt > CHILD_SETTINGS_VISIT_MAX_MS ||
            now - visit.lastSeenAt > CHILD_SETTINGS_VISIT_IDLE_MS
        ) {
            childSettingsVisit = null
            return false
        }
        visit.lastSeenAt = now
        if (!visit.hostLogged) {
            visit.hostLogged = true
            DiagLog.i("child settings visit allowed host $pkg/$cls")
        }
        return true
    }

    private const val CHILD_SETTINGS_HOST_GRACE_MS = 5_000L
    private const val CHILD_SETTINGS_VISIT_IDLE_MS = 15 * 60_000L
    private const val CHILD_SETTINGS_VISIT_MAX_MS = 60 * 60_000L

    /**
     * Actions in the resolved vendor/version profile's [RouteKey.MOBILE_DATA] route order,
     * limited to the candidates whose OS condition matches this device.
     */
    internal fun mobileDataCandidates(
        profile: VendorProfile,
        osVersion: PhoneOsVersion,
    ): List<String> = profile.routes[RouteKey.MOBILE_DATA].orEmpty()
        .filter { it.os == null || it.os.matches(osVersion) }
        .mapNotNull { it.action }

    /**
     * The mobile-data settings action to open on this device, chosen from the resolved vendor's
     * route candidates by where each candidate actually resolves: a page the child guard blocks
     * would bounce the viewer back to Home. Generic candidates keep ACTION_WIRELESS_SETTINGS
     * first; vivo V2162A answers it with the full Settings home (SettingsHomepageActivity,
     * blocked) while NETWORK_OPERATOR_SETTINGS opens Settings$MobileNetworkActivity, and
     * ColorOS 16 (PJT110) answers it with Settings$NetworkDashboardActivity and keeps it. Honor
     * MagicOS 8 (CLK-AN00, measured 2026-12-24) resolves ACTION_WIRELESS_SETTINGS to a redirect
     * that lands on the HWSettings root (blocked in child mode), so its version profile puts
     * NETWORK_OPERATOR_SETTINGS first (Settings$WirelessSettingsActivity, the mobile-network
     * page). Null when no candidate resolves to a page the guard lets through, so the row is
     * not offered.
     */
    fun mobileDataSettingsAction(context: Context): String? {
        val resolved = VendorCompat.resolved(context)
        val candidates = mobileDataCandidates(resolved.profile, resolved.osVersion)
        return candidates.firstOrNull { action ->
            val info = context.packageManager.resolveActivity(Intent(action), 0)?.activityInfo
                ?: return@firstOrNull false
            isChildSafeSettingsScreen(context, info.packageName, info.name)
        }
    }

    /**
     * Whether Wi-Fi is switched on (not whether it is connected). Null when unreadable, which
     * the quick tile shows by leaving the state line out.
     */
    @Suppress("DEPRECATION")
    fun isWifiEnabled(context: Context): Boolean? = runCatching {
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled
    }.onFailure { DiagLog.e("Wi-Fi enabled read failed", it) }.getOrNull()

    /**
     * Whether mobile data is switched on. Settings.Global "mobile_data" is 0 or 1 and readable
     * without READ_PHONE_STATE; the TelephonyManager API needs that permission. The SDK constant
     * is hidden, so the key is spelled out here.
     */
    fun isMobileDataEnabled(context: Context): Boolean? = runCatching {
        Settings.Global.getInt(context.contentResolver, "mobile_data") == 1
    }.onFailure { DiagLog.e("mobile data enabled read failed", it) }.getOrNull()

    /**
     * Whether Bluetooth is switched on. Android 12+ gates the adapter state behind
     * BLUETOOTH_CONNECT; without it the read returns null and the tile hides its state line.
     */
    @SuppressLint("MissingPermission")
    fun isBluetoothEnabled(context: Context): Boolean? = runCatching {
        (context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
            ?.adapter?.isEnabled
    }.onFailure { DiagLog.e("Bluetooth enabled read failed", it) }.getOrNull()
}
