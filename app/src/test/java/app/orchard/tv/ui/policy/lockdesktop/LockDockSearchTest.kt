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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The phone desktop's app search: what it can find, in what order, and what it may not offer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LockDockSearchTest {
    // Through android.graphics: Compose's ImageBitmap(w, h) passes a color space Robolectric's Bitmap lacks.
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private fun app(pkg: String, label: String = pkg.substringAfterLast('.')) =
        AppEntry(pkg, label, ComponentName(pkg, "$pkg.Main"), leanback = true, removable = true, art = art)

    private fun action(id: LockDockId) = LockDockItem.Action(
        LockDockSlot(id, 0, id.name, "", enabled = true),
        app("action.${id.name.lowercase()}"),
    )

    private fun appItem(pkg: String, category: LockDockCategory, enabled: Boolean = true) =
        LockDockItem.App(app(pkg), category, enabled)

    private fun folderItem(folder: Folder, children: List<LockDockApp>) = LockDockItem.FolderItem(
        folder = folder,
        children = children,
        app = app(folder.key),
    )

    @Test
    fun onlyAppsAndNonEmptyFoldersMakeTheDesktopSearchable() {
        assertFalse(lockDockSearchable(emptyList()))
        assertFalse(lockDockSearchable(listOf(action(LockDockId.QUIZ), action(LockDockId.START))))
        // A folder whose children were all filtered out by the policy has nothing to find.
        assertFalse(lockDockSearchable(listOf(folderItem(Folder("1", "Kids", emptyList()), emptyList()))))
        assertTrue(lockDockSearchable(listOf(appItem("test.a", LockDockCategory.STUDY))))
        assertTrue(
            lockDockSearchable(
                listOf(
                    action(LockDockId.PARENT),
                    folderItem(
                        Folder("1", "Kids", listOf("test.b")),
                        listOf(LockDockApp(app("test.b"), LockDockCategory.GATEWAY)),
                    ),
                ),
            ),
        )
    }

    @Test
    fun aBlankQueryFindsNothing() {
        val items = listOf(appItem("test.a", LockDockCategory.STUDY))
        assertTrue(searchLockDockHits(items, "").isEmpty())
        assertTrue(searchLockDockHits(items, "   ").isEmpty())
    }

    @Test
    fun theLabelMatchesWithoutCaseAndAroundSpaces() {
        val video = appItem("com.mi.videoplayer", LockDockCategory.UNLIMITED)
        val items = listOf(appItem("test.other", LockDockCategory.GATEWAY), video)
        assertEquals(listOf("com.mi.videoplayer"), searchLockDockHits(items, "video").map { it.app.packageName })
        assertEquals(listOf("com.mi.videoplayer"), searchLockDockHits(items, "  VIDEO  ").map { it.app.packageName })
        // The label is what the child sees, so a Chinese name finds its app the same way.
        assertEquals(listOf("test.album"), lockDockHitsOf(app("test.album", "相册"), LockDockCategory.STUDY, "相册"))
        assertEquals(listOf("test.album"), lockDockHitsOf(app("test.album", "相册"), LockDockCategory.STUDY, "册"))
    }

    @Test
    fun thePackageNameMatchesToo() {
        val items = listOf(appItem("com.tencent.mm", LockDockCategory.GATEWAY))
        assertEquals(1, searchLockDockHits(items, "tencent").size)
        assertEquals(1, searchLockDockHits(items, "TENCENT.MM").size)
    }

    @Test
    fun aHitKeepsTheAppsCategoryAndEnabledState() {
        val items = listOf(
            appItem("test.quiz", LockDockCategory.GATEWAY, enabled = false),
            appItem("test.study", LockDockCategory.STUDY, enabled = true),
        )
        val hits = searchLockDockHits(items, "test.")
        assertEquals(
            listOf(LockDockCategory.GATEWAY, LockDockCategory.STUDY),
            hits.map { it.category },
        )
        // A disabled app is still listed, so the list can show it grayed out like its tile.
        assertEquals(listOf(false, true), hits.map { it.enabled })
    }

    @Test
    fun folderChildrenAreFoundAtTheFoldersPlaceInTheFolderOrder() {
        val folder = Folder("f1", "Kids", listOf("test.b", "test.c"))
        val items = listOf(
            appItem("test.a", LockDockCategory.GATEWAY),
            folderItem(
                folder,
                listOf(
                    LockDockApp(app("test.b", "Video"), LockDockCategory.STUDY),
                    LockDockApp(app("test.c", "Video Kids"), LockDockCategory.GATEWAY),
                ),
            ),
            appItem("test.d", LockDockCategory.UNLIMITED),
        )
        // Both folder children match, in the folder's order, before the desktop app after it.
        assertEquals(
            listOf("test.b", "test.c"),
            searchLockDockHits(items, "video").map { it.app.packageName },
        )
        assertEquals(
            listOf("test.d"),
            searchLockDockHits(items, "test.d").map { it.app.packageName },
        )
    }

    @Test
    fun aHiddenFolderChildIsNotOffered() {
        // The folder tile carries only the children this learner can see; the search reads the
        // same list, so a child the policy dropped cannot be launched through it.
        val folder = Folder("f1", "Kids", listOf("test.visible"))
        val items = listOf(
            folderItem(folder, listOf(LockDockApp(app("test.visible"), LockDockCategory.STUDY))),
        )
        assertTrue(searchLockDockHits(items, "test.hidden").isEmpty())
        assertEquals(1, searchLockDockHits(items, "test.visible").size)
    }

    private fun lockDockHitsOf(app: AppEntry, category: LockDockCategory, query: String): List<String> =
        searchLockDockHits(listOf(LockDockItem.App(app, category, enabled = true)), query)
            .map { it.app.packageName }
}