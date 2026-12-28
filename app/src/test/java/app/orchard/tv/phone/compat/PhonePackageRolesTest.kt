package app.orchard.tv.phone.compat

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.Settings
import app.orchard.tv.system.PhoneNetworkControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhonePackageRolesTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        PhonePackageRoles.reset()
        PhoneNetworkControls.resetChildSettingsVisitForTest()
    }

    @Test
    fun genericRolesAndVendorKeywordsAreMerged() {
        ShadowBuild.setManufacturer("Xiaomi")
        ShadowBuild.setBrand("Xiaomi")
        assertTrue(PhonePackageRoles.has(app, PackageRole.SYSTEM_SETTINGS, "com.android.settings"))
        assertTrue(
            PhonePackageRoles.has(
                app,
                PackageRole.CHILD_SAFE_SETTINGS_HOSTS,
                "com.android.settings.SubSettings",
            ),
        )
        assertTrue(PhonePackageRoles.has(app, PackageRole.ESSENTIAL_GALLERY, "com.miui.gallery"))
        assertTrue(PhonePackageRoles.has(app, PackageRole.ESSENTIAL_SMS, "com.android.mms"))
        assertEquals(
            setOf("miui", "xiaomi", "hyperos"),
            PhonePackageRoles.roles(app, PackageRole.BRAND_PACKAGE_KEYWORDS),
        )
        assertTrue(PhonePackageRoles.has(app, PackageRole.STOCK_LAUNCHERS, "com.miui.home"))
    }

    @Test
    fun honorRolesCarryLauncherAndRecentTasksHost() {
        ShadowBuild.setManufacturer("HONOR")
        ShadowBuild.setBrand("HONOR")
        assertTrue(
            PhonePackageRoles.has(
                app,
                PackageRole.RECENT_TASKS_HOSTS,
                "com.hihonor.android.launcher",
            ),
        )
        assertTrue(
            PhonePackageRoles.has(
                app,
                PackageRole.BOUNDARY_EXCLUDED,
                "com.android.systemui",
            ),
        )
        assertEquals(
            setOf("hihonor", "honor", "magicos"),
            PhonePackageRoles.roles(app, PackageRole.BRAND_PACKAGE_KEYWORDS),
        )
    }

    @Test
    fun huaweiRolesCarryLauncherAndRecentTasksHost() {
        ShadowBuild.setManufacturer("HUAWEI")
        ShadowBuild.setBrand("HUAWEI")
        assertTrue(
            PhonePackageRoles.has(
                app,
                PackageRole.STOCK_LAUNCHERS,
                "com.huawei.android.launcher",
            ),
        )
        assertTrue(
            PhonePackageRoles.has(
                app,
                PackageRole.RECENT_TASKS_HOSTS,
                "com.huawei.android.launcher",
            ),
        )
        assertEquals(
            setOf("huawei", "harmonyos"),
            PhonePackageRoles.roles(app, PackageRole.BRAND_PACKAGE_KEYWORDS),
        )
    }

    @Test
    fun colorosWirelessSettingsPagesAreChildSafe() {
        ShadowBuild.setManufacturer("OPPO")
        ShadowBuild.setBrand("OPPO")
        // ColorOS 16 (PJT110) answers ACTION_WIFI_SETTINGS / ACTION_BLUETOOTH_SETTINGS with
        // com.oplus.wirelesssettings/com.android.settings.SettingsActivity.
        assertTrue(
            PhonePackageRoles.has(
                app,
                PackageRole.SYSTEM_SETTINGS,
                "com.oplus.wirelesssettings",
            ),
        )
        assertTrue(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.oplus.wirelesssettings",
                "com.android.settings.SettingsActivity",
            ),
        )
        // The OPPO profile keeps the generic child-safe pages and system settings package.
        assertTrue(
            PhonePackageRoles.has(app, PackageRole.SYSTEM_SETTINGS, "com.android.settings"),
        )
        assertTrue(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.settings",
                "com.android.settings.Settings\$NetworkDashboardActivity",
            ),
        )
        assertFalse(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.oplus.wirelesssettings",
                "com.oplus.wirelesssettings.OtherActivity",
            ),
        )
    }

    @Test
    fun childSafeSettingsScreensComeFromCatalog() {
        ShadowBuild.setManufacturer("Xiaomi")
        ShadowBuild.setBrand("Xiaomi")
        assertTrue(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.settings",
                "com.android.settings.WifiSettingsActivity",
            ),
        )
        assertTrue(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.settings",
                "com.android.settings.Settings\$MobileNetworkActivity",
            ),
        )
        // MIUI forwards the mobile-network page to the phone app; the Xiaomi profile declares
        // com.android.phone as a settings host so the guard allows that page in child mode.
        assertTrue(
            PhonePackageRoles.has(app, PackageRole.SYSTEM_SETTINGS, "com.android.phone"),
        )
        assertTrue(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.phone",
                "com.android.phone.settings.MobileNetworkSettings",
            ),
        )
        assertFalse(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.phone",
                "com.android.phone.settings.GsmUmtsCallOptions",
            ),
        )
        assertFalse(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.settings",
                "com.android.settings.Settings\$SecurityDashboardActivity",
            ),
        )
        assertFalse(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.example.other",
                "com.android.settings.WifiSettingsActivity",
            ),
        )
    }

    @Test
    fun childSafeSettingsHostNeedsAnActiveVisitForTheSamePackage() {
        ShadowBuild.setManufacturer("Xiaomi")
        ShadowBuild.setBrand("Xiaomi")
        val host = "com.android.settings.SubSettings"
        assertFalse(PhoneNetworkControls.isChildSafeSettingsScreen(app, "com.android.settings", host))
        assertFalse(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.settings",
                "com.android.settings.homepage.DeepLinkHomepageActivity",
            ),
        )

        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_WIFI_SETTINGS),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.android.settings"
                    name = "com.android.settings.Settings\$WifiSettingsActivity"
                }
            },
        )
        PhoneNetworkControls.beginChildSettingsVisit(app, Settings.ACTION_WIFI_SETTINGS)
        assertTrue(
            PhoneNetworkControls.isChildSafeSettingsScreen(
                app,
                "com.android.settings",
                "com.android.settings.Settings\$WifiSettingsActivity",
            ),
        )
        assertTrue(PhoneNetworkControls.isChildSafeSettingsScreen(app, "com.android.settings", host))
        assertFalse(PhoneNetworkControls.isChildSafeSettingsScreen(app, "com.example.other", host))

        // Leaving the settings package after its page was seen ends the visit.
        PhoneNetworkControls.noteForeground("com.example.launcher")
        assertFalse(PhoneNetworkControls.isChildSafeSettingsScreen(app, "com.android.settings", host))
    }

    @Test
    fun settingsPageIntentStartsTheResolvedComponentWithoutActionWhenMultiPane() {
        ShadowBuild.setManufacturer("Xiaomi")
        ShadowBuild.setBrand("Xiaomi")
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_WIFI_SETTINGS),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.android.settings"
                    name = "com.android.settings.Settings\$WifiSettingsActivity"
                }
            },
        )
        val explicit = PhoneNetworkControls.settingsPageIntent(
            app,
            Settings.ACTION_WIFI_SETTINGS,
            explicitPage = true,
        )
        assertEquals(null, explicit.action)
        assertEquals("com.android.settings", explicit.component?.packageName)
        assertEquals(
            "com.android.settings.Settings\$WifiSettingsActivity",
            explicit.component?.className,
        )
        assertTrue(explicit.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(explicit.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0)

        val implicit = PhoneNetworkControls.settingsPageIntent(
            app,
            Settings.ACTION_WIFI_SETTINGS,
            explicitPage = false,
        )
        assertEquals(Settings.ACTION_WIFI_SETTINGS, implicit.action)
        assertEquals(null, implicit.component)
        assertTrue(implicit.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(0, implicit.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}
