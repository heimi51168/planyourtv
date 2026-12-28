package app.orchard.tv.apps

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The pad's independent fixed dock: default four, append/swap/remove and folder rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PadDockLayoutStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }
    private fun app(pkg: String, label: String = pkg.substringAfterLast('.')) = AppEntry(
        pkg, label, ComponentName(pkg, "$pkg.Main"),
        leanback = true, removable = true, art = art,
    )
    private val apps = listOf(app("test.a"), app("test.b"), app("test.c"), app("test.d"), app("test.e"), app("test.f"))
    private fun folderTile(f: Folder, inside: List<AppEntry>) = app(f.key, f.name)
    private fun store(): LayoutStore = LayoutStore(context, dissolveLoneFolder = true, dockEnabled = true)
        .also { it.arrange(apps, ::folderTile) }
    private fun LayoutStore.home(keys: List<String> = apps.map { it.key }) =
        arrange(apps, ::folderTile).home.map { it.key }

    @Test fun defaultDockIsTheFirstFourAndHomeOrderIsUnchanged() {
        val s = store()
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d"), arrangement.dockKeys)
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d", "test.e", "test.f"), arrangement.home.map { it.key })
    }

    @Test fun appendToDockMovesTheAppToTheDockPrefixAndKeepsTheRest() {
        val s = store()
        assertTrue(s.addToDock("test.f"))
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d", "test.f"), arrangement.dockKeys)
        assertEquals(
            listOf("test.a", "test.b", "test.c", "test.d", "test.f", "test.e"),
            arrangement.home.map { it.key },
        )
        assertFalse(s.addToDock("test.f"))
    }

    @Test fun swapIntoDockReplacesTheSlotAndPutsTheOldDockTileInTheGridSpot() {
        val s = store()
        assertTrue(s.swapIntoDock("test.e", "test.b"))
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.a", "test.e", "test.c", "test.d"), arrangement.dockKeys)
        assertEquals(
            listOf("test.a", "test.e", "test.c", "test.d", "test.b", "test.f"),
            arrangement.home.map { it.key },
        )
    }

    @Test fun moveOutOfDockToTargetPlacesTheTileAtTheGridSlot() {
        val s = store()
        assertTrue(s.moveOutOfDockTo("test.a", "test.e"))
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.b", "test.c", "test.d"), arrangement.dockKeys)
        assertEquals(
            listOf("test.b", "test.c", "test.d", "test.e", "test.a", "test.f"),
            arrangement.home.map { it.key },
        )
    }

    @Test fun moveInDockReordersOnlyTheDock() {
        val s = store()
        assertTrue(s.moveInDock("test.d", "test.a"))
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.d", "test.a", "test.b", "test.c"), arrangement.dockKeys)
        assertEquals(listOf("test.e", "test.f"), arrangement.home.drop(4).map { it.key })
    }

    @Test fun activeDockTileLeavingToTheGridLosesItsDockSlot() {
        val s = store()
        assertTrue(s.moveOutOfDockToEnd("test.b"))
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.a", "test.c", "test.d"), arrangement.dockKeys)
        assertEquals(listOf("test.a", "test.c", "test.d", "test.e", "test.f", "test.b"),
            arrangement.home.map { it.key })
    }

    @Test fun mergingAGridAppIntoADockTileKeepsTheFolderInTheDock() {
        val s = store()
        val id = s.mergeInto("test.f", "test.b", "folder")!!
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(FOLDER_KEY_PREFIX + id, arrangement.dockKeys[1])
        assertEquals(4, arrangement.dockKeys.size)
        assertEquals(listOf("test.e"), arrangement.home.drop(4).map { it.key })
    }

    @Test fun mergingADockAppIntoAGridTileTakesItOutOfTheDock() {
        val s = store()
        s.mergeInto("test.c", "test.e", "folder")!!
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.a", "test.b", "test.d"), arrangement.dockKeys)
        val folderKey = arrangement.home.first { it.key.startsWith(FOLDER_KEY_PREFIX) }.key
        assertEquals(
            listOf("test.e", "test.c"),
            arrangement.folders[folderKey.removePrefix(FOLDER_KEY_PREFIX)].orEmpty().map { it.key },
        )
        assertEquals(listOf("test.a", "test.b", "test.d", folderKey, "test.f"), arrangement.home.map { it.key })
    }

    @Test fun hidingADockAppRemovesItsDockMembership() {
        val s = store()
        s.hide("test.b")
        val arrangement = s.arrange(apps, ::folderTile)
        assertEquals(listOf("test.a", "test.c", "test.d"), arrangement.dockKeys)
    }

    @Test fun phoneAndTvStoresIgnoreDockAndKeepTheOldOrder() {
        val s = LayoutStore(context, dissolveLoneFolder = true).also { it.arrange(apps, ::folderTile) }
        assertFalse(s.addToDock("test.f"))
        val arrangement = s.arrange(apps, ::folderTile)
        assertTrue(arrangement.dockKeys.isEmpty())
        assertEquals(apps.map { it.key }, arrangement.home.map { it.key })
    }
}
