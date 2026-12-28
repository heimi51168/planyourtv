package app.orchard.tv.guard

import android.app.Application
import android.app.NotificationManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class KeepAliveNotificationTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun manuallyDisabledNotificationsReadAsOff() {
        val manager = app.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(KeepAlive.notificationsGranted(app))
    }

    @Test
    fun enabledNotificationsReadAsOn() {
        val manager = app.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)
        assertTrue(KeepAlive.notificationsGranted(app))
    }
}