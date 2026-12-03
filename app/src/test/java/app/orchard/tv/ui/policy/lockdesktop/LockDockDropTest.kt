package app.orchard.tv.ui.policy.lockdesktop

import android.content.ComponentName
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.apps.TileArt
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
 * only ever moved, never nested.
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

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(LockDockLayoutStore.PREFS_NAME, android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = LockDockLayoutStore(context).also { it.arrange(seed) }

    private fun app(pkg: String) = AppEntry(
        pkg,
        pkg.substringAfterLast('.'),
        ComponentName(pkg, "$pkg.Main"),
        leanback = true,
        removable = true,
        art = art,
    )

    private fun appItem(pkg: String) =
        LockDockItem.App(app(pkg), LockDockCategory.UNLIMITED, enabled = true)

    private fun LockDockLayoutStore.folderItem(id: String): LockDockItem.FolderItem {
        val folder = folders().first { it.id == id }
        val children = folder.apps.map { LockDockApp(app(it), LockDockCategory.UNLIMITED, true) }
        return LockDockItem.FolderItem(folder, children, app(folder.key))
    }

    private fun LockDockLayoutStore.home(): List<String> = current().home.map { it.key }

    private fun folderKey(id: String) = FOLDER_KEY_PREFIX + id

    @Test
    fun aShortDropOnAnotherAppMovesTheIconToItsSlot() {
        val s = store()
        val result = requireNotNull(s.applyDrop(d, null, appItem(b), merge = false) { "Kids" })
        assertTrue(result.changed)
        assertNull(result.madeFolderId)
        assertEquals(b, result.targetKey)
        assertEquals(listOf(a, d, b, c), s.home())
    }

    @Test
    fun aHeldDropOnAnotherAppMakesATargetFirstFolder() {
        val s = store()
        val result = requireNotNull(s.applyDrop(d, null, appItem(b), merge = true) { "Kids" })
        val made = requireNotNull(result.madeFolderId)
        assertTrue(result.changed)
        // The drop reports the tile it landed on; the new folder is what the caller focuses next.
        assertEquals(b, result.targetKey)
        assertEquals(listOf(b, d), s.folders().single().apps)
        assertEquals(listOf(a, folderKey(made), c), s.home())
    }

    @Test
    fun aShortDropOnAFolderPutsTheAppInside() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        val result = requireNotNull(s.applyDrop(d, null, s.folderItem(id), merge = false) { "Other" })
        assertTrue(result.changed)
        assertNull(result.madeFolderId)
        assertEquals(folderKey(id), result.targetKey)
        assertEquals(listOf(b, d), s.folders().single().apps)
        assertEquals(listOf(a, folderKey(id), c), s.home())
    }

    @Test
    fun aFolderTileOnlyEverMovesItNeverFolds() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        val result = requireNotNull(
            s.applyDrop(folderKey(id), null, appItem(c), merge = true) { "Other" },
        )
        assertTrue(result.changed)
        assertNull(result.madeFolderId)
        assertEquals(c, result.targetKey)
        assertEquals(listOf(a, c, folderKey(id), d), s.home())
        assertEquals(listOf(b), s.folders().single().apps)
    }

    @Test
    fun aShortDropOutOfAFolderMovesTheAppToTheTargetsSlot() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        s.putInFolder(a, id, "")
        val result = requireNotNull(
            s.applyDrop(b, folderKey(id), appItem(d), merge = false) { "Other" },
        )
        assertTrue(result.changed)
        assertNull(result.madeFolderId)
        assertEquals(d, result.targetKey)
        assertEquals(listOf(folderKey(id), b, d), s.home())
        assertEquals(listOf(c, a), s.folders().single().apps)
    }

    @Test
    fun aHeldDropOutOfAFolderMakesANewFolderAndDissolvesTheOldOne() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        val result = requireNotNull(
            s.applyDrop(b, folderKey(id), appItem(d), merge = true) { "Other" },
        )
        val made = requireNotNull(result.madeFolderId)
        assertTrue(result.changed)
        // The old folder had one app left and dissolved, as every phone drag-out does.
        assertEquals(listOf(d, b), s.folders().single().apps)
        assertEquals(listOf(a, c, folderKey(made)), s.home())
    }

    @Test
    fun aHeldDropOutOfAFolderOntoAnotherFolderJoinsItInsteadOfNesting() {
        val s = store()
        val first = s.putInFolder(b, null, "Kids")
        s.putInFolder(a, first, "")
        val second = s.putInFolder(c, null, "Other")
        val result = requireNotNull(
            s.applyDrop(a, folderKey(first), s.folderItem(second), merge = true) { "More" },
        )
        assertTrue(result.changed)
        assertNull(result.madeFolderId)
        assertEquals(folderKey(second), result.targetKey)
        assertEquals(listOf(c, a), s.folders().single().apps)
        assertEquals(listOf(b, folderKey(second), d), s.home())
    }

    @Test
    fun aDropOnTheIconItselfOrItsSourceFolderMeansNothing() {
        val s = store()
        assertNull(s.applyDrop(a, null, appItem(a), merge = true) { "Kids" })
        val id = s.putInFolder(b, null, "Kids")
        assertNull(s.applyDrop(b, folderKey(id), s.folderItem(id), merge = true) { "Kids" })
        assertNull(s.applyDrop(b, folderKey(id), s.folderItem(id), merge = false) { "Kids" })
        assertEquals(listOf(a, folderKey(id), c, d), s.home())
    }

    @Test
    fun aFixedActionCardIsNeverADropTarget() {
        val s = store()
        val action = LockDockItem.Action(
            LockDockSlot(LockDockId.QUIZ, 0, "quiz", "", enabled = true),
            app("action.quiz"),
        )
        assertNull(s.applyDrop(a, null, action, merge = true) { "Kids" })
        assertNull(s.applyDrop(a, null, action, merge = false) { "Kids" })
        assertEquals(seed, s.home())
    }
}