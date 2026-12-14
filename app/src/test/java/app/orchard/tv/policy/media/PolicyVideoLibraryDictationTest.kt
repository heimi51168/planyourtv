package app.orchard.tv.policy.media

import android.content.Context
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
import java.io.File

/**
 * The dictation sound setup is per child and must never borrow another child's key sound or
 * music. These tests pin the product defaults, the single-save validation and the cleanup
 * when a shared audio file is deleted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PolicyVideoLibraryDictationTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        prefs().edit().clear().commit()
        File(context.filesDir, "policy-audio").deleteRecursively()
        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Local("usr_a") }
    }

    @After
    fun tearDown() {
        PolicyVideoLibrary.installMemberScope { null }
        prefs().edit().clear().commit()
        File(context.filesDir, "policy-audio").deleteRecursively()
    }

    private fun prefs() = context.getSharedPreferences("quiz-intro", Context.MODE_PRIVATE)

    private fun writeOfficial(
        id: String,
        kind: String,
        pitched: Boolean = false,
        bpm: Int? = null,
        durationMs: Long = 600,
    ) {
        val suffix = id.removePrefix("official:")
        val dir = File(context.filesDir, "policy-audio/official/$suffix")
        assertTrue(dir.mkdirs())
        File(dir, "audio.bin").writeBytes(byteArrayOf(1, 2, 3, 4))
        val info = JSONObject()
            .put("id", id)
            .put("name", "Track $suffix")
            .put("nameEn", "Track $suffix")
            .put("license", "Original")
            .put("sha256", "a".repeat(64))
            .put("bytes", 4)
            .put("durationMs", durationMs)
            .put("downloadedAt", 1L)
            .put("kind", kind)
        if (kind == PolicyAudioKind.KEYBOARD_SFX) info.put("pitched", pitched)
        if (kind == PolicyAudioKind.KEYBOARD_MUSIC && bpm != null) info.put("bpm", bpm)
        File(dir, "info.json").writeText(info.toString())
    }

    @Test
    fun anUnconfiguredChildGetsTheProductDefaults() {
        val config = PolicyVideoLibrary.dictationSound(context)

        assertTrue(config.enabled)
        assertEquals(PolicyVideoLibrary.DICTATION_BUILTIN_SFX, config.sfxId)
        assertTrue(config.sfxPitched)
        assertNull(config.sfxFile)
        assertNull(config.musicId)
        assertNull(config.music)
        assertEquals(PolicyVideoLibrary.DICTATION_DEFAULT_VOLUME, config.volume)
        assertTrue(config.subjectAvailable)
        assertNull(config.error)
    }

    @Test
    fun oneSaveKeepsTheSelectedSfxMusicAndVolumeForThatChild() {
        writeOfficial("official:kbd-ding", PolicyAudioKind.KEYBOARD_SFX, pitched = true)
        writeOfficial("official:kbd-music", PolicyAudioKind.KEYBOARD_MUSIC, bpm = 88)

        assertEquals(
            DictationSaveResult.Ok,
            PolicyVideoLibrary.saveDictationSoundFor(
                context,
                "usr_a",
                enabled = false,
                sfxId = "official:kbd-ding",
                musicId = "official:kbd-music",
                volume = 65,
            ),
        )

        val config = PolicyVideoLibrary.dictationSound(context)
        assertFalse(config.enabled)
        assertEquals("official:kbd-ding", config.sfxId)
        assertTrue(config.sfxPitched)
        assertNotNull(config.sfxFile)
        assertEquals("official:kbd-music", config.musicId)
        assertEquals("official:kbd-music", config.music?.id)
        assertEquals(88, config.musicBpm)
        assertEquals(65, config.volume)
        assertEquals(PolicyAudioKind.KEYBOARD_SFX, config.sfxTrack?.kind)
    }

    @Test
    fun anotherChildStartsFromTheDefaults() {
        writeOfficial("official:kbd-ding", PolicyAudioKind.KEYBOARD_SFX)
        PolicyVideoLibrary.saveDictationSoundFor(
            context,
            "usr_a",
            enabled = true,
            sfxId = "official:kbd-ding",
            musicId = "none",
            volume = 20,
        )

        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Local("usr_b") }
        val other = PolicyVideoLibrary.dictationSound(context)
        assertEquals(PolicyVideoLibrary.DICTATION_BUILTIN_SFX, other.sfxId)
        assertEquals(PolicyVideoLibrary.DICTATION_DEFAULT_VOLUME, other.volume)
    }

    @Test
    fun wrongKindVolumeAndSubjectAreRejectedBeforeWriting() {
        writeOfficial("official:not-sfx", PolicyAudioKind.WALLPAPER)
        writeOfficial("official:not-music", PolicyAudioKind.KEYBOARD_SFX)

        assertEquals(
            DictationSaveResult.SfxInvalid,
            PolicyVideoLibrary.saveDictationSoundFor(
                context,
                "usr_a",
                true,
                "official:not-sfx",
                "none",
                40,
            ),
        )
        assertEquals(
            DictationSaveResult.MusicInvalid,
            PolicyVideoLibrary.saveDictationSoundFor(
                context,
                "usr_a",
                true,
                PolicyVideoLibrary.DICTATION_BUILTIN_SFX,
                "official:not-music",
                40,
            ),
        )
        assertEquals(
            DictationSaveResult.VolumeInvalid,
            PolicyVideoLibrary.saveDictationSoundFor(
                context,
                "usr_a",
                true,
                PolicyVideoLibrary.DICTATION_BUILTIN_SFX,
                "none",
                101,
            ),
        )
        assertEquals(
            DictationSaveResult.SubjectUnavailable,
            PolicyVideoLibrary.saveDictationSoundFor(
                context,
                null,
                true,
                PolicyVideoLibrary.DICTATION_BUILTIN_SFX,
                "none",
                40,
            ),
        )
    }

    @Test
    fun deletingATrackFallsBackToBuiltinAndNoneForThisChildOnly() {
        writeOfficial("official:kbd-ding", PolicyAudioKind.KEYBOARD_SFX)
        writeOfficial("official:kbd-music", PolicyAudioKind.KEYBOARD_MUSIC, bpm = 88)
        PolicyVideoLibrary.saveDictationSoundFor(
            context,
            "usr_a",
            true,
            "official:kbd-ding",
            "official:kbd-music",
            40,
        )

        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.deleteAudioForSubject(
                context,
                PolicyMediaSubject.Local("usr_a"),
                "official:kbd-ding",
            ),
        )
        val afterSfx = PolicyVideoLibrary.dictationSound(context)
        assertEquals(PolicyVideoLibrary.DICTATION_BUILTIN_SFX, afterSfx.sfxId)
        assertNull(afterSfx.sfxFile)
        assertEquals("official:kbd-music", afterSfx.musicId)

        assertEquals(
            PolicyVideoLibrary.EditResult.Ok,
            PolicyVideoLibrary.deleteAudioForSubject(
                context,
                PolicyMediaSubject.Local("usr_a"),
                "official:kbd-music",
            ),
        )
        val afterMusic = PolicyVideoLibrary.dictationSound(context)
        assertNull(afterMusic.musicId)
        assertNull(afterMusic.music)
    }

    @Test
    fun theChildSwitchPersistsForKnownSubjectsAndRefusesAnUnknownOne() {
        assertTrue(PolicyVideoLibrary.setDictationSoundEnabled(context, false))
        assertFalse(PolicyVideoLibrary.dictationSound(context).enabled)

        PolicyVideoLibrary.installSubjectScope { PolicyMediaSubject.Unavailable }
        val unavailable = PolicyVideoLibrary.dictationSound(context)
        assertTrue(unavailable.enabled)
        assertFalse(unavailable.subjectAvailable)
        assertFalse(PolicyVideoLibrary.setDictationSoundEnabled(context, false))
    }
}