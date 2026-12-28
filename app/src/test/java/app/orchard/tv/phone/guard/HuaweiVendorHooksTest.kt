package app.orchard.tv.phone.guard

import app.orchard.tv.phone.vendor.huawei.HuaweiVendorHooks
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HuaweiVendorHooksTest {
    @Test
    fun hostsRecentTasksInsideHuaweiHomeLauncher() {
        assertTrue(
            HuaweiVendorHooks.hostsRecentTasks(
                "com.huawei.android.launcher",
                "com.huawei.android.launcher.unihome.UniHomeLauncher",
            ),
        )
        assertTrue(
            HuaweiVendorHooks.hostsRecentTasks(
                "com.huawei.android.launcher",
                "com.huawei.android.launcher/.unihome.UniHomeLauncher",
            ),
        )
        assertFalse(
            HuaweiVendorHooks.hostsRecentTasks(
                "com.huawei.android.launcher",
                "com.huawei.android.launcher.Launcher",
            ),
        )
        assertFalse(
            HuaweiVendorHooks.hostsRecentTasks(
                "com.example.launcher",
                "com.huawei.android.launcher.unihome.UniHomeLauncher",
            ),
        )
    }

    @Test
    fun deviceOwnerHomeDefaultIsNotSupported() {
        // Measured on BTK-W00 / EMUI 14.2 / Android 12: the resolver stays on the stock launcher.
        assertFalse(HuaweiVendorHooks.deviceOwnerHomeDefaultSupported())
    }
}
