package app.orchard.tv.phone.guard

import android.app.Application
import android.provider.Settings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PhonePermissionChecksTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun usbDebuggingReflectsSystemSetting() {
        Settings.Global.putInt(app.contentResolver, Settings.Global.ADB_ENABLED, 1)
        assertTrue(PhonePermissionChecks.usbDebuggingEnabled(app))
        Settings.Global.putInt(app.contentResolver, Settings.Global.ADB_ENABLED, 0)
        assertFalse(PhonePermissionChecks.usbDebuggingEnabled(app))
    }
}
