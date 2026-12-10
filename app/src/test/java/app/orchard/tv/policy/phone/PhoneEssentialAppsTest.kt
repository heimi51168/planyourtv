package app.orchard.tv.policy.phone

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * PHONE-SEAM: the phone shell resolves the device's default dialer, SMS and contacts apps
 * without permissions or a per-brand package table, so emergency calls survive child mode on
 * every ROM. The fallback table is only consulted when a category resolves to nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneEssentialAppsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val shadow = shadowOf(app.packageManager)

    private fun stub(intent: Intent, packageName: String) {
        shadow.addResolveInfoForIntent(
            intent,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    this.packageName = packageName
                    name = "$packageName.MainActivity"
                }
            },
        )
    }

    @Test
    fun resolvesTheDefaultDialerSmsAndContactsApps() {
        stub(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")), "com.example.dialer")
        stub(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")), "com.example.mms")
        stub(Intent(Intent.ACTION_VIEW, Uri.parse("content://contacts/people/")), "com.example.contacts")

        assertEquals(
            setOf("com.example.dialer", "com.example.mms", "com.example.contacts"),
            PhoneEssentialApps.packages(app),
        )
    }

    @Test
    fun usesAnInstalledFallbackOnlyWhenNoDefaultHandlerResolves() {
        shadow.installPackage(PackageInfo().apply { packageName = "com.android.contacts" })

        assertEquals(setOf("com.android.contacts"), PhoneEssentialApps.packages(app))
    }

    @Test
    fun reportsNothingWhenTheDeviceHasNoResolvableTelephonyApps() {
        assertTrue(PhoneEssentialApps.packages(app).isEmpty())
    }
}