package app.orchard.tv.ui.policy.lockdesktop

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.apps.Folder
import app.orchard.tv.apps.LayoutStore
import app.orchard.tv.apps.TileArt
import app.orchard.tv.apps.folderEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The single drop decision both the TV's move mode and the phone's finger drag make: a short drop
 * moves the icon to the target's slot, a held drop folds it into a folder, and a folder tile is
 * only ever moved, never nested. The decision runs against the same Home layout store the
 * launcher uses; the phone's dissolve-lone-folder rule and the TV's keep-it rule both come from
 * that store, not from this test or the desktop.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LockDockDropTest {
    private val context = RuntimeEnvironment.getApplication()
    private val seed = listOf("test.a", "test.b", "test.c", "test.d")
    private val a = seed[0]
    private val b = seed[1]
    private val c = seed[2]
    private val d = seed[3]

    // Through android.graphics: Compose's ImageBitmap(w, h) passes a color space Robolectric's
    // Bitmap lacks (same workaround as LockDockModelTest).
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private val installed by lazy { seed.map(::app) }

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("layout", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun app(pkg: String) = AppEntry(
        pkg,
        pkg.substringAfterLast('.'),
        ComponentName(pkg, "$pkg.Main"),
        leanback = true,
        removable = true,
        art = art,
    )

    private fun folderTile(folder: app.orchard.tv.apps.Folder, @Suppress("UNUSED_PARAMETER") inside: List<AppEntry>) =
        folderEntry(folder, art)

    /** The child desktop's port backed by Aerial's own LayoutStore, as production delegates to HomeViewModel. */
    private inner class TestLayout(dissolveLoneFolder: Boolean) : ChildDesktopLayout {
        private val store = LayoutStore(context, dissolveLoneFolder).also {
            it.arrange(installed, this@LockDockDropTest::folderTile)
        }

        override val home: List<AppEntry>
            get() = store.arrange(installed, this@LockDockDropTest::folderTile).home

        override val folderApps: Map<String, List<AppEntry>>
            get() = store.arrange(installed, this@LockDockDropTest::folderTile).folders

        override fun folders(): List<Folder> = store.folders()

        /** A new folder holding [key], returning its raw id, as the menu's New folder does. */
        fun newFolder(key: String): String = store.putInFolder(key, null, "Kids")

        fun homeKeys(): List<String> = home.map { it.key }

        override fun move(sourceKey: String, targetKey: String) = store.move(sourceKey, targetKey)

        override fun moveOutOfFolder(sourceKey: String, targetKey: String) {
            store.moveOutOfFolder(sourceKey, targetKey)
        }

        // HomeViewModel drops return the folder's tile key ("folder:<id>"), not the raw id.
        override fun mergeInto(sourceKey: String, targetKey: String): String? =
            store.mergeInto(sourceKey, targetKey, "Kids")?.let { FOLDER_KEY_PREFIX + it }

        override fun mergeOutOfFolder(sourceKey: String, targetKey: String): String? =
            store.mergeOutOfFolder(sourceKey, targetKey, "Kids")?.let { FOLDER_KEY_PREFIX + it }

        override fun putInFolder(sourceKey: String, folderId: String?): String =
            FOLDER_KEY_PREFIX + store.putInFolder(sourceKey, folderId, "Kids")

        override fun moveInFolder(sourceKey: String, targetKey: String) =
            store.moveInFolder(sourceKey, targetKey)

        override fun takeOutOfFolder(sourceKey: String) = store.takeOutOfFolder(sourceKey)

        override fun renameFolder(folderId: String, name: String) = store.renameFolder(folderId, name)

        override fun dissolveFolder(folderId: String) = store.ungroup(folderId)

        override fun hide(sourceKey: String) = store.hide(sourceKey)

        // The menu's remaining Home rows do not touch the arrangement.
        override fun resetIcon(sourceKey: String) = Unit

        override fun appEntry(key: String): AppEntry? = installed.firstOrNull { it.key == key }

        override fun chooseBootTarget(packageName: String?, sourceId: String?) = Unit

        override fun unpinSource(sourceKey: String) = Unit

        fun folderItem(id: String): LockDockItem.FolderItem {
            val folder = folders().first { it.id == id }
            val children = folder.apps.map { pkg ->
                LockDockApp(installed.first { it.key == pkg }, LockDockCategory.UNLIMITED, true)
            }
            return LockDockItem.FolderItem(folder, children, folderEntry(folder, art))
        }
    }

    /** The phone rule: a folder left with one app dissolves (LayoutStore's phone behaviour). */
    private fun store() = TestLayout(dissolveLoneFolder = true)

    /** The TV rule: a folder keeps its tile down to one app (LayoutStore's TV behaviour). */
    private fun tvStore() = TestLayout(dissolveLoneFolder = false)

    private fun appItem(pkg: String) =
        LockDockItem.App(app(pkg), LockDockCategory.UNLIMITED, enabled = true)

    private fun folderKey(id: String) = FOLDER_KEY_PREFIX + id

    @Test
    fun aShortDropOnAnotherAppMovesTheIconToItsSlot() {
        val s = store()
        val result = requireNotNull(s.applyDrop(d, null, appItem(b), merge = false))
        assertTrue(result.changed)
        assertNull(result.madeFolderKey)
        assertEquals(b, result.targetKey)
        assertEquals(listOf(a, d, b, c), s.homeKeys())
    }

    @Test
    fun aHeldDropOnAnotherAppMakesATargetFirstFolder() {
        val s = store()
        val result = requireNotNull(s.applyDrop(d, null, appItem(b), merge = true))
        val made = requireNotNull(result.madeFolderKey)
        assertTrue(result.changed)
        // The drop reports the tile it landed on; the new folder is what the caller focuses next.
        assertEquals(b, result.targetKey)
        assertEquals(listOf(b, d), s.folders().single().apps)
        assertEquals(listOf(a, made, c), s.homeKeys())
    }

    @Test
    fun aShortDropOnAFolderPutsTheAppInside() {
        val s = store()
        val id = s.newFolder(b)
        val result = requireNotNull(s.applyDrop(d, null, s.folderItem(id), merge = false))
        assertTrue(result.changed)
        assertNull(result.madeFolderKey)
        assertEquals(folderKey(id), result.targetKey)
        assertEquals(listOf(b, d), s.folders().single().apps)
        assertEquals(listOf(a, folderKey(id), c), s.homeKeys())
    }

    @Test
    fun aFolderTileOnlyEverMovesItNeverFolds() {
        val s = store()
        val id = s.newFolder(b)
        val result = requireNotNull(
            s.applyDrop(folderKey(id), null, appItem(c), merge = true),
        )
        assertTrue(result.changed)
        assertNull(result.madeFolderKey)
        assertEquals(c, result.targetKey)
        assertEquals(listOf(a, c, folderKey(id), d), s.homeKeys())
        assertEquals(listOf(b), s.folders().single().apps)
    }

    @Test
    fun aShortDropOutOfAFolderMovesTheAppToTheTargetsSlot() {
        val s = store()
        val id = s.newFolder(b)
        s.putInFolder(c, id)
        s.putInFolder(a, id)
        val result = requireNotNull(
            s.applyDrop(b, folderKey(id), appItem(d), merge = false),
        )
        assertTrue(result.changed)
        assertNull(result.madeFolderKey)
        assertEquals(d, result.targetKey)
        assertEquals(listOf(folderKey(id), b, d), s.homeKeys())
        assertEquals(listOf(c, a), s.folders().single().apps)
    }

    @Test
    fun aHeldDropOutOfAFolderMakesANewFolderAndDissolvesTheOldOne() {
        val s = store()
        val id = s.newFolder(b)
        s.putInFolder(c, id)
        val result = requireNotNull(
            s.applyDrop(b, folderKey(id), appItem(d), merge = true),
        )
        val made = requireNotNull(result.madeFolderKey)
        assertTrue(result.changed)
        // The old folder had one app left and dissolved, as every phone drag-out does.
        assertEquals(listOf(d, b), s.folders().single().apps)
        assertEquals(listOf(a, c, made), s.homeKeys())
    }

    @Test
    fun theTvKeepsTheOldFolderWhenAnAppIsCarriedOut() {
        val s = tvStore()
        val id = s.newFolder(b)
        s.putInFolder(c, id)
        val result = requireNotNull(
            s.applyDrop(b, folderKey(id), appItem(d), merge = true),
        )
        val made = requireNotNull(result.madeFolderKey)
        assertTrue(result.changed)
        // The TV keeps a folder left with one app, exactly as its own Home does.
        assertEquals(listOf(c), s.folders().first { it.id == id }.apps)
        assertEquals(listOf(d, b), s.folders().first { it.id != id }.apps)
        assertEquals(listOf(a, folderKey(id), made), s.homeKeys())
    }

    @Test
    fun aHeldDropOutOfAFolderOntoAnotherFolderJoinsItInsteadOfNesting() {
        val s = store()
        val first = s.newFolder(b)
        s.putInFolder(a, first)
        val second = s.newFolder(c)
        val result = requireNotNull(
            s.applyDrop(a, folderKey(first), s.folderItem(second), merge = true),
        )
        assertTrue(result.changed)
        assertNull(result.madeFolderKey)
        assertEquals(folderKey(second), result.targetKey)
        assertEquals(listOf(c, a), s.folders().single().apps)
        assertEquals(listOf(b, folderKey(second), d), s.homeKeys())
    }

    @Test
    fun aDropOnTheIconItselfOrItsSourceFolderMeansNothing() {
        val s = store()
        assertNull(s.applyDrop(a, null, appItem(a), merge = true))
        val id = s.newFolder(b)
        assertNull(s.applyDrop(b, folderKey(id), s.folderItem(id), merge = true))
        assertNull(s.applyDrop(b, folderKey(id), s.folderItem(id), merge = false))
        assertEquals(listOf(a, folderKey(id), c, d), s.homeKeys())
    }

    @Test
    fun aFixedActionCardIsNeverADropTarget() {
        val s = store()
        val action = LockDockItem.Action(
            LockDockSlot(LockDockId.QUIZ, 0, "quiz", "", enabled = true),
            app("action.quiz"),
        )
        assertNull(s.applyDrop(a, null, action, merge = true))
        assertNull(s.applyDrop(a, null, action, merge = false))
        assertEquals(seed, s.homeKeys())
    }

    // The menu's own rows, as Home's tile menu offers them: new folder, move out, in-folder move,
    // rename and dissolve. They all run on the same Home arrangement as the drags above.

    @Test
    fun aMenuNewFolderTakesTheAppsPlaceAndReportsItsKey() {
        val s = store()
        val key = s.putInFolder(b, null)
        assertEquals(folderKey(s.folders().single().id), key)
        assertEquals(listOf(a, key, c, d), s.homeKeys())
        assertEquals(listOf(b), s.folders().single().apps)
    }

    @Test
    fun aMenuMoveOutLeavesTheFolderInPlaceAndTheAppJustAfterIt() {
        val s = tvStore()
        val id = s.newFolder(b)
        s.putInFolder(c, id)
        s.takeOutOfFolder(b)
        // The TV keeps a folder left with one app, and the app out sits right after it.
        assertEquals(listOf(c), s.folders().single().apps)
        assertEquals(listOf(a, folderKey(id), b, d), s.homeKeys())
    }

    @Test
    fun aMenuMoveReordersInsideTheFolderWithoutTouchingHome() {
        val s = store()
        val id = s.newFolder(a)
        s.putInFolder(b, id)
        s.putInFolder(c, id)
        // Moving c two slots left lands it where a was, as Home's moveBy(-2) does.
        s.moveInFolder(c, a)
        assertEquals(listOf(c, a, b), s.folders().single().apps)
        assertEquals(listOf(folderKey(id), d), s.homeKeys())
    }

    @Test
    fun aMenuRenamesThenDissolvesTheFolderWithItsAppsTakingItsPlace() {
        val s = tvStore()
        val id = s.newFolder(b)
        s.putInFolder(c, id)
        s.renameFolder(id, "学习")
        assertEquals("学习", s.folders().single().name)
        s.dissolveFolder(id)
        assertTrue(s.folders().isEmpty())
        assertEquals(listOf(a, b, c, d), s.homeKeys())
    }
}