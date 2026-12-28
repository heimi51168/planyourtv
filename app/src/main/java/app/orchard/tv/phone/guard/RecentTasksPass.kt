package app.orchard.tv.phone.guard

import android.accessibilityservice.AccessibilityService
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import app.orchard.tv.ProductTraits
import app.orchard.tv.system.DiagLog

/**
 * Phone-only pass for the system recent-tasks (overview) surface.
 *
 * The guard's APPS-mode block is package-level: when the stock launcher is outside the child's
 * allowlist, a launcher-hosted overview (a dedicated `RecentsActivity` in the launcher package on
 * ColorOS / Quickstep / AOSP ROMs) was taken for a blocked stock home and pulled back to PlanYourTV
 * within milliseconds. This pass keeps that surface open while it is in front; the next foreground
 * change returns false and the ordinary policy (allowlist, lock, temporary unlock) runs again.
 *
 * State is per component (package AND class): on ColorOS the overview `RecentsActivity` and the
 * launcher's home `.Launcher` share one package, so comparing the package alone would leave the
 * launcher's home screen open after the overview closes.
 *
 * Kept out of HomeGuardService so the Aerial guard file carries only thin seams of this class
 * (search AERIAL-MERGE "recent-tasks seam"). TV builds never create it.
 */
internal class RecentTasksPass(
    private val service: AccessibilityService,
    private val isStockLauncher: (String) -> Boolean,
    private val homeClasses: (String) -> Set<String>,
    private val isActivity: (String, String) -> Boolean,
    private val lastWindow: () -> Pair<String, String>?,
) {
    private val systemPackages = HashMap<String, Boolean>()
    private var surface: Pair<String, String>? = null
    /** Last component recognised as the recent-tasks surface, kept across unrelated tryPass calls. */
    private var trackedSurface: Pair<String, String>? = null

    /**
     * Returns true while [pkg]/[cls] is the recent-tasks surface and must stay in front.
     * [requestedAt] is NavBarCover's Recents-tap marker (uptime millis).
     */
    fun tryPass(pkg: String, cls: String?, requestedAt: Long): Boolean {
        if (!ProductTraits.isPhone) return false
        if (cls.isNullOrEmpty()) {
            surface = null
            return false
        }
        val component = pkg to cls
        if (surface == component) return true
        surface = null
        val requestedRecently =
            SystemClock.uptimeMillis() - requestedAt in 0..RecentTasksSurface.REQUEST_WINDOW_MS
        val match = RecentTasksSurface.match(
            cls = cls,
            isStockLauncher = isStockLauncher(pkg),
            isHomeClass = cls in homeClasses(pkg),
            isSystemPackage = isSystemPackage(pkg),
            isActivity = isActivity(pkg, cls),
            requestedRecently = requestedRecently,
        )
        if (match == RecentTasksSurface.Match.NONE) return false
        surface = component
        trackedSurface = component
        val rule = match.name.lowercase()
        Log.i(TAG, "recent tasks surface in front ($pkg/$cls, rule=$rule); leaving it open")
        DiagLog.i("guard: recent tasks surface $pkg/$cls (rule=$rule); leaving it open")
        return true
    }

    /**
     * Whether the recognised recent-tasks surface is still in front, for the overview poll that
     * follows its close (a freeform window can replace it without another launcher transition).
     * The surface shares its package with the launcher home, so the focused activity class and
     * the active window root are checked, not the package alone.
     */
    fun isSurfaceNow(pkg: String): Boolean {
        if (!ProductTraits.isPhone) return false
        val tracked = trackedSurface ?: return false
        if (tracked.first != pkg) return false
        if (lastWindow() != tracked) return false
        val root = runCatching { service.rootInActiveWindow }.onFailure {
            DiagLog.e("$TAG could not read active window root", it)
        }.getOrNull() ?: return false
        return root.packageName?.toString() == pkg
    }

    private fun isSystemPackage(pkg: String): Boolean = systemPackages.getOrPut(pkg) {
        val info = runCatching { service.packageManager.getApplicationInfo(pkg, 0) }.getOrNull()
        info != null &&
            (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    }

    private companion object {
        const val TAG = "AerialGuard"
    }
}