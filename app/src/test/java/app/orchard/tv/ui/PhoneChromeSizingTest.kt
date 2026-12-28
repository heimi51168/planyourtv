package app.orchard.tv.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.orchard.tv.ui.theme.phoneClockTimeStyle
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure sizing rules for the enlarged phone / tablet status pill, the shelf clock's seat under
 * it, the lock desktop info band that follows the clock, and the Control Center panel. TV keeps
 * its own literals and never reads these helpers.
 */
class PhoneChromeSizingTest {
    private fun assertDp(expected: Float, actual: Float, label: String) {
        assertEquals(label, expected, actual, 0.02f)
    }

    @Test
    fun phoneAndTabletPillMetricsMatchThePlan() {
        val phone = phonePillSpec(tablet = false)
        assertDp(48f, phone.height.value, "phone pill height")
        assertDp(18f, phone.horizontalPadding.value, "phone pill padding")
        assertDp(11f, phone.spacing.value, "phone pill spacing")
        assertDp(24f, phone.gearSize.value, "phone gear")
        assertDp(8f, phone.trailingSpacing.value, "phone trailing spacing")
        assertDp(18f, phone.dividerHeight.value, "phone divider")
        assertDp(20f, phone.badgeGlyphSize.value, "phone badge glyph")
        assertDp(40f, phone.ringSize.value, "phone ring")
        assertDp(3.2f, phone.ringStroke.value, "phone ring stroke")
        assertDp(12.5f, phone.ringFontSizeSp, "phone ring font")

        val tablet = phonePillSpec(tablet = true)
        assertDp(50f, tablet.height.value, "tablet pill height")
        assertDp(20f, tablet.horizontalPadding.value, "tablet pill padding")
        assertDp(12f, tablet.spacing.value, "tablet pill spacing")
        assertDp(26f, tablet.gearSize.value, "tablet gear")
        assertDp(9f, tablet.trailingSpacing.value, "tablet trailing spacing")
        assertDp(20f, tablet.dividerHeight.value, "tablet divider")
        assertDp(22f, tablet.badgeGlyphSize.value, "tablet badge glyph")
        assertDp(44f, tablet.ringSize.value, "tablet ring")
        assertDp(3.4f, tablet.ringStroke.value, "tablet ring stroke")
        assertDp(13f, tablet.ringFontSizeSp, "tablet ring font")
    }

    @Test
    fun phoneLargeClockDigitsMatchTheDesignWithoutChangingLayoutStyle() {
        val pad = phoneClockTimeStyle(1f)
        assertDp(93.6f, pad.fontSize.value, "pad clock size (104sp x 0.9)")
        assertEquals(FontWeight(560), pad.fontWeight)
        assertEquals(Color.White, pad.color)
        assertDp(84.24f, phoneClockTimeStyle(0.9f).fontSize.value, "phone portrait clock size")
        assertDp(74.88f, phoneClockTimeStyle(0.8f).fontSize.value, "short landscape clock size")
        // The layout / face-anchor style (shelfClockTimeStyle) stays at 104sp x scale on purpose.
    }

    @Test
    fun clockBlockHeightScalesWithTheClock() {
        assertDp(135f, phoneClockBlockHeight(1f).value, "tablet / TV scale")
        assertDp(121.5f, phoneClockBlockHeight(0.9f).value, "phone portrait")
        assertDp(108f, phoneClockBlockHeight(0.8f).value, "short landscape")
    }

    @Test
    fun clockClearsTheLargerPillOnTheMeasuredPhones() {
        // 121: safeTop 28dp -> pillTop max(34, 28+8)=36; 48dp pill -> clock top 36+48+8 = 92.
        assertDp(36f, phoneTopChromeOffset(34.dp, 28.dp, 8.dp).value, "121 pill top")
        assertDp(92f, phoneShelfClockTop(80.dp, 36.dp, 48.dp).value, "121 clock top")
        // 118: safeTop 35dp -> pillTop 43; 43 + 48 + 8 = 99. 114 same rule.
        assertDp(43f, phoneTopChromeOffset(34.dp, 35.dp, 8.dp).value, "118 pill top")
        assertDp(99f, phoneShelfClockTop(80.dp, 43.dp, 48.dp).value, "118 clock top")
        // Tablet keeps its own base 34 / gap 10 and 50dp pill -> 92.
        assertDp(34f, phoneTopChromeOffset(34.dp, 24.dp, 10.dp).value, "tablet pill top")
        assertDp(92f, phoneShelfClockTop(80.dp, 34.dp, 50.dp).value, "tablet clock top")
        // A small safe inset keeps the enlarged base 34dp; a tall cutout pushes below it.
        assertDp(34f, phoneTopChromeOffset(34.dp, 20.dp, 8.dp).value, "base kept")
        assertDp(54.5f, phoneTopChromeOffset(34.dp, 46.5.dp, 8.dp).value, "cutout cleared")
    }

