package app.orchard.tv.apps

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.ui.pageSlotNeighbors
import app.orchard.tv.ui.planGridInsert
import org.json.JSONArray
import org.json.JSONObject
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
 * Phone 3/5-row geometry in the unified sparse store: old 16/24 layout migration to 12/20,
 * folder/parked cells, app moves on the 5-row page and folder merges/drags out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneDockRowsLayoutStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }
    private val dock = listOf("d1", "d2", "d3", "d4")

    private fun app(pkg: String) = AppEntry(
        pkg, pkg, ComponentName(pkg, "$pkg.Main"),
        leanback = true, removable = true, art = art,
    )

    private fun folderTile(f: Folder, inside: List<AppEntry>) = app(f.key).copy(label = f.name)

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("layout", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun cellsJson(cells: Map<String, Int>) = JSONObject().apply {
        cells.forEach { (k, v) -> put(k, v) }
    }.toString()

    private fun seedStore(
        dockKeys: List<String>,
        gridKeys: List<String>,
        cells: Map<String, Int>,
        installed: List<String> = dockKeys + gridKeys,
        hidden: Set<String> = emptySet(),
        parked: Map<String, Int> = emptyMap(),
        foldersJson: String? = null,
    ): LayoutStore {
        val prefs = context.getSharedPreferences("layout", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("order", (dockKeys + gridKeys).joinToString(","))
            .putString("dock", dockKeys.joinToString(","))
            .putString("cells", cellsJson(cells))
            .putString("parkedCells", cellsJson(parked))
            .putStringSet("hidden", hidden)
            .putString("folders", foldersJson ?: "[]")
            .putBoolean("initialized", true)
            .commit()
        return LayoutStore(context, dissolveLoneFolder = true, defaultOrder = dockKeys, dockEnabled = true)
    }

    private fun installed(keys: List<String>) = keys.map(::app)

    private fun arrange(s: LayoutStore, keys: List<String>) = s.arrange(installed(keys), ::folderTile)

    private fun LayoutStore.allCells(keys: List<String>): Map<String, Int> =
        arrange(this, keys).cells

    // ---------------------------------------------------------------------------------------
    // Migration: old home 16 / page 24 -> home 12 / page 20
    // ---------------------------------------------------------------------------------------

    @Test fun oldSixteenByTwentyFourCellsReflowLinearlyWithoutLossOrDuplicates() {
        // Old phone layout on 121: 16 clock slots, 24-cell app pages.
        val gridKeys = (0 until 16).map { "h$it" } + (0 until 24).map { "b$it" } + (0 until 6).map { "c$it" }
        val oldCells = buildMap {
            (0 until 16).forEach { put("h$it", it) }
            (0 until 24).forEach { put("b$it", 16 + it) }
            (0 until 6).forEach { put("c$it", 40 + it) }
        }
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, oldCells)
        arrange(s, keys) // old geometry unknown to the store: cells stay as saved
        assertTrue(s.setGridGeometry(12, 20))
        val a = arrange(s, keys)
        // Every cell stays numerically identical (linear reflow) and unique.
        assertEquals(oldCells, a.cells)
        assertEquals(a.cells.size, a.cells.values.toSet().size)
        // Semantic mapping under the new 12 / 20 geometry:
        assertEquals(0, a.cells["h0"]!!) // 0..11 stay on the clock page
        assertEquals(11, a.cells["h11"]!!)
        for (key in listOf("h12", "h13", "h14", "h15")) {
            val local = a.cells[key]!! - 12
            assertTrue("$key moves onto app page 0", local in 0 until 20)
        }
        assertEquals(0, a.cells["h12"]!! - 12) // old home row 4 -> app page 0 local 0
        assertEquals(3, a.cells["h15"]!! - 12)
        assertEquals(4, a.cells["b0"]!! - 12) // old page 0 -> app page 0 local 4
        assertEquals(11, a.cells["b7"]!! - 12)
        assertEquals(12, a.cells["b8"]!! - 12)
        assertEquals(19, a.cells["b15"]!! - 12)
        assertEquals(0, a.cells["b16"]!! - 12 - 20) // app page 1 local 0
        assertEquals(7, a.cells["b23"]!! - 12 - 20)
        assertEquals(8, a.cells["c0"]!! - 12 - 20)
        assertEquals(13, a.cells["c5"]!! - 12 - 20)
        // Hardware home count is 12: cell 12 is already an app page slot.
        val arrangement = arrange(s, keys)
        assertTrue(arrangement.dockKeys == dock)
        assertEquals(keys.size - dock.size, arrangement.cells.size)
    }

    @Test fun emptyFirstAppPageCompactsAfterTheHomeShrink() {
        // Old 16/24 layout whose page 0 is empty and page 1 holds three apps at cells 40..42.
        val keys = dock + listOf("h0", "h1", "p0", "p1", "p2")
        val oldCells = mapOf("h0" to 0, "h1" to 1, "p0" to 40, "p1" to 41, "p2" to 42)
        val s = seedStore(dock, keys.drop(4), oldCells)
        arrange(s, keys)
        assertTrue(s.setGridGeometry(12, 20))
        val a = arrange(s, keys)
        // Old page 1 local 0..2 under the new 20-cell block lands on page 0 local 8..10 (cells 20..22).
        assertEquals(0, a.cells["h0"])
        assertEquals(1, a.cells["h1"])
        assertEquals(20, a.cells["p0"])
        assertEquals(21, a.cells["p1"])
        assertEquals(22, a.cells["p2"])
        assertEquals(a.cells.size, a.cells.values.toSet().size)
    }

    @Test fun phone114OldHomeTwentyOverflowBecomesAppPageRowOne() {
        // Old 114 window exposed 20 clock slots; cells 12..19 used to be on the clock page.
        val oldKeys = (0 until 20).map { "h$it" } + (0 until 8).map { "b$it" }
        val oldCells = buildMap {
            (0 until 20).forEach { put("h$it", it) }
            (0 until 8).forEach { put("b$it", 20 + it) }
        }
        val keys = dock + oldKeys
        val s = seedStore(dock, oldKeys, oldCells)
        arrange(s, keys)
        assertTrue(s.setGridGeometry(12, 20))
        val a = arrange(s, keys)
        // Homes 0..11 stay; 12..19 become app page 0 local 0..7; 20..27 stay page 0 local 8..15.
        assertEquals(12, a.cells["h12"]!!)
        assertEquals(19, a.cells["h19"]!!)
        assertEquals(8, a.cells["b0"]!! - 12)
        assertEquals(15, a.cells["b7"]!! - 12)
        assertEquals(a.cells.size, a.cells.values.toSet().size)
    }

    @Test fun folderTileAndItsAppsFollowTheNewGeometry() {
        val folderKey = FOLDER_KEY_PREFIX + "1"
        val folders = JSONArray().put(
            JSONObject().put("id", "1").put("name", "Kids")
                .put("apps", JSONArray().put("fa").put("fb")),
        ).toString()
        val gridKeys = listOf(folderKey, "free")
        val cells = mapOf(folderKey to 33, "free" to 12)
        val installedKeys = dock + gridKeys + listOf("fa", "fb")
        val s = seedStore(
            dock, gridKeys, cells, installed = installedKeys,
            foldersJson = folders,
        )
        arrange(s, installedKeys)
        assertTrue(s.setGridGeometry(12, 20))
        val a = arrange(s, installedKeys)
        // Folder tile shares the same linear cells mapping: 33 -> app page 1 local 1.
        assertEquals(33, a.cells[folderKey])
        assertEquals(1, a.cells[folderKey]!! - 12 - 20)
        assertEquals(0, a.cells["free"]!! - 12)
        assertEquals(listOf("fa", "fb"), a.folders["1"]?.map { it.key })
        assertTrue(folderKey in a.home.map { it.key })
        assertFalse(a.home.any { it.key == "fa" || it.key == "fb" })
        assertNull(a.cells["fa"])
        assertNull(a.cells["fb"])
    }

    @Test fun parkedCellRestoresWhenFreeAndFallsBackToFirstFreeOnConflict() {
        val gKeys = (0 until 16).map { "g$it" }
        val gridKeys = gKeys + listOf("p", "q", "r")
        val cells = buildMap {
            gKeys.forEachIndexed { index, key -> put(key, index) }
            put("p", 17)
            put("q", 29)
            put("r", 30)
        }
        val keys = dock + gridKeys

        // Conflict: p takes r's parked cell 30 before geometry changes; r falls back to first free.
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.hide("r")
        arrange(s, keys)
        assertTrue(s.dropOnCell("p", 30))
        arrange(s, keys)
        assertTrue(s.setGridGeometry(12, 20))
        val beforeRestore = arrange(s, keys.filter { it != "r" })
        assertNull(beforeRestore.cells["r"])
        assertEquals(30, beforeRestore.cells["p"])
        s.unhide("r")
        val after = arrange(s, keys)
        assertEquals(16, after.cells["r"]) // first free cell; 30 stays p's
        assertEquals(30, after.cells["p"])
        assertEquals(after.cells.size, after.cells.values.toSet().size)
        assertTrue(after.cells.keys.containsAll(gridKeys))

        // Free restore: a parked cell stays free across the geometry change -> restored in place.
        clearPrefs()
        val s2 = seedStore(dock, gridKeys, cells)
        arrange(s2, keys)
        s2.hide("r")
        arrange(s2, keys)
        assertTrue(s2.setGridGeometry(12, 20))
        s2.unhide("r")
        val freeRestore = arrange(s2, keys)
        assertEquals(17, freeRestore.cells["p"])
        assertEquals(30, freeRestore.cells["r"])
        assertEquals(freeRestore.cells.size, freeRestore.cells.values.toSet().size)
    }

    // ---------------------------------------------------------------------------------------
    // App moves on the 4x5 page (home 12 / pageSize 20)
    // ---------------------------------------------------------------------------------------

    @Test fun moveOntoOccupiedPageCellAppliesTheFiveRowInsertionPlanAtomically() {
        // App page 0 cells 12..31: fill 12..30, leave the last bottom-right slot 31 free.
        // The dragged app starts in the first clock-page slot (cell 0).
        val pageKeys = (12..30).map { "o$it" }
        val gridKeys = listOf("dragged") + pageKeys
        val cells = buildMap {
            put("dragged", 0)
            pageKeys.forEach { put(it, it.substring(1).toInt()) }
        }
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.setGridGeometry(12, 20)
        val before = arrange(s, keys).cells
        assertEquals(0, before["dragged"])
        // Sanity: all 19 stationary grid tiles sit on app page 0.
        assertEquals((12..30).toSet(), before.filterKeys { it != "dragged" }.values.toSet())

        val pageStart = 12
        val legal = (pageStart until pageStart + 20).toSet()
        val occupied = before.filterKeys { it != "dragged" }.values.toSet()
        val plan = planGridInsert(24, occupied, legal) { cell ->
            pageSlotNeighbors(cell - pageStart, 4, 5).map { it + pageStart }
        }
        assertNotNull(plan)
        assertEquals("the chain walks the 4x5 page to slot 31", 4, plan!!.moves.size)
        assertTrue(31 in plan.moves.values)
        for ((from, to) in plan.moves) {
            assertTrue(to in pageSlotNeighbors(from - pageStart, 4, 5).map { it + pageStart })
        }
        assertTrue(s.dropOnCell("dragged", 24, plan.moves))
        val a = arrange(s, keys)
        assertEquals(24, a.cells["dragged"])
        assertFalse(0 in a.cells.values)
        for ((from, to) in plan.moves) {
            val key = before.entries.single { it.value == from }.key
            assertEquals("occupant from $from moves to $to", to, a.cells[key])
        }
        assertEquals(a.cells.size, a.cells.values.toSet().size)
        // Page 0 is now completely filled (20 distinct slots 12..31).
        assertEquals(
            (0 until 20).map { it + pageStart }.toSet(),
            gridKeys.map { a.cells[it]!! }.toSet(),
        )
    }

    @Test fun fullOrInconsistentPagePlanIsRefusedWithoutChangingCells() {
        val pageKeys = (12 until 32).map { "f$it" }
        val gridKeys = listOf("extra") + pageKeys
        val cells = buildMap {
            put("extra", 0)
            pageKeys.forEach { put(it, it.substring(1).toInt()) }
        }
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.setGridGeometry(12, 20)
        val before = arrange(s, keys).cells
        // Full page: unplanned drop onto an occupied cell is refused.
        assertFalse(s.dropOnCell("extra", 25))
        assertEquals(before, arrange(s, keys).cells)
        // A plan whose destination is occupied by a stationary tile is refused atomically.
        assertFalse(s.dropOnCell("extra", 24, mapOf(24 to 26)))
        assertEquals(before, arrange(s, keys).cells)
        // A plan pointing at a non-existent source is refused atomically.
        assertFalse(s.dropOnCell("extra", 24, mapOf(15 to 16)))
        assertEquals(before, arrange(s, keys).cells)
        // Dropping onto the free home cell still works (no plan needed).
        assertTrue(s.dropOnCell("extra", 5))
        assertEquals(5, arrange(s, keys).cells["extra"])
    }

    @Test fun dockAndGridSwapsKeepTheNewFiveRowSlots() {
        val gridKeys = listOf("a", "b", "c")
        val cells = mapOf("a" to 12, "b" to 31, "c" to 13)
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.setGridGeometry(12, 20)
        // Dropping a dock app on the occupied last slot without a plan is refused.
        assertFalse(s.dropOnCell("d1", 31, emptyMap()))
        assertEquals(listOf("d1", "d2", "d3", "d4"), arrange(s, keys).dockKeys)
        // Move b to a free slot first, then drop d1 on the last slot of the 5-row page.
        assertTrue(s.dropOnCell("b", 26))
        assertTrue(s.dropOnCell("d1", 31, emptyMap()))
        var a = arrange(s, keys)
        assertEquals(listOf("d2", "d3", "d4"), a.dockKeys)
        assertEquals(31, a.cells["d1"])
        assertEquals(19, a.cells["d1"]!! - 12) // local 19 = row 5 col 4 (last)

        // Grid app into a dock slot swaps the old dock app into the grid cell.
        assertTrue(s.dropOnDock("a", "d2"))
        a = arrange(s, keys)
        assertEquals(listOf("a", "d3", "d4"), a.dockKeys)
        assertEquals(12, a.cells["d2"])
        assertFalse("a" in a.cells)
        // Append another grid app to the end of the dock.
        assertTrue(s.dropOnDock("c", null))
        a = arrange(s, keys)
        assertEquals(listOf("a", "d3", "d4", "c"), a.dockKeys)
        assertFalse("c" in a.cells)
        assertEquals(a.cells.size, a.cells.values.toSet().size)
    }

    // ---------------------------------------------------------------------------------------
    // Folder merge / drag-out on the new geometry
    // ---------------------------------------------------------------------------------------

    @Test fun mergeIntoFolderAtPageOneAndAddingAnotherAppKeepSparseCells() {
        val gridKeys = listOf("a", "b", "c", "d", "e")
        val cells = mapOf("a" to 12, "b" to 24, "c" to 30, "d" to 31, "e" to 5)
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.setGridGeometry(12, 20)
        // Drag a (cell 12) onto b (cell 24): folder takes b's cell 24, a's old cell opens.
        val id = s.mergeAt("a", "b", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        var a = arrange(s, keys)
        assertEquals(listOf("b", "a"), a.folders[id]?.map { it.key })
        assertEquals(24, a.cells[folderKey])
        assertEquals(12, a.cells[folderKey]!! - 12) // page 0 local 12 (row 4 col 1 = index 12)
        assertNull(a.cells["a"])
        assertNull(a.cells["b"])
        assertFalse(12 in a.cells.values) // gap preserved
        assertEquals(30, a.cells["c"])
        assertEquals(31, a.cells["d"])
        assertEquals(5, a.cells["e"])

        // Drag c into the existing folder: folder keeps its cell, c's cell opens.
        assertEquals(id, s.mergeAt("c", folderKey, "Ignored"))
        a = arrange(s, keys)
        assertEquals(listOf("b", "a", "c"), a.folders[id]?.map { it.key })
        assertEquals(24, a.cells[folderKey])
        assertNull(a.cells["c"])
        assertFalse(30 in a.cells.values)

        // A folder tile is only ever reordered, never merged as the dragged tile.
        assertNull(s.mergeAt(folderKey, "d", "Nope"))
        a = arrange(s, keys)
        assertEquals(listOf("b", "a", "c"), a.folders[id]?.map { it.key })
        assertEquals(31, a.cells["d"])
    }

    @Test fun folderAppDroppedOnAnotherAppMakesANewFolderAndKeepsTheSourceWhenTwoRemain() {
        val gridKeys = listOf("a", "b", "c", "d", "e")
        val cells = mapOf("a" to 26, "b" to 24, "c" to 25, "d" to 31, "e" to 12)
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.setGridGeometry(12, 20)
        // Folder at 24 holding c, b, a (merge a onto b at 24, then c into the folder).
        val id = s.mergeAt("a", "b", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        s.mergeAt("c", folderKey, "x")
        // Drag a out onto d at the bottom-right slot 31: new folder at 31, source keeps two apps.
        val newId = s.mergeOutOfFolderAt("a", "d", "New")!!
        val newFolder = FOLDER_KEY_PREFIX + newId
        val a = arrange(s, keys)
        assertEquals(listOf("d", "a"), a.folders[newId]?.map { it.key })
        assertEquals(31, a.cells[newFolder])
        assertEquals(listOf("b", "c"), a.folders[id]?.map { it.key })
        assertEquals(24, a.cells[folderKey])
        assertNull(a.cells["d"])
        assertNull(a.cells["a"])
    }

    @Test fun folderDragOutToBottomRowDissolvesLoneFolderAndRollsBackOnBadPlan() {
        val gridKeys = listOf("a", "b", "c", "d")
        val cells = mapOf("a" to 25, "b" to 24, "c" to 12, "d" to 31)
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.setGridGeometry(12, 20)
        val id = s.mergeAt("a", "b", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        val before = arrange(s, keys).cells
        // Target cell 31 is occupied by d and the plan is empty -> atomic refusal, folder untouched.
        assertFalse(s.dropOutOfFolderOnCell("a", 31, emptyMap()))
        val afterRefusal = arrange(s, keys)
        assertEquals(before, afterRefusal.cells)
        assertEquals(listOf("b", "a"), afterRefusal.folders[id]?.map { it.key })
        assertEquals(24, afterRefusal.cells[folderKey])

        // Drop a onto d's occupied cell 31 with a real 4x5 plan (d shifts to the nearest gap).
        val pageStart = 12
        val legal = (pageStart until pageStart + 20).toSet()
        val occupied = before.filterKeys { it != "a" }.values.toSet()
        val plan = planGridInsert(31, occupied, legal) { cell ->
            pageSlotNeighbors(cell - pageStart, 4, 5).map { it + pageStart }
        }!!
        assertTrue(s.dropOutOfFolderOnCell("a", 31, plan.moves))
        val a = arrange(s, keys)
        // Folder left with b only: dissolves, b keeps the folder's cell 24.
        assertNull(a.folders[id])
        assertNull(a.cells[folderKey])
        assertEquals(24, a.cells["b"])
        assertEquals(31, a.cells["a"])
        for ((from, to) in plan.moves) {
            val key = before.entries.single { it.value == from }.key
            assertEquals(to, a.cells[key])
        }
        assertEquals(a.cells.size, a.cells.values.toSet().size)
        assertTrue(a.cells.keys.containsAll(gridKeys))
    }

    @Test fun folderAppDroppedIntoDockAndGridCellKeepFolderRules() {
        val gridKeys = listOf("a", "b", "c")
        val cells = mapOf("a" to 25, "b" to 24, "c" to 12)
        val keys = dock + gridKeys
        val s = seedStore(dock, gridKeys, cells)
        arrange(s, keys)
        s.setGridGeometry(12, 20)
        val id = s.mergeAt("a", "b", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        // Drag a out of the folder into the dock: a joins the dock, b keeps folder's cell.
        assertTrue(s.dropOutOfFolderToDock("a", null))
        val a = arrange(s, keys)
        assertEquals(dock + "a", a.dockKeys)
        assertNull(a.folders[id])
        assertEquals(24, a.cells["b"])
        assertNull(a.cells[folderKey])
        assertFalse("a" in a.cells)
        // Drag the last folder app b into a free grid cell (row 2 local 4 = cell 16).
        val id2 = s.mergeAt("b", "c", "F2")!!
        val folder2 = FOLDER_KEY_PREFIX + id2
        assertTrue(s.dropOutOfFolderOnCell("b", 16))
        val b = arrange(s, keys)
        assertNull(b.folders[id2])
        assertNull(b.cells[folder2])
        assertEquals(16, b.cells["b"])
        assertEquals(12, b.cells["c"])
        assertEquals(b.cells.size, b.cells.values.toSet().size)
    }
}
