package app.orchard.tv.ui.policy

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.orchard.tv.policy.media.BingWallpaperStore
import app.orchard.tv.wallpaper.Images
import app.orchard.tv.wallpaper.Wallpapers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The child-mode default wallpaper, used wherever a policy film has not been chosen.
 *
 * The quiz backdrop and the child-mode desktop deliberately share this one picture. It follows
 * the parent mode's own default (Bing's newest daily photo, the same picture a fresh parent Home
 * shows) and changes with it every day. The owner's chosen parent wallpaper is never used, so a
 * private photo cannot follow the parent into child mode. Before the daily photo is available
 * (offline first boot, or a brand-new install) Aerial's own default wallpaper (`grad:aurora`,
 * the same picture Aerial's Home falls back to) is shown; there is no bundled children's
 * picture (2027-01-01).
 *
 * Baking happens once per mirror revision on a background thread: decode, frost from the
 * unshaded picture (as Aerial does for its glass), then bake the Home shading. Both call sites
 * receive the same bitmaps, so the two surfaces cannot drift apart.
 */
internal data class PolicyDefaultWallpaper(
    val image: ImageBitmap,
    val frosted: ImageBitmap,
)

private const val TAG = "PolicyDefaultWallpaper"

private val loadLock = Mutex()

@Volatile
private var defaultWallpaper: PolicyDefaultWallpaper? = null

/** The Bing mirror revision [defaultWallpaper] was baked for. */
@Volatile
private var bakedRevision = -1

/** The baked default, or null until [loadPolicyDefaultWallpaper] finishes. */
internal fun cachedPolicyDefaultWallpaper(): PolicyDefaultWallpaper? = defaultWallpaper

internal suspend fun loadPolicyDefaultWallpaper(
    context: Context,
    revision: Int = BingWallpaperStore.revision,
): PolicyDefaultWallpaper? {
    defaultWallpaper?.takeIf { bakedRevision == revision }?.let { return it }
    val appContext = context.applicationContext
    return loadLock.withLock {
        defaultWallpaper?.takeIf { bakedRevision == revision }?.let { return@withLock it }
        withContext(Dispatchers.Default) {
            val width = Wallpapers.screenW.coerceAtLeast(2)
            val height = Wallpapers.screenH.coerceAtLeast(2)
            val picture = defaultPicture(appContext, width, height)
                ?: return@withContext null
            val frost = Images.frost(picture)
            val shaded = Images.shadeForHome(picture)
            PolicyDefaultWallpaper(shaded.asImageBitmap(), frost.asImageBitmap())
                .also {
                    defaultWallpaper = it
                    bakedRevision = revision
                }
        }
    }
}

/**
 * Bing's newest daily photo, centre-cropped to the current screen: the normalised child mirror
 * first, then the parent's own downloaded copy before the mirror's first sync, then Aerial's
 * default wallpaper (`grad:aurora`) — the same picture Aerial's Home falls back to. The parent's
 * `selectedId` is deliberately not consulted.
 */
private fun defaultPicture(context: Context, width: Int, height: Int): Bitmap? {
    BingWallpaperStore.latestFile(context)?.let { file ->
        val mirrored = Images.decodeCover(file, width, height)
        if (mirrored != null) return mirrored
        Log.w(TAG, "the mirrored Bing default could not be decoded")
    }
    // The daily item can exist while its file has not been mirrored / downloaded yet (or was
    // cleaned up), so fall back on the picture itself, not just on resolve().
    Wallpapers.resolve(Wallpapers.LATEST_DAILY)
        ?.let { Wallpapers.picture(it, width, height) }
        ?.let { return it }
    // No Bing photo yet (offline first boot / brand-new install): Aerial's own default
    // wallpaper, exactly like the parent Home. A bundled kids illustration is not used
    // (2027-01-01).
    Log.i(TAG, "no Bing daily photo yet; using Aerial's default wallpaper")
    return Wallpapers.resolve(AERIAL_DEFAULT_WALLPAPER)
        ?.let { Wallpapers.picture(it, width, height) }
}

/** Aerial's built-in fallback picture, used when no Bing daily photo is available yet. */
private const val AERIAL_DEFAULT_WALLPAPER = "grad:aurora"

/** The shared default, reloading when the daily Bing photo changes. */
@Composable
internal fun rememberPolicyDefaultWallpaperState(): PolicyDefaultWallpaper? {
    val context = LocalContext.current.applicationContext
    val revision = BingWallpaperStore.revision
    // The parent refreshes its daily cache on its own schedule. Mirroring is local work; doing
    // it when the list changes keeps the default current across midnight on a TV left running.
    val dailyList = Wallpapers.items
    LaunchedEffect(dailyList) {
        withContext(Dispatchers.IO) { BingWallpaperStore.maybeSync(context) }
    }
    val wallpaper by produceState(
        initialValue = cachedPolicyDefaultWallpaper(),
        context,
        revision,
    ) {
        value = loadPolicyDefaultWallpaper(context, revision)
    }
    return wallpaper
}

/**
 * The shared default picture as a Compose backdrop. Used when the quiz has no film, and under
 * the start page while the film's poster or first frame is still missing.
 */
@Composable
internal fun PolicyDefaultBackdrop(
    modifier: Modifier = Modifier,
    dim: Boolean = true,
) {
    val wallpaper = rememberPolicyDefaultWallpaperState()
    Box(modifier.fillMaxSize().background(Color.Black)) {
        wallpaper?.let { state ->
            Image(
                bitmap = state.image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (dim) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.18f),
                            0.5f to Color.Black.copy(alpha = 0.06f),
                            1f to Color.Black.copy(alpha = 0.42f),
                        ),
                    ),
                )
            }
        }
    }
}
