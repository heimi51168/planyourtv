package app.orchard.tv.policy.phone

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.MediaStore
import android.telephony.TelephonyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/**
 * PHONE-SEAM: child mode keeps exactly six kinds of system app usable without a quiz: dialer,
 * messages, alarm clock, calendar, camera and gallery. Each is resolved from the system's default
 * handler without permissions or a per-brand package table, but only a system app (or one of the
 * current brand's packages, or an AOSP package) is accepted: a third-party APK that declared a
 * default intent must never become an unlimited tile (Baidu Netdisk on a Xiaomi pad). A device
 * without telephony / a usable SIM gets no dialer, and the default dock order lists the resolved
 * apps in their fixed order followed by the orchard app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneEssentialAppsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val shadow = shadowOf(app.packageManager)

    @Before
    fun setUp() {
        ShadowBuild.setManufacturer("Xiaomi")
        ShadowBuild.setBrand("Xiaomi")
        // A phone with cellular hardware and a ready SIM, so the dialer is eligible by default.
        shadow.setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        shadowOf(app.getSystemService(TelephonyManager::class.java))
            .setSimState(TelephonyManager.SIM_STATE_READY)
    }

    private fun resolveInfo(packageName: String) = ResolveInfo().apply {
        activityInfo = ActivityInfo().apply {
            this.packageName = packageName
            name = "$packageName.MainActivity"
        }
    }

    /** Adds the package to the fake PackageManager, with a launcher entry unless [launcher]. */
    private fun install(
        packageName: String,
        system: Boolean = true,
        launcher: Boolean = true,
    ) {
        shadow.installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                applicationInfo = ApplicationInfo().apply {
                    this.packageName = packageName
                    flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
                }
            },
        )
        if (launcher) {
            shadow.addResolveInfoForIntent(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(packageName),
                resolveInfo(packageName),
            )
        }
    }

    private fun stub(intent: Intent, packageName: String) {
        shadow.addResolveInfoForIntent(intent, resolveInfo(packageName))
    }

    @Test
    fun resolvesTheSixSystemCategoriesInDefaultOrder() {
        // com.android.contacts, com.android.mms and com.android.camera are system apps;
        // com.miui.gallery and com.android.deskclock are the ROM's own tools shipped as plain
        // user apps, accepted by the brand / AOSP package test.
        install("com.android.contacts", system = true)
        install("com.android.mms", system = true)
        install("com.miui.gallery", system = false)
        install("com.android.deskclock", system = false)
        install("com.android.camera", system = true)
        install("com.android.calendar", system = true)

        stub(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")), "com.android.contacts")
        stub(Intent(Intent.ACTION_SENDTO, Uri.parse("sms:")), "com.android.mms")
        stub(
            Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_GALLERY"),
            "com.miui.gallery",
        )
        stub(Intent("android.intent.action.SHOW_ALARMS"), "com.android.deskclock")
        stub(Intent(MediaStore.ACTION_IMAGE_CAPTURE), "com.android.camera")
        stub(
            Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_CALENDAR"),
            "com.android.calendar",
        )

        assertEquals(
            setOf(
                "com.android.contacts",
                "com.android.mms",
                "com.android.deskclock",
                "com.android.calendar",
                "com.android.camera",
                "com.miui.gallery",
            ),
            PhoneEssentialApps.packages(app),
        )
        assertEquals(
            listOf(
                "com.android.contacts",
                "com.android.mms",
                "com.android.deskclock",
                "com.android.calendar",
                "com.android.camera",
                "com.miui.gallery",
                "com.uxb.garden",
            ),
            PhoneEssentialApps.defaultDockOrder(app),
        )
    }

    @Test
    fun omitsTheDialerWithoutTelephonyOrAUsableSim() {
        install("com.android.contacts", system = true)
        stub(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")), "com.android.contacts")

        // A Wi-Fi tablet: no cellular radio at all.
        shadow.setSystemFeature(PackageManager.FEATURE_TELEPHONY, false)
        assertTrue(PhoneEssentialApps.packages(app).isEmpty())

        // Cellular hardware but no SIM: still no dialer tile.
        shadow.setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        shadowOf(app.getSystemService(TelephonyManager::class.java))
            .setSimState(TelephonyManager.SIM_STATE_ABSENT)
        assertTrue(PhoneEssentialApps.packages(app).isEmpty())
    }

    @Test
    fun rejectsAThirdPartySmsHandlerAndFallsBackToTheSystemMessagingApp() {
        // Baidu Netdisk declared smsto: and won the default role on a Xiaomi pad.
        install("com.baidu.netdisk", system = false)
        install("com.android.mms", system = true)
        stub(Intent(Intent.ACTION_SENDTO, Uri.parse("sms:")), "com.baidu.netdisk")

        assertEquals(setOf("com.android.mms"), PhoneEssentialApps.packages(app))
    }

    @Test
    fun rejectsAThirdPartyDefaultHandlerAndFallsBackToTheSystemApp() {
        // Baidu Netdisk is a plain user app on a Xiaomi pad; its SMS backup activity declared
        // smsto: and won the default role. The same shape is tested here through the gallery.
        install("com.baidu.netdisk", system = false)
        install("com.miui.gallery", system = false)
        stub(
            Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_GALLERY"),
            "com.baidu.netdisk",
        )

        assertEquals(setOf("com.miui.gallery"), PhoneEssentialApps.packages(app))
    }

    @Test
    fun rejectsAThirdPartyDefaultHandlerWithoutASystemFallback() {
        install("com.baidu.netdisk", system = false)
        stub(Intent("android.intent.action.SHOW_ALARMS"), "com.baidu.netdisk")

        assertTrue(PhoneEssentialApps.packages(app).isEmpty())
    }

    @Test
    fun usesAnInstalledFallbackOnlyWhenNoDefaultHandlerResolves() {
        install("com.android.contacts", system = true)

        assertEquals(setOf("com.android.contacts"), PhoneEssentialApps.packages(app))
    }

    @Test
    fun aResolvedSystemAppWithoutALauncherEntryIsRejected() {
        install("com.android.camera", system = true, launcher = false)
        stub(Intent(MediaStore.ACTION_IMAGE_CAPTURE), "com.android.camera")

        assertTrue(PhoneEssentialApps.packages(app).isEmpty())
    }

    @Test
    fun reportsNothingWhenNoSystemAppResolves() {
        assertTrue(PhoneEssentialApps.packages(app).isEmpty())
    }
}
