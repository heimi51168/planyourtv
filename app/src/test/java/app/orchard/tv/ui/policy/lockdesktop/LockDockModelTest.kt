package app.orchard.tv.ui.policy.lockdesktop

import android.content.ComponentName
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.Folder
import app.orchard.tv.apps.TileArt
import app.orchard.tv.apps.folderEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The lock desktop's catalog, its category priority and the items built from the saved layout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LockDockModelTest {
    // Through android.graphics: Compose's ImageBitmap(w, h) passes a color space Robolectric's Bitmap lacks.
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private fun app(pkg: String) =
        AppEntry(pkg, pkg.substringAfterLast('.'), ComponentName(pkg, "$pkg.Main"), leanback = true, removable = true, art = art)

    private fun action(id: LockDockId, enabled: Boolean = true) = LockDockItem.Action(
        LockDockSlot(id, 0, id.name, "", enabled),
        app("action.${id.name.lowercase()}"),
    )

    private fun fakeFolderEntry(folder: Folder, children: List<LockDockApp>) = app(folder.key)

    @Test
    fun theStricterCategoryWinsWhenAnAppIsListedTwice() {
        val a = app("test.a")
        val b = app("test.b")
        val c = app("test.c")
        val catalog = buildLockDockCatalog(
            gatewayApps = listOf(a, b),
            gatewayEnabled = false,
            studyApps = listOf(b),
            unlimitedApps = listOf(c, a),
        )
        // Study over unlimited over gateway.
        assertEquals(LockDockCategory.STUDY, catalog.apps.getValue("test.b").category)
        assertEquals(LockDockCategory.UNLIMITED, catalog.apps.getValue("test.a").category)
        // A gateway-only app keeps the gateway entry, disabled with the quiz.
        val d = app("test.d")
        val withD = buildLockDockCatalog(listOf(d), false, emptyList(), emptyList())
        assertEquals(LockDockCategory.GATEWAY, withD.apps.getValue("test.d").category)
        assertFalse(withD.apps.getValue("test.d").enabled)
    }

    @Test
    fun homeOrderAndThePolicyFilterDecideWhichTilesAreDrawn() {
        val a = app("test.a")
        val b = app("test.b")
        val c = app("test.c")
        val hidden = app("test.hidden")
        val folder = Folder("1", "Kids", listOf(b.packageName, c.packageName, hidden.packageName))
        val slots = visibleLockSlots(
            home = listOf(folderEntry(folder, art), a),
            folderApps = mapOf(folder.id to listOf(b, c, hidden)),
            visibleKeys = setOf(a.packageName, b.packageName, c.packageName),
        )
        // Home's order is kept, and the folder carries only the apps this member may see.
        assertEquals(listOf(folder.key, a.packageName), slots.map { it.key })
        assertEquals(listOf(b.packageName, c.packageName), slots.first().visibleChildren)
        assertEquals(listOf(b.packageName, c.packageName), slots.first().folder?.apps)
    }

    @Test
    fun aFolderWithNoVisibleChildIsNotDrawn() {
        val a = app("test.a")
        val hidden = app("test.hidden")
        val folder = Folder("1", "Kids", listOf(hidden.packageName))
        val slots = visibleLockSlots(
            home = listOf(folderEntry(folder, art), a),
            folderApps = mapOf(folder.id to listOf(hidden)),
            visibleKeys = setOf(a.packageName),
        )
        assertEquals(listOf(a.packageName), slots.map { it.key })
    }

    @Test
    fun anAppThePolicyDoesNotListIsNotDrawn() {
        val listed = app("test.listed")
        val other = app("test.other")
        val slots = visibleLockSlots(
            home = listOf(other, listed),
            folderApps = emptyMap(),
            visibleKeys = setOf(listed.packageName),
        )
        assertEquals(listOf(listed.packageName), slots.map { it.key })
        assertNull(slots.single().folder)
    }

    @Test
    fun actionsComeFirstThenTheSavedAppsAndFolders() {
        val g = app("test.g")
        val s = app("test.s")
        val catalog = buildLockDockCatalog(listOf(g), true, listOf(s), emptyList())
        val folder = Folder("1", "Kids", listOf("test.g", "test.hidden"))
        val items = buildLockDockItems(
            listOf(action(LockDockId.QUIZ), action(LockDockId.START)),
            listOf(
                VisibleLockSlot("test.s", null, emptyList()),
                VisibleLockSlot(folder.key, folder, listOf("test.g")),
                // An app the policy just dropped: the store still has its key, nothing is drawn.
                VisibleLockSlot("test.missing", null, emptyList()),
            ),
            catalog,
            ::fakeFolderEntry,
        )
        assertEquals(
            listOf("action:QUIZ", "action:START", "app:test.s", folder.key),
            items.map { it.key },
        )
        val shown = items.last() as LockDockItem.FolderItem
        // The tile carries only the children this learner can see, in the folder's order.
        assertEquals(listOf("test.g"), shown.children.map { it.app.packageName })
        assertEquals(listOf("test.g"), shown.folder.apps)
    }

    @Test
    fun aFolderIsEnabledWhileOneOfItsChildrenIs() {
        val g = app("test.g")
        val s = app("test.s")
        // The quiz cannot open: its gateway children are disabled, the study child is not.
        val catalog = buildLockDockCatalog(listOf(g), false, listOf(s), emptyList())
        val folder = Folder("1", "Kids", listOf("test.g", "test.s"))
        val mixed = buildLockDockItems(
            emptyList(),
            listOf(VisibleLockSlot(folder.key, folder, listOf("test.g", "test.s"))),
            catalog,
            ::fakeFolderEntry,
        ).single() as LockDockItem.FolderItem
        assertTrue(mixed.enabled)

        val gatewaysOnly = buildLockDockItems(
            emptyList(),
            listOf(VisibleLockSlot(folder.key, folder, listOf("test.g"))),
            catalog,
            ::fakeFolderEntry,
        ).single() as LockDockItem.FolderItem
        assertFalse(gatewaysOnly.enabled)
    }

    @Test
    fun anAppKeepsItsPolicyCategoryInsideAFolder() {
        val g = app("test.g")
        val s = app("test.s")
        val u = app("test.u")
        val catalog = buildLockDockCatalog(listOf(g), true, listOf(s), listOf(u))
        val folder = Folder("1", "Kids", listOf("test.g", "test.s", "test.u"))
        val item = buildLockDockItems(
            emptyList(),
            listOf(VisibleLockSlot(folder.key, folder, folder.apps)),
            catalog,
            ::fakeFolderEntry,
        ).single() as LockDockItem.FolderItem
        assertEquals(
            listOf(LockDockCategory.GATEWAY, LockDockCategory.STUDY, LockDockCategory.UNLIMITED),
            item.children.map { it.category },
        )
    }
}