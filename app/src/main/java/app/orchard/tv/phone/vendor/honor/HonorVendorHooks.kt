package app.orchard.tv.phone.vendor.honor

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import app.orchard.tv.phone.compat.VendorHooks
import app.orchard.tv.system.DiagLog

/**
 * Honor MagicOS. The recent-tasks (overview) panel is drawn inside the launcher activity
 * `com.hihonor.android.launcher/.unihome.UniHomeLauncher`, not in a SystemUI activity of its
 * own, so the stock-home guard has to recognise it and leave it open.
 */
object HonorVendorHooks : VendorHooks {
    private const val TAG = "HonorVendorHooks"
    private const val LAUNCHER_PACKAGE = "com.hihonor.android.launcher"
    private val OVERVIEW_VIEW_IDS = listOf(
        "overview_panel2_container",
        "overview_panel_launcher3",
    )

    override fun deviceOwnerHomeDefaultSupported(): Boolean = false

    override fun hostsRecentTasks(pkg: String, cls: String): Boolean =
        pkg == LAUNCHER_PACKAGE && cls.endsWith("UniHomeLauncher")

    override fun isRecentTasksSurface(context: Context, pkg: String, cls: String): Boolean =
        hostsRecentTasks(pkg, cls) && overviewVisible(context, pkg)

    override fun isRecentTasksSurfaceNow(context: Context, pkg: String): Boolean =
        pkg == LAUNCHER_PACKAGE && overviewVisible(context, pkg)

    private fun overviewVisible(context: Context, pkg: String): Boolean {
        val service = context as? AccessibilityService ?: return false
        val root: AccessibilityNodeInfo = service.rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        return OVERVIEW_VIEW_IDS.any { id ->
            val nodes = runCatching {
                root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")
            }.onFailure {
                DiagLog.e("$TAG could not read overview node $id", it)
            }.getOrNull()
            nodes?.any { it.isVisibleToUser } == true
        }
    }
}
