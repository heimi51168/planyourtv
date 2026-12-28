package app.orchard.tv.ui.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Adaptive tint and grading rules of the child-mode quick panel backdrop. */
class PhoneQuickPanelBackdropTest {
    private fun argb(red: Int, green: Int, blue: Int): Int =
        (0xFF shl 24) or (red shl 16) or (green shl 8) or blue

    private fun red(pixel: Int): Int = (pixel shr 16) and 0xFF
    private fun green(pixel: Int): Int = (pixel shr 8) and 0xFF
    private fun blue(pixel: Int): Int = pixel and 0xFF

    @Test
    fun darkerWallpaperPicksDarkerGlassButStaysWithinReadableRange() {
        val dark = PhoneQuickPanelBackdrop.adaptiveTint(floatArrayOf(30f, 30f, 30f))
        val bright = PhoneQuickPanelBackdrop.adaptiveTint(floatArrayOf(235f, 235f, 235f))
        assertEquals(dark.topRed, dark.topGreen, 0.01f)
        assertEquals(dark.topRed, dark.topBlue, 0.01f)
        assertTrue("bright wallpaper should lift the base tint", bright.topRed > dark.topRed)
        assertTrue("dark tint stays readable for white text", dark.topRed >= 110f)
        assertTrue("bright tint is clamped", bright.bottomRed <= 164f)
        assertTrue("glass fades from darker top to lighter bottom", dark.bottomRed > dark.topRed)
        assertTrue(bright.bottomGreen > bright.topGreen)
    }

    @Test
    fun colorfulWallpaperTintsTheGlassOnlySubly() {
        val blue = PhoneQuickPanelBackdrop.adaptiveTint(floatArrayOf(50f, 105f, 225f))
        val red = PhoneQuickPanelBackdrop.adaptiveTint(floatArrayOf(230f, 80f, 55f))
        assertTrue("blue wallpaper makes the glass slightly cool", blue.topBlue > blue.topRed)
        assertTrue("red wallpaper makes the glass slightly warm", red.topRed > red.topBlue)
        assertTrue(
            "hue shift stays subtle rather than vivid",
            blue.topBlue - blue.topRed < 40f && red.topRed - red.topBlue < 40f,
        )
    }

    @Test
    fun gradingKeepsTheWallpaperColorsVisibleThroughTheGlass() {
        val width = 8
        val height = 8
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            if (x < width / 2) argb(0, 180, 200) else argb(220, 80, 60)
        }
        PhoneQuickPanelBackdrop.grade(pixels, width, height)
        val teal = pixels[0]
        val warm = pixels[width / 2]
        assertTrue("teal side stays visibly blue-green (${red(teal)},${green(teal)},${blue(teal)})", blue(teal) > red(teal) + 70)
        assertTrue("warm side stays visibly red-orange (${red(warm)},${green(warm)},${blue(warm)})", red(warm) > blue(warm) + 60)
        assertEquals(255, (teal ushr 24) and 0xFF)
    }

    @Test
    fun gradingKeepsLocalContrastAndAddsOnlyASubtleGlassGradient() {
        val width = 4
        val height = 4
        val uniform = IntArray(width * height) { argb(120, 120, 120) }
        val tint = PhoneQuickPanelBackdrop.grade(uniform, width, height)
        assertEquals(255, (uniform[0] ushr 24) and 0xFF)
        val topLuma = red(uniform[0])
        val bottomLuma = red(uniform[width * (height - 1)])
        assertTrue("top stays slightly darker than bottom", bottomLuma > topLuma)
        assertTrue("glass fade is subtle", bottomLuma - topLuma <= 4)
        assertTrue(tint.bottomRed > tint.topRed)

        val halves = IntArray(width * height) { index ->
            val x = index % width
            if (x < width / 2) argb(70, 70, 70) else argb(190, 190, 190)
        }
        PhoneQuickPanelBackdrop.grade(halves, width, height)
        val rowContrast = red(halves[width / 2]) - red(halves[0])
        assertTrue("local wallpaper/brightness contrast is preserved (contrast=$rowContrast)", rowContrast in 65..95)
    }

    @Test
    fun averageColorDrivesTheAdaptiveTint() {
        val width = 4
        val height = 4
        val pixels = IntArray(width * height) { argb(226, 48, 42) }
        val tint = PhoneQuickPanelBackdrop.grade(pixels, width, height)
        val expected = PhoneQuickPanelBackdrop.adaptiveTint(floatArrayOf(226f, 48f, 42f))
        assertEquals(expected.topRed, tint.topRed, 0.5f)
        assertEquals(expected.bottomBlue, tint.bottomBlue, 0.5f)
        val graded = pixels[0]
        assertTrue("warm wallpaper leaves a slight warm cast", red(graded) > blue(graded))
    }
}
