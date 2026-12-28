package app.orchard.tv.policy.phone

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import app.orchard.tv.phone.compat.PackageRole
import app.orchard.tv.phone.compat.PhonePackageRoles
import app.orchard.tv.system.PhoneNetworkControls

/**
 * PHONE-SEAM: the phone shell's fixed system apps.
 *
 * Child mode keeps these six kinds of system app usable without a quiz and without consuming
 * time: the dialer, messages, the alarm clock, the calendar, the camera and the gallery. Their
 * package names differ by brand, so each is resolved through the system's own default handler
 * instead of a per-brand package table. Resolution needs no permission:
 * [PackageManager.resolveActivity] with MATCH_DEFAULT_ONLY names the app the system would open.
 * A device without cellular telephony / a usable SIM (a Wi-Fi tablet) gets no dialer tile.
 *
 * A resolved package is only accepted when it is really a system app. Third-party APKs can
 * declare these intents and win the default role on a device that ships no matching system app:
 * Baidu Netdisk's SMS backup declared `smsto:` on a Xiaomi pad and became the default messaging
 * app, which made it an unlimited tile on the child desktop (2026-12-20). A package that is
 * neither on the system image nor one of the current brand's own packages is rejected and
 * logged; the curated installed-only fallback list is used instead. This is the same
 * system-or-brand test the parent-control guardian's EssentialAppProvider uses for its basic
 * whitelist.
 *
 * TV builds never call this object.
 */
internal object PhoneEssentialApps {
    private const val TAG = "PhoneEssentialApps"

    /** API 30 category constants, inlined here so the minSdk 21 build needs no version guard. */
    private const val CATEGORY_APP_GALLERY = "android.intent.category.APP_GALLERY"
    private const val CATEGORY_APP_CALENDAR = "android.intent.category.APP_CALENDAR"
    /** API 19 [android.provider.AlarmClock.ACTION_SHOW_ALARMS]. */
    private const val ACTION_SHOW_ALARMS = "android.intent.action.SHOW_ALARMS"

