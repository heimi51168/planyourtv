package app.orchard.tv.phone.guard

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.SystemClock
import app.orchard.tv.ProductTraits
import app.orchard.tv.owner.AppCloser
import app.orchard.tv.system.DiagLog

/**
 * Closes blocked apps that are still visible in a secondary window while child mode owns the
 * device: a split-screen pane, a floating window, a picture-in-picture window, or any other
 * window that stays on screen after the guard has already brought PlanYourTV back.
 *
 * Window events only name the activity that came to the front, so after [HomeGuardService]
 * calls home once a blocked pane can stay visible without another event. The phone guard
 * already polls every 250 ms for its overlays; this check rides that poll and enumerates
 * [AccessibilityService.getWindows] (the phone accessibility config already asks for
 * interactive windows). A package is handed to [AppCloser]; the policy decision itself stays
 * with the caller's predicate so this file carries no allowlist rules of its own.
 */
internal object BlockedWindowEnforcer {
    private const val TAG = "BlockedWindowEnforcer"
    private const val RETRY_MS = 5_000L

    private val lastAttempt = HashMap<String, Long>()

    fun sync(service: AccessibilityService, isBlocked: (String) -> Boolean) {
        if (!ProductTraits.isPhone) return
        val windows = runCatching { service.windows }.onFailure {
            DiagLog.e("$TAG could not read accessibility windows", it)
        }.getOrNull().orEmpty()
        val now = SystemClock.elapsedRealtime()
        val seen = HashSet<String>()
        val targets = ArrayList<Pair<String, String>>()
        for (window in windows) {
            val root = window.root ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (pkg == service.packageName || pkg in seen) continue
            if (!isBlocked(pkg)) continue
            val bounds = Rect().also { window.getBoundsInScreen(it) }
            if (bounds.width() <= 0 || bounds.height() <= 0) continue
            seen.add(pkg)
            val last = synchronized(lastAttempt) { lastAttempt[pkg] }
            if (last != null && now - last < RETRY_MS) continue
            synchronized(lastAttempt) { lastAttempt[pkg] = now }
            targets.add(pkg to "type=${window.type} bounds=$bounds")
        }
        if (targets.isEmpty()) return
        if (!AppCloser.isAvailable(service)) return
        for ((pkg, detail) in targets) {
            DiagLog.i("guard: blocked window $pkg $detail; closing")
            AppCloser.closeAsync(service, pkg, "blocked window while child mode is active ($detail)")
        }
    }
}
