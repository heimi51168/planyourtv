package app.orchard.tv.phone.compat

import android.app.Application
import app.orchard.tv.phone.setup.PhoneAdaptationReport
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneAdaptationReportTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        PhonePackageRoles.reset()
        ShadowBuild.setManufacturer("HONOR")
        ShadowBuild.setBrand("HONOR")
        ShadowBuild.setModel("NDL-W09")
    }

    @Test
    fun reportContainsDeviceVendorCapabilitiesAndRoles() {
        val report = PhoneAdaptationReport.build(app)
        assertTrue(report.contains("device: manufacturer=HONOR brand=HONOR model=NDL-W09"))
        assertTrue(report.contains("vendor: id=honor match="))
        assertTrue(report.contains("build: mode="))
        assertTrue(report.contains("routes:"))
        assertTrue(report.contains("- home: target="))
        assertTrue(report.contains("manual="))
        assertTrue(report.contains("verifiedOn="))
        assertTrue(report.contains("navigation: mode="))
        assertTrue(report.contains("capabilities:"))
        assertTrue(report.contains("- commonPermissions: required=yes"))
        assertTrue(report.contains("- navigationMode: required=yes"))
        assertTrue(report.contains("- voiceAssistant: required=yes"))
        assertTrue(report.contains("- autostart:"))
        assertTrue(report.contains("- backgroundPopup:"))
        assertTrue(report.contains("- deviceOwnerAccounts:"))
        assertTrue(report.contains("- userAccounts:"))
        assertTrue(report.contains("packageRoles:"))
        assertTrue(report.contains("systemSettings=com.android.settings"))
        assertTrue(report.contains("recentTasksHosts=com.hihonor.android.launcher"))
        // The report is evidence for PRs, not a dump of shell commands.
        assertTrue(!report.contains("dumpsys package"))
    }

    @Test
    fun shippedAssetsCatalogIsCachedAcrossConcurrentCallers() {
        val first = VendorCatalog.load(app.assets)
        val second = VendorCatalog.load(app.assets)
        assertTrue(first === second)
    }
}