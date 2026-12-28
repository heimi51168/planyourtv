package app.orchard.tv.ui.policy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import app.orchard.tv.system.DiagLog
import app.orchard.tv.ui.components.FilmSlot
import app.orchard.tv.ui.components.UhdCanvas
import app.orchard.tv.ui.home.copyFrame
import app.orchard.tv.ui.home.copyGlass
import app.orchard.tv.ui.home.copyGlassPossible
import app.orchard.tv.wallpaper.ScreensaverVideo
import app.orchard.tv.wallpaper.Wallpapers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The view the owner's video wallpaper plays in.
 *
 * A SurfaceView gives the film a layer of its own, and until the decoder has sent its first frame
 * that layer is an opaque black plane over the wallpaper's picture. Coming back from an app, or
 * between films, the picture underneath cannot show through it and the wallpaper area reads black
 * for as long as the decoder takes (0.5-0.65 s measured on a report TV with a local 720p H.264
 * film). A TextureView is drawn inside the window instead: with no frame yet it draws nothing, so
 * the picture stays visible and the film fades in over it, as the aerial wallpaper does.
 *
 * The TextureView is chosen from what the films are, not from the TV's model: only plain local
 * SDR H.264/HEVC up to 1080p, upright and 8-bit, are known to composite this way without the
 * vendor quirks that made the SurfaceView the default. Anything else, and any TV whose UI is
 * drawn through [UhdCanvas] (the film then belongs to that canvas' own layer), keeps the
 * SurfaceView and behaves exactly as before.
 *
 * Everything that talks to the view lives in [Stage] and [Render]; Home only keeps one Stage and
 * the calls that need its frame. That keeps the product code out of Aerial's video pipeline, and
 * the upstream merge surface down to a handful of lines in VideoWallpaper.kt.
 */
internal object LocalFilmOutput {

    enum class Kind { SURFACE, TEXTURE }

    /** The view to compose, and the view the player renders into (a FilmSlot's inner surface on TV). */
    private class FilmView(val composed: View, val output: View)

    /** What the container says about one film; the output decision is made from these fields. */
    internal data class Facts(
        val mime: String,
        val width: Int,
        val height: Int,
        val profile: Int?,
        val rotationDegrees: Int?,
        val colorStandard: Int?,
        val colorTransfer: Int?,
    )

    /**
     * The film view for one wallpaper composition: decides the kind from the films' formats, keeps
     * the player attached to whichever view is current, fills the view with the film, and copies
     * frames for the wallpaper's picture and the plate's glass.
     *
     * Calls come from the main thread (Compose and the player's listeners); [decide] reads the
     * films' headers off it.
     */
    class Stage(context: Context) {
        private val context = context.applicationContext ?: context
        private var kind: Kind? = null
        private var output: View? = null
        private var player: ExoPlayer? = null
        private var attached: Pair<ExoPlayer, View>? = null
        /** The film's shown width over its height, 0 until its first frame says. */
        private var aspect = 0f

        suspend fun decide(): Kind = kind ?: withContext(Dispatchers.IO) {
            val films = Wallpapers.videoFilms()
            choose(this@Stage.context, films).also { kind = it }
        }

        /** The current view's width, 0 before there is one. */
        val width: Int get() = output?.width ?: 0

        /** The current view's height, 0 before there is one. */
        val height: Int get() = output?.height ?: 0

        /** Points [p] at the current view, now or when the composition makes it. */
        fun attach(p: ExoPlayer) {
            if (player !== p) {
                player?.let { runCatching { it.removeListener(videoSize) } }
                player = p
                p.addListener(videoSize)
            }
            output?.let { attachOutput(p, it) }
        }

        /** A frame of the film at the view's size, where this TV lets it be read; else null. */
        suspend fun frame(): Bitmap? = when (val view = output) {
            is TextureView -> textureSnapshot(view, view.width, view.height)
            // A SurfaceView copy is the whole film squeezed to the view: only for a screen-shaped one.
            is SurfaceView -> if (screenShaped(aspect)) copyFrame(view) else null
            else -> null
        }

        /** A small copy of the film for the plate's glass, where the view can give one. */
        suspend fun glass(): Bitmap? = when (val view = output) {
            is TextureView -> textureSnapshot(view, GLASS_WIDTH, GLASS_HEIGHT)
            is SurfaceView -> copyGlass(view)
            else -> null
        }

        /** Whether [glass] may read the current view: a texture always, a SurfaceView via PixelCopy. */
        fun glassReadable(): Boolean = when (val view = output) {
            is TextureView -> view.isAvailable
            is SurfaceView -> copyGlassPossible
            else -> false
        }

        /** Compose the view for [kind] into the composition and aim the player at it. */
        fun compose(kind: Kind, context: Context): View {
            val film = filmView(context, kind)
            output = film.output
            attached = null
            (film.output as? TextureView)?.let { texture ->
                fit(texture, aspect)
                texture.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    fit(v as TextureView, aspect)
                }
            }
            player?.let { attachOutput(it, film.output) }
            return film.composed
        }

        /** The composition let the view go: detach the player before the next one is made. */
        fun released() {
            attached?.let { (p, view) -> runCatching { detachOutput(p, view) } }
            attached = null
            output = null
        }

        private fun attachOutput(p: ExoPlayer, view: View) {
            if (attached == p to view) return
            attached = p to view
            when (view) {
                is TextureView -> p.setVideoTextureView(view)
                is SurfaceView -> p.setVideoSurfaceView(view)
                else -> throw IllegalArgumentException("unsupported film view ${view.javaClass.name}")
            }
        }

        private fun detachOutput(p: ExoPlayer, view: View) {
            when (view) {
                is TextureView -> p.clearVideoTextureView(view)
                is SurfaceView -> p.clearVideoSurfaceView(view)
                else -> throw IllegalArgumentException("unsupported film view ${view.javaClass.name}")
            }
        }

        private val videoSize = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                (output as? TextureView)?.let { fit(it, aspect) }
            }
        }
    }

    /**
     * Composes the film view for [stage] once the films have been read: nothing is drawn before
     * that, so the wallpaper's picture shows. Re-created if the decision ever changes.
     */
    @Composable
    fun Render(stage: Stage, modifier: Modifier = Modifier) {
        var kind by remember(stage) { mutableStateOf<Kind?>(null) }
        LaunchedEffect(stage) {
            kind = stage.decide()
        }
        kind?.let { chosen ->
            key(chosen) {
                AndroidView(
                    modifier = modifier,
                    factory = { context -> stage.compose(chosen, context) },
                    onRelease = { stage.released() },
                )
            }
        }
    }

    /**
     * Which view [films] should play in. Off the main thread: the films' headers are read here.
     * Every film of the set must qualify; one that does not keeps the whole set on the SurfaceView,
     * since a playlist cannot change output halfway through.
     */
    private fun choose(context: Context, films: List<ScreensaverVideo>): Kind {
        if (films.isEmpty()) return Kind.SURFACE
        if (UhdCanvas.scale(context) > 1f) {
            DiagLog.i("video wallpaper output: SurfaceView (the 4K canvas keeps films on their own layer)")
            return Kind.SURFACE
        }
        val deadline = System.nanoTime() + PROBE_BUDGET_NS
        for (film in films) {
            if (System.nanoTime() >= deadline) {
                DiagLog.i("video wallpaper output: SurfaceView (film probe ran out of time)")
                return Kind.SURFACE
            }
            if (!plainFilm(film.file)) {
                DiagLog.i("video wallpaper output: SurfaceView (${film.id} is not a plain SDR film)")
                return Kind.SURFACE
            }
        }
        DiagLog.i("video wallpaper output: TextureView (${films.size} plain SDR film(s))")
        return Kind.TEXTURE
    }

    private fun filmView(context: Context, kind: Kind): FilmView = when (kind) {
        Kind.TEXTURE -> TextureView(context).let { FilmView(it, it) }
        Kind.SURFACE -> FilmSlot(context).let { FilmView(it, it.surface) }
    }

    private suspend fun textureSnapshot(view: TextureView, width: Int, height: Int): Bitmap? {
        if (width <= 0 || height <= 0 || !view.isAvailable) return null
        return withContext(Dispatchers.Main.immediate) {
            runCatching { view.getBitmap(width, height) }.getOrNull()
        }
    }

    /**
     * Centre-crop the texture of [view] to fill the view, the way the decoder crops a film into a
     * SurfaceView; without it a non-16:9 film is stretched by the view's bounds.
     */
    private fun fit(view: TextureView, aspect: Float) {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (aspect <= 0f || w <= 0f || h <= 0f) return
        val shown = aspect * h
        val scale = maxOf(w / shown, 1f)
        val m = Matrix()
        m.setScale(scale, scale)
        m.postTranslate((w - shown * scale) / 2f, (h - h * scale) / 2f)
        view.setTransform(m)
    }

    /** Whether a film of [aspect] (width over height, 0 unknown) is the screen's shape, near enough. */
    private fun screenShaped(aspect: Float): Boolean =
        aspect <= 0f || kotlin.math.abs(aspect * Wallpapers.screenH / Wallpapers.screenW - 1f) < SHAPE_SLACK

    private fun plainFilm(file: File): Boolean {
        val key = "${file.path}:${file.length()}:${file.lastModified()}"
        synchronized(decisions) { decisions[key] }?.let { return it }
        val facts = readFacts(file)
        val plain = facts != null && textureWorthy(facts)
        if (facts != null && !plain) {
            // What kept the film on the SurfaceView, for a host test to read back.
            DiagLog.i(
                "video wallpaper: ${file.parentFile?.name} is not plain SDR " +
                    "(${facts.mime} ${facts.width}x${facts.height}, profile ${facts.profile}, " +
                    "rotation ${facts.rotationDegrees}, standard ${facts.colorStandard}, " +
                    "transfer ${facts.colorTransfer})",
            )
        }
        synchronized(decisions) { decisions[key] = plain }
        return plain
    }

    /** The one video track's format in [file], or null where there is not exactly one video track. */
    private fun readFacts(file: File): Facts? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.path)
            var videoTracks = 0
            var facts: Facts? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/")) continue
                videoTracks++
                if (facts == null) facts = factsOf(format, mime)
            }
            facts.takeIf { videoTracks == 1 }
        } catch (e: Exception) {
            // A file the extractor cannot open or parse keeps the old output, loudly.
            DiagLog.i("video wallpaper: a film's format could not be read (${e.javaClass.simpleName}); SurfaceView")
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun factsOf(format: MediaFormat, mime: String): Facts {
        fun intOrNull(key: String): Int? =
            if (format.containsKey(key)) runCatching { format.getInteger(key) }.getOrNull() else null
        return Facts(
            mime = mime,
            width = format.getInteger(MediaFormat.KEY_WIDTH),
            height = format.getInteger(MediaFormat.KEY_HEIGHT),
            profile = intOrNull(MediaFormat.KEY_PROFILE),
            rotationDegrees = intOrNull(MediaFormat.KEY_ROTATION),
            colorStandard = intOrNull(MediaFormat.KEY_COLOR_STANDARD),
            colorTransfer = intOrNull(MediaFormat.KEY_COLOR_TRANSFER),
        )
    }

    /**
     * Whether [f] is a film the TextureView path handles with nothing left to go wrong: H.264 or
     * HEVC in an 8-bit profile, at most 1080p, upright, and no HDR colour that vendor compositors
     * treat differently. A missing profile stays on the SurfaceView; a missing rotation record
     * means upright, and a missing colour record is normal for plain films and counts as SDR.
     */
    internal fun textureWorthy(f: Facts): Boolean {
        // No rotation record is the normal case for an upright film: stagefright leaves the key
        // out rather than writing 0, so only a recorded turn keeps the film off this path.
        if ((f.rotationDegrees ?: 0) != 0) return false
        if (f.width !in 1..1920 || f.height !in 1..1088) return false
        val profile = f.profile ?: return false
        val plain: Boolean = when (f.mime) {
            MIME_AVC -> profile in AVC_EIGHT_BIT_PROFILES
            // Main is 8-bit in both numberings (CodecProfileLevel and the SPS profile_idc).
            MIME_HEVC -> profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
            else -> false
        }
        if (!plain) return false
        // HDR is carried as BT.2020 plus a PQ/HLG transfer; MediaFormat has no separate constants
        // for the two HDR standards, so the standard and the transfer are checked apart.
        if (f.colorStandard == MediaFormat.COLOR_STANDARD_BT2020) return false
        val transfer = f.colorTransfer
        if (transfer != null && transfer != MediaFormat.COLOR_TRANSFER_LINEAR &&
            transfer != MediaFormat.COLOR_TRANSFER_SDR_VIDEO
        ) return false
        return true
    }

    private const val MIME_AVC = "video/avc"
    private const val MIME_HEVC = "video/hevc"

    /**
     * 8-bit AVC profiles. MediaFormat documents MediaCodecInfo.CodecProfileLevel values, but
     * stagefright's MP4 parser reports the SPS's profile_idc instead (66 Baseline, 77 Main,
     * 88 Extended, 100 High), so both numberings are accepted; High 10 (110) and above are not.
     * The two numberings do not overlap.
     */
    private val AVC_EIGHT_BIT_PROFILES = setOf(
        MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
        MediaCodecInfo.CodecProfileLevel.AVCProfileMain,
        MediaCodecInfo.CodecProfileLevel.AVCProfileExtended,
        MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
        66, 77, 88, 100,
    )

    private const val GLASS_WIDTH = 320
    private const val GLASS_HEIGHT = 180

    /** How far a film's shape may be from the screen's and still fill it as it is (1080 against 1088 lines). */
    private const val SHAPE_SLACK = 0.02f

    /** How long the whole set's headers may take before the old output is kept. */
    private const val PROBE_BUDGET_NS = 1_500_000_000L

    /** Per-film answers, by path and file identity; a film's format does not change under us. */
    private val decisions = object : LinkedHashMap<String, Boolean>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 64
    }
}