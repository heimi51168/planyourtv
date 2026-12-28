package app.orchard.tv.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure geometry of the pad drawer and its fixed compact dock (Honor Pad reference). */
class PhonePadDrawerLayoutTest {
    private fun assertDp(expected: Float, actual: androidx.compose.ui.unit.Dp, label: String) {
        assertEquals(label, expected, actual.value, 0.05f)
    }

    @Test
    fun honor120PortraitUsesSixCompactColumns() {
        val spec = PhoneLayout.padDrawerSpec(686.dp, 1097.dp)!!
        assertEquals(6, spec.columns)
        assertDp(68f, spec.tile, "tile")
        assertDp(106.33f, spec.pitchX, "pitchX")
        assertDp(24f, spec.x0, "x0")
        assertDp(134f, spec.pitchY, "pitchY")
        assertDp(106.33f * 5 + 24f, spec.slotX(5), "last col")
    }

    @Test
    fun honor120LandscapeCentersTheCompactGrid() {
        val spec = PhoneLayout.padDrawerSpec(1097.dp, 686.dp)!!
        assertEquals(6, spec.columns)
        assertDp(68f, spec.tile, "tile")
        assertDp(144f, spec.pitchX, "pitchX cap")
        assertDp(116.5f, spec.x0, "x0 centered")
        assertDp(76f, spec.pitchX - 68.dp, "gap")
    }

    @Test
    fun lenovo116PortraitAndLandscapeKeepCompactPitchAndModerateSides() {
        val portrait = PhoneLayout.padDrawerSpec(800.dp, 1333.dp)!!
        assertEquals(6, portrait.columns)
        assertDp(108f, portrait.pitchX, "portrait pitch cap")
        assertDp(76f, portrait.x0, "portrait side")

        val landscape = PhoneLayout.padDrawerSpec(1333.dp, 800.dp)!!
        assertEquals(6, landscape.columns)
        assertDp(144f, landscape.pitchX, "landscape pitch cap")
        assertDp(234.5f, landscape.x0, "landscape side")
    }

    @Test
    fun narrowPadStillFitsSixColumns() {
        val spec = PhoneLayout.padDrawerSpec(600.dp, 900.dp)!!
        assertEquals(6, spec.columns)
        assertDp(68f, spec.tile, "tile")
        assertDp(92f, spec.pitchX, "pitch fills width minus sides")
        assertDp(24f, spec.x0, "x0")
        assertTrue(spec.pitchX - spec.tile >= 20.dp)
    }

    @Test
    fun phoneWindowsNeverGetPadDrawerGeometry() {
        assertNull(PhoneLayout.padDrawerSpec(360.dp, 804.dp))
        assertNull(PhoneLayout.padDrawerSpec(804.dp, 360.dp))
    }

    @Test
    fun honor120DockHoldsSevenSlotsCenteredInBothOrientations() {
        val portrait = PhoneLayout.padDockSpec(686.dp, 1050.dp, shortSide = 686.dp)!!
        assertEquals(7, portrait.maxSlots)
        assertDp(68f, portrait.tile, "tile")
        assertDp(20f, portrait.gap, "gap")
        assertDp(332f, portrait.contentWidth(4), "default four width")
        assertDp((686f - 332f) / 2f, portrait.groupX0(4), "default four centered")
        assertDp(596f, portrait.contentWidth(7), "full width")
        // Bottom gap 20 + plate padding 8: icon top = 1050 - 68 - 20 - 8 = 954.
        assertDp(1050f - 68f - 20f - 8f, portrait.top, "dock icon top")
        assertDp(954f - 8f, portrait.boxTop, "plate top")
        assertDp(954f + 68f + 8f, portrait.boxBottom, "plate bottom")
        assertDp(84f, portrait.boxHeight, "plate height")
        assertDp(20f, 1050.dp - portrait.boxBottom, "plate bottom gap")
        // Plate grows with the visible count: 4 icons = 4*68 + 3*20 + 2*10 = 352, 5 = 440.
        assertDp(352f, portrait.boxWidth(4), "4-icon plate width")
        assertDp(440f, portrait.boxWidth(5), "5-icon plate width")
        assertDp((686f - 332f) / 2f - 10f, portrait.boxLeft(4), "4-icon plate left")
        assertDp((686f - 420f) / 2f - 10f, portrait.boxLeft(5), "5-icon plate left")
        assertDp(12f, portrait.boxCorner, "plate corner")
        assertEquals(0.20f, PhoneLayout.padDockBoxAlpha, 0.0001f)
        // The drag band covers the whole plate plus 16dp above and below.
        assertTrue(portrait.isOnBand(portrait.boxTop))
        assertTrue(portrait.isOnBand(portrait.boxBottom))
        assertTrue(portrait.isOnBand(portrait.boxTop - 15.dp))
        assertTrue(portrait.isOnBand(portrait.boxBottom + 15.dp))
        assertTrue(!portrait.isOnBand(portrait.boxTop - 17.dp))
        assertTrue(!portrait.isOnBand(portrait.boxBottom + 17.dp))

        val landscape = PhoneLayout.padDockSpec(1097.dp, 650.dp, shortSide = 686.dp)!!
        assertEquals(7, landscape.maxSlots)
        assertDp((1097f - 332f) / 2f, landscape.groupX0(4), "landscape centered")
        assertDp(650f - 68f - 20f - 8f, landscape.top, "landscape dock icon top")
        assertDp(650f - 20f, landscape.boxBottom, "landscape plate bottom")
        assertDp(650f - 104f, landscape.boxTop, "landscape plate top")
        assertDp((1097f - 332f) / 2f - 10f, landscape.boxLeft(4), "landscape plate left")
    }

    @Test
    fun lenovo116DockHoldsEightSlotsWithTheSameCapacityBothWays() {
        val portrait = PhoneLayout.padDockSpec(800.dp, 1297.dp, shortSide = 800.dp)!!
        assertEquals(8, portrait.maxSlots)
        assertDp((800f - 332f) / 2f, portrait.groupX0(4), "portrait default four centered")
        assertEquals(8, PhoneLayout.padDockSpec(1333.dp, 760.dp, shortSide = 800.dp)!!.maxSlots)
        assertEquals(7, PhoneLayout.padDockSpec(686.dp, 1050.dp, shortSide = 686.dp)!!.maxSlots)
    }

    @Test
    fun phoneWindowsNeverGetPadDockGeometry() {
        assertNull(PhoneLayout.padDockSpec(360.dp, 766.dp))
        assertNull(PhoneLayout.padDockSpec(804.dp, 360.dp))
        assertNotNull(PhoneLayout.padDockSpec(686.dp, 1050.dp, shortSide = 686.dp))
    }
}
