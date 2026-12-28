package app.orchard.tv.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure planning tests: legal-slot BFS plans never cross a cutout or touch an occupied destination. */
class PhoneGridInsertPlanTest {
    @Test
    fun pageSlotNeighborsAreRightLeftDownUpWithinBounds() {
        assertEquals(emptyList<Int>(), pageSlotNeighbors(-1, 4, 4))
        assertEquals(emptyList<Int>(), pageSlotNeighbors(16, 4, 4))
        assertEquals(listOf(1, 4), pageSlotNeighbors(0, 4, 4))
        assertEquals(listOf(2, 0, 5), pageSlotNeighbors(1, 4, 4))
        assertEquals(listOf(6, 4, 9, 1), pageSlotNeighbors(5, 4, 4))
    }

    @Test
    fun anEmptyTargetNeedsNoMoves() {
        val plan = planGridInsert(
            targetCell = 5,
            occupiedCells = emptySet(),
            legalCells = (0 until 16).toSet(),
            neighbors = { pageSlotNeighbors(it, 4, 4) },
        )
        assertNotNull(plan)
        assertTrue(plan!!.moves.isEmpty())
    }

    @Test
    fun anOccupiedTargetShiftsTheShortestChainIntoTheNearestGap() {
        // 4x4 grid; cells 0..5 occupied, 6..15 free. Insert at 0: its right and down neighbours
        // are occupied, so the nearest gap is (2,0)=8: 0 gives way to 4, and 4 to 8.
        val plan = planGridInsert(
            targetCell = 0,
            occupiedCells = setOf(0, 1, 2, 3, 4, 5),
            legalCells = (0 until 16).toSet(),
            neighbors = { pageSlotNeighbors(it, 4, 4) },
        )
        assertNotNull(plan)
        assertEquals(mapOf(0 to 4, 4 to 8), plan!!.moves)

        // Only one gap at the end of a row chain: the whole chain shifts one cell to the right.
        val rowPlan = planGridInsert(
            targetCell = 0,
            occupiedCells = setOf(0, 1, 2),
            legalCells = (0 until 4).toSet(),
            neighbors = { pageSlotNeighbors(it, 4, 1) },
        )
        assertNotNull(rowPlan)
        assertEquals(mapOf(0 to 1, 1 to 2, 2 to 3), rowPlan!!.moves)
    }

    @Test
    fun aFullPageHasNoPlanAndAnIllegalTargetHasNoPlan() {
        assertNull(
            planGridInsert(
                targetCell = 0,
                occupiedCells = (0 until 4).toSet(),
                legalCells = (0 until 4).toSet(),
                neighbors = { pageSlotNeighbors(it, 4, 1) },
            ),
        )
        assertNull(
            planGridInsert(
                targetCell = 4,
                occupiedCells = emptySet(),
                legalCells = (0 until 4).toSet(),
                neighbors = { pageSlotNeighbors(it, 4, 1) },
            ),
        )
    }

    @Test
    fun fourByFivePageHasNoNeighboursPastTheBottomOrSideEdges() {
        // Phone app pages are 4 columns x 5 rows (pageSize 20).
        assertEquals(emptyList<Int>(), pageSlotNeighbors(-1, 4, 5))
        assertEquals(emptyList<Int>(), pageSlotNeighbors(20, 4, 5))
        assertEquals(listOf(1, 4), pageSlotNeighbors(0, 4, 5))
        assertEquals(listOf(2, 7), pageSlotNeighbors(3, 4, 5))
        assertEquals(listOf(17, 12), pageSlotNeighbors(16, 4, 5)) // bottom-left: no down
        assertEquals(listOf(18, 15), pageSlotNeighbors(19, 4, 5)) // bottom-right: no right/down
        assertEquals(listOf(19, 17, 14), pageSlotNeighbors(18, 4, 5))
    }

    @Test
    fun fourByFiveInsertionChainStaysInsideTheBottomRows() {
        val legal = (0 until 20).toSet()
        // Rows 4 and 5 full, rows above free: inserting on bottom-left opens the gap upward.
        val occupied = setOf(16, 17, 18, 19, 12, 13, 14, 15)
        val plan = planGridInsert(16, occupied, legal) { pageSlotNeighbors(it, 4, 5) }
        assertNotNull(plan)
        assertEquals(mapOf(16 to 12, 12 to 8), plan!!.moves)
        for ((from, to) in plan.moves) {
            assertTrue(to in pageSlotNeighbors(from, 4, 5))
            assertTrue(from in occupied)
        }
        // A full 4x5 page has no gap: return null so the UI falls back to replace semantics.
        assertNull(planGridInsert(16, legal, legal) { pageSlotNeighbors(it, 4, 5) })
        // An empty target on the 5th row needs no moves.
        val emptyPlan = planGridInsert(17, emptySet(), legal) { pageSlotNeighbors(it, 4, 5) }
        assertNotNull(emptyPlan)
        assertTrue(emptyPlan!!.moves.isEmpty())
    }

    @Test
    fun clockPageThreeByFourUsesTheSparseGridNeighbours() {
        val grid = phoneHomeGrid(
            windowWidth = 360.dp,
            usableHeight = 758.dp,
            clockTop = 92.dp,
            clockScale = 0.9f,
            clockRight = false,
            contentTop = 96.dp,
        )!!
        val legal = (0 until grid.count).toSet()
        assertEquals(12, legal.size)
        // 3 rows: the top row has no up neighbour, the bottom row has no down neighbour.
        assertEquals(listOf(1, 4), grid.neighbors(0))
        assertEquals(listOf(9, 4), grid.neighbors(8))
        // Occupied 0,1,2: inserting at 0 gives way downward to slot 4 (the first free neighbour).
        val plan = planGridInsert(0, setOf(0, 1, 2), legal) { grid.neighbors(it) }
        assertNotNull(plan)
        assertEquals(mapOf(0 to 4), plan!!.moves)
        // A full 3x4 clock page refuses insertion (replace semantics).
        assertNull(planGridInsert(0, legal, legal) { grid.neighbors(it) })
        // Chain to a bottom-right gap walks only legal orthogonal neighbours.
        val almostFull = legal - 11
        val chain = planGridInsert(0, almostFull, legal) { grid.neighbors(it) }
        assertNotNull(chain)
        assertTrue(11 in chain!!.moves.values)
        for ((from, to) in chain.moves) {
            assertTrue(from in legal && to in legal)
            assertTrue("$to not neighbour of $from", to in grid.neighbors(from))
        }
    }

    @Test
    fun planIsDeterministicAndMovesOnlyAlongLegalNeighbors() {
        val legal = (0 until 20).toSet()
        val occupied = setOf(0, 1, 2, 3, 4, 5, 6, 7, 32)
        val first = planGridInsert(
            targetCell = 2,
            occupiedCells = occupied,
            legalCells = legal,
            neighbors = { pageSlotNeighbors(it, 4, 5) },
        )
        val second = planGridInsert(
            targetCell = 2,
            occupiedCells = occupied,
            legalCells = legal,
            neighbors = { pageSlotNeighbors(it, 4, 5) },
        )
        assertNotNull(first)
        assertEquals(first, second)
        for ((from, to) in first!!.moves) {
            assertTrue("from legal", from in legal)
            assertTrue("to legal", to in legal)
            assertTrue("adjacent", to in pageSlotNeighbors(from, 4, 5))
        }
    }
}
