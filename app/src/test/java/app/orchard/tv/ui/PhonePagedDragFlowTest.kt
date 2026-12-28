package app.orchard.tv.ui

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.Arrangement
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.apps.Folder
import app.orchard.tv.apps.LayoutStore
import app.orchard.tv.apps.TileArt
import app.orchard.tv.ui.home.PhoneDesktopModel
import app.orchard.tv.ui.home.PhoneTile
import app.orchard.tv.ui.home.phoneDesktopModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * PHONE-SEAM: end-to-end pure/store tests behind the paged desktop's drag operations that must
 * stay untouched by the 负一屏 <-> 时钟页 boundary swipe change: moving an icon inside a page,
 * moving across pages and between the clock page and app pages, folding apps into folders and
 * dragging folder children out, and the fixed dock's insert / replace / reorder / remove rules.
 * Every case also checks the sparse desktop model (clock slots, app pages, page count) stays in
 * sync with the store and that no tile is lost or duplicated.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhonePagedDragFlowTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private val homeCount = 12
    private val pageSize = 20
    private val dockKeys = listOf("d1", "d2", "d3", "d4")
    private val homeKeys = (0 until homeCount).map { "h$it" }
    private val page0Keys = (0 until pageSize).map { "p$it" }
    private val page1Keys = (0 until 10).map { "q$it" }
    private val gridKeys = homeKeys + page0Keys + page1Keys
    private val allKeys = dockKeys + gridKeys
    private val apps = allKeys.map(::app)

    private fun app(key: String): AppEntry = AppEntry(
        key,
        key,
        ComponentName(key, "$key.Main"),
        leanback = true,
        removable = true,
        art = art,
    )

    private fun folderTile(folder: Folder, @Suppress("UNUSED_PARAMETER") inside: List<AppEntry>): AppEntry =
        app(folder.key).copy(label = folder.name, folder = folder)

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("layout", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun newStore(): LayoutStore {
        val s = LayoutStore(
            context,
            dissolveLoneFolder = true,
            defaultOrder = allKeys,
            dockEnabled = true,
        )
        s.setGridGeometry(homeCount, pageSize)
        s.arrange(apps, ::folderTile)
        return s
    }

    private fun LayoutStore.snapshot(): Arrangement = arrange(apps, ::folderTile)

    private fun modelOf(a: Arrangement): PhoneDesktopModel {
        val tiles = HashMap<String, PhoneTile>()
        for (entry in a.home) {
            val folderId = if (entry.key.startsWith(FOLDER_KEY_PREFIX)) {
                entry.key.removePrefix(FOLDER_KEY_PREFIX)
            } else {
                null
            }
            val children = if (folderId != null) {
                a.folders[folderId].orEmpty().map { child -> PhoneTile(child.key, child) }
            } else {
                emptyList()
            }
            tiles[entry.key] = PhoneTile(
                key = entry.key,
                app = entry,
                folderId = folderId,
                children = children,
            )
        }
        val dockTiles = a.dockKeys.mapNotNull { tiles[it] }
        return phoneDesktopModel(homeCount, pageSize, a.cells, tiles, dockTiles)
    }

    /** Every installed key sits exactly once, cells are unique and the model mirrors the store. */
    private fun assertConsistent(a: Arrangement) {
        val placed = buildList {
            addAll(a.dockKeys)
            addAll(a.cells.keys.filter { !it.startsWith(FOLDER_KEY_PREFIX) })
            a.folders.values.forEach { entries -> addAll(entries.map { it.key }) }
        }
        assertEquals("no duplicate placement", placed.size, placed.toSet().size)
        assertEquals("all apps placed", allKeys.toSet(), placed.toSet())
        assertEquals(
            "every folder tile sits on the grid",
            a.folders.keys.map { FOLDER_KEY_PREFIX + it }.toSet(),
            a.cells.keys.filter { it.startsWith(FOLDER_KEY_PREFIX) }.toSet(),
        )
        assertEquals("cells unique", a.cells.size, a.cells.values.toSet().size)
        assertTrue("dock keys hold no cell", a.dockKeys.none { it in a.cells })
        assertEquals("home tiles = dock + cells", a.home.map { it.key }.toSet(), (a.dockKeys + a.cells.keys).toSet())

        val model = modelOf(a)
        assertEquals(a.dockKeys, model.dock.map { it.key })
        val homeCells = a.cells.filterValues { it < homeCount }
        val pageCells = a.cells.filterValues { it >= homeCount }
        assertEquals(
            homeCells.entries.associate { it.value to it.key },
            model.homeSlots.mapValues { it.value.key },
        )
        assertEquals(
            pageCells.entries.associate { it.value to it.key },
            model.pageCells.mapValues { it.value.key },
        )
        assertEquals(homeCells.size, model.homeSlots.size)
        assertEquals(pageCells.size, model.pageCells.size)
        val expectedPages = if (pageCells.isEmpty()) {
            0
        } else {
            (pageCells.values.max() - homeCount) / pageSize + 1
        }
        assertEquals("app page count mirrors the furthest cell", expectedPages, model.appPageCount)
    }

    private fun assertCells(a: Arrangement, vararg expected: Pair<String, Int>) {
        for ((key, cell) in expected) assertEquals("cell of $key", cell, a.cells[key])
    }

    // ---------------------------------------------------------------------------------------
    // Baseline mapping
    // ---------------------------------------------------------------------------------------

    @Test
    fun initialPagedLayoutMapsDockClockPageAndTwoAppPages() {
        val a = newStore().snapshot()
        assertConsistent(a)
        assertEquals(dockKeys, a.dockKeys)
        assertCells(
            a,
            "h0" to 0,
            "h11" to 11,
            "p0" to 12,
            "p19" to 31,
            "q0" to 32,
            "q9" to 41,
        )
        val model = modelOf(a)
        assertEquals(12, model.homeSlots.size)
        assertEquals(30, model.pageCells.size)
        assertEquals(2, model.appPageCount)
        assertEquals("p0", model.pageCells[12]?.key)
        assertEquals("p19", model.pageCells[31]?.key)
        assertEquals("q0", model.pageCells[32]?.key)
    }

    // ---------------------------------------------------------------------------------------
    // App icon movement (within page, across pages, clock page <-> app page)
    // ---------------------------------------------------------------------------------------

    @Test
    fun moveWithinAppPageUsesGapPlanAndShiftsOccupant() {
        val store = newStore()
        // Open one gap on app page 0 by moving p19 to a free cell on page 1 (42).
        assertTrue(store.dropOnCell("p19", 42))
        var a = store.snapshot()
        assertConsistent(a)
        assertCells(a, "p19" to 42)
        assertFalse("old page-0 cell freed", a.cells.containsValue(31))

        // Move p5 (cell 17) onto p6 (cell 18) with the page's legal 4x5 plan.
        val occupied = (12 until 32).filter { it != 17 && it in a.cells.values }.toSet()
        val plan = planGridInsert(
            targetCell = 18,
            occupiedCells = occupied,
            legalCells = (12 until 32).toSet(),
            neighbors = { cell -> pageSlotNeighbors(cell - 12, 4, 5).map { it + 12 } },
        )
        assertNotNull("an insertion plan exists while page 0 has a gap", plan)
        assertTrue("the occupied target shifts an occupant", plan!!.moves.isNotEmpty())
        val movedOccupants = plan.moves.mapKeys { entry ->
            a.cells.entries.first { it.value == entry.key }.key
        }
        for ((from, to) in plan.moves) {
            assertTrue("chain stays on page 0", from in 12 until 32 && to in 12 until 32)
        }
        assertTrue(store.dropOnCell("p5", 18, plan.moves))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(18, a.cells["p5"])
        for ((key, cell) in movedOccupants) assertEquals("shifted $key", cell, a.cells[key])
        // p19 stayed on page 1 and page 0 kept its 20 apps minus one gap plus the moved one.
        assertCells(a, "p19" to 42)
        val model = modelOf(a)
        assertEquals(2, model.appPageCount)
        assertEquals("p5", model.pageCells[18]?.key)
    }

    @Test
    fun moveAppAcrossAppPagesAndBackKeepsCellsAndPageModel() {
        val store = newStore()
        // App page 0 -> app page 1 (free cell 42).
        assertTrue(store.dropOnCell("p19", 42))
        var a = store.snapshot()
        assertConsistent(a)
        assertCells(a, "p19" to 42)
        assertFalse("old page-0 cell freed", a.cells.containsValue(31))
        var model = modelOf(a)
        assertEquals(2, model.appPageCount)
        assertEquals("p19", model.pageCells[42]?.key)
        assertFalse(model.pageCells.containsKey(31))

        // And back to its old page-0 cell.
        assertTrue(store.dropOnCell("p19", 31))
        a = store.snapshot()
        assertConsistent(a)
        assertCells(a, "p19" to 31)
        model = modelOf(a)
        assertFalse(model.pageCells.containsKey(42))
        assertEquals("p19", model.pageCells[31]?.key)

        // App page -> clock page free slot (h3 moved out) and clock page -> app page free cell.
        assertTrue(store.dropOnCell("h3", 43))
        a = store.snapshot()
        assertConsistent(a)
        model = modelOf(a)
        assertFalse(model.homeSlots.containsKey(3))
        assertEquals("h3", model.pageCells[43]?.key)

        assertTrue(store.dropOnCell("p4", 3))
        a = store.snapshot()
        assertConsistent(a)
        model = modelOf(a)
        assertEquals("p4", model.homeSlots[3]?.key)
        assertFalse(model.pageCells.containsKey(16))
        assertEquals("h3", model.pageCells[43]?.key)
    }

    @Test
    fun crossPageMovePlannedByOccupiedChainStaysInsideTargetPage() {
        val store = newStore()
        // Page 1 holds q0..q9 at 32..41 with free cells 42..51. Drag q0 (32) onto q1 (33) with
        // the page's legal 4x5 plan: q1 gives way to the freed source cell 32.
        var a = store.snapshot()
        assertConsistent(a)
        val occupied = (32 until 52).filter { it != 32 && it in a.cells.values }.toSet()
        val plan = planGridInsert(
            targetCell = 33,
            occupiedCells = occupied,
            legalCells = (32 until 52).toSet(),
            neighbors = { cell -> pageSlotNeighbors(cell - 32, 4, 5).map { it + 32 } },
        )
        assertNotNull(plan)
        val shifted = plan!!.moves.mapKeys { entry -> a.cells.entries.first { it.value == entry.key }.key }
        assertTrue(store.dropOnCell("q0", 33, plan.moves))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(33, a.cells["q0"])
        for ((key, cell) in shifted) {
            assertTrue("moved within page 1", cell in 32 until 52)
            assertEquals(cell, a.cells[key])
        }
        val model = modelOf(a)
        assertTrue(model.pageCells.keys.all { it >= homeCount })
        assertEquals("q0", model.pageCells[33]?.key)
    }

    @Test
    fun emptyingAnAppPageCompactsLaterPagesAndKeepsModelInSync() {
        val store = newStore()
        // Move every page-0 app to page 2 (cells 52..71) so page 0 becomes empty.
        for (i in 0 until pageSize) {
            assertTrue("move p$i", store.dropOnCell("p$i", 52 + i))
        }
        val a = store.snapshot()
        assertConsistent(a)
        // Old page 1 (q at 32..41) shifts to page 0 (12..21); old page 2 (p at 52..71) to page 1.
        assertCells(
            a,
            "q0" to 12,
            "q9" to 21,
            "p0" to 32,
            "p19" to 51,
        )
        val model = modelOf(a)
        assertEquals(2, model.appPageCount)
        assertEquals("q0", model.pageCells[12]?.key)
        assertEquals("p0", model.pageCells[32]?.key)
        assertTrue("clock page untouched", homeKeys.all { a.cells[it] == homeKeys.indexOf(it) })
    }

    // ---------------------------------------------------------------------------------------
    // Folders: merge, merge into an existing folder, drag a child out across pages
    // ---------------------------------------------------------------------------------------

    @Test
    fun mergeOnAppPageCreatesFolderTileAtTargetCellAndKeepsModel() {
        val store = newStore()
        val id = store.mergeAt("p10", "p9", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        var a = store.snapshot()
        assertConsistent(a)
        assertEquals(dockKeys, a.dockKeys)
        assertEquals(21, a.cells[folderKey])
        assertNull(a.cells["p9"])
        assertNull(a.cells["p10"])
        assertEquals(listOf("p9", "p10"), a.folders[id]?.map { it.key })
        var model = modelOf(a)
        assertEquals(folderKey, model.pageCells[21]?.key)
        assertTrue("folder tile carries its id and children", model.pageCells[21]!!.isFolder)
        assertEquals(id, model.pageCells[21]?.folderId)
        assertEquals(listOf("p9", "p10"), model.pageCells[21]?.children?.map { it.key })
        assertEquals(2, model.appPageCount)

        // Drop an app from the second app page into the same folder: it joins the folder and
        // leaves its own page cell free, while the folder stays at the target cell.
        assertEquals(id, store.mergeAt("q3", folderKey, "Folder"))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(21, a.cells[folderKey])
        assertNull(a.cells["q3"])
        assertEquals(listOf("p9", "p10", "q3"), a.folders[id]?.map { it.key })
        model = modelOf(a)
        assertEquals(folderKey, model.pageCells[21]?.key)
        assertEquals(listOf("p9", "p10", "q3"), model.pageCells[21]?.children?.map { it.key })
        assertFalse(model.pageCells.containsKey(35))
    }

    @Test
    fun folderChildMovesAcrossPagesAndLoneFolderDissolves() {
        val store = newStore()
        val id = store.mergeAt("p10", "p9", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        // Two-app folder: drag p10 out to a free cell on page 1 (45) -> lone folder dissolves,
        // p9 keeps the folder's cell and p10 lands on the page-1 cell.
        assertTrue(store.dropOutOfFolderOnCell("p10", 45))
        var a = store.snapshot()
        assertConsistent(a)
        assertTrue("lone folder dissolved", a.folders.isEmpty())
        assertNull(a.cells[folderKey])
        assertEquals(21, a.cells["p9"])
        assertEquals(45, a.cells["p10"])
        var model = modelOf(a)
        assertEquals("p9", model.pageCells[21]?.key)
        assertEquals("p10", model.pageCells[45]?.key)

        // Three-app folder: dragging one child out keeps the folder at its cell with the rest.
        val id2 = store.mergeAt("p2", "p1", "Folder")!!
        val folder2 = FOLDER_KEY_PREFIX + id2
        assertEquals(id2, store.mergeAt("p3", folder2, "Folder"))
        a = store.snapshot()
        val folderCell = a.cells[folder2]!!
        assertTrue(store.dropOutOfFolderOnCell("p3", 46))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(folder2, a.cells.keys.first { a.cells[it] == folderCell })
        assertEquals(46, a.cells["p3"])
        assertEquals(listOf("p1", "p2"), a.folders[id2]?.map { it.key })
        model = modelOf(a)
        assertEquals(folder2, model.pageCells[folderCell]?.key)
        assertEquals(listOf("p1", "p2"), model.pageCells[folderCell]?.children?.map { it.key })
        assertEquals("p3", model.pageCells[46]?.key)
    }

    @Test
    fun folderChildMovesOutToDockAndFolderKeepsItsCell() {
        val store = newStore()
        val id = store.mergeAt("p2", "p1", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        val folderCell = store.snapshot().cells[folderKey]!!
        // p1 sits at 13, p2 at 14; merging p2 into p1 moves the folder to p1's cell (13).
        assertEquals(13, folderCell)
        // Make a dock slot by moving d4 into the grid, then drop folder child p2 into slot 1.
        assertTrue(store.dropOnCell("d4", 42))
        assertTrue(store.insertOutOfFolderIntoDock("p2", 1))
        val a = store.snapshot()
        assertConsistent(a)
        assertEquals(listOf("d1", "p2", "d2", "d3"), a.dockKeys)
        assertNull(a.cells["p2"])
        assertTrue("lone child folder dissolves and keeps its cell", a.folders.isEmpty())
        assertEquals(folderCell, a.cells["p1"])
        val model = modelOf(a)
        assertEquals("p2", model.dock[1].key)
        assertEquals("p1", model.pageCells[folderCell]?.key)
    }

    // ---------------------------------------------------------------------------------------
    // Dock: replace, reorder, drag out, insert
    // ---------------------------------------------------------------------------------------

    @Test
    fun dockReplaceReorderAndDragOutKeepPageCellsConsistent() {
        val store = newStore()
        // Full dock replacement: dropping grid app p2 onto dock slot d2 swaps them; d2 takes
        // p2's old cell so no app is lost.
        val p2Cell = store.snapshot().cells["p2"]!!
        assertTrue(store.dropOnDock("p2", "d2"))
        var a = store.snapshot()
        assertConsistent(a)
        assertEquals(listOf("d1", "p2", "d3", "d4"), a.dockKeys)
        assertNull(a.cells["p2"])
        assertEquals(p2Cell, a.cells["d2"])
        var model = modelOf(a)
        assertEquals("p2", model.dock[1].key)
        assertEquals("d2", model.pageCells[p2Cell]?.key)

        // Reorder inside the dock: cells stay put and the model dock order follows.
        assertTrue(store.moveInDockTo("d4", 0))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(listOf("d4", "d1", "p2", "d3"), a.dockKeys)
        assertEquals(p2Cell, a.cells["d2"])
        model = modelOf(a)
        assertEquals(listOf("d4", "d1", "p2", "d3"), model.dock.map { it.key })

        // Drag a dock tile out to a free app-page cell (60): it leaves the dock, lands on a cell
        // and the model opens the later app page.
        assertTrue(store.dropOnCell("d4", 60))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(listOf("d1", "p2", "d3"), a.dockKeys)
        assertEquals(60, a.cells["d4"])
        model = modelOf(a)
        assertFalse(model.dock.any { it.key == "d4" })
        assertEquals("d4", model.pageCells[60]?.key)
        assertEquals(3, model.appPageCount)

        // Append a grid app back into the dock (room exists after d4 left).
        assertTrue(store.insertIntoDock("p5", 3))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(listOf("d1", "p2", "d3", "p5"), a.dockKeys)
        assertNull(a.cells["p5"])
    }

    @Test
    fun dockInsertOutOfFolderAndReorderKeepUniqueApps() {
        val store = newStore()
        // Free a dock slot, then move a folder child into the dock via
        // insertOutOfFolderIntoDock: the lone leftover app keeps the folder's cell.
        assertTrue(store.dropOnCell("d4", 42))
        val id = store.mergeAt("p10", "p9", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        assertTrue(store.insertOutOfFolderIntoDock("p10", 2))
        var a = store.snapshot()
        assertConsistent(a)
        assertEquals(listOf("d1", "d2", "p10", "d3"), a.dockKeys)
        assertNull(a.cells["p10"])
        assertNull(a.cells[folderKey])
        assertEquals(21, a.cells["p9"])
        assertTrue("lone folder dissolved", a.folders.isEmpty())
        val model = modelOf(a)
        assertEquals("p10", model.dock[2].key)
        assertEquals("p9", model.pageCells[21]?.key)

        // Reorder inside the dock: cells and the app set stay untouched.
        assertTrue(store.moveInDock("p10", "d1"))
        a = store.snapshot()
        assertConsistent(a)
        assertEquals(listOf("p10", "d1", "d2", "d3"), a.dockKeys)
        assertEquals(21, a.cells["p9"])
        assertEquals(listOf("p10", "d1", "d2", "d3"), modelOf(a).dock.map { it.key })
    }
}
