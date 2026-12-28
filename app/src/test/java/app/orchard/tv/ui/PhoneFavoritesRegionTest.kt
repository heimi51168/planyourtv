package app.orchard.tv.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure geometry of the phone / tablet Home "常用应用" region under the shelf clock and its
 * shelf-aware drop mapping (dock row + favorites slots). Portrait phones / tablets fill the space
 * from under the clock block down to the dock; a landscape tablet fills the right half from the
 * clock's top line plus a second block under the clock in the left half. Rows pack on the phone
 * name strip (30dp under the tile) with a 12dp minimum gap and stretch at most to the Home grid's
 * row pitch. TV and short landscape phone never get one; the grid rows and LayoutStore are
 * untouched.
 */
class PhoneFavoritesRegionTest {
    private fun region(
        isPhone: Boolean = true,
        width: Float,
        usable: Float,
        columns: Int,
        tablet: Boolean = false,
        landscape: Boolean = false,
        shortLandscape: Boolean = false,
        clockTop: Float = 91f,
        clockScale: Float = 0.9f,
    ): PhoneFavoritesRegion? = phoneFavoritesRegion(
        isPhone = isPhone,
        windowWidth = width.dp,
        usableHeight = usable.dp,
        columns = columns,
        tablet = tablet,
        landscape = landscape,
        shortLandscape = shortLandscape,
        clockTop = clockTop.dp,
        clockScale = clockScale,
    )

    private fun assertDp(expected: Float, actual: Float, label: String) {
        assertEquals(label, expected, actual, 0.05f)
    }

    @Test
    fun tvNeverGetsAFavoritesBlock() {
        assertNull(region(isPhone = false, width = 960f, usable = 540f, columns = 4))
    }

    @Test
    fun phone118FillsFourRowsUnderTheClock() {
        val r = region(width = 360f, usable = 766f, columns = 4)!!
        assertDp(32f, r.x0.value, "x0")
        // Clock bottom 212.5 + 16 -> 228.5; dock top 690 (20dp bottom gap) leaves 445.5dp:
        // four rows at the Home pitch, centered vertically in the block.
        assertDp(237.25f, r.y0.value, "y0")
        assertEquals(4, r.cols)
        assertEquals(4, r.rows)
        assertEquals(16, r.count)
        assertEquals(4, r.firstIndex)
        assertDp(56f, r.tile.value, "tile")
        assertDp(80f, r.pitchX.value, "pitchX")
        assertDp(114f, r.pitchY.value, "pitchY capped at Home pitch")
        val first = r.slot(0)!!
        assertDp(32f, first.first.value, "slot0 x")
        assertDp(237.25f, first.second.value, "slot0 y")
        val row1 = r.slot(4)!!
        assertDp(32f, row1.first.value, "slot4 x")
        assertDp(351.25f, row1.second.value, "slot4 y")
        val row2 = r.slot(8)!!
        assertDp(32f, row2.first.value, "slot8 x")
        assertDp(465.25f, row2.second.value, "slot8 y")
        val last = r.slot(15)!!
        assertDp(272f, last.first.value, "slot15 x")
        assertDp(579.25f, last.second.value, "slot15 y")
        assertNull(r.slot(16))
        assertNull(r.slot(-1))
        // The last name strip ends above the dock's 16dp buffer (690 - 16 = 674).
        assertDp(665.25f, r.y0.value + 3f * r.pitchY.value + r.tile.value + 30f, "last row bottom")
    }

    @Test
    fun xiaomiPhoneFillsSixRowsDownToTheDock() {
        val r = region(width = 407f, usable = 904f, columns = 4)!!
        assertDp(32f, r.x0.value, "x0")
        // Clock bottom 212.5 + 16 -> 228.5; dock top 828 (20dp bottom gap) leaves 583.5dp:
        // six rows packed at 99.5 pitch.
        assertDp(228.5f, r.y0.value, "y0")
        assertEquals(4, r.cols)
        assertEquals(6, r.rows)
        assertEquals(24, r.count)
        assertDp(56f, r.tile.value, "tile")
        assertDp(99.5f, r.pitchY.value, "pitchY stretched to fill")
        assertDp(56f + (343f - 224f) / 3f, r.pitchX.value, "pitchX")
        assertDp(328f, r.slot(4)!!.second.value, "row1")
        assertDp(427.5f, r.slot(8)!!.second.value, "row2")
        assertDp(726f, r.slot(20)!!.second.value, "row5")
        assertDp(812f, r.y0.value + 5f * r.pitchY.value + r.tile.value + 30f, "last name strip")
    }

