package app.orchard.tv.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneHomeShowTest {
    private val content = HomeShowBox(0f, 100f, 1000f, 2100f)

    @Test
    fun startIsFullScreenAndOpaque() {
        val t = homeShowTransform(0f, content, HomeShowBox(800f, 200f, 900f, 300f))
        assertEquals(1f, t.scale, 0.0001f)
        assertEquals(0f, t.translationX, 0.0001f)
        assertEquals(0f, t.translationY, 0.0001f)
        assertEquals(1f, t.alpha, 0.0001f)
    }

    @Test
    fun endMovesTheFrameCentreOntoTheTileCentreAndFadesOut() {
        val target = HomeShowBox(800f, 200f, 900f, 300f)
        val t = homeShowTransform(1f, content, target)
        // Tile width 100 / content width 1000 = 0.10, the smallest tile scale.
        assertEquals(0.10f, t.scale, 0.0001f)
        // Content centre (500, 1100) -> tile centre (850, 250).
        assertEquals(350f, t.translationX, 0.0001f)
        assertEquals(-850f, t.translationY, 0.0001f)
        assertEquals(0f, t.alpha, 0.0001f)
    }

    @Test
    fun fadeStartsAfterTheShrinkIsUnderWay() {
        val before = homeShowTransform(0.35f, content, null)
        assertEquals(1f, before.alpha, 0.0001f)
        val later = homeShowTransform(0.6f, content, null)
        assertTrue(later.alpha < 1f && later.alpha > 0f)
    }

    @Test
    fun withoutATargetTheFrameShrinksInPlace() {
        val t = homeShowTransform(1f, content, null)
        assertEquals(0.55f, t.scale, 0.0001f)
        assertEquals(0f, t.translationX, 0.0001f)
        assertEquals(0f, t.translationY, 0.0001f)
        assertEquals(0f, t.alpha, 0.0001f)
    }

    @Test
    fun tileScaleIsClampedForTinyAndHugeTargets() {
        val tiny = homeShowTransform(1f, content, HomeShowBox(490f, 1090f, 510f, 1110f))
        assertEquals(0.10f, tiny.scale, 0.0001f)
        val huge = homeShowTransform(1f, content, HomeShowBox(0f, 0f, 800f, 800f))
        assertEquals(0.45f, huge.scale, 0.0001f)
    }

    @Test
    fun progressIsClamped() {
        val below = homeShowTransform(-1f, content, null)
        assertEquals(1f, below.scale, 0.0001f)
        val above = homeShowTransform(2f, content, null)
        assertEquals(0f, above.alpha, 0.0001f)
    }
}
