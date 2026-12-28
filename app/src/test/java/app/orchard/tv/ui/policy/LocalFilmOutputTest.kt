package app.orchard.tv.ui.policy

import android.media.MediaCodecInfo
import android.media.MediaFormat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The output decision for the owner's video wallpaper (LocalFilmOutput): only plain SDR films may
 * take the TextureView path; everything else keeps the SurfaceView as before.
 */
class LocalFilmOutputTest {
    private fun facts(
        mime: String = "video/avc",
        width: Int = 1280,
        height: Int = 720,
        profile: Int? = MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
        rotation: Int? = 0,
        standard: Int? = null,
        transfer: Int? = null,
    ) = LocalFilmOutput.Facts(mime, width, height, profile, rotation, standard, transfer)

    @Test fun plainHdAvcIsPlain() {
        assertTrue(LocalFilmOutput.textureWorthy(facts()))
    }

    @Test fun plainFullHdHevcMainIsPlain() {
        assertTrue(
            LocalFilmOutput.textureWorthy(
                facts(
                    mime = "video/hevc",
                    width = 1920,
                    height = 1080,
                    profile = MediaCodecInfo.CodecProfileLevel.HEVCProfileMain,
                ),
            ),
        )
    }

    @Test fun bt601SdrIsPlain() {
        assertTrue(
            LocalFilmOutput.textureWorthy(
                facts(
                    standard = MediaFormat.COLOR_STANDARD_BT601_PAL,
                    transfer = MediaFormat.COLOR_TRANSFER_SDR_VIDEO,
                ),
            ),
        )
    }

    @Test fun fourKStaysOnSurface() {
        assertFalse(LocalFilmOutput.textureWorthy(facts(width = 3840, height = 2160)))
    }

    @Test fun tenBitProfilesStayOnSurface() {
        assertFalse(LocalFilmOutput.textureWorthy(facts(profile = MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10)))
        assertFalse(
            LocalFilmOutput.textureWorthy(
                facts(mime = "video/hevc", profile = MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10),
            ),
        )
    }

    @Test fun hdrColourStaysOnSurface() {
        assertFalse(LocalFilmOutput.textureWorthy(facts(standard = MediaFormat.COLOR_STANDARD_BT2020)))
        assertFalse(LocalFilmOutput.textureWorthy(facts(transfer = MediaFormat.COLOR_TRANSFER_ST2084)))
        assertFalse(LocalFilmOutput.textureWorthy(facts(transfer = MediaFormat.COLOR_TRANSFER_HLG)))
    }

    @Test fun turnedStaysOnSurfaceButNoRotationRecordIsUpright() {
        assertFalse(LocalFilmOutput.textureWorthy(facts(rotation = 90)))
        // stagefright leaves the key out of an upright film rather than writing 0.
        assertTrue(LocalFilmOutput.textureWorthy(facts(rotation = null)))
    }

    @Test fun avcSpsProfileIdcFormsArePlain() {
        // Some extractors report the SPS profile_idc: 66 Baseline, 100 High.
        assertTrue(LocalFilmOutput.textureWorthy(facts(profile = 66)))
        assertTrue(LocalFilmOutput.textureWorthy(facts(profile = 100)))
        // 110 is High 10, a 10-bit profile.
        assertFalse(LocalFilmOutput.textureWorthy(facts(profile = 110)))
    }

    @Test fun unknownOrOtherCodecsStayOnSurface() {
        assertFalse(LocalFilmOutput.textureWorthy(facts(mime = "video/dolby-vision")))
        assertFalse(LocalFilmOutput.textureWorthy(facts(mime = "video/av01")))
        assertFalse(LocalFilmOutput.textureWorthy(facts(profile = null)))
    }
}