    @Test
    fun tabletPortraitFillsSevenRowsDownToTheDock() {
        val r = region(
            width = 720f, usable = 1152f, columns = 5,
            tablet = true, landscape = false,
            clockTop = 92f, clockScale = 1f,
        )!!
        assertDp(40f, r.x0.value, "x0")
        assertDp(243f, r.y0.value, "y0")
        assertEquals(5, r.cols)
        assertEquals(7, r.rows)
        assertEquals(35, r.count)
        assertEquals(5, r.firstIndex)
        assertDp(68f, r.tile.value, "tile")
        assertDp(116.5f, r.pitchY.value, "pitchY")
        assertDp(143f, r.pitchX.value, "pitchX")
        assertDp(40f + 143f * 4, r.slot(4)!!.first.value, "last col")
        assertDp(592.5f, r.slot(15)!!.second.value, "row3")
        assertDp(942f, r.slot(34)!!.second.value, "row6")
        assertDp(1040f, r.y0.value + 6f * r.pitchY.value + r.tile.value + 30f, "last name strip")
    }

    @Test
    fun tabletLandscapeFillsRightHalfAndLeftBelowClock() {
        val r = region(
            width = 1152f, usable = 720f, columns = 6,
            tablet = true, landscape = true,
            clockTop = 92f, clockScale = 1f,
        )!!
        assertEquals(2, r.blocks.size)
        assertDp(592f, r.x0.value, "x0")
        // Right block: top starts at the clock line (92); four rows at the capped pitch 134.
        assertDp(100f, r.y0.value, "y0")
        assertEquals(6, r.cols)
        assertEquals(4, r.rows)
        assertEquals(24, r.blocks[0].count)
        assertEquals(6, r.firstIndex)
        assertDp(68f, r.tile.value, "tile")
        assertDp(134f, r.pitchY.value, "pitchY")
        assertDp(68f + (520f - 408f) / 5f, r.pitchX.value, "pitchX")
        assertDp(1112f - 68f, r.slot(5)!!.first.value, "last col")
        assertDp(234f, r.slot(6)!!.second.value, "row1")
        assertDp(502f, r.slot(18)!!.second.value, "row3")
        assert(r.x0.value > 576f)

        // Left block below the clock: 40..560dp, three rows from 243 down to 608.
        val left = r.blocks[1]
        assertDp(40f, left.x0.value, "left x0")
        assertDp(243f, left.y0.value, "left y0")
        assertEquals(6, left.cols)
        assertEquals(3, left.rows)
        assertEquals(18, left.count)
        assertEquals(42, r.count)
        assertDp(133.5f, left.pitchY.value, "left pitchY")
        assertDp(40f, r.slot(24)!!.first.value, "slot24 x")
        assertDp(243f, r.slot(24)!!.second.value, "slot24 y")
        assertDp(492f, r.slot(29)!!.first.value, "slot29 x")
        assertDp(510f, r.slot(41)!!.second.value, "slot41 y")
        assertNull(r.slot(42))
        assertDp(608f, left.y0.value + 2f * left.pitchY.value + r.tile.value + 30f, "left last strip")
    }

    @Test
    fun lenovoTabletLandscapeFillsBothHalves() {
        // 116: 1333.3 x 740dp usable, six columns, clock / pill top line at 107dp.
        val r = region(
            width = 1333.3f, usable = 740f, columns = 6,
            tablet = true, landscape = true,
            clockTop = 107f, clockScale = 1f,
        )!!
        assertDp(682.65f, r.x0.value, "x0")
        assertDp(117.5f, r.y0.value, "y0")
        assertEquals(2, r.blocks.size)
        assertEquals(6, r.cols)
        assertEquals(4, r.rows)
        assertEquals(24, r.blocks[0].count)
        assertDp(134f, r.pitchY.value, "pitchY")
        assertDp(1293.3f - 68f, r.slot(5)!!.first.value, "last col ends at right margin")
        // Right block reaches down to just above the dock (y 628).
        assertDp(617.5f, r.y0.value + 3f * r.pitchY.value + r.tile.value + 30f, "right last strip")

        val left = r.blocks[1]
        assertDp(40f, left.x0.value, "left x0")
        assertDp(260f, left.y0.value, "left y0")
        assertEquals(6, left.cols)
        assertEquals(3, left.rows)
        assertEquals(18, left.count)
        assertEquals(42, r.count)
        assertDp(108.53f, left.pitchX.value, "left pitchX")
        assertDp(134f, left.pitchY.value, "left pitchY")
        assertDp(40f, r.slot(24)!!.first.value, "slot24 x")
        assertDp(260f, r.slot(24)!!.second.value, "slot24 y")
        assertDp(582.65f, r.slot(41)!!.first.value, "slot41 x")
        assertDp(528f, r.slot(41)!!.second.value, "slot41 y")
        assertDp(626f, left.y0.value + 2f * left.pitchY.value + r.tile.value + 30f, "left last strip")
    }

