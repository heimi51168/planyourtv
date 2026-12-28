package app.orchard.tv.phone.guard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import app.orchard.tv.ProductTraits
import app.orchard.tv.system.DiagLog

/**
 * Phone-only seam for a floating window opened from vendor Recents.
 *
 * Honor MagicOS 10 hosts Recents inside the launcher activity, so opening a floating window from
 * Recents leaves the stock launcher behind it. When vendor Recents closes, calling goHome() starts
 * the desktop fullscreen from the background; that ROM then collapses the freeform window into its
 * floating ball and puts the desktop over it (system desktop flash, floating app closes, desktop
 * returns). An allowed floating app must instead be restored over the desktop afterwards: starting
 * its launcher intent against the existing freeform task makes the ROM pin it as always-on-top so
 * it stays over PlanYourTV. Blocked windows keep the normal background path because the window
 * enforcer closes them.
 *
 * Kept out of HomeGuardService so the Aerial guard file carries only a thin phone seam
 * (search AERIAL-MERGE "floating-window seam"). TV builds never call it.
 */
internal object PhoneFloatingWindow {
    private const val TAG = "PhoneFloatingWindow"
    /** Starts shortly after the desktop launch collapses the freeform task into the vendor ball. */
    private const val RESTORE_DELAY_MS = 120L
    // Eager so the thread is already running before the overview poll settles; a lazy first use
    // added ~80 ms to the restore start right after goHome().
    private val worker: Handler = Handler(HandlerThread("PhoneFloatingRestore").apply { start() }.looper)

    internal data class ActiveRoot(val pkg: String, val floating: Boolean)

    /**
     * Root of the focused window with whether its screen bounds are smaller than the display
     * (freeform / split) or fill it (fullscreen). Reads rootInActiveWindow rather than getWindows:
     * during a freeform transition getWindows can stall on the system's window-add wait and return
     * a stale list without the new window. Returns null while no valid root is available.
     */
    fun activeRoot(service: AccessibilityService): ActiveRoot? {
        if (!ProductTraits.isPhone) return null
        val dm = service.resources.displayMetrics
        val fullWidth = dm.widthPixels
        val fullHeight = dm.heightPixels
        if (fullWidth <= 0 || fullHeight <= 0) return null
        val root = runCatching { service.rootInActiveWindow }.onFailure {
            DiagLog.e("$TAG could not read active window root", it)
        }.getOrNull() ?: return null
        val pkg = root.packageName?.toString() ?: return null
        val bounds = Rect()
        root.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return null
        return ActiveRoot(
            pkg = pkg,
            floating = bounds.width() < fullWidth || bounds.height() < fullHeight,
        )
    }

    /** Package of the focused window root, used to decide whether the overview closed to it. */
    fun activeRootPackage(service: AccessibilityService): String? =
        activeRoot(service)?.pkg

    /** Diagnostic snapshot of the accessibility windows used while a floating window is expected. */
    fun windowSnapshot(service: AccessibilityService): String {
        if (!ProductTraits.isPhone) return "not-phone"
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
        val active = root?.packageName?.toString()
        val activeBounds = Rect().also { root?.getBoundsInScreen(it) }
        val windows = runCatching { service.windows }.onFailure {
            DiagLog.e("$TAG could not read accessibility windows", it)
        }.getOrNull().orEmpty()
        val parts = windows.joinToString(",") { window ->
            val pkg = window.root?.packageName?.toString() ?: "null"
            val bounds = Rect().also { window.getBoundsInScreen(it) }
            "t${window.type}:$pkg:${bounds.width()}x${bounds.height()}:f=${window.isFocused}"
        }
        return "active=$active:${activeBounds.width()}x${activeBounds.height()} windows=[$parts]"
    }

    /**
     * Starts the floating app's launcher intent after PlanYourTV has come home so the ROM restores
     * the existing freeform task on top of the desktop. Call this before [goHome]: the timer runs
     * on its own looper so neither a busy desktop main thread nor the home transition delays the
     * restore. Missing launch intent is an explicit error, never a fallback to another app/screen.
     */
    fun restoreAfterHome(service: AccessibilityService, pkg: String) {
        if (!ProductTraits.isPhone) return
        worker.postDelayed({
            val launch = service.packageManager.getLaunchIntentForPackage(pkg)
            if (launch == null) {
                Log.e(TAG, "$pkg has no launcher intent; cannot restore floating window")
                DiagLog.i("guard: $pkg has no launcher intent; floating window stays in vendor ball")
                return@postDelayed
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            runCatching { service.startActivity(launch) }
                .onSuccess {
                    Log.i(TAG, "restoring floating $pkg over desktop")
                    DiagLog.i("guard: restoring floating $pkg over desktop")
                }
                .onFailure {
                    Log.e(TAG, "could not restore floating $pkg", it)
                    DiagLog.e("guard: could not restore floating $pkg", it)
                }
        }, RESTORE_DELAY_MS)
    }
}
