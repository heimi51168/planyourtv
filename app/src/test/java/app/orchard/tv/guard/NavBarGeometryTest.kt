package app.orchard.tv.guard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavBarGeometryTest {
    @Test
    fun android10BandAnchorsToTheRealDisplayBottom() {
        // AGM3-W09HN / Android 10: real display 1920, navigation bar 66, app area 1854.
        assertEquals(1854, navBarBandTop(displayHeight = 1920, barHeight = 66))
    }

    @Test
    fun invalidGeometryHasNoBand() {
        assertNull(navBarBandTop(0, 66))
        assertNull(navBarBandTop(1920, 0))
        assertNull(navBarBandTop(1920, 1921))
    }

    @Test
    fun buttonRowHeightMatchesTheVivoBar() {
        // 57 machine: nav bar 147px at 3.5 density = 42dp; 2x density = 84px.
        assertEquals(147, navBarRowHeight(3.5f))
        assertEquals(84, navBarRowHeight(2f))
        assertEquals(0, navBarRowHeight(0f))
    }

    @Test
    fun rowHeightFollowsNativeBarAndNeverExceedsTheBand() {
        // Xiaomi Pad 31: 118px native bar inside a 118px band.
        assertEquals(118, resolveNavBarRowHeight(118, 105, 118))
        // TB350FU: 60dp at 1.5 density = 90px; Honor phone: 44dp at 3x = 132px.
        assertEquals(90, resolveNavBarRowHeight(90, 63, 90))
        assertEquals(132, resolveNavBarRowHeight(132, 126, 132))
        // Missing framework dimen falls back to the 42dp row, still clamped to the band.
        assertEquals(105, resolveNavBarRowHeight(0, 105, 105))
        assertEquals(84, resolveNavBarRowHeight(0, 126, 84))
        // A native height larger than the band is clamped so the cover cannot stick out.
        assertEquals(132, resolveNavBarRowHeight(160, 105, 132))
        assertEquals(0, resolveNavBarRowHeight(0, 0, 132))
    }

    @Test
    fun backingCoversTheFullNativeBarHeight() {
        // 31: 118px native bar inside a 118px band -> full 118px backing.
        assertEquals(118, navBarBackingHeight(118, 118, 2.5f))
        assertEquals(90, navBarBackingHeight(90, 90, 1.5f))
        // Band taller than the row (cutout strip, rotated window): keep the full opaque cover.
        assertEquals(176, navBarBackingHeight(118, 176, 2.5f))
        assertEquals(118, navBarBackingHeight(118, 118, 0f))
        assertEquals(0, navBarBackingHeight(0, 118, 2.5f))
    }

    @Test
    fun phoneCentersThreeSlotsLikeTheVivoLayout() {
        // 360dp phone at density 3 (1080px): centers 100 / 180 / 260dp from the left.
        val slots = navBarSlots(1080, 3f, tablet = false)!!
        assertEquals(3, slots.size)
        assertArrayEquals(intArrayOf(180, 420), slots[0])
        assertArrayEquals(intArrayOf(420, 660), slots[1])
        assertArrayEquals(intArrayOf(660, 900), slots[2])
        // Back center is 100dp from the right edge; its slot edge is 60dp from the right.
        assertEquals(100f, (1080 - 780) / 3f, 0.01f)
        assertEquals(60f, (1080 - slots[2][1]) / 3f, 0.01f)
    }

    @Test
    fun padLandscapeAnchorsBackSlotAtTheFixedRightEdgeDistance() {
        // 1333dp-wide pad landscape at density 1.5 (2000px): 80dp slot = 120px, 60dp = 90px.
        val slots = navBarSlots(2000, 1.5f, tablet = true)!!
        assertArrayEquals(intArrayOf(1550, 1670), slots[0])
        assertArrayEquals(intArrayOf(1670, 1790), slots[1])
        assertArrayEquals(intArrayOf(1790, 1910), slots[2])
        val backCenter = (slots[2][0] + slots[2][1]) / 2f
        assertEquals(100f, (2000 - backCenter) / 1.5f, 0.01f)
        assertEquals(60f, (2000 - slots[2][1]) / 1.5f, 0.01f)
    }

    @Test
    fun padPortraitUsesTheSameFixedRightAnchor() {
        // 686dp-wide pad portrait at density 1.75 (1200px): slot 140px, right margin 105px.
        val slots = navBarSlots(1200, 1.75f, tablet = true)!!
        assertArrayEquals(intArrayOf(675, 815), slots[0])
        assertArrayEquals(intArrayOf(815, 955), slots[1])
        assertArrayEquals(intArrayOf(955, 1095), slots[2])
        val backCenter = (slots[2][0] + slots[2][1]) / 2f
        assertEquals(100f, (1200 - backCenter) / 1.75f, 0.01f)
        assertEquals(60f, (1200 - slots[2][1]) / 1.75f, 0.01f)
    }

    @Test
    fun phoneAndPadShareTheSameHitTargetsOnA360dpWideScreen() {
        // A 360dp phone centered layout equals the pad's fixed bottom-right anchor.
        val phone = navBarSlots(1080, 3f, tablet = false)!!
        val pad = navBarSlots(1080, 3f, tablet = true)!!
        for (index in 0..2) {
            assertArrayEquals(phone[index], pad[index])
        }
    }

    @Test
    fun unusableGeometryHasNoSlots() {
        assertNull(navBarSlots(0, 3f, tablet = false))
        assertNull(navBarSlots(-10, 3f, tablet = false))
        assertNull(navBarSlots(1080, 0f, tablet = false))
        assertNull(navBarSlots(1080, -1f, tablet = false))
        assertNull(navBarSlots(400, 2f, tablet = false))
        assertNull(navBarSlots(500, 2f, tablet = true))
    }
}
