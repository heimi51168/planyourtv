package app.orchard.tv.apps

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The phone / pad unified sparse grid: the first four defaults stay in the dock, every other
 * icon (defaults included) flows from the clock page's first cell onward, gaps stay where the
 * user puts them, and an occupied cell opens an insertion gap through the explicit plan.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomePartitionLayoutStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private fun app(pkg: String) = AppEntry(
        pkg, pkg.substringAfterLast('.'), ComponentName(pkg, "$pkg.Main"),
        leanback = true, removable = true, art = art,
    )

    private val apps = listOf("d1", "d2", "d3", "d4", "h1", "h2", "x1", "x2", "x3", "g1").map(::app)
    private val defaultOrder = listOf("d1", "d2", "d3", "d4", "h1", "h2")
    private fun folderTile(f: Folder, inside: List<AppEntry>) = app(f.key).copy(label = f.name)

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("layout", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun store(vararg installed: String): LayoutStore {
        val list = apps.filter { it.key in installed }
        return LayoutStore(context, dissolveLoneFolder = true, defaultOrder = defaultOrder, dockEnabled = true)
            .also { it.arrange(list, ::folderTile) }
    }

    @Test fun defaultsFlowFromTheClockPageInPriorityOrder() {
        val s = store("d1", "d2", "d3", "d4", "h1", "h2", "x1", "x2", "x3", "g1")
        val a = s.arrange(apps, ::folderTile)
        assertEquals(listOf("d1", "d2", "d3", "d4"), a.dockKeys)
        // h1 and h2 are no longer a separate "fixed favorites" list: they simply lead the grid.
        assertEquals(0, a.cells["h1"])
        assertEquals(1, a.cells["h2"])
        // Everything after the dock is one grid: the rest sorts by the default comparator.
        assertEquals(2, a.cells["g1"])
        assertEquals(3, a.cells["x1"])
        assertEquals(4, a.cells["x2"])
        assertEquals(5, a.cells["x3"])
        assertFalse("d1" in a.cells)
        assertEquals(
            listOf("d1", "d2", "d3", "d4", "h1", "h2", "g1", "x1", "x2", "x3"),
            a.home.map { it.key },
        )
    }

    @Test fun lateDefaultJoinsFirstFreeCellFromTheClockPageOn() {
        val seed = setOf("d1", "d2", "d3", "d4", "x1", "x2")
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        var a = s.arrange(apps.filter { it.key in seed }, ::folderTile)
        assertEquals(0, a.cells["x1"])
        assertEquals(1, a.cells["x2"])
        // Late default apps fill the first free cells instead of a retired favorites list.
        val late = s.arrange(apps, ::folderTile)
        assertEquals(0, late.cells["x1"])
        assertEquals(1, late.cells["x2"])
        assertEquals(2, late.cells["h1"])
        assertEquals(3, late.cells["h2"])
        assertEquals(late.cells.values.toSet().size, late.cells.size)
    }

    @Test fun gapsSurviveMovesAndOccupiedCellInsertionShiftsNeighbors() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4", "x1", "x2") }
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        assertTrue(s.dropOnCell("x1", 5))
        var a = s.arrange(installed, ::folderTile)
        assertEquals(1, a.cells["x2"])
        assertEquals(5, a.cells["x1"])
        assertTrue("x1" !in a.cells.filterValues { it == 2 })
        // Drop x1 onto x2's cell with an explicit insertion plan: x2 gives way to 2, the old
        // cell at 5 becomes the gap.
        assertTrue(s.dropOnCell("x1", 1, mapOf(1 to 2)))
        a = s.arrange(installed, ::folderTile)
        assertEquals(1, a.cells["x1"])
        assertEquals(2, a.cells["x2"])
        assertFalse(5 in a.cells.values)
    }

    @Test fun occupiedTargetWithoutPlanIsRefused() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        val before = s.arrange(apps, ::folderTile).cells
        assertFalse(s.dropOnCell("x1", 1))
        assertEquals(before, s.arrange(apps, ::folderTile).cells)
        // A destination still occupied by a stationary tile is refused too.
        assertFalse(s.dropOnCell("x1", 1, mapOf(1 to 2)))
        assertEquals(before, s.arrange(apps, ::folderTile).cells)
    }

    @Test fun dockTileInsertedOnOccupiedCellShiftsTheGridInsteadOfSwapping() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        // Grid starts x1=0, x2=1, x3=2. Dropping d1 on x2's cell shifts x2 -> 2, x3 -> 3.
        assertTrue(s.dropOnCell("d1", 1, mapOf(1 to 2, 2 to 3)))
        val a = s.arrange(apps, ::folderTile)
        assertEquals(listOf("d2", "d3", "d4"), a.dockKeys)
        assertEquals(0, a.cells["x1"])
        assertEquals(1, a.cells["d1"])
        assertEquals(2, a.cells["x2"])
        assertEquals(3, a.cells["x3"])
    }

    @Test fun folderOutInsertionShiftsOccupiedCellAndDissolvesLoneFolder() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        val id = s.mergeAt("x1", "x2", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        // Folder tile at 1 holds x2, x1; x3 sits at 2. Carry x1 out onto x3's cell and shift
        // x3 to the free cell 3; the folder left with x2 dissolves, x2 keeps cell 1.
        assertTrue(s.dropOutOfFolderOnCell("x1", 2, mapOf(2 to 3)))
        val a = s.arrange(apps, ::folderTile)
        assertNull(a.cells[folderKey])
        assertNull(a.folders[id])
        assertEquals(1, a.cells["x2"])
        assertEquals(2, a.cells["x1"])
        assertEquals(3, a.cells["x3"])
    }

    @Test fun dockTileDroppedOnFreeCellLeavesTheDock() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        assertTrue(s.dropOnCell("d1", 7))
        val a = s.arrange(apps, ::folderTile)
        assertEquals(listOf("d2", "d3", "d4"), a.dockKeys)
        assertEquals(7, a.cells["d1"])
    }

    @Test fun gridTileDroppedOnDockSlotSwapsWithDockTile() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        assertTrue(s.dropOnDock("x1", "d2"))
        val a = s.arrange(apps, ::folderTile)
        assertEquals(listOf("d1", "x1", "d3", "d4"), a.dockKeys)
        assertEquals(0, a.cells["d2"])
        assertEquals(1, a.cells["x2"])
        assertFalse("x1" in a.cells)

        assertTrue(s.dropOnDock("x2", null))
        val b = s.arrange(apps, ::folderTile)
        assertEquals(listOf("d1", "x1", "d3", "d4", "x2"), b.dockKeys)
        assertFalse("x2" in b.cells)
    }

    @Test fun mergeIntoFolderKeepsOtherGaps() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        assertTrue(s.dropOnCell("x3", 8))
        val id = s.mergeAt("x1", "x2", "Folder")
        val folderKey = FOLDER_KEY_PREFIX + id
        val a = s.arrange(apps, ::folderTile)
        assertEquals(1, a.cells[folderKey])
        assertEquals(8, a.cells["x3"])
        assertNull(a.cells["x1"])
        assertNull(a.cells["x2"])
        assertEquals(listOf("x2", "x1"), a.folders[id]?.map { it.key })
    }

    @Test fun loneFolderDissolvesAndRemainingAppTakesItsCell() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        val id = s.mergeAt("x1", "x2", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        assertTrue(s.dropOutOfFolderOnCell("x1", 9))
        val a = s.arrange(apps, ::folderTile)
        assertNull(a.cells[folderKey])
        assertTrue(a.folders[id] == null)
        assertEquals(1, a.cells["x2"])
        assertEquals(9, a.cells["x1"])
        assertEquals(2, a.cells["x3"])
    }

    @Test fun folderWithTwoLeftKeepsItsCellWhenAnAppLeaves() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        val id = s.mergeAt("x3", "x2", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        s.mergeAt("x1", folderKey, "Folder")
        assertTrue(s.dropOutOfFolderOnCell("x1", 6))
        val a = s.arrange(apps, ::folderTile)
        assertEquals(1, a.cells[folderKey])
        assertEquals(6, a.cells["x1"])
        assertEquals(listOf("x2", "x3"), a.folders[id]?.map { it.key })
    }

    @Test fun hideAndUnhideKeepTheCell() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        assertTrue(s.dropOnCell("x1", 6))
        s.hide("x1")
        var a = s.arrange(apps, ::folderTile)
        assertFalse(a.home.any { it.key == "x1" })
        s.unhide("x1")
        a = s.arrange(apps, ::folderTile)
        assertEquals(6, a.cells["x1"])
        assertEquals(1, a.cells["x2"])
    }

    @Test fun hiddenAppCellIsFreedForDropsAndRestoredOnlyWhileFree() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4", "h1", "h2", "x1", "x2", "x3") }
        val s = store("d1", "d2", "d3", "d4", "h1", "h2", "x1", "x2", "x3")
        assertEquals(4, s.arrange(installed, ::folderTile).cells["x3"])
        val id = s.mergeAt("x1", "x2", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        var a = s.arrange(installed, ::folderTile)
        assertEquals(3, a.cells[folderKey])
        s.hide("x3")
        a = s.arrange(installed, ::folderTile)
        assertNull(a.cells["x3"])
        // The empty-looking slot x3 used to reserve still accepts a folder child.
        assertTrue(s.dropOutOfFolderOnCell("x1", 4))
        a = s.arrange(installed, ::folderTile)
        assertEquals(4, a.cells["x1"])
        assertEquals(3, a.cells["x2"])
        // x3 comes back only if its parked cell is still free; otherwise it takes the first free.
        s.unhide("x3")
        a = s.arrange(installed, ::folderTile)
        assertEquals(4, a.cells["x1"])
        assertEquals(2, a.cells["x3"])
    }

    @Test fun lateDefaultSkipsHiddenCells() {
        val seed = setOf("d1", "d2", "d3", "d4", "h1", "h2", "x1", "x2", "x3")
        val s = store("d1", "d2", "d3", "d4", "h1", "h2", "x1", "x2", "x3")
        s.hide("x3")
        var a = s.arrange(apps.filter { it.key in seed }, ::folderTile)
        assertNull(a.cells["x3"])
        val late = s.arrange(apps, ::folderTile)
        // g1 (late default) takes the first visible free cell, not the hidden app's parked one.
        assertEquals(4, late.cells["g1"])
        assertNull(late.cells["x3"])
        assertEquals(late.cells.values.toSet().size, late.cells.size)
    }

    @Test fun legacyMoveCompactsOrderInSequence() {
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        s.move("x1", "x3")
        val a = s.arrange(apps, ::folderTile)
        assertEquals(0, a.cells["x2"])
        assertEquals(1, a.cells["x3"])
        assertEquals(2, a.cells["x1"])
    }

    @Test fun savedFixedHomeFavoritesSeedTheUnifiedCellsOnce() {
        val prefs = context.getSharedPreferences("layout", Context.MODE_PRIVATE)
        val keys = listOf("d1", "d2", "d3", "d4", "h1", "h2", "x1", "x2")
        prefs.edit()
            .putString("order", keys.joinToString(","))
            .putString("dock", "d1,d2,d3,d4")
            .putString("home", "h1,h2")
            .putBoolean("initialized", true)
            .commit()
        val s = LayoutStore(context, dissolveLoneFolder = true, defaultOrder = defaultOrder, dockEnabled = true)
        val a = s.arrange(apps.filter { it.key in keys }, ::folderTile)
        assertEquals(0, a.cells["h1"])
        assertEquals(1, a.cells["h2"])
        assertEquals(2, a.cells["x1"])
        assertEquals(3, a.cells["x2"])
    }

    @Test fun emptyAppPagesAreRemovedAndLaterPagesShiftLeft() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4", "x1", "x2") }
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        assertTrue(s.setGridGeometry(2, 4))
        s.arrange(installed, ::folderTile)
        assertTrue(s.dropOnCell("x1", 6))
        assertTrue(s.dropOnCell("x2", 10))
        val a = s.arrange(installed, ::folderTile)
        // Page 0 was empty, so pages 1 and 2 move to 0 and 1 without leaving a blank page.
        assertEquals(2, a.cells["x1"])
        assertEquals(6, a.cells["x2"])
    }

    @Test fun compactingEmptyPageKeepsGapsInsideTheOtherPages() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4", "x1", "x2", "x3") }
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        assertTrue(s.setGridGeometry(2, 4))
        s.arrange(installed, ::folderTile)
        assertTrue(s.dropOnCell("x1", 3))
        assertTrue(s.dropOnCell("x2", 6))
        assertTrue(s.dropOnCell("x3", 11))
        var a = s.arrange(installed, ::folderTile)
        assertEquals(3, a.cells["x1"])
        assertEquals(6, a.cells["x2"])
        assertEquals(11, a.cells["x3"])
        // Move the only app of page 1 back onto page 0: page 1 disappears and page 2 shifts to 1.
        assertTrue(s.dropOnCell("x2", 4))
        a = s.arrange(installed, ::folderTile)
        assertEquals(3, a.cells["x1"])
        assertEquals(4, a.cells["x2"])
        assertEquals(7, a.cells["x3"])
    }

    @Test fun removingTheLastAppOnAPageCompactsLaterPages() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4", "x1", "x2", "x3") }
        val s = store("d1", "d2", "d3", "d4", "x1", "x2", "x3")
        assertTrue(s.setGridGeometry(2, 4))
        s.arrange(installed, ::folderTile)
        assertTrue(s.dropOnCell("x1", 3))
        assertTrue(s.dropOnCell("x2", 6))
        assertTrue(s.dropOnCell("x3", 11))
        s.arrange(installed, ::folderTile)
        s.hide("x2")
        val a = s.arrange(installed, ::folderTile)
        assertNull(a.cells["x2"])
        assertEquals(3, a.cells["x1"])
        assertEquals(7, a.cells["x3"])
        // Showing the app again restores its (now free) parked cell on the compacted page 1.
        s.unhide("x2")
        val b = s.arrange(installed, ::folderTile)
        assertEquals(6, b.cells["x2"])
        // Uninstalling the same middle-page app compacts later pages the same way.
        val withoutX2 = installed.filter { it.key != "x2" }
        val c = s.arrange(withoutX2, ::folderTile)
        assertNull(c.cells["x2"])
        assertEquals(3, c.cells["x1"])
        assertEquals(7, c.cells["x3"])
    }

    @Test fun insertIntoDockShiftsNeighborsAndLeavesTheGridCellFree() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4", "x1", "x2") }
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        assertTrue(s.setGridGeometry(2, 4))
        s.arrange(installed, ::folderTile)
        // Make room in the dock and drop x1 between d1 and d2.
        assertTrue(s.dropOnCell("d4", 5))
        assertTrue(s.insertIntoDock("x1", 1))
        val a = s.arrange(installed, ::folderTile)
        assertEquals(listOf("d1", "x1", "d2", "d3"), a.dockKeys)
        assertNull(a.cells["x1"])
        assertEquals(5, a.cells["d4"])
        assertEquals(1, a.cells["x2"])
        // Inserting at the end appends after the existing dock apps.
        assertTrue(s.insertIntoDock("x2", 4))
        val b = s.arrange(installed, ::folderTile)
        assertEquals(listOf("d1", "x1", "d2", "d3", "x2"), b.dockKeys)
        assertNull(b.cells["x2"])
    }

    @Test fun insertOutOfFolderIntoDockKeepsTheFolderRule() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4", "x1", "x2") }
        val s = store("d1", "d2", "d3", "d4", "x1", "x2")
        val id = s.mergeAt("x1", "x2", "Folder")!!
        val folderKey = FOLDER_KEY_PREFIX + id
        s.arrange(installed, ::folderTile)
        assertTrue(s.dropOnCell("d4", 5))
        s.arrange(installed, ::folderTile)
        val folderCell = s.arrange(installed, ::folderTile).cells[folderKey]
        assertTrue(s.insertOutOfFolderIntoDock("x1", 1))
        val a = s.arrange(installed, ::folderTile)
        assertEquals(listOf("d1", "x1", "d2", "d3"), a.dockKeys)
        assertNull(a.cells["x1"])
        assertEquals(folderCell, a.cells["x2"])
        assertTrue(s.folders().isEmpty())
    }

    @Test fun moveInDockToOpensTheGapBetweenIcons() {
        val installed = apps.filter { it.key in setOf("d1", "d2", "d3", "d4") }
        val s = store("d1", "d2", "d3", "d4")
        assertEquals(listOf("d1", "d2", "d3", "d4"), s.arrange(installed, ::folderTile).dockKeys)
        assertTrue(s.moveInDockTo("d1", 2))
        assertEquals(listOf("d2", "d3", "d1", "d4"), s.arrange(installed, ::folderTile).dockKeys)
        assertTrue(s.moveInDockTo("d4", 0))
        assertEquals(listOf("d4", "d2", "d3", "d1"), s.arrange(installed, ::folderTile).dockKeys)
        assertFalse(s.moveInDockTo("d2", 1))
    }

    @Test fun tvDisabledStoreHasNoDockOrCells() {
        val s = LayoutStore(context, dissolveLoneFolder = false, defaultOrder = defaultOrder)
            .also { it.arrange(apps, ::folderTile) }
        val a = s.arrange(apps, ::folderTile)
        assertTrue(a.dockKeys.isEmpty())
        assertTrue(a.cells.isEmpty())
    }
}
