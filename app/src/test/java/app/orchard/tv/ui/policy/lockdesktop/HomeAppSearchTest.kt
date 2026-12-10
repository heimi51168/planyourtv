package app.orchard.tv.ui.policy.lockdesktop

import android.content.ComponentName
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.Folder
import app.orchard.tv.apps.TileArt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Home's app search: the parent Home and the child session's Home share it, searching the
 * very list the grid shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeAppSearchTest {
    // Through android.graphics: Compose's ImageBitmap(w, h) passes a color space Robolectric's Bitmap lacks.
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private fun app(pkg: String, label: String = pkg.substringAfterLast('.')) =
        AppEntry(pkg, label, ComponentName(pkg, "$pkg.Main"), leanback = true, removable = true, art = art)

    private fun folderTile(id: String, keys: List<String>): AppEntry {
        val folder = Folder(id, "Folder $id", keys)
        return AppEntry(
            packageName = "folder:$id",
            label = folder.name,
            component = ComponentName("app.orchard.tv", "app.orchard.tv.Folder"),
            leanback = true,
            removable = false,
            art = art,
            folder = folder,
        )
    }

    @Test
    fun aBlankQueryFindsNothing() {
        val apps = listOf(app("test.a"))
        assertTrue(searchHomeApps(apps, emptyMap(), "").isEmpty())
        assertTrue(searchHomeApps(apps, emptyMap(), "   ").isEmpty())
    }

    @Test
    fun theNameAndThePackageMatchWithoutCase() {
        val video = app("com.mi.videoplayer", "Video")
        val apps = listOf(app("test.other", "Other"), video)
        assertEquals(listOf("com.mi.videoplayer"), searchHomeApps(apps, emptyMap(), "video").map { it.packageName })
        assertEquals(listOf("com.mi.videoplayer"), searchHomeApps(apps, emptyMap(), "  VIDEO  ").map { it.packageName })
        assertEquals(listOf("com.mi.videoplayer"), searchHomeApps(apps, emptyMap(), "MI.VIDEO").map { it.packageName })
        // The label is what the user sees, so a Chinese name finds its app the same way.
        assertEquals(
            listOf("test.album"),
            searchHomeApps(listOf(app("test.album", "相册")), emptyMap(), "相册").map { it.packageName },
        )
    }

    @Test
    fun folderAppsAreListedAtTheFoldersPlaceAndTheFolderTileIsNotAResult() {
        val folder = folderTile("f1", listOf("test.b", "test.c"))
        val apps = listOf(app("test.a", "Video A"), folder, app("test.d", "Video D"))
        val folderApps = mapOf("f1" to listOf(app("test.b", "Video B"), app("test.c", "Video C")))
        // Home's order, with the folder's apps where the folder sits and in the folder's order.
        assertEquals(
            listOf("test.a", "test.b", "test.c", "test.d"),
            searchHomeApps(apps, folderApps, "video").map { it.packageName },
        )
        // The folder's tile opens a folder, not an app: its own name never appears as a hit.
        assertTrue(searchHomeApps(apps, folderApps, "folder").isEmpty())
    }

    @Test
    fun aFolderWithoutItsAppsFindsNothing() {
        val folder = folderTile("f1", listOf("test.b"))
        val apps = listOf(app("test.a", "Video A"), folder, app("test.d", "Video D"))
        // The grid draws the folder's apps from the same map; a folder with nothing to draw
        // cannot be searched into either.
        assertEquals(
            listOf("test.a", "test.d"),
            searchHomeApps(apps, emptyMap(), "video").map { it.packageName },
        )
    }

    @Test
    fun onlyTheAppsOnHomeAreOffered() {
        // A hidden app is not in Home's list, so the search cannot reach it even by its own name.
        val shown = app("test.shown", "Shown")
        assertTrue(searchHomeApps(listOf(shown), emptyMap(), "hidden").isEmpty())
        assertEquals(listOf("test.shown"), searchHomeApps(listOf(shown), emptyMap(), "shown").map { it.packageName })
    }
}