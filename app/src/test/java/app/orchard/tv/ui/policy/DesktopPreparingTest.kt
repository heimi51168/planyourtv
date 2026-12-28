package app.orchard.tv.ui.policy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import app.orchard.tv.R
import app.orchard.tv.ui.theme.LocalReducedMotion
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Regression checks for the branded "desktop preparing" backdrop on TV and phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w960dp-h540dp-land-xhdpi")
class DesktopPreparingTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var host: ActivityController<ComponentActivity>? = null

    @After fun close() {
        compose.runOnUiThread { host?.close() }
    }

    private fun mount(wallpaper: PolicyChildWallpaper?, childActive: Boolean) {
        compose.runOnUiThread {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java)
            host = controller
            controller.setup()
            controller.get().setContent {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    DesktopPreparingScreen(childWallpaper = wallpaper, childActive = childActive)
                }
            }
            controller.windowFocusChanged(true)
        }
        compose.waitForIdle()
    }

    private fun fakeWallpaper(color: Int): PolicyChildWallpaper {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return PolicyChildWallpaper(
            lockId = "test",
            source = null,
            image = bitmap.asImageBitmap(),
            frosted = null,
            imageReady = true,
            loading = false,
        )
    }

    private fun captureScreen(): Bitmap = compose.runOnUiThread {
        val view = requireNotNull(host).get().window.decorView
        val bitmap = Bitmap.createBitmap(
            view.width.coerceAtLeast(1),
            view.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        view.draw(Canvas(bitmap))
        bitmap
    }

    @Test
    fun fallbackIsNotPlainBlackAndShowsText() {
        mount(wallpaper = null, childActive = false)
        val label = RuntimeEnvironment.getApplication().getString(R.string.policy_desktop_preparing)
        compose.onNodeWithText(label, substring = true).assertExists()
        val bitmap = captureScreen()
        val w = bitmap.width
        val h = bitmap.height
        assertTrue("captured backdrop must have size: ${w}x$h", w > 0 && h > 0)
        val samples = listOf(
            bitmap.getPixel(w / 4, h / 4),
            bitmap.getPixel(w * 3 / 4, h / 4),
            bitmap.getPixel(w / 4, h * 3 / 4),
            bitmap.getPixel(w * 3 / 4, h * 3 / 4),
        )
        for (pixel in samples) {
            val r = AndroidColor.red(pixel)
            val g = AndroidColor.green(pixel)
            val b = AndroidColor.blue(pixel)
            assertFalse("fallback must not be near black: $r,$g,$b", r < 12 && g < 12 && b < 12)
            assertTrue("fallback should stay in the blue-teal family: $r,$g,$b", b > r)
        }
    }

    @Test
    fun wallpaperWinsOverTheFallbackWhenReady() {
        mount(wallpaper = fakeWallpaper(AndroidColor.RED), childActive = true)
        val label = RuntimeEnvironment.getApplication().getString(R.string.policy_desktop_preparing)
        compose.onNodeWithText(label, substring = true).assertExists()
        val bitmap = captureScreen()
        val pixel = bitmap.getPixel(bitmap.width / 4, bitmap.height / 4)
        assertTrue(
            "ready wallpaper should cover the fallback (red channel): $pixel",
            AndroidColor.red(pixel) > AndroidColor.blue(pixel) + 40,
        )
    }
}
