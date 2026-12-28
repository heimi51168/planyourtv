package app.orchard.tv.phone.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentTasksSurfaceTest {
    private fun match(
        cls: String = "com.android.quickstep.RecentsActivity",
        isStockLauncher: Boolean = true,
        isHomeClass: Boolean = false,
        isSystemPackage: Boolean = true,
        isActivity: Boolean = true,
        requestedRecently: Boolean = false,
    ) = RecentTasksSurface.match(
        cls = cls,
        isStockLauncher = isStockLauncher,
        isHomeClass = isHomeClass,
        isSystemPackage = isSystemPackage,
        isActivity = isActivity,
        requestedRecently = requestedRecently,
    )

    @Test
    fun quickstepRecentsActivityInLauncherPackageMatches() {
        // Measured on ColorOS / OPPO OPD2301: the overview is this activity inside com.android.launcher.
        assertEquals(RecentTasksSurface.Match.ACTIVITY_CLASS, match())
        assertEquals(
            RecentTasksSurface.Match.ACTIVITY_CLASS,
            match(cls = "com.android.systemui.recents.RecentsActivity", isStockLauncher = false),
        )
        assertEquals(
            RecentTasksSurface.Match.ACTIVITY_CLASS,
            match(cls = "com.android.quickstep.RecentsActivity", requestedRecently = true),
        )
    }

    @Test
    fun launcherHomeAndUnknownActivitiesAreNotTheOverview() {
        // Same package as the overview: the home class must never be treated as recent tasks.
        assertEquals(
            RecentTasksSurface.Match.NONE,
            match(cls = "com.android.launcher.Launcher", isHomeClass = true, requestedRecently = true),
        )
        // A launcher sub-activity without a fresh request marker is not the overview.
        assertEquals(
            RecentTasksSurface.Match.NONE,
            match(cls = "com.android.launcher.settings.LauncherSettings", isHomeClass = false),
        )
        // A fresh NavBarCover Recents tap makes the launcher's non-home activity the overview.
        assertEquals(
            RecentTasksSurface.Match.LAUNCHER_REQUEST,
            match(cls = "com.oplus.launcher.OverviewPanel", isHomeClass = false, requestedRecently = true),
        )
    }

    @Test
    fun thirdPartyAndNonActivityWindowsNeverMatch() {
        assertEquals(
            RecentTasksSurface.Match.NONE,
            match(cls = "com.example.recents.RecentsActivity", isStockLauncher = false, isSystemPackage = false),
        )
        assertEquals(
            RecentTasksSurface.Match.NONE,
            match(isActivity = false, requestedRecently = true),
        )
        assertEquals(RecentTasksSurface.Match.NONE, match(cls = ""))
    }

    @Test
    fun recentsClassNameConvention() {
        assertTrue(RecentTasksSurface.isRecentsClassName("com.android.quickstep.RecentsActivity"))
        assertTrue(RecentTasksSurface.isRecentsClassName("com.vendor.RecentTasksActivity"))
        assertTrue(RecentTasksSurface.isRecentsClassName("com.vendor.RecentTaskActivity"))
        assertFalse(RecentTasksSurface.isRecentsClassName("com.android.launcher.Launcher"))
        assertFalse(RecentTasksSurface.isRecentsClassName("com.android.quickstep.Recents"))
    }

    @Test
    fun stockHomeWaitsForTheOverviewOnlyRightAfterARecentsRequest() {
        // vivo OriginOS 6 raises the stock launcher's .Launcher briefly before Quickstep's
        // RecentsActivity when Recents is cold-started from NavBarCover's tap.
        assertTrue(RecentTasksSurface.isPendingStockHome(isHomeClass = true, requestedRecently = true))
        assertFalse(RecentTasksSurface.isPendingStockHome(isHomeClass = true, requestedRecently = false))
        assertFalse(RecentTasksSurface.isPendingStockHome(isHomeClass = false, requestedRecently = true))
    }
}