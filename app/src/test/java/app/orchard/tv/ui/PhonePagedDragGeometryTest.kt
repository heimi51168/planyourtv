package app.orchard.tv.ui

import androidx.compose.ui.unit.dp
import app.orchard.tv.ui.home.homeSlotPlaceholders
import app.orchard.tv.ui.home.mergePlaceholderFrame
import app.orchard.tv.ui.home.nearestPageLocal
import app.orchard.tv.ui.home.pageSlotPlaceholders
import app.orchard.tv.ui.home.phoneDockBandHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure geometry behind the paged drag experience: dock band, nearest 5-row slot, white
 * placeholder slots on the 3-row clock page and 5-row app pages, and the white merge frame.
 */
class PhonePagedDragGeometryTest {
    private val spec121 = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 758.dp, contentTop = 96.dp)!!
    private val grid121 = phoneHomeGrid(
        windowWidth = 360.dp,
        usableHeight = 758.dp,
        clockTop = 92.dp,
        clockScale = 0.9f,
        clockRight = false,
        contentTop = 96.dp,
    )!!

    @Test fun phoneDockBandCentersOnTheNewDockTopAndLeavesAGapUnderTheGrid() {
        // 121: dock icon top 682, tile 56 -> band [666, 754]; grid bottom 618.
        assertTrue(phoneDockBandHit(682.dp, spec121.dockTop, spec121.tile))
        assertTrue(phoneDockBandHit(666.dp, spec121.dockTop, spec121.tile))
        assertTrue(phoneDockBandHit(754.dp, spec121.dockTop, spec121.tile))
        assertFalse(phoneDockBandHit(665.dp, spec121.dockTop, spec121.tile))
        assertFalse(phoneDockBandHit(755.dp, spec121.dockTop, spec121.tile))
        // The 48dp gap between the 5-row grid bottom (618) and band top (666) never reads as dock.
        assertFalse(phoneDockBandHit(618.dp, spec121.dockTop, spec121.tile))
        assertFalse(phoneDockBandHit(640.dp, spec121.dockTop, spec121.tile))
    }

    @Test fun nearestPageSlotFindsEveryCenterOfTheFiveRowPage() {
        val t = spec121.tile.value
        for (local in 0 until 20) {
            val (x, y) = spec121.slotTopLeft(local)
            val hit = nearestPageLocal(spec121, x.value + t / 2f, y.value + t / 2f)
            assertEquals("slot $local centre", local, hit)
        }
        // A finger on the last row's name strip still targets the row-5 slot.
        val (lx, ly) = spec121.slotTopLeft(19)
        assertEquals(19, nearestPageLocal(spec121, lx.value + t / 2f, ly.value + t + 12f))
        // Far below the grid (toward the dock band) is not an app-page slot.
        assertEquals(null, nearestPageLocal(spec121, lx.value + t / 2f, 654f))
        // Far above the app grid (over the clock) is not an app-page slot.
        assertEquals(null, nearestPageLocal(spec121, 40f, 80f))
    }

    @Test fun emptyPageShowsTwentyWhitePlaceholdersInsideTheFiveRowGrid() {
        val pageStart = 12
        val placeholders = pageSlotPlaceholders(
            spec = spec121,
            pageStart = pageStart,
            pageCells = emptyMap(),
            draggingKey = "dragged",
            moves = emptyMap(),
            targetLocal = null,
        )
        assertEquals(20, placeholders.size)
        assertEquals((0 until 20).toList(), placeholders.map { it.slot })
        for (ph in placeholders) {
            val (x, y) = spec121.slotTopLeft(ph.slot)
            assertEquals(x, ph.x)
            assertEquals(y, ph.y)
            assertEquals(56.dp, ph.size)
            assertFalse("no dropped target yet", ph.target)
        }
        // Row 5's placeholder name strip ends exactly on the shared grid baseline 618.
        val last = placeholders.single { it.slot == 19 }
        assertEquals(272f, last.x.value, 0.01f)
        assertEquals(532f, last.y.value, 0.01f)
        assertEquals(618f, (last.y + last.size + PhoneLayout.pageNameRoom).value, 0.01f)
        assertTrue("placeholders stay above the dock band", placeholders.all { (it.y + it.size).value < 666f })
    }

    @Test fun movePlanOpensTheSourceAndTargetPlaceholdersAndHidesMovedSlots() {
        val pageStart = 12
        // a is dragged from local 5 (cell 17); b at local 6 (cell 18) gives way to local 7 (cell 19).
        val cells = mapOf(17 to "a", 18 to "b", 32 to "other-page")
        val moves = mapOf(18 to 19)
        val placeholders = pageSlotPlaceholders(
            spec = spec121,
            pageStart = pageStart,
            pageCells = cells,
            draggingKey = "a",
            moves = moves,
            targetLocal = 6,
        )
        // b now occupies local 7 so it has no placeholder; a's old cell 5 and target cell 6 both open.
        assertEquals(19, placeholders.size)
        assertFalse(placeholders.any { it.slot == 7 })
        val source = placeholders.single { it.slot == 5 }
        val target = placeholders.single { it.slot == 6 }
        assertFalse("source hole is not the drop target", source.target)
        assertTrue("target slot is highlighted", target.target)
        val sourcePos = spec121.slotTopLeft(5)
        val targetPos = spec121.slotTopLeft(6)
        assertEquals(sourcePos.first, source.x)
        assertEquals(sourcePos.second, source.y)
        assertEquals(targetPos.first, target.x)
        assertEquals(targetPos.second, target.y)
        // Exactly one placeholder is marked as the target.
        assertEquals(1, placeholders.count { it.target })
        // The other page's cell never consumes a placeholder slot on this page.
        assertTrue(placeholders.all { it.slot in 0 until 20 })
    }

    @Test fun clockPagePlaceholdersFollowTheThreeRowsAndAvoidMovedSlots() {
        assertEquals(12, grid121.count)
        val occupied = mapOf(0 to "dragged", 4 to "b")
        val moves = mapOf(4 to 5)
        val placeholders = homeSlotPlaceholders(
            grid = grid121,
            occupiedSlots = occupied,
            draggingKey = "dragged",
            moves = moves,
            targetSlot = 4,
        )
        // static: b moved to slot 5; all other 11 slots open, including source 0 and target 4.
        assertEquals(11, placeholders.size)
        assertFalse(placeholders.any { it.slot == 5 })
        val target = placeholders.single { it.slot == 4 }
        assertTrue(target.target)
        assertEquals(1, placeholders.count { it.target })
        val (tx, ty) = grid121.slotTopLeft(4)!!
        assertEquals(tx, target.x)
        assertEquals(ty, target.y)
        assertEquals(56.dp, target.size)
        // Slot 4 is on the second of three rows (y=432); the bottom row slot 8 ends on baseline 618.
        assertEquals(432f, target.y.value, 0.01f)
        val bottom = placeholders.single { it.slot == 8 }
        assertEquals(532f, bottom.y.value, 0.01f)
        assertEquals(618f, (bottom.y + bottom.size + PhoneLayout.pageNameRoom).value, 0.01f)
        // No placeholder uses a slot outside the 3x4 clock grid.
        assertTrue(placeholders.all { it.slot in 0 until 12 })
        assertEquals(placeholders.size, placeholders.map { it.slot }.toSet().size)
    }

    @Test fun draggingFromTheClockPageToAnEmptyTargetOpensAllTwelveSlots() {
        val placeholders = homeSlotPlaceholders(
            grid = grid121,
            occupiedSlots = mapOf(0 to "dragged"),
            draggingKey = "dragged",
            moves = emptyMap(),
            targetSlot = 2,
        )
        assertEquals(12, placeholders.size)
        assertEquals(listOf(2), placeholders.filter { it.target }.map { it.slot })
        val marker = placeholders.single { it.target }
        val (x, y) = grid121.slotTopLeft(2)!!
        assertEquals(x, marker.x)
        assertEquals(y, marker.y)
    }

    @Test fun mergeAndTargetWhiteFramesStayCenteredOnTheTile() {
        val frame = mergePlaceholderFrame(x = 192.dp, y = 332.dp, size = 56.dp)
        // Merge frame is the 1.12x scaled white veil + 3dp border around the target icon.
        assertEquals(62.72f, frame.size.value, 0.01f)
        assertEquals(3.36f, (192f - frame.x.value), 0.01f)
        assertEquals(3.36f, (332f - frame.y.value), 0.01f)
        assertEquals(220f, frame.x.value + frame.size.value / 2f, 0.05f)
        assertEquals(360f, frame.y.value + frame.size.value / 2f, 0.05f)
        // The white placeholder at the target uses the exact tile rect (target=true).
        val target = pageSlotPlaceholders(
            spec = spec121,
            pageStart = 12,
            pageCells = mapOf(17 to "dragged"),
            draggingKey = "dragged",
            moves = emptyMap(),
            targetLocal = 6,
        ).single { it.target }
        val (x, y) = spec121.slotTopLeft(6)
        assertEquals(x, target.x)
        assertEquals(y, target.y)
        assertEquals(56.dp, target.size)
        assertNotNull(target)
    }
}