    @Test
    fun narrowerTabletLandscapeDropsAColumnAndFitsBothBlocks() {
        val r = region(
            width = 960f, usable = 600f, columns = 6,
            tablet = true, landscape = true,
            clockTop = 92f, clockScale = 1f,
        )!!
        assertDp(496f, r.x0.value, "x0")
        assertDp(107f, r.y0.value, "y0")
        assertEquals(2, r.blocks.size)
        assertEquals(5, r.cols)
        assertEquals(3, r.rows)
        assertEquals(15, r.blocks[0].count)
        assertDp(21f, (r.pitchX - r.tile).value, "gap")
        assertDp(241f, r.slot(5)!!.second.value, "row1")

        val left = r.blocks[1]
        assertDp(40f, left.x0.value, "left x0")
        assertDp(249.5f, left.y0.value, "left y0")
        assertEquals(5, left.cols)
        assertEquals(2, left.rows)
        assertEquals(10, left.count)
        assertEquals(25, r.count)
        assertDp(40f, r.slot(15)!!.first.value, "slot15 x")
        assertDp(249.5f, r.slot(15)!!.second.value, "slot15 y")
        assertDp(396f, r.slot(24)!!.first.value, "slot24 x")
        assertDp(383.5f, r.slot(24)!!.second.value, "slot24 y")
    }

    @Test
    fun narrowPhoneKeepsThreeColumnsAndTwoRowsAfterDockLift() {
        val r = region(width = 320f, usable = 568f, columns = 3, clockTop = 80f, clockScale = 0.9f)!!
        assertDp(32f, r.x0.value, "x0")
        assertDp(252.75f, r.y0.value, "y0")
        assertEquals(3, r.cols)
        assertEquals(2, r.rows)
        assertEquals(6, r.count)
        assertDp(52f, r.tile.value, "tile")
        assertDp(110f, r.pitchY.value, "pitchY capped at Home pitch")
        assertDp(102f, r.pitchX.value, "pitchX")
        assertDp(362.75f, r.slot(3)!!.second.value, "row1")
        assertDp(134f, r.slot(4)!!.first.value, "slot4 x")
    }

    @Test
    fun shortLandscapeAndTinyWindowsShowNothing() {
        assertNull(
            region(
                width = 775f, usable = 411f, columns = 4,
                shortLandscape = true, clockTop = 66f, clockScale = 0.8f,
            ),
        )
        assertNull(region(width = 360f, usable = 300f, columns = 4, clockTop = 80f, clockScale = 0.9f))
    }

    @Test
    fun shelfSlotsAndNearestIndexMapDockAndFavorites() {
        val r = region(width = 360f, usable = 766f, columns = 4)!!
        val dock0 = r.shelfSlot(0)!!
        assertDp(32f, dock0.first.value, "dock0 x")
        assertDp(690f, dock0.second.value, "dock0 y")
        val fav0 = r.shelfSlot(4)!!
        assertDp(32f, fav0.first.value, "fav0 x")
        assertDp(237.25f, fav0.second.value, "fav0 y")
        assertDp(272f, r.shelfSlot(19)!!.first.value, "fav15 x")
        assertDp(579.25f, r.shelfSlot(19)!!.second.value, "fav15 y")
        assertNull(r.shelfSlot(20))
        assertNull(r.shelfSlot(-1))

        assertEquals(0, r.nearestIndex(60f, 718f, 20))
        assertEquals(1, r.nearestIndex(140f, 718f, 20))
        // A fixed action in the dock row is skipped by the child lock desktop's drop mapping.
        assertEquals(0, r.nearestIndex(140f, 718f, 20) { it != 1 })
        assertEquals(4, r.nearestIndex(60f, 275f, 20))
        assertEquals(19, r.nearestIndex(300f, 607f, 20))
        assertEquals(4, r.nearestIndex(60f, 275f, 6))
        // With only 6 apps, favorite slots 2..15 do not exist as drop targets.
        assertEquals(5, r.nearestIndex(220f, 275f, 6))
        assertEquals(-1, r.nearestIndex(60f, 275f, 0))

        assertEquals(1, r.columnOf(5))
        assertEquals(0, r.columnOf(4))
        assertTrue(r.rowEnd(3, last = false))
        assertFalse(r.rowEnd(4, last = false))
        assertTrue(r.rowEnd(5, last = true))
    }

    @Test
    fun landscapeBlocksShareOneSequentialSlotMapping() {
        val r = region(
            width = 1333.3f, usable = 740f, columns = 6,
            tablet = true, landscape = true,
            clockTop = 107f, clockScale = 1f,
        )!!
        // Right block slot 0 centre (682.65 + 34, 123.5 + 34) -> app index 6 + 0.
        assertEquals(6, r.nearestIndex(716.65f, 157.5f, 48))
        // Left block slot 24 centre (40 + 34, 266 + 34) -> app index 6 + 24.
        assertEquals(30, r.nearestIndex(74f, 300f, 48))
        // A point at the first favorite slot maps to it even when only the first two exist.
        assertEquals(6, r.nearestIndex(716.65f, 157.5f, 8))
        assertEquals(0, r.columnOf(24))
        assertTrue(r.rowEnd(29, last = false))
        assertFalse(r.rowEnd(30, last = false))
        assertTrue(r.rowEnd(41, last = true))
    }
}
