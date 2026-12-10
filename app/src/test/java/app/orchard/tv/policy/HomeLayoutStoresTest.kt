package app.orchard.tv.policy

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.Folder
import app.orchard.tv.apps.LayoutStore
import app.orchard.tv.apps.TileArt
import app.orchard.tv.apps.folderEntry
import com.planyourtv.policy.GuardStatus
import com.planyourtv.policy.PolicyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The layout data plane: scoped Aerial stores must not see each other, and a scope switch must
 * stay pending until the launcher commits it with the new arrangement.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeLayoutStoresTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    // Through android.graphics: Compose's ImageBitmap(w, h) passes a color space Robolectric's
    // Bitmap lacks (same workaround as LayoutStoreTest).
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        .let { TileArt(it, null, Rect.Zero, Color.Black, it) }

    private fun entry(pkg: String) =
        AppEntry(pkg, pkg.substringAfterLast('.'), ComponentName(pkg, "$pkg.Main"), leanback = true, removable = true, art = art)

    private val a = entry("test.a")
    private val b = entry("test.b")
    private val c = entry("test.c")
    private val d = entry("test.d")
    private val installed = listOf(a, b, c, d)

    private fun folderTile(folder: Folder, @Suppress("UNUSED_PARAMETER") apps: List<AppEntry>) =
        folderEntry(folder, art)

    private fun keys(store: LayoutStore): List<String> =
        store.arrange(installed, ::folderTile).home.map { it.key }

    private fun store(prefix: String): LayoutStore =
        LayoutStore(ScopedPrefsContext(context, prefix)).also { it.arrange(installed, ::folderTile) }

    @Before
    fun clearPrefs() {
        listOf("layout", "scope_a_layout", "scope_b_layout", "scope_folder_layout")
            .forEach { name ->
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            }
    }

    @Test
    fun scopedStoresKeepTheirOwnOrder() {
        val first = store("scope_a_")
        val second = store("scope_b_")

        first.move("test.d", "test.a")

        assertEquals(listOf("test.d", "test.a", "test.b", "test.c"), keys(first))
        assertEquals(listOf("test.a", "test.b", "test.c", "test.d"), keys(second))
    }

    @Test
    fun aChildStoreDoesNotTouchTheOwnerLayout() {
        val owner = LayoutStore(context).also { it.arrange(installed, ::folderTile) }
        val child = store("scope_a_")

        child.putInFolder("test.a", null, "Kids")
        child.move("test.d", "test.b")

        assertEquals(listOf("test.a", "test.b", "test.c", "test.d"), keys(owner))
        val ownerFromDisk = LayoutStore(context).arrange(installed, ::folderTile)
        assertTrue(ownerFromDisk.home.none { it.folder != null })
    }

    @Test
    fun aChildFolderStaysInItsOwnStore() {
        val child = store("scope_folder_")
        child.putInFolder("test.a", null, "Kids")

        assertTrue(child.arrange(installed, ::folderTile).home.any { it.folder != null })
        val other = store("scope_b_")
        assertTrue(other.arrange(installed, ::folderTile).home.none { it.folder != null })
    }

    @Test
    fun childEnvironmentWithoutIdentityGetsAnExplicitPartition() {
        assertEquals(LayoutScope.Admin, resolveLayoutScope(false, PolicyMode.CLOUD, GuardStatus.ENFORCING, 7L, "u"))
        assertEquals(LayoutScope.Admin, resolveLayoutScope(true, PolicyMode.NONE, GuardStatus.ENFORCING, 7L, "u"))
        assertEquals(
            LayoutScope.Admin,
            resolveLayoutScope(true, PolicyMode.LOCAL, GuardStatus.PARENT_OVERRIDE, null, "u"),
        )
        assertEquals(
            LayoutScope.Child("cloud:7"),
            resolveLayoutScope(true, PolicyMode.CLOUD, GuardStatus.ENFORCING, 7L, "u"),
        )
        assertEquals(
            LayoutScope.Child("cloud:"),
            resolveLayoutScope(true, PolicyMode.CLOUD, GuardStatus.ENFORCING, null, "u"),
        )
        assertEquals(
            LayoutScope.Child("local:u"),
            resolveLayoutScope(true, PolicyMode.LOCAL, GuardStatus.STUDY_MODE, null, "u"),
        )
    }

    @Test
    fun scopeOnlyMovesWhenTheLauncherCommits() {
        val state = LayoutScopeState(LayoutScope.Admin)
        assertFalse(state.commit())

        assertTrue(state.setPending(LayoutScope.Child("cloud:1")))
        assertEquals(LayoutScope.Admin, state.active)
        assertEquals(LayoutScope.Child("cloud:1"), state.pending)

        assertTrue(state.commit())
        assertEquals(LayoutScope.Child("cloud:1"), state.active)
        assertFalse(state.commit())
        assertFalse(state.setPending(LayoutScope.Child("cloud:1")))
    }
}