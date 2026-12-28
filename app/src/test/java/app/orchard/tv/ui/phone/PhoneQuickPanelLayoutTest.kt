package app.orchard.tv.ui.phone

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure geometry and gesture thresholds of the child-mode quick panel overlay. */
class PhoneQuickPanelLayoutTest {
    private fun assertDp(expected: Float, actual: Dp, label: String) {
        assertEquals(label, expected, actual.value, 0.05f)
    }

    @Test
    fun phone360UsesTheVivoProportionSliders() {
        val spec = phoneQuickPanelSpec(360.dp, 804.dp)
        assertFalse(spec.tablet)
        assertDp(360f, spec.panelWidth, "panel fills phone width")
        assertDp(312f, spec.contentWidth, "content")
        assertDp(56f, spec.sliderWidth, "slider")
        assertDp(132f, PhoneQuickPanelLayout.sliderHeight, "slider height")
        assertDp(112f, PhoneQuickPanelLayout.quickCardHeight, "quick card height")
        val hintWidth = spec.contentWidth - PhoneQuickPanelLayout.cardGap * 2 - spec.sliderWidth * 2
        assertDp(176f, hintWidth, "hint card")
        // Two sliders plus the gaps between them stay inside the right half of a 360dp phone.
        assertDp(124f, spec.sliderWidth * 2 + PhoneQuickPanelLayout.cardGap, "slider group")
    }

    @Test
    fun widerPhoneKeepsTheSlidersAtMaxWidth() {
        val spec = phoneQuickPanelSpec(411.dp, 891.dp)
        assertFalse(spec.tablet)
        assertDp(363f, spec.contentWidth, "content")
        assertDp(56f, spec.sliderWidth, "slider capped at 56dp")
    }

    @Test
    fun narrowPhoneKeepsTheSlidersAtTheMinimumComfortableWidth() {
        val spec = phoneQuickPanelSpec(320.dp, 640.dp)
        assertFalse(spec.tablet)
        assertDp(272f, spec.contentWidth, "content")
        assertDp(56f, spec.sliderWidth, "slider")
        val hintWidth = spec.contentWidth - PhoneQuickPanelLayout.cardGap * 2 - spec.sliderWidth * 2
        assertDp(136f, hintWidth, "hint card")
    }

    @Test
    fun tabletReusesTheSamePhoneContentWidthInBothOrientations() {
        val portrait = phoneQuickPanelSpec(686.dp, 1097.dp)
        assertTrue(portrait.tablet)
        assertDp(360f, portrait.panelWidth, "panel block")
        assertDp(312f, portrait.contentWidth, "content")
        assertDp(56f, portrait.sliderWidth, "slider")

        val landscape = phoneQuickPanelSpec(1097.dp, 686.dp)
        assertTrue(landscape.tablet)
        assertDp(360f, landscape.panelWidth, "panel block")
        assertDp(312f, landscape.contentWidth, "content")
        assertDp(56f, landscape.sliderWidth, "slider")
    }

    @Test
    fun estimatedHeightMatchesTheReferenceContentPlusTopInset() {
        assertEquals(1245f, phoneQuickPanelEstimatedHeightPx(117, 3f), 0.5f)
        assertEquals(376f, phoneQuickPanelEstimatedHeightPx(0, 1f), 0.01f)
    }

    @Test
    fun openNeedsAQuarterOfThePanelOrAnEightyDpFling() {
        assertTrue(phoneQuickPanelOpenOnRelease(250f, 0f, 1000f, 3f))
        assertFalse(phoneQuickPanelOpenOnRelease(249f, 0f, 1000f, 3f))
        assertTrue(phoneQuickPanelOpenOnRelease(50f, 2400f, 1000f, 3f))
        assertFalse(phoneQuickPanelOpenOnRelease(50f, 2399f, 1000f, 3f))
        assertFalse(phoneQuickPanelOpenOnRelease(500f, 3000f, 0f, 3f))
    }

    @Test
    fun closeNeedsFifteenPercentLiftOrAnEightyDpUpwardFling() {
        assertTrue(phoneQuickPanelCloseOnRelease(150f, 0f, 1000f, 3f))
        assertFalse(phoneQuickPanelCloseOnRelease(149f, 0f, 1000f, 3f))
        assertTrue(phoneQuickPanelCloseOnRelease(30f, 2400f, 1000f, 3f))
        assertFalse(phoneQuickPanelCloseOnRelease(30f, 2399f, 1000f, 3f))
    }

    @Test
    fun interruptedTopPullStaysOpenOnlyForDownwardPullsStartedInTheStatusBarBand() {
        val open = phoneTopInterruptedPullShouldOpen(
            downY = 5f,
            topInset = 154,
            dy = 149f,
            dx = 12f,
            touchSlop = 24,
            deviceOwner = true,
            screenInteractive = true,
        )
        assertTrue("EMUI status-bar steal from the top band must keep the panel", open)
        assertTrue(
            "the status-bar lower edge is inclusive",
            phoneTopInterruptedPullShouldOpen(154f, 154, 154f, 0f, 24, true, true),
        )
        assertFalse(
            "pulls starting below the status-bar band keep the normal cancel path",
            phoneTopInterruptedPullShouldOpen(155f, 154, 149f, 12f, 24, true, true),
        )
        assertFalse(
            "a tap or tiny move must not open the panel",
            phoneTopInterruptedPullShouldOpen(5f, 154, 24f, 0f, 24, true, true),
        )
        assertFalse(
            "a sideways gesture must not open the panel",
            phoneTopInterruptedPullShouldOpen(5f, 154, 80f, 120f, 24, true, true),
        )
        assertFalse(
            "without the device owner status-bar policy the native shade may answer",
            phoneTopInterruptedPullShouldOpen(5f, 154, 149f, 12f, 24, false, true),
        )
        assertFalse(
            "a screen-off cancel must close the panel",
            phoneTopInterruptedPullShouldOpen(5f, 154, 149f, 12f, 24, true, false),
        )
        assertFalse(
            "an invalid negative start position is rejected",
            phoneTopInterruptedPullShouldOpen(-1f, 154, 149f, 12f, 24, true, true),
        )
    }
}