    private val DIALER_INTENTS = listOf(
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
    )
    private val SMS_INTENTS = listOf(
        Intent(Intent.ACTION_SENDTO, Uri.parse("sms:")),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
    )
    private val GALLERY_INTENTS = listOf(
        Intent(Intent.ACTION_MAIN).addCategory(CATEGORY_APP_GALLERY),
        // ROMs older than the APP_GALLERY category usually open images through the gallery's
        // VIEW filter. An answer from the chooser is rejected below; a system gallery is not.
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("content://media/external/images/media"), "image/*"),
    )
    private val ALARM_INTENTS = listOf(
        Intent(ACTION_SHOW_ALARMS),
    )
    private val CAMERA_INTENTS = listOf(
        Intent(MediaStore.ACTION_IMAGE_CAPTURE),
    )
    private val CALENDAR_INTENTS = listOf(
        Intent(Intent.ACTION_MAIN).addCategory(CATEGORY_APP_CALENDAR),
        Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time")),
    )

    /** Logging-only state so the 5 minute refresh stays quiet while the app set is unchanged. */
    @Volatile
    private var lastLogged: Set<String>? = null

    /**
     * Every package the phone shell must keep usable without a quiz and without consuming time:
     * one app per category, at most, in the dock's default order. Empty on a device without a
     * given system app; the caller then publishes nothing new. A device with no telephony / SIM
     * gets no dialer entry.
     */
    fun packages(context: Context): Set<String> {
        val app = context.applicationContext
        val manager = app.packageManager
        val keywords = PhonePackageRoles.roles(app, PackageRole.BRAND_PACKAGE_KEYWORDS)
        val resolved = LinkedHashSet<String>()
        if (PhoneNetworkControls.hasMobileData(app)) {
            resolved += resolve(
                manager, "dialer", DIALER_INTENTS,
                PhonePackageRoles.roles(app, PackageRole.ESSENTIAL_DIALER), keywords,
            )
        }
        resolved += resolve(
            manager, "sms", SMS_INTENTS,
            PhonePackageRoles.roles(app, PackageRole.ESSENTIAL_SMS), keywords,
        )
        resolved += resolve(
            manager, "alarm", ALARM_INTENTS,
            PhonePackageRoles.roles(app, PackageRole.ESSENTIAL_ALARM), keywords,
        )
        resolved += resolve(
            manager, "calendar", CALENDAR_INTENTS,
            PhonePackageRoles.roles(app, PackageRole.ESSENTIAL_CALENDAR), keywords,
        )
        resolved += resolve(
            manager, "camera", CAMERA_INTENTS,
            PhonePackageRoles.roles(app, PackageRole.ESSENTIAL_CAMERA), keywords,
        )
        resolved += resolve(
            manager, "gallery", GALLERY_INTENTS,
            PhonePackageRoles.roles(app, PackageRole.ESSENTIAL_GALLERY), keywords,
        )
        resolved.remove(app.packageName)
        if (resolved != lastLogged) {
            lastLogged = resolved
            Log.i(TAG, "essential system packages: ${resolved.sorted()}")
        }
        return resolved
    }

    /**
     * PHONE-SEAM: the phone dock's first-run order: the resolved essential apps in their fixed
     * order, then the orchard app (installed after remote-management binding). LayoutStore only
     * uses this for the initial arrangement and a default app arriving later; a user's saved
     * order always wins.
     */
    fun defaultDockOrder(context: Context): List<String> =
        (packages(context) + PhoneGardenApk.GARDEN_PACKAGE).distinct()

    /**
     * The category's default handler, else the first installed fallback that passes the same
     * test. A handler that is rejected (a third-party app that claimed the intent, or a package
     * with no launcher entry) does not stop the search: the next intent, then the fallback
     * table, still gets its chance. Resolution failures are logged, never translated into an
     * empty result silently.
     */
    private fun resolve(
        manager: PackageManager,
        category: String,
        intents: List<Intent>,
        fallbacks: Set<String>,
        keywords: Set<String>,
    ): Set<String> {
        intents.forEach { intent ->
            val resolved = runCatching {
                manager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    ?.activityInfo?.packageName
            }.onFailure { error ->
                Log.w(TAG, "cannot resolve $category for ${intent.action}: ${error.message}")
            }.getOrNull()
            if (resolved.isNullOrEmpty()) return@forEach
            if (acceptable(manager, category, resolved, keywords)) return setOf(resolved)
            Log.w(TAG, "$category handler $resolved rejected; trying the next intent or fallback")
        }
        // One package per category: the first acceptable entry in the curated order. Two
        // installed dialers must not become two child-desktop tiles.
        val found = fallbacks.firstOrNull { installed(manager, it) && acceptable(manager, category, it, keywords) }
        if (found == null) {
            Log.w(TAG, "no $category app resolved")
        }
        return found?.let { setOf(it) }.orEmpty()
    }

    /**
     * Whether [packageName] may back a platform exemption: a real system app, or one of the
     * current brand's own packages (ColorOS 16 / HyperOS ship some system tools as plain user
     * apps), or an AOSP package (a `com.android.` clock updated out of the system partition).
     * Anything else is a third-party app and is refused, exactly as the guardian refuses it.
     * The app must also be launchable, because these packages are drawn as child-desktop tiles.
     */
    private fun acceptable(
        manager: PackageManager,
        category: String,
        packageName: String,
        keywords: Set<String>,
    ): Boolean {
        val info = runCatching { manager.getApplicationInfo(packageName, 0) }.getOrNull()
        if (info == null) return false
        val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        val system = info.flags and systemFlags != 0
        if (!system && !isBrandPackage(packageName, keywords)) {
            Log.w(
                TAG,
                "$category: refusing third-party package $packageName " +
                    "(not a system app, not a ${Build.MANUFACTURER.orEmpty()} package)",
            )
            return false
        }
        if (runCatching { manager.getLaunchIntentForPackage(packageName) }.getOrNull() == null) {
            Log.w(TAG, "$category: $packageName has no launcher entry; not a desktop tile")
            return false
        }
        return true
    }

    /**
     * The current brand's package-name keywords, the same set the guardian uses: a system tool
     * that the ROM ships as a normal app still carries its maker's package prefix.
     */
    private fun isBrandPackage(packageName: String, keywords: Set<String>): Boolean {
        // AOSP names survive on every ROM; a clock updated out of /system keeps com.android.
        if (packageName.startsWith("com.android.")) return true
        val lower = packageName.lowercase()
        return keywords.any { lower.contains(it.lowercase()) }
    }

    private fun installed(manager: PackageManager, packageName: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        manager.getPackageInfo(packageName, 0)
        true
    }.getOrDefault(false)

}