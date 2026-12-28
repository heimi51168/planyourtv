package app.orchard.tv.policy.media

import android.content.Context
import app.orchard.tv.wallpaper.Wallpapers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Base64

/**
 * The child-mode Bing mirror: the read contract a player may trust, the playlist integration
 * (`bing:latest` follows the newest date, dated ids stay pinned), and the local mirror itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BingWallpaperStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        prefs().edit().clear().commit()
        BingWallpaperStore.root(context).deleteRecursively()
        File(context.filesDir, "daily").deleteRecursively()
        PolicyVideoLibrary.installMemberScope { null }
    }

    @After
    fun tearDown() {
        PolicyVideoLibrary.installMemberScope { null }
        prefs().edit().clear().commit()
        BingWallpaperStore.root(context).deleteRecursively()
        File(context.filesDir, "daily").deleteRecursively()
        File(context.filesDir, "policy-videos").deleteRecursively()
    }

    private fun prefs() = context.getSharedPreferences("quiz-intro", Context.MODE_PRIVATE)

    private fun jpeg(): ByteArray = Base64.getDecoder().decode(JPEG_8X8)

    private fun writeMirror(
        date: String,
        title: String = "photo $date",
        caption: String = "© test",
        mutateInfo: ((JSONObject) -> Unit)? = null,
    ): File {
        val dir = File(BingWallpaperStore.root(context), date)
        dir.mkdirs()
        val bytes = jpeg()
        File(dir, "image.jpg").writeBytes(bytes)
        val info = JSONObject()
            .put("v", 1)
            .put("id", "bing:$date")
            .put("date", date)
            .put("title", title)
            .put("caption", caption)
            .put("start", "${date}1600")
            .put("width", PolicyMediaProfile.imageWidth)
            .put("height", PolicyMediaProfile.imageHeight)
            .put("bytes", bytes.size)
            .put("downloadedAt", 1_000L)
            .put("sourceModified", 1_000L)
        mutateInfo?.invoke(info)
        File(dir, "info.json").writeText(info.toString())
        return dir
    }

    @Test
    fun idsAreRecognised() {
        assertTrue(BingWallpaperStore.isBingId("bing:latest"))
        assertTrue(BingWallpaperStore.isBingId("bing:20261221"))
        assertFalse(BingWallpaperStore.isBingId("bing:2026"))
        assertFalse(BingWallpaperStore.isBingId("official:hero"))
        assertEquals("20261221", BingWallpaperStore.dateOf("bing:20261221"))
        assertNull(BingWallpaperStore.dateOf("bing:latest"))
        assertEquals("bing:20261221", BingWallpaperStore.idFor("20261221"))
    }

    @Test
    fun aCompleteMirrorIsReadableAndLatestFollowsTheNewestDate() {
        writeMirror("20261220", title = "yesterday")
        writeMirror("20261221", title = "today")

        val items = BingWallpaperStore.items(context)
        assertEquals(listOf("bing:20261221", "bing:20261220"), items.map { it.id })
        assertEquals("today", items.first().title)
        assertEquals("bing:20261221", BingWallpaperStore.find(context, "bing:latest")?.id)
        assertEquals("bing:20261220", BingWallpaperStore.find(context, "bing:20261220")?.id)
        assertNotNull(BingWallpaperStore.latestFile(context))
    }

    @Test
    fun anIncompleteOrMismatchedMirrorIsNotListed() {
        val dir = writeMirror("20261221")
        File(dir, "image.jpg").delete()
        assertTrue(BingWallpaperStore.items(context).isEmpty())

        writeMirror("20261222")
        val info = JSONObject(File(File(BingWallpaperStore.root(context), "20261222"), "info.json").readText())
        info.put("bytes", info.getLong("bytes") + 1)
        File(File(BingWallpaperStore.root(context), "20261222"), "info.json").writeText(info.toString())
        assertTrue(BingWallpaperStore.items(context).isEmpty())
    }

    @Test
    fun playlistAcceptsBingIdsAndLatestFollowsANewDay() {
        writeMirror("20261220")
        writeMirror("20261221")
        PolicyVideoLibrary.installMemberScope { "child-a" }

        assertEquals(
            PolicyVideoLibrary.EditResult.NotFound,
            PolicyVideoLibrary.saveLockPlaylist(
                context,
                listOf("bing:latest", "bing:20260101"),
                30_000L,
            ),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.saveLockPlaylist(
                context,
                listOf("bing:latest", "bing:20261220"),
                30_000L,
            ),
        )

        val first = PolicyVideoLibrary.lockSelection(context)
        assertEquals(listOf("bing:latest", "bing:20261220"), first.items.map { it.id })
        assertTrue(first.items[0].source.uri.path!!.endsWith("20261221/image.jpg"))

        // A new day's photo changes what `bing:latest` points at without rewriting the playlist.
        writeMirror("20261222")
        val second = PolicyVideoLibrary.lockSelection(context)
        assertTrue(second.items[0].source.uri.path!!.endsWith("20261222/image.jpg"))

        assertEquals(
            PolicyVideoRole.entries.toSet(),
            PolicyVideoLibrary.capabilityRoles(context, "bing:latest"),
        )
        assertNotNull(PolicyVideoLibrary.poster(context, "bing:latest"))
        assertNotNull(PolicyVideoLibrary.playbackFile(context, "bing:latest"))
        // Bing photos are device-shared; the page must never delete them.
        assertEquals(PolicyVideoLibrary.EditResult.NotFound, PolicyVideoLibrary.delete(context, "bing:20261221"))
        assertTrue(File(BingWallpaperStore.root(context), "20261221/image.jpg").isFile)
    }

    @Test
    fun snapshotListsTheBingSourceAndItsState() {
        writeMirror("20261221")
        PolicyVideoLibrary.installMemberScope { "child-a" }

        val snapshot = PolicyVideoLibrary.snapshot(context, autoRefreshCatalog = false)
        assertEquals("READY", snapshot.optJSONObject("bing")?.optString("state"))
        val items = snapshot.optJSONArray("items")!!
        val bing = (0 until items.length())
            .map { items.getJSONObject(it) }
            .filter { it.optString("source") == "bing" }
        assertEquals(setOf("bing:latest", "bing:20261221"), bing.map { it.getString("id") }.toSet())
        assertTrue(bing.all { it.getString("kind") == "image" && it.getLong("downloadedAt") > 0L })
        assertEquals("© test", bing.first { it.getString("id") == "bing:20261221" }.getString("caption"))
    }

    @Test
    fun mirrorNormalisesTheParentPhotoAndPinsReferencedDates() = runBlocking {
        val daily = File(context.filesDir, "daily").apply { mkdirs() }
        val source = File(daily, "20261221.jpg").apply { writeBytes(jpeg()) }
        // A date Bing no longer lists, still referenced by this child's rotation.
        writeMirror("20261220")
        prefs().edit().putString(
            "lock_playlist",
            JSONObject()
                .put("v", 1)
                .put("intervalMs", 30_000L)
                .put("ids", JSONArray().put("bing:20261220"))
                .toString(),
        ).commit()

        BingWallpaperStore.mirrorLocked(
            context,
            listOf(
                Wallpapers.DailyPhoto(
                    date = "20261221",
                    title = "today",
                    caption = "© today",
                    start = "202612201600",
                    file = source,
                ),
            ),
            staleCheck = false,
        )

        val items = BingWallpaperStore.items(context)
        assertEquals(listOf("bing:20261221", "bing:20261220"), items.map { it.id })
        val info = JSONObject(
            File(File(BingWallpaperStore.root(context), "20261221"), "info.json").readText(),
        )
        assertEquals(PolicyMediaProfile.imageWidth, info.getInt("width"))
        assertEquals(PolicyMediaProfile.imageHeight, info.getInt("height"))
        assertTrue(info.getLong("bytes") > 0L)
        assertTrue(File(BingWallpaperStore.root(context), "20261221/image.jpg").length() > 0L)
    }

    private companion object {
        /** A valid 8x8 RGB JPEG; the mirror's own normalisation produces the profile frame. */
        const val JPEG_8X8 =
            "/9j/4AAQSkZJRgABAQAAAAAAAAD/2wBDAAUDBAQEAwUEBAQFBQUGBwwIBwcHBw8LCwkMEQ8SEhEPERETFhwXExQaFRERGCEYGh0dHx8fExciJCIeJBweHx7/2wBDAQUFBQcGBw4ICA4eFBEUHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh7/wAARCAAIAAgDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAb/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFAEBAAAAAAAAAAAAAAAAAAAABv/EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AIcA2D3/2Q=="
    }
}