    @Test
    fun infoBandFollowsTheClockByTheSameDelta() {
        assertDp(243f, phoneLockInfoTop(232.dp, 80.dp, 91.dp).value, "phone info top")
        assertDp(244f, phoneLockInfoTop(232.dp, 80.dp, 92.dp).value, "tablet info top")
        assertDp(232f, phoneLockInfoTop(232.dp, 80.dp, 80.dp).value, "unchanged clock")
        // The gap under the clock is the one it always had (232 - 201.5 = 30.5 on a phone).
        assertDp(30.5f, 243f - (91f + phoneClockBlockHeight(0.9f).value), "phone gap preserved")
    }

    @Test
    fun phonePanelFillsTheWindowWithSymmetricEdges() {
        assertDp(340f, phonePanelWidth(360.dp, 804.dp, tablet = false).value, "360dp phone")
        assertDp(386f, phonePanelWidth(406.dp, 904.dp, tablet = false).value, "406dp phone")
        assertDp(300f, phonePanelWidth(320.dp, 568.dp, tablet = false).value, "320dp phone")
    }

    @Test
    fun tabletPanelIsHalfThePortraitWidthInBothOrientations() {
        assertDp(360f, phonePanelWidth(720.dp, 1152.dp, tablet = true).value, "tablet portrait")
        assertDp(360f, phonePanelWidth(1152.dp, 720.dp, tablet = true).value, "tablet landscape")
        assertDp(450f, phonePanelWidth(900.dp, 1440.dp, tablet = true).value, "wide tablet")
        assertDp(300f, phonePanelWidth(600.dp, 960.dp, tablet = true).value, "small tablet")
    }

    @Test
    fun tabletPanelKeepsTheFourToThreeRatio() {
        // 360 wide -> 480 high, in both orientations (same top / bottom inset).
        assertDp(480f, phonePanelHeight(720.dp, 1152.dp, 34.dp, 0.dp).value, "portrait")
        assertDp(480f, phonePanelHeight(1152.dp, 720.dp, 34.dp, 0.dp).value, "landscape")
        assertDp(600f, phonePanelHeight(900.dp, 1440.dp, 34.dp, 0.dp).value, "wide tablet")
        // Portrait and landscape agree on the same short side.
        assertDp(
            phonePanelHeight(720.dp, 1152.dp, 34.dp, 0.dp).value,
            phonePanelHeight(1152.dp, 720.dp, 34.dp, 0.dp).value,
            "same size when rotated",
        )
    }

    @Test
    fun contentMaxHeightFitsThePanel() {
        // Tablet: fixed 480dp panel less its 18dp inner padding on both sides.
        assertDp(444f, phonePanelContentMaxHeight(1152.dp, 34.dp, 0.dp, PhonePanelInnerPadding, 480.dp).value, "tablet content")
        // Phone: wrap-content panel fits the window above the bottom nav bar.
        assertDp(667f, phonePanelContentMaxHeight(804.dp, 39.dp, 38.dp, PhonePanelInnerPadding, null).value, "phone content")
        // Tiny windows keep the 240dp floor.
        assertDp(240f, phonePanelContentMaxHeight(300.dp, 39.dp, 48.dp, PhonePanelInnerPadding, null).value, "floor")
    }

    @Test
    fun quickTilesFillFiveColumnsAndCapAt60dp() {
        assertDp(60f, phoneQuickTileWidth(304.dp).value, "360dp phone panel content")
        assertDp(60f, phoneQuickTileWidth(350.7f.dp).value, "406dp phone panel content")
        assertDp(52.8f, phoneQuickTileWidth(264.dp).value, "320dp phone panel content")
    }
}
