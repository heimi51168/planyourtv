package app.orchard.tv.apps

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Home's order, folders and hidden apps as the user arranges them (HANDOFF: "自动化测试"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LayoutStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    // Through android.graphics: Compose's ImageBitmap(w, h) passes a color space Robolectric's Bitmap lacks.
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private fun app(pkg: String, label: String = pkg.substringAfterLast('.')) =
        AppEntry(pkg, label, ComponentName(pkg, "$pkg.Main"), leanback = true, removable = true, art = art)

    private val a = app("test.a")
    private val b = app("test.b")
    private val c = app("test.c")
    private val d = app("test.d")
    private val installed = listOf(a, b, c, d)

    private fun folderTile(f: Folder, apps: List<AppEntry>) = app(f.key, f.name)

    /** The keys of Home's tiles, a folder's as its key. */
    private fun LayoutStore.home(all: List<AppEntry> = installed) = arrange(all, ::folderTile).home.map { it.key }

    /** A store whose first arrangement is [installed] in label order (a, b, c, d). */
    private fun store() = LayoutStore(context, dissolveLoneFolder = true).also { it.home() }

    /** The same with the TV's rule: a folder keeps its tile even down to one app. */
    private fun tvStore() = LayoutStore(context).also { it.home() }

    @Test fun moveForwardTakesTheTargetsSlot() {
        val s = store()
        s.move("test.a", "test.c")
        assertEquals(listOf("test.b", "test.c", "test.a", "test.d"), s.home())
    }

    @Test fun moveBackTakesTheTargetsSlot() {
        val s = store()
        s.move("test.d", "test.b")
        assertEquals(listOf("test.a", "test.d", "test.b", "test.c"), s.home())
    }

    @Test fun moveOverAHiddenAppLandsOnTheVisibleSlot() {
        val s = store()
        s.hide("test.b")
        s.move("test.a", "test.c")
        assertEquals(listOf("test.c", "test.a", "test.d"), s.home())
        s.move("test.a", "test.c")
        assertEquals(listOf("test.a", "test.c", "test.d"), s.home())
    }

    @Test fun moveOntoItselfOrAnUnknownAppChangesNothing() {
        val s = store()
        s.move("test.b", "test.b")
        s.move("test.b", "test.missing")
        s.move("test.missing", "test.b")
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d"), s.home())
    }

    @Test fun theOrderOutlivesTheStore() {
        store().move("test.d", "test.a")
        assertEquals(listOf("test.d", "test.a", "test.b", "test.c"), LayoutStore(context).home())
    }

    @Test fun newAppsJoinAtTheEndAndMissingOnesKeepTheirPlace() {
        val s = store()
        s.move("test.d", "test.a")
        // b is updating: gone for now, back in its place after.
        assertEquals(listOf("test.d", "test.a", "test.c"), s.home(listOf(a, c, d)))
        val e = app("test.e")
        assertEquals(listOf("test.d", "test.a", "test.b", "test.c", "test.e"), s.home(installed + e))
    }

    @Test fun aNewFolderTakesTheAppsPlace() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        val folder = FOLDER_KEY_PREFIX + id
        assertEquals(listOf("test.a", folder, "test.c", "test.d"), s.home())
        s.putInFolder("test.d", id, "")
        assertEquals(listOf("test.a", folder, "test.c"), s.home())
        assertEquals(listOf("test.b", "test.d"), s.folderHolding("test.d")?.apps)
    }

    @Test fun takenOutOfAFolderTheAppSitsJustAfterIt() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        s.putInFolder("test.d", id, "")
        s.takeOutOfFolder("test.b")
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + id, "test.b"), s.home())
        assertNull(s.folderHolding("test.b"))
        assertEquals(listOf("test.c", "test.d"), s.folders().single().apps)
    }

    @Test fun takingOneOfTwoOutDissolvesTheFolder() {
        // The iPad rule: a folder down to one app is no folder, and that app takes its slot.
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        s.takeOutOfFolder("test.b")
        assertEquals(listOf("test.a", "test.c", "test.b", "test.d"), s.home())
        assertEquals(emptyList<Folder>(), s.folders())
        assertNull(s.folderHolding("test.c"))
    }

    @Test fun theTvKeepsAFolderDownToOneApp() {
        // Without the phone's rule the shared data layer behaves exactly as the TV always has:
        // the app sits after its folder and the folder stays until ungrouped.
        val s = tvStore()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        s.takeOutOfFolder("test.b")
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + id, "test.b", "test.d"), s.home())
        assertEquals(listOf("test.c"), s.folders().single().apps)
        s.ungroup(id)
        assertEquals(listOf("test.a", "test.c", "test.b", "test.d"), s.home())
    }

    @Test fun droppingOneAppOnAnotherMakesAFolder() {
        val s = store()
        val id = s.mergeInto("test.d", "test.b", "Kids")
        val folder = FOLDER_KEY_PREFIX + id
        assertEquals(listOf("test.a", folder, "test.c"), s.home())
        assertEquals(listOf("test.b", "test.d"), s.folders().single().apps)
    }

    @Test fun droppingAnAppOntoAFolderPutsItInside() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.mergeInto("test.d", FOLDER_KEY_PREFIX + id, "Kids")
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + id, "test.c"), s.home())
        assertEquals(listOf("test.b", "test.d"), s.folderHolding("test.d")?.apps)
    }

    @Test fun aFolderTileIsNeverDroppedIntoAnotherTile() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        assertNull(s.mergeInto(FOLDER_KEY_PREFIX + id, "test.a", "Other"))
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + id, "test.c", "test.d"), s.home())
    }

    @Test fun movingOneOfTwoOutOfAFolderDissolvesTheSource() {
        val s = store()
        val kids = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", kids, "")
        val other = s.putInFolder("test.a", null, "Other")
        s.putInFolder("test.b", other, "")
        // b left Kids, which had one app left: c takes the folder's place on Home.
        assertEquals(
            listOf(FOLDER_KEY_PREFIX + other, "test.c", "test.d"),
            s.home(),
        )
        assertEquals(listOf("test.a", "test.b"), s.folders().single().apps)
    }

    @Test fun anAppAlreadyInThatFolderIsLeftAlone() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        assertEquals(id, s.putInFolder("test.b", id, "Kids"))
        assertEquals(listOf("test.b"), s.folders().single().apps)
        // An app inside a folder has no Home slot to drag from; nothing to merge.
        assertNull(s.mergeInto("test.b", "test.a", "Other"))
    }

    @Test fun aMergeOutlivesTheStore() {
        store().mergeInto("test.d", "test.b", "Kids")
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + "1", "test.c"), LayoutStore(context).home())
    }

    @Test fun aFolderWhoseLastAppLeavesGoesAway() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.takeOutOfFolder("test.b")
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d"), s.home())
        assertEquals(emptyList<Folder>(), s.folders())
        // The id is gone too: a later folder does not find the old one.
        assertEquals(id, s.putInFolder("test.c", null, "Again"))
    }

    @Test fun ungroupPutsTheFoldersAppsInItsPlace() {
        val s = store()
        val id = s.putInFolder("test.c", null, "Kids")
        s.putInFolder("test.a", id, "")
        assertEquals(listOf("test.b", FOLDER_KEY_PREFIX + id, "test.d"), s.home())
        s.ungroup(id)
        assertEquals(listOf("test.b", "test.c", "test.a", "test.d"), s.home())
    }

    @Test fun aFolderOfHiddenAppsShowsNoTileButKeepsThem() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.hide("test.b")
        assertEquals(listOf("test.a", "test.c", "test.d"), s.home())
        s.unhide("test.b")
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + id, "test.c", "test.d"), s.home())
    }

    @Test fun moveInFolderReordersOnlyThatFolder() {
        val s = store()
        val id = s.putInFolder("test.a", null, "Kids")
        s.putInFolder("test.b", id, "")
        s.putInFolder("test.c", id, "")
        s.moveInFolder("test.a", "test.c")
        assertEquals(listOf("test.b", "test.c", "test.a"), s.folderHolding("test.a")?.apps)
        s.moveInFolder("test.a", "test.d") // d is on Home, not in the folder
        assertEquals(listOf("test.b", "test.c", "test.a"), s.folderHolding("test.a")?.apps)
    }

    @Test fun takingAnAppOutOntoAHomeTileTakesThatSlot() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        // Kids dissolves (one app left, which takes its slot); b lands where d was.
        assertEquals(true, s.moveOutOfFolder("test.b", "test.d"))
        assertEquals(listOf("test.a", "test.c", "test.b", "test.d"), s.home())
        assertEquals(emptyList<Folder>(), s.folders())
    }

    @Test fun anAppTakenOutBackwardsPushesTheTargetRight() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        assertEquals(true, s.moveOutOfFolder("test.c", "test.a"))
        assertEquals(listOf("test.c", "test.a", "test.b", "test.d"), s.home())
    }

    @Test fun theLastAppOutOfAFolderLandsOnTheTargetsSlot() {
        val s = store()
        s.putInFolder("test.b", null, "Kids")
        assertEquals(true, s.moveOutOfFolder("test.b", "test.d"))
        assertEquals(listOf("test.a", "test.c", "test.b", "test.d"), s.home())
        assertEquals(emptyList<Folder>(), s.folders())
    }

    @Test fun anAppTakenOutWithNoTargetJoinsTheEnd() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        assertEquals(true, s.moveOutOfFolder("test.b", null))
        assertEquals(listOf("test.a", "test.c", "test.d", "test.b"), s.home())
    }

    @Test fun droppingBackOnTheSourceFolderChangesNothing() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        assertEquals(false, s.moveOutOfFolder("test.b", FOLDER_KEY_PREFIX + id))
        assertEquals(false, s.moveOutOfFolder("test.a", "test.d")) // already on Home
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + id, "test.d"), s.home())
        assertEquals(listOf("test.b", "test.c"), s.folders().single().apps)
    }

    @Test fun mergingAnAppOutOntoAHomeAppMakesAFolder() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        val made = s.mergeOutOfFolder("test.b", "test.a", "Other")
        assertEquals(listOf("test.a", "test.b"), s.folders().single().apps)
        assertEquals(listOf(FOLDER_KEY_PREFIX + made, "test.c", "test.d"), s.home())
    }

    @Test fun mergingAnAppOutOntoAnotherFolderPutsItInside() {
        val s = store()
        val other = s.putInFolder("test.b", null, "Other")
        s.putInFolder("test.c", other, "")
        val kids = s.putInFolder("test.d", null, "Kids")
        s.putInFolder("test.a", kids, "")
        assertEquals(other, s.mergeOutOfFolder("test.a", FOLDER_KEY_PREFIX + other, "Other"))
        assertEquals(listOf("test.b", "test.c", "test.a"), s.folders().single().apps)
        // Kids had one app left: the folder dissolves and d takes its place.
        assertEquals(listOf(FOLDER_KEY_PREFIX + other, "test.d"), s.home())
    }

    @Test fun aDropOutOfAFolderOutlivesTheStore() {
        val s = store()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        s.moveOutOfFolder("test.b", "test.d")
        assertEquals(listOf("test.a", "test.c", "test.b", "test.d"), LayoutStore(context).home())
    }

    @Test fun theTvRuleKeepsItsFolderWhenAnAppIsDroppedOut() {
        // Without the phone's dissolve rule the shared data layer behaves as the TV always has:
        // the folder keeps its tile, the app lands in the target's slot.
        val s = tvStore()
        val id = s.putInFolder("test.b", null, "Kids")
        s.putInFolder("test.c", id, "")
        assertEquals(true, s.moveOutOfFolder("test.b", "test.d"))
        assertEquals(listOf("test.a", FOLDER_KEY_PREFIX + id, "test.b", "test.d"), s.home())
        assertEquals(listOf("test.c"), s.folders().single().apps)
    }

    @Test fun phoneDefaultOrderLeadsTheFirstRun() {
        val s = LayoutStore(
            context,
            dissolveLoneFolder = true,
            defaultOrder = listOf("test.c", "test.a"),
        )
        assertEquals(listOf("test.c", "test.a", "test.b", "test.d"), s.home())
    }

    @Test fun aListedAppInstalledLaterTakesItsDefaultSlot() {
        val garden = app("com.uxb.garden", "优小贝果园")
        val s = LayoutStore(
            context,
            dissolveLoneFolder = true,
            defaultOrder = listOf("test.a", garden.key),
        )
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d"), s.home())
        // The orchard app arrives after remote-management binding: it takes the slot after the
        // listed apps already on Home, ahead of the rest, without moving the saved order after it.
        assertEquals(
            listOf("test.a", garden.key, "test.b", "test.c", "test.d"),
            s.home(installed + garden),
        )
    }

    @Test fun aSavedOrderIsNotRewrittenByTheDefaultOrder() {
        LayoutStore(context, dissolveLoneFolder = true).also { it.home() }
        val s = LayoutStore(
            context,
            dissolveLoneFolder = true,
            defaultOrder = listOf("test.d", "test.c"),
        )
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d"), s.home())
    }

    @Test fun userMovesOutliveTheDefaultOrder() {
        val s = LayoutStore(
            context,
            dissolveLoneFolder = true,
            defaultOrder = listOf("test.d", "test.a"),
        ).also { it.home() }
        assertTrue(s.home() == listOf("test.d", "test.a", "test.b", "test.c"))
        s.move("test.b", "test.d")
        assertEquals(
            listOf("test.b", "test.d", "test.a", "test.c"),
            LayoutStore(
                context,
                dissolveLoneFolder = true,
                defaultOrder = listOf("test.d", "test.a"),
            ).home(),
        )
    }

    @Test fun firstRunPutsStreamingFirstAndSettingsLast() {
        val youtube = app("com.google.android.youtube.tv", "YouTube")
        val settings = app("com.android.tv.settings", "Settings")
        val other = app("test.other", "Another")
        val home = LayoutStore(context).home(listOf(settings, other, youtube))
        assertEquals(listOf(youtube.key, other.key, settings.key), home)
    }

    @Test fun firstRunHidesAospSettingsBesideXiaomis() {
        val aosp = app("com.android.tv.settings", "Settings")
        val xiaomi = app("com.xiaomi.mitv.settings", "设置")
        val arrangement = LayoutStore(context).arrange(listOf(aosp, xiaomi), ::folderTile)
        assertEquals(listOf(xiaomi.key), arrangement.home.map { it.key })
        assertEquals(listOf(aosp.key), arrangement.hidden.map { it.key })
    }
}
