package app.orchard.tv.ui

import android.content.ComponentName
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.TileArt
import app.orchard.tv.ui.home.PhoneTile
import app.orchard.tv.ui.home.phoneDesktopModel
import app.orchard.tv.ui.home.phoneGridCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Geometry of the clock page's sparse grid and the unified cell -> page mapping. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneHomeGridTest {
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private fun overlapsClock(
        grid: PhoneHomeGrid,
        x: Dp,
        y: Dp,
        clockTop: Dp,
        clockScale: Float,
        clockRight: Boolean,
        windowWidth: Dp,
    ): Boolean {
        val tile = grid.tile
        val margin = PhoneLayout.gridMargin(windowWidth)
        val reserveW = 250.dp * clockScale + 16.dp + 80.dp + 12.dp
        val left = if (clockRight) windowWidth - margin - reserveW else margin
        val right = left + reserveW
        val top = clockTop
        val bottom = clockTop + phoneClockBlockHeight(clockScale) + 8.dp
        val gap = 6.dp
        return x + tile > left - gap && x < right + gap && y + tile > top - gap && y < bottom + gap
    }

    @Test fun phoneGridUsesFourColumnsTimesThreeRowsUnderTheClock() {
        val grid = phoneHomeGrid(360.dp, 800.dp, clockTop = 80.dp, clockScale = 0.9f, clockRight = false)
        assertNotNull(grid)
        grid!!
        assertEquals(4, grid.columns)
        assertEquals(PhoneLayout.PhoneClockRows, grid.rows)
        assertEquals(3, grid.rows)
        assertEquals(12, grid.count)
        assertEquals(grid.count, grid.slots.toSet().size)
        assertEquals(100f, grid.pitchY.value, 0.01f)
        val first = grid.slotTopLeft(0)!!
        assertEquals(grid.x0, first.first)
        assertEquals(grid.gridTop, first.second)
        // The slot centre finds its own slot.
        val t = grid.tile.value
        val centre = grid.slotTopLeft(3)!!
        assertEquals(
            3,
            grid.nearestSlot(centre.first.value + t / 2f, centre.second.value + t / 2f),
        )
        // Far from any slot (over the clock) there is no target.
        assertEquals(null, grid.nearestSlot(20f, 5f))
    }

    @Test fun phone121ClockPageSharesTheAppPageBaselineAndHasThreeRowNeighbours() {
        val grid = phoneHomeGrid(
            windowWidth = 360.dp,
            usableHeight = 758.dp,
            clockTop = 92.dp,
            clockScale = 0.9f,
            clockRight = false,
            contentTop = 96.dp,
        )!!
        assertEquals(4, grid.columns)
        assertEquals(3, grid.rows)
        assertEquals(12, grid.count)
        assertEquals(100f, grid.pitchY.value, 0.01f)
        // Same baseline as the 5-row app page: gridBottom 618, 3-row block 286 -> gridTop 332.
        assertEquals(618f, grid.gridBottom.value, 0.01f)
        assertEquals(332f, grid.gridTop.value, 0.01f)
        for (row in 0 until 3) {
            for (col in 0 until 4) {
                val slot = row * 4 + col
                val (x, y) = grid.slotTopLeft(slot)!!
                assertEquals(32.dp + 80.dp * col, x)
                assertEquals(332.dp + 100.dp * row, y)
                assertEquals(row to col, grid.slotCoord(slot))
            }
        }
        // Top row has no upward neighbour; the third row has no downward neighbour.
        assertEquals(listOf(1, 4), grid.neighbors(0))
        assertEquals(listOf(9, 4), grid.neighbors(8))
        assertEquals(listOf(10, 7), grid.neighbors(11))
        assertTrue(grid.rowEnd(11))
        // Nothing sits over the clock reserve (clock bottom 213.5 + gap).
        assertTrue(grid.slots.all { it.second >= 332.dp })
    }

    @Test fun phoneShortWindowCompressesTheClockPageWithTheSameBaseline() {
        val spec = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 672.dp, contentTop = 94.dp)!!
        val grid = phoneHomeGrid(360.dp, 672.dp, 92.dp, 0.9f, false, contentTop = 94.dp)!!
        // App page pitch compressed to 98; the clock page shares baseline 572 and pitch 98,
        // so its 3-row block is 98*2 + 86 = 282 high -> gridTop 290.
        assertEquals(spec.pitchY.value, grid.pitchY.value, 0.01f)
        assertEquals(spec.gridBottom.value, grid.gridBottom.value, 0.01f)
        assertEquals(572f, grid.gridBottom.value, 0.01f)
        assertEquals(290f, grid.gridTop.value, 0.01f)
        assertEquals(3, grid.rows)
        assertEquals(12, grid.count)
    }

    @Test fun padPortraitHasFourRowsUnderTheClock() {
        val width = 686.dp
        val clockTop = 92.dp
        val scale = 1f
        val grid = phoneHomeGrid(width, 1097.dp, clockTop, scale, clockRight = false)!!
        assertEquals(6, grid.columns)
        assertEquals(PhoneLayout.PadClockRows, grid.rows)
        assertEquals(24, grid.count)
        for ((x, y) in grid.slots) {
            assertFalse(
                "slot at $x,$y overlaps the clock band",
                overlapsClock(grid, x, y, clockTop, scale, false, width),
            )
        }
        val clockBottom = clockTop + phoneClockBlockHeight(scale)
        assertTrue("every slot sits under the clock", grid.slots.all { it.second >= clockBottom })
        assertEquals(4, grid.slots.map { it.second }.distinct().size)
    }

    @Test fun padLandscapeHasFourRowsRightOfClockAndTwoRowsBelow() {
        val width = 1097.dp
        val clockTop = 92.dp
        val scale = 1f
        val grid = phoneHomeGrid(width, 686.dp, clockTop, scale, clockRight = false)!!
        assertEquals(6, grid.columns)
        assertEquals(PhoneLayout.PadPageRows, grid.rows)
        for ((x, y) in grid.slots) {
            assertFalse(overlapsClock(grid, x, y, clockTop, scale, false, width))
        }
        val margin = PhoneLayout.gridMargin(width)
        val reserveRight = margin + 250.dp * scale + 16.dp + 80.dp + 12.dp
        val rightOfClock = grid.slots.filter { it.first > reserveRight }
        assertEquals("four columns right of the clock", 4, rightOfClock.map { it.first }.distinct().size)
        assertEquals("four rows right of the clock", 4, rightOfClock.map { it.second }.distinct().size)
        assertEquals(16, rightOfClock.size)
        val belowClockLeft = grid.slots.filter { it.first < reserveRight }
        assertEquals("two columns below the clock", 2, belowClockLeft.map { it.first }.distinct().size)
        assertEquals("two rows below the clock", 2, belowClockLeft.map { it.second }.distinct().size)
        assertEquals(4, belowClockLeft.size)
    }

    @Test fun clockOnTheRightMirrorsTheReservedBand() {
        val width = 1097.dp
        val left = phoneHomeGrid(width, 686.dp, 92.dp, 1f, clockRight = false)!!
        val right = phoneHomeGrid(width, 686.dp, 92.dp, 1f, clockRight = true)!!
        assertEquals(left.count, right.count)
        val margin = PhoneLayout.gridMargin(width)
        val reserve = 250.dp + 16.dp + 80.dp + 12.dp
        val rightReserveLeft = width - margin - reserve
        for ((x, y) in right.slots) {
            assertFalse(
                "slot at $x,$y overlaps the right clock band",
                overlapsClock(right, x, y, 92.dp, 1f, clockRight = true, windowWidth = width),
            )
        }
        val leftOfClock = right.slots.filter { it.first + right.tile < rightReserveLeft }
        assertEquals(4, leftOfClock.map { it.first }.distinct().size)
        assertEquals(4, leftOfClock.map { it.second }.distinct().size)
        assertEquals(16, leftOfClock.size)
        assertTrue(left.slots.any { it.first > width / 2 })
    }

    @Test fun slotCoordsMatchClockSlotsAndNeighborsNeverCrossTheCutout() {
        val width = 1097.dp
        val clockTop = 92.dp
        val grid = phoneHomeGrid(width, 686.dp, clockTop, 1f, clockRight = false)!!
        assertEquals(grid.count, grid.slotCoords.size)
        assertEquals(grid.count, grid.slotCoords.toSet().size)
        for (slot in 0 until grid.count) {
            val (x, y) = grid.slotTopLeft(slot)!!
            val (row, col) = grid.slotCoord(slot)!!
            assertEquals(grid.x0 + grid.pitchX * col, x)
            assertEquals(grid.gridTop + grid.pitchY * row, y)
            for (neighbor in grid.neighbors(slot)) {
                val (nr, nc) = grid.slotCoord(neighbor)!!
                assertEquals(
                    "neighbor is orthogonal",
                    1,
                    kotlin.math.abs(row - nr) + kotlin.math.abs(col - nc),
                )
                val (nx, ny) = grid.slotTopLeft(neighbor)!!
                assertFalse(
                    "neighbor does not overlap clock band",
                    overlapsClock(grid, nx, ny, clockTop, 1f, false, width),
                )
            }
        }
        // Row-major slot order jumps across the cutout here (row 1 right of the clock to row 2
        // below-left); the explicit coordinates must not make those two slots adjacent.
        val row1Col5 = grid.slotCoords.indexOf(1 to 5)
        val row2Col0 = grid.slotCoords.indexOf(2 to 0)
        assertTrue(row1Col5 >= 0)
        assertTrue(row2Col0 >= 0)
        assertFalse(row2Col0 in grid.neighbors(row1Col5))
        assertFalse(row1Col5 in grid.neighbors(row2Col0))
    }

    @Test
    fun clockPageInsertionWalksLegalSlotsInsteadOfTheCompactedIndex() {
        val grid = phoneHomeGrid(1097.dp, 686.dp, 92.dp, 1f, clockRight = false)!!
        val legal = (0 until grid.count).toSet()
        val target = grid.slotCoords.indexOf(1 to 5)
        val empty = grid.slotCoords.indexOf(2 to 0)
        assertTrue(target >= 0 && empty >= 0)
        val occupied = legal - empty
        val plan = planGridInsert(target, occupied, legal) { grid.neighbors(it) }
        assertNotNull(plan)
        assertEquals("six orthogonal steps around the cutout", 6, plan!!.moves.size)
        for ((from, to) in plan.moves) {
            assertTrue("from legal", from in legal)
            assertTrue("to legal", to in legal)
            assertTrue("from/to adjacent", to in grid.neighbors(from))
        }
        // A full clock page has no gap and refuses the plan.
        assertNull(planGridInsert(target, legal, legal) { grid.neighbors(it) })
    }

    @Test fun unifiedCellsMapClockPageSlotsThenAppPages() {
        val tiles = mapOf("a" to PhoneTile("a", dummy("a")), "b" to PhoneTile("b", dummy("b")), "c" to PhoneTile("c", dummy("c")))
        val cells = mapOf("a" to 1, "b" to 4, "c" to 5) // clock page holds 4 slots
        val model = phoneDesktopModel(homeCount = 4, pageSize = 24, cells = cells, tilesByKey = tiles, dockTiles = emptyList())
        assertEquals(setOf(1), model.homeSlots.keys)
        assertEquals("a", model.homeSlots[1]?.key)
        assertEquals(setOf(4, 5), model.pageCells.keys)
        assertEquals(1, model.appPageCount)
        // Cells 6.. stay on the first app page, 28.. on the second.
        assertEquals(6, phoneGridCell(4, 24, 0, 2))
        assertEquals(28, phoneGridCell(4, 24, 1, 0))

        // Phone 3/5-row geometry: 12 clock slots, 20-cell app pages (cells 12 + page*20 + local).
        val phoneCells = mapOf("a" to 11, "b" to 12, "c" to 31, "d" to 32)
        val phoneModel = phoneDesktopModel(
            homeCount = 12,
            pageSize = 20,
            cells = phoneCells,
            tilesByKey = tiles + ("d" to PhoneTile("d", dummy("d"))),
            dockTiles = emptyList(),
        )
        assertEquals(setOf(11), phoneModel.homeSlots.keys)
        assertEquals(setOf(12, 31, 32), phoneModel.pageCells.keys)
        assertEquals(2, phoneModel.appPageCount)
        assertEquals(12, phoneGridCell(12, 20, 0, 0))
        assertEquals(31, phoneGridCell(12, 20, 0, 19))
        assertEquals(32, phoneGridCell(12, 20, 1, 0))
        // The 20th cell of page 0 (local 19) is the bottom-right slot of row 5.
        val spec = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 758.dp, contentTop = 96.dp)!!
        val (x19, y19) = spec.slotTopLeft(19)
        assertEquals(272f, x19.value, 0.01f)
        assertEquals(532f, y19.value, 0.01f)
        assertEquals(12 + 20 + 19, phoneGridCell(12, 20, 1, 19))
    }

    private fun dummy(key: String) = AppEntry(
        key,
        key,
        ComponentName(key, "$key.Main"),
        leanback = true,
        removable = true,
        art = art,
    )
}
