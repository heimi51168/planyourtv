package app.orchard.tv.phone.guard

/**
 * Brand-neutral recognition of the phone's recent-tasks (overview) surface.
 *
 * Many Android-derived ROMs host the overview in a dedicated activity inside the stock launcher
 * package (AOSP Launcher3 Quickstep `com.android.quickstep.RecentsActivity`, ColorOS / OPPO
 * `com.android.launcher/com.android.quickstep.RecentsActivity`, legacy
 * `com.android.systemui.recents.RecentsActivity`, ...). The launcher package is in `stockHomes`,
 * so the guard's APPS-mode block reads the overview as a blocked stock home and pulls PlanYourTV
 * back within milliseconds. These rules cover that whole family; vendor-hosted overviews drawn
 * inside the launcher's home activity (Honor) stay with [app.orchard.tv.phone.compat.VendorHooks].
 */
internal object RecentTasksSurface {
    /** How long after NavBarCover's Recents tap the requested surface may still be attaching. */
    const val REQUEST_WINDOW_MS = 2_000L

    /** How the surface was recognised, for diagnostics. */
    enum class Match { NONE, ACTIVITY_CLASS, LAUNCHER_REQUEST }

    fun match(
        cls: String,
        isStockLauncher: Boolean,
        isHomeClass: Boolean,
        isSystemPackage: Boolean,
        isActivity: Boolean,
        requestedRecently: Boolean,
    ): Match {
        if (cls.isEmpty() || isHomeClass || !isActivity) return Match.NONE
        val systemSurface = isStockLauncher || isSystemPackage
        if (!systemSurface) return Match.NONE
        if (isRecentsClassName(cls)) return Match.ACTIVITY_CLASS
        // A non-home activity of the launcher / a system package right after our own Recents
        // button was tapped is the ROM's overview screen even when its class name is unknown.
        if (requestedRecently) return Match.LAUNCHER_REQUEST
        return Match.NONE
    }

    /** Whether the activity class follows the AOSP / Quickstep recent-tasks naming. */
    fun isRecentsClassName(cls: String): Boolean {
        val simple = cls.substringAfterLast('.')
        return simple.endsWith("RecentsActivity") ||
            simple.endsWith("RecentTasksActivity") ||
            simple.endsWith("RecentTaskActivity")
    }

    /**
     * Whether the stock launcher's own home activity is only a transient screen ahead of the
     * overview requested by NavBarCover's Recents tap. vivo OriginOS 6 / Android 16 (V2309A,
     * measured 2026-12-28) raises `com.bbk.launcher2/.Launcher` first while Quickstep cold-starts,
     * then `com.android.quickstep.RecentsActivity`; taking the home screen over in between
     * cancels the overview and can leave a black window. Leave it to the overview probe briefly;
     * when the overview never appears the probe brings PlanYourTV back.
     */
    fun isPendingStockHome(isHomeClass: Boolean, requestedRecently: Boolean): Boolean =
        isHomeClass && requestedRecently
}