package app.orchard.tv.policy.media

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * The child wallpaper subject is the single source of selection identity: LOCAL keys on the
 * local roster id, CLOUD on `cloud:<memberId>`, and the two namespaces never read or write
 * each other. A mode without an identity gets explicit empty/default answers and refused
 * writes instead of borrowing another namespace.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PolicyVideoLibrarySubjectTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        prefs().edit().clear().commit()
        PolicyVideoLibrary.installMemberScope { null }
    }

    @After
    fun tearDown() {
        PolicyVideoLibrary.installMemberScope { null }
        prefs().edit().clear().commit()
        File(context.filesDir, "quiz-intro").deleteRecursively()
        File(context.filesDir, "policy-audio").deleteRecursively()
        File(context.filesDir, "policy-videos").deleteRecursively()
    }

    private fun prefs() = context.getSharedPreferences("quiz-intro", Context.MODE_PRIVATE)

    @Test
    fun unavailableSubjectReadsDefaultsAndRefusesEveryWrite() {
        val video = localVideo(durationMs = 12_000, hasAudio = true)
        prefs().edit()
            .putString(PolicyVideoRole.LOCK_WALLPAPER.prefKey, video)
            .putString(PolicyVideoRole.QUIZ_INTRO.prefKey, video)
            .putBoolean("lock_sound", true)
            .putInt("media_schema", 1)
            .commit()
        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Unavailable }

        // Reads answer the bundled defaults; the legacy keys stay untouched but are not read.
        assertNull(PolicyVideoLibrary.quizSource(context))
        assertNull(PolicyVideoLibrary.lockSource(context))
        assertNull(PolicyVideoLibrary.lockRoleId(context))
        assertNull(PolicyVideoLibrary.source(context, PolicyVideoRole.QUIZ_INTRO))
        assertNull(PolicyVideoLibrary.lockAudio(context))
        assertFalse(PolicyVideoLibrary.lockSoundPreference(context))
        assertFalse(PolicyVideoLibrary.lockSound(context))
        val selection = PolicyVideoLibrary.lockSelection(context)
        assertTrue(selection.items.isEmpty())
        assertEquals(
            PolicyVideoLibrary.WALLPAPER_DEFAULT_INTERVAL_MS,
            selection.intervalMs,
        )

        // Writes fail explicitly instead of landing in the device-wide pre-V41 slot.
        assertEquals(
            PolicyVideoLibrary.EditResult.SubjectUnavailable,
            PolicyVideoLibrary.select(context, setOf(PolicyVideoRole.LOCK_WALLPAPER), video),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.SubjectUnavailable,
            PolicyVideoLibrary.saveLockPlaylist(context, listOf(video), 30_000),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.SubjectUnavailable,
            PolicyVideoLibrary.saveLockConfig(context, listOf(video), 30_000, true, null),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.SubjectUnavailable,
            PolicyVideoLibrary.saveQuizIntro(context, video, false, null),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.SubjectUnavailable,
            PolicyVideoLibrary.selectLockAudio(context, null),
        )
        assertFalse(PolicyVideoLibrary.setLockSound(context, false))
        assertEquals(
            video,
            prefs().getString(PolicyVideoRole.LOCK_WALLPAPER.prefKey, null),
        )
        assertEquals(
            video,
            prefs().getString(PolicyVideoRole.QUIZ_INTRO.prefKey, null),
        )
        assertTrue(prefs().getBoolean("lock_sound", false))
    }

    @Test
    fun unavailableSubjectSnapshotIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            PolicyVideoLibrary.snapshotFor(
                context,
                PolicyMediaSubject.Unavailable,
                autoRefreshCatalog = false,
            )
        }
    }

    @Test
    fun localAndCloudNamespacesNeverReadEachOther() {
        val localVideo = localVideo(durationMs = 12_000, hasAudio = true)
        val cloudVideo = localVideo(durationMs = 8_000, hasAudio = false)
        prefs().edit().putInt("media_schema", 1).commit()
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.selectFor(
                context,
                setOf(PolicyVideoRole.LOCK_WALLPAPER),
                localVideo,
                "usr_a",
            ),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.selectFor(
                context,
                setOf(PolicyVideoRole.LOCK_WALLPAPER),
                cloudVideo,
                "cloud:7",
            ),
        )

        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Cloud(7) }
        assertEquals(listOf(cloudVideo), PolicyVideoLibrary.lockSelection(context).items.map { it.id })
        assertEquals(cloudVideo, PolicyVideoLibrary.lockRoleId(context))
        assertNull(PolicyVideoLibrary.source(context, PolicyVideoRole.QUIZ_INTRO))

        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Local("usr_a") }
        assertEquals(listOf(localVideo), PolicyVideoLibrary.lockSelection(context).items.map { it.id })
        assertEquals(localVideo, PolicyVideoLibrary.lockRoleId(context))
        assertNull(PolicyVideoLibrary.source(context, PolicyVideoRole.QUIZ_INTRO))
    }

    @Test
    fun cloudWritesLandInTheCloudKeysOnly() {
        val video = localVideo(durationMs = 12_000, hasAudio = true)
        val music = localAudio("cloud.mp3")
        prefs().edit().putInt("media_schema", 1).commit()
        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Cloud(7) }

        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.select(context, setOf(PolicyVideoRole.LOCK_WALLPAPER), video),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.saveQuizIntro(context, video, true, music),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.selectLockAudio(context, music),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.select(
                context,
                setOf(PolicyVideoRole.QUIZ_INTRO),
                video,
            ),
        )

        assertEquals(video, prefs().getString("lock_id:cloud:7", null))
        assertEquals(video, prefs().getString("active_id:cloud:7", null))
        assertEquals(music, prefs().getString("lock_audio:cloud:7", null))
        assertEquals(music, prefs().getString("quiz_audio:cloud:7", null))
        assertTrue(prefs().getBoolean("quiz_audio_enabled:cloud:7", false))
        // No write may leak into the device-wide slot or a local member namespace.
        assertNull(prefs().getString("lock_id", null))
        assertNull(prefs().getString("active_id", null))
        assertNull(prefs().getString("lock_audio", null))
        assertNull(prefs().getString("lock_id:usr_a", null))
        assertNull(prefs().getString("lock_audio:usr_a", null))
    }

    @Test
    fun cloudSubjectNeverMigratesTheLegacyLocalSelection() {
        val video = localVideo(durationMs = 12_000, hasAudio = true)
        prefs().edit()
            .putString(PolicyVideoRole.LOCK_WALLPAPER.prefKey, video)
            .putInt("media_schema", 1)
            .commit()

        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Cloud(7) }
        assertTrue(PolicyVideoLibrary.lockSelection(context).items.isEmpty())
        assertNull(prefs().getString("lock_id:cloud:7", null))
        assertEquals(0, prefs().getInt("media_member_schema", 0))
        // The legacy slot itself is still the upgrade member's to inherit.
        assertEquals(video, prefs().getString(PolicyVideoRole.LOCK_WALLPAPER.prefKey, null))

        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Local("usr_a") }
        assertEquals(listOf(video), PolicyVideoLibrary.lockSelection(context).items.map { it.id })
        assertEquals(video, prefs().getString("lock_id:usr_a", null))
        assertEquals(1, prefs().getInt("media_member_schema", 0))
    }

    @Test
    fun prepareSubjectRunsTheOneShotMigrationForLocalOnly() {
        val video = localVideo(durationMs = 12_000, hasAudio = true)
        prefs().edit()
            .putString(PolicyVideoRole.LOCK_WALLPAPER.prefKey, video)
            .putInt("media_schema", 1)
            .commit()

        PolicyVideoLibrary.prepareSubject(context, PolicyMediaSubject.Cloud(7))
        assertNull(prefs().getString("lock_id:cloud:7", null))
        assertEquals(0, prefs().getInt("media_member_schema", 0))

        PolicyVideoLibrary.prepareSubject(context, PolicyMediaSubject.Local("usr_a"))
        assertEquals(video, prefs().getString("lock_id:usr_a", null))
        assertEquals(1, prefs().getInt("media_member_schema", 0))
    }

    @Test
    fun snapshotForOneSubjectShowsOnlyThatSubjectsSelection() {
        val localVideo = localVideo(durationMs = 12_000, hasAudio = true)
        val cloudVideo = localVideo(durationMs = 8_000, hasAudio = false)
        prefs().edit().putInt("media_schema", 1).commit()
        PolicyVideoLibrary.selectFor(
            context,
            setOf(PolicyVideoRole.QUIZ_INTRO),
            localVideo,
            "usr_a",
        )
        PolicyVideoLibrary.selectFor(
            context,
            setOf(PolicyVideoRole.LOCK_WALLPAPER),
            cloudVideo,
            "cloud:7",
        )

        val cloud = PolicyVideoLibrary.snapshotFor(
            context,
            PolicyMediaSubject.Cloud(7),
            autoRefreshCatalog = false,
        )
        val cloudRoles = cloud.getJSONObject("roles")
        assertEquals(cloudVideo, cloudRoles.getString("lock"))
        assertTrue(cloudRoles.isNull("quiz"))
        val cloudIds = cloud.getJSONObject("lockPlaylist").getJSONArray("ids")
        assertEquals(1, cloudIds.length())
        assertEquals(cloudVideo, cloudIds.getString(0))

        val local = PolicyVideoLibrary.snapshotFor(
            context,
            PolicyMediaSubject.Local("usr_a"),
            autoRefreshCatalog = false,
        )
        val localRoles = local.getJSONObject("roles")
        assertEquals(localVideo, localRoles.getString("quiz"))
        assertTrue(localRoles.isNull("lock"))
        assertEquals(
            0,
            local.getJSONObject("lockPlaylist").getJSONArray("ids").length(),
        )
    }

    @Test
    fun deletingForOneSubjectKeepsAFileAnotherSubjectStillUses() {
        val shared = localVideo(durationMs = 12_000, hasAudio = true)
        val cloudOnly = localVideo(durationMs = 8_000, hasAudio = false)
        prefs().edit().putInt("media_schema", 1).commit()
        PolicyVideoLibrary.selectFor(
            context,
            setOf(PolicyVideoRole.LOCK_WALLPAPER),
            shared,
            "usr_a",
        )
        PolicyVideoLibrary.saveLockPlaylistFor(
            context,
            listOf(shared, cloudOnly),
            60_000,
            "cloud:7",
        )

        // The cloud subject drops the shared item from its rotation; the local member keeps it.
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.deleteForSubject(context, PolicyMediaSubject.Cloud(7), shared),
        )
        assertEquals(
            listOf(cloudOnly),
            PolicyVideoLibrary.lockSelectionFor(context, "cloud:7").items.map { it.id },
        )
        assertEquals(
            cloudOnly,
            PolicyVideoLibrary.roleId(context, PolicyVideoRole.LOCK_WALLPAPER, "cloud:7"),
        )
        assertEquals(
            listOf(shared),
            PolicyVideoLibrary.lockSelectionFor(context, "usr_a").items.map { it.id },
        )
        assertTrue(videoDir(shared).isDirectory)

        // The last reference goes away; now the shared file is removed as well.
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.deleteForSubject(context, PolicyMediaSubject.Local("usr_a"), shared),
        )
        assertNull(PolicyVideoLibrary.roleId(context, PolicyVideoRole.LOCK_WALLPAPER, "usr_a"))
        assertFalse(videoDir(shared).exists())
        assertEquals(
            listOf(cloudOnly),
            PolicyVideoLibrary.lockSelectionFor(context, "cloud:7").items.map { it.id },
        )
    }

    @Test
    fun unavailableSubjectRefusesScopedDeletion() {
        val video = localVideo(durationMs = 12_000, hasAudio = true)
        assertEquals(
            PolicyVideoLibrary.EditResult.SubjectUnavailable,
            PolicyVideoLibrary.deleteForSubject(
                context,
                PolicyMediaSubject.Unavailable,
                video,
            ),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.SubjectUnavailable,
            PolicyVideoLibrary.deleteAudioForSubject(
                context,
                PolicyMediaSubject.Unavailable,
                "0123456789abcdef0123456789abcdef",
            ),
        )
    }

    @Test
    fun deletingAudioForOneSubjectKeepsATrackAnotherSubjectSelects() {
        val music = localAudio("shared.mp3")
        prefs().edit().putInt("media_schema", 1).commit()
        PolicyVideoLibrary.selectLockAudioFor(context, music, "usr_a")
        PolicyVideoLibrary.selectLockAudioFor(context, music, "cloud:7")

        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.deleteAudioForSubject(context, PolicyMediaSubject.Cloud(7), music),
        )
        assertNull(PolicyVideoLibrary.lockAudioFor(context, "cloud:7"))
        assertEquals(music, PolicyVideoLibrary.lockAudioFor(context, "usr_a")?.id)
        assertTrue(File(File(context.filesDir, "policy-audio"), music).isDirectory)

        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.deleteAudioForSubject(context, PolicyMediaSubject.Local("usr_a"), music),
        )
        assertNull(PolicyVideoLibrary.lockAudioFor(context, "usr_a"))
        assertFalse(File(File(context.filesDir, "policy-audio"), music).exists())
    }

    @Test
    fun deletingQuizAudioForOneSubjectClearsItsSwitchAndKeepsTheVisual() {
        val picture = localImage()
        val music = localAudio("intro.mp3")
        prefs().edit().putInt("media_schema", 1).commit()
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.saveQuizIntroFor(context, picture, true, music, "cloud:7"),
        )
        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.selectLockAudioFor(context, music, "usr_a"),
        )

        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.deleteAudioForSubject(context, PolicyMediaSubject.Cloud(7), music),
        )
        val cloudIntro = PolicyVideoLibrary.quizIntroFor(context, "cloud:7")
        assertTrue(cloudIntro.visual?.uri?.path?.contains(picture) == true)
        assertNull(cloudIntro.audio)
        assertFalse(cloudIntro.audioEnabled)
        assertNull(prefs().getString("quiz_audio:cloud:7", null))
        assertFalse(prefs().getBoolean("quiz_audio_enabled:cloud:7", false))
        assertEquals(picture, PolicyVideoLibrary.roleId(context, PolicyVideoRole.QUIZ_INTRO, "cloud:7"))
        // The other subject still selects the track, so the file stays.
        assertEquals(music, PolicyVideoLibrary.lockAudioFor(context, "usr_a")?.id)
        assertTrue(File(File(context.filesDir, "policy-audio"), music).isDirectory)
    }

    /** A tiny complete local entry; the library only reads metadata here, never decodes it. */
    private fun localVideo(durationMs: Long, hasAudio: Boolean): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        val dir = videoDir(id)
        check(dir.mkdirs())
        File(dir, "video.mp4").writeBytes(byteArrayOf(0, 0, 0, 1))
        File(dir, "info.json").writeText(
            """
            {"kind":"video","name":"$id.mp4","durationMs":$durationMs,
             "width":${PolicyMediaProfile.imageWidth},"height":${PolicyMediaProfile.imageHeight},
             "hasAudio":$hasAudio,"createdAt":1}
            """.trimIndent(),
        )
        return id
    }

    private fun localImage(): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        val dir = videoDir(id)
        check(dir.mkdirs())
        File(dir, "image.jpg").writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        File(dir, "info.json").writeText(
            """
            {"kind":"image","name":"$id.jpg","durationMs":0,
             "width":${PolicyMediaProfile.imageWidth},"height":${PolicyMediaProfile.imageHeight},
             "hasAudio":false,"createdAt":1}
            """.trimIndent(),
        )
        return id
    }

    private fun localAudio(name: String): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        val dir = File(File(context.filesDir, "policy-audio"), id)
        check(dir.mkdirs())
        File(dir, "audio.bin").writeBytes(byteArrayOf(0x49, 0x44, 0x33))
        File(dir, "info.json").writeText(
            """
            {"name":"$name","sizeBytes":3,"durationMs":60000,"createdAt":1}
            """.trimIndent(),
        )
        return id
    }

    private fun videoDir(id: String) = File(File(context.filesDir, "quiz-intro"), id)
}