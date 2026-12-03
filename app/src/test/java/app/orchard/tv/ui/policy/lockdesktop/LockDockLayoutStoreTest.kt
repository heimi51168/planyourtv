package app.orchard.tv.ui.policy.lockdesktop

import android.content.Context
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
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

/** The child desktop's own order and folders, isolated from the parent Home's "layout" prefs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LockDockLayoutStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val seed = listOf("com.test.a", "com.test.b", "com.test.c", "com.test.d")
    private val a = seed[0]
    private val b = seed[1]
    private val c = seed[2]
    private val d = seed[3]

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(LockDockLayoutStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("layout", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store(keys: List<String> = seed) =
        LockDockLayoutStore(context).also { it.arrange(keys) }

    private fun LockDockLayoutStore.home(visible: Collection<String> = seed): List<String> =
        visibleHome(visible.toSet()).map { it.key }

    private fun LockDockLayoutStore.savedHome(): List<String> = current().home.map { it.key }

    private fun folderKey(id: String) = FOLDER_KEY_PREFIX + id

    private fun writeChildState(order: List<String>, foldersJson: String) {
        context.getSharedPreferences(LockDockLayoutStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("order", order.joinToString(","))
            .putString("folders", foldersJson)
            .putBoolean("initialized", true)
            .commit()
    }

    @Test
    fun firstArrangeKeepsThePolicyOrderRatherThanSorting() {
        val s = LockDockLayoutStore(context)
        s.arrange(listOf("com.test.z", "com.test.a", "com.test.m"))
        assertEquals(
            listOf("com.test.z", "com.test.a", "com.test.m"),
            s.home(listOf("com.test.z", "com.test.a", "com.test.m")),
        )
    }

    @Test
    fun firstArrangeDropsDuplicatesAndFixedActionKeys() {
        val s = LockDockLayoutStore(context)
        s.arrange(listOf("com.test.z", "com.test.a", "com.test.z", "folder:9", "action:QUIZ"))
        assertEquals(listOf("com.test.z", "com.test.a", "action:QUIZ"), s.savedHome())
    }

    @Test
    fun anEmptyFirstSeedIsThePolicyStillLoading() {
        val s = LockDockLayoutStore(context)
        s.arrange(emptyList())
        assertEquals(emptyList<String>(), s.savedHome())
        // The first real seed is then taken whole, in its own order.
        s.arrange(seed)
        assertEquals(seed, s.savedHome())
    }

    @Test
    fun newAppsAppendAndMissingAppsKeepTheirPlace() {
        val s = store()
        s.move(d, a)
        assertEquals(listOf(d, a), s.home(listOf(d, a)))
        val e = "com.test.e"
        s.arrange(listOf(d, a, c, e))
        assertEquals(listOf(d, a, b, c, e), s.savedHome())
        assertEquals(listOf(d, a, c, e), s.home(listOf(d, a, c, e)))
    }

    @Test
    fun reArrangingDoesNotReorderKnownApps() {
        val s = store()
        s.move(d, a)
        s.arrange(seed)
        assertEquals(listOf(d, a, b, c), s.home())
    }

    @Test
    fun anAppInsideAFolderIsNotAppendedAgainAtTheTopLevel() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.arrange(seed)
        assertEquals(listOf(a, folderKey(id), c, d), s.home())
        assertEquals(listOf(b), s.folders().single().apps)
    }

    @Test
    fun moveForwardTakesTheTargetsSlot() {
        val s = store()
        s.move(a, c)
        assertEquals(listOf(b, c, a, d), s.home())
    }

    @Test
    fun moveBackTakesTheTargetsSlot() {
        val s = store()
        s.move(d, b)
        assertEquals(listOf(a, d, b, c), s.home())
    }

    @Test
    fun moveOntoItselfOrAnUnknownKeyChangesNothing() {
        val s = store()
        s.move(b, b)
        s.move(b, "com.test.missing")
        s.move("com.test.missing", b)
        assertEquals(seed, s.home())
    }

    @Test
    fun droppingOneAppOnAnotherMakesATargetFirstFolder() {
        val s = store()
        val id = requireNotNull(s.mergeInto(d, b, "Kids"))
        assertEquals(listOf(a, folderKey(id), c), s.home())
        assertEquals(listOf(b, d), s.folders().single().apps)
    }

    @Test
    fun droppingAnAppOntoAFolderPutsItInside() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        assertEquals(id, s.mergeInto(d, folderKey(id), "Kids"))
        assertEquals(listOf(a, folderKey(id), c), s.home())
        assertEquals(listOf(b, d), s.folderHolding(d)?.apps)
    }

    @Test
    fun aFolderTileIsNeverDroppedIntoAnotherTile() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        assertNull(s.mergeInto(folderKey(id), a, "Other"))
        assertEquals(listOf(a, folderKey(id), c, d), s.home())
    }

    @Test
    fun anAppAlreadyInTheDestinationFolderIsLeftAlone() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        assertEquals(id, s.putInFolder(b, id, "Kids"))
        assertEquals(listOf(b), s.folders().single().apps)
        assertNull(s.mergeInto(b, a, "Other"))
    }

    @Test
    fun aNewFolderTakesTheAppsPlaceAndLaterAppsAppend() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        assertEquals(listOf(a, folderKey(id), c, d), s.home())
        s.putInFolder(d, id, "")
        assertEquals(listOf(a, folderKey(id), c), s.home())
        assertEquals(listOf(b, d), s.folders().single().apps)
    }

    @Test
    fun takingOneOfTwoOutDissolvesTheFolder() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        assertEquals(true, s.moveOutOfFolder(b, d))
        assertEquals(listOf(a, c, b, d), s.home())
        assertEquals(emptyList<Any>(), s.folders())
        assertNull(s.folderHolding(c))
    }

    @Test
    fun takingAnAppOutWithNoTargetJoinsTheEnd() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        assertEquals(true, s.moveOutOfFolder(b, null))
        assertEquals(listOf(a, c, d, b), s.home())
    }

    @Test
    fun droppingBackOnTheSourceFolderChangesNothing() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        assertEquals(false, s.moveOutOfFolder(b, folderKey(id)))
        assertEquals(false, s.moveOutOfFolder(a, d))
        assertEquals(listOf(a, folderKey(id), d), s.home())
    }

    @Test
    fun mergingAnAppOutOntoAHomeAppMakesAFolder() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        val made = requireNotNull(s.mergeOutOfFolder(b, a, "Other"))
        assertEquals(listOf(a, b), s.folders().single().apps)
        assertEquals(listOf(folderKey(made), c, d), s.home())
    }

    @Test
    fun mergingAnAppOutOntoAnotherFolderPutsItInside() {
        val s = store()
        val other = s.putInFolder(b, null, "Other")
        s.putInFolder(c, other, "")
        val kids = s.putInFolder(d, null, "Kids")
        s.putInFolder(a, kids, "")
        assertEquals(other, s.mergeOutOfFolder(a, folderKey(other), "Other"))
        assertEquals(listOf(b, c, a), s.folders().single().apps)
        assertEquals(listOf(folderKey(other), d), s.home())
    }

    @Test
    fun takingAnAppOutOfAFolderUsesThePhoneRule() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        s.putInFolder(d, id, "")
        s.takeOutOfFolder(b)
        assertEquals(listOf(a, folderKey(id), b), s.home())
        assertEquals(listOf(c, d), s.folders().single().apps)
    }

    @Test
    fun takingTheLastFolderAppOutDissolvesTheFolder() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.takeOutOfFolder(b)
        assertEquals(seed, s.home())
        assertEquals(emptyList<Any>(), s.folders())
        assertEquals(id, s.putInFolder(c, null, "Again"))
    }

    @Test
    fun ungroupPutsTheFoldersAppsInItsPlace() {
        val s = store()
        val id = s.putInFolder(c, null, "Kids")
        s.putInFolder(a, id, "")
        assertEquals(listOf(b, folderKey(id), d), s.home())
        s.ungroup(id)
        assertEquals(listOf(b, c, a, d), s.home())
        assertEquals(emptyList<Any>(), s.folders())
    }

    @Test
    fun aFolderWhoseChildrenAreAllHiddenShowsNoTileButKeepsThem() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        assertEquals(listOf(a, d), s.home(listOf(a, d)))
        assertEquals(listOf(a, folderKey(id), d), s.home(listOf(a, b, c, d)))
    }

    @Test
    fun aFolderWithOneVisibleChildStillShowsAsAFolder() {
        val s = store()
        val id = s.putInFolder(b, null, "Kids")
        s.putInFolder(c, id, "")
        val visible = s.visibleHome(setOf(b, d))
        assertEquals(listOf(folderKey(id), d), visible.map { it.key })
        assertEquals(listOf(b), visible.first().visibleChildren)
        assertEquals(listOf(b, c), s.folders().single().apps)
    }

    @Test
    fun theOrderAndFoldersOutliveTheStore() {
        val s = store()
        s.mergeInto(d, b, "Kids")
        s.move(a, c)
        val reopened = LockDockLayoutStore(context).also { it.arrange(seed) }
        assertEquals(s.savedHome(), reopened.savedHome())
        assertEquals(s.folders(), reopened.folders())
    }

    @Test
    fun theChildStoreNeverWritesTheParentLayout() {
        val parent = context.getSharedPreferences("layout", Context.MODE_PRIVATE)
        parent.edit().putString("order", "parent.app").commit()
        val s = store()
        s.putInFolder(b, null, "Kids")
        assertEquals("parent.app", parent.getString("order", null))
        assertFalse(parent.contains("folders"))
        assertTrue(
            context.getSharedPreferences(LockDockLayoutStore.PREFS_NAME, Context.MODE_PRIVATE)
                .contains("order"),
        )
    }

    @Test
    fun corruptFolderJsonDoesNotBreakSeeding() {
        writeChildState(listOf(a), "{not json")
        val s = LockDockLayoutStore(context).also { it.arrange(seed) }
        assertEquals(seed, s.savedHome())
        assertEquals(emptyList<Any>(), s.folders())
    }

    @Test
    fun duplicateOrderAndFolderKeysAreDeduplicated() {
        writeChildState(
            listOf(a, a, folderKey("1"), c, c),
            """[{"id":"1","name":"Kids","apps":["com.test.a","com.test.a","com.test.b"]}]""",
        )
        val s = LockDockLayoutStore(context)
        assertEquals(listOf(folderKey("1"), c), s.savedHome())
        assertEquals(listOf(a, b), s.folders().single().apps)
        assertEquals(
            listOf(folderKey("1"), c),
            s.visibleHome(setOf(a, b, c)).map { it.key },
        )
    }

    @Test
    fun anOrphanFolderKeyIsDroppedFromTheSavedOrder() {
        writeChildState(listOf(a, folderKey("9"), b), "[]")
        val s = LockDockLayoutStore(context)
        assertEquals(listOf(a, b), s.savedHome())
    }

    @Test
    fun anEmptyFolderIsKeptInTheStoreButNeverDrawn() {
        writeChildState(
            listOf(a, folderKey("1"), b),
            """[{"id":"1","name":"Empty","apps":[]}]""",
        )
        val s = LockDockLayoutStore(context)
        assertEquals(listOf(a, folderKey("1"), b), s.savedHome())
        assertEquals(listOf(a, b), s.home(listOf(a, b)))
    }
}