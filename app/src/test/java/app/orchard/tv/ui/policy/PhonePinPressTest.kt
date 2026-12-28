package app.orchard.tv.ui.policy

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.orchard.tv.R
import app.orchard.tv.ui.phone.PhonePressedOverlayTag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * Regression tests for the phone PIN keypad pressed state. The keypad must show its own light
 * press overlay and clear it on cancel, disable or tap completion instead of leaving the
 * Foundation debug indication's dark layer behind.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-port-xhdpi")
class PhonePinPressTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var host: ActivityController<ComponentActivity>? = null
    private var enabled by mutableStateOf(true)
    private val digits = StringBuilder()
    private var erases = 0

    @After fun close() {
        compose.runOnUiThread { host?.close() }
    }

    private fun mount() {
        enabled = true
        digits.clear()
        erases = 0
        compose.runOnUiThread {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java)
            host = controller
            controller.setup()
            controller.get().setContent {
                PhonePinKeypad(
                    enabled = enabled,
                    onDigit = { digits.append(it) },
                    onErase = { erases++ },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun overlayShown(): Boolean =
        compose.onAllNodesWithTag(PhonePressedOverlayTag, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .isNotEmpty()

    @Test
    fun pressingThenCancellingShowsAndClearsTheOverlayWithoutTyping() {
        mount()
        compose.onNodeWithText("1").assertIsDisplayed()
        assertFalse(overlayShown())

        compose.onNodeWithText("1").performTouchInput { down(center) }
        compose.waitForIdle()
        assertTrue("press overlay should show while held", overlayShown())
        assertEquals("", digits.toString())

        compose.onNodeWithText("1").performTouchInput { cancel() }
        compose.waitForIdle()
        assertFalse("cancel must clear pressed overlay", overlayShown())
        assertEquals("", digits.toString())
    }

    @Test
    fun tappingDigitAndBackspaceWorksAndClearsTheOverlay() {
        mount()
        compose.onNodeWithText("1").performTouchInput {
            down(center)
            up()
        }
        compose.waitForIdle()
        assertEquals("1", digits.toString())
        assertFalse(overlayShown())

        val delete = RuntimeEnvironment.getApplication().getString(R.string.policy_delete)
        compose.onNodeWithContentDescription(delete).performClick()
        compose.waitForIdle()
        assertEquals(1, erases)
        assertFalse(overlayShown())
    }

    @Test
    fun disablingWhilePressedClearsTheOverlay() {
        mount()
        compose.onNodeWithText("2").performTouchInput { down(center) }
        compose.waitForIdle()
        assertTrue(overlayShown())

        compose.runOnUiThread { enabled = false }
        compose.waitForIdle()
        assertFalse("disabling must clear pressed overlay", overlayShown())

        compose.onNodeWithText("2").performTouchInput { cancel() }
        compose.waitForIdle()
        assertFalse(overlayShown())
        assertEquals("", digits.toString())
    }

    @Test
    fun disabledKeypadIgnoresTapsAndHasNoOverlay() {
        mount()
        compose.runOnUiThread { enabled = false }
        compose.waitForIdle()

        compose.onNodeWithText("3").performTouchInput {
            down(center)
            up()
        }
        compose.waitForIdle()
        assertEquals("", digits.toString())
        assertFalse(overlayShown())
    }
}
