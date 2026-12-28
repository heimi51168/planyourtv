package app.orchard.tv.ui.policy

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.orchard.tv.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * The phone PIN modal's top-right close cross dismisses the dialog exactly like a tap on the
 * scrim, including staying inert while a save is in flight.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-port-xhdpi")
class PhonePinModalCloseTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var host: ActivityController<ComponentActivity>? = null
    private var dismissible by mutableStateOf(true)
    private var dismissed = 0

    @After fun close() {
        compose.runOnUiThread { host?.close() }
    }

    private fun mount() {
        dismissible = true
        dismissed = 0
        compose.runOnUiThread {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java)
            host = controller
            controller.setup()
            controller.get().setContent {
                PhonePinModal(onDismiss = { dismissed++ }, dismissible = dismissible) {
                    PhonePinHeading(title = "设置设备管理员密码", subtitle = null)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun closeLabel(): String =
        RuntimeEnvironment.getApplication().getString(R.string.policy_parent_close)

    @Test
    fun closeCrossDismissesTheDialog() {
        mount()
        compose.onNodeWithContentDescription(closeLabel()).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test
    fun closeCrossIsInertWhileNotDismissible() {
        mount()
        compose.runOnUiThread { dismissible = false }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(closeLabel()).assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals(0, dismissed)
    }
}
