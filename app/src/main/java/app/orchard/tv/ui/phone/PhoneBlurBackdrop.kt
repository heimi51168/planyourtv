package app.orchard.tv.ui.phone

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.orchard.tv.wallpaper.Images
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val TAG = "PhoneBlur"

/** PixelCopy window capture needs Android 8.0; older devices keep the existing layer blur. */
internal val BLUR_SNAPSHOT_MIN_API: Int = Build.VERSION_CODES.O

/** The screenshot is downscaled to this width (px) before blurring; tiny, cheap, and opaque. */
private const val SMALL_WIDTH = 160
private const val MIN_SMALL_WIDTH = 48
private const val MAX_SMALL_WIDTH = 192
private const val BOX_BLUR_PASSES = 3

/**
 * Plan B: one opaque, downscaled, box-blurred snapshot of the whole window for the phone
 * long-press state (so the wallpaper blurs together with the icons).
 *
 * Why a snapshot instead of a full-screen RenderEffect: it is one stretched quad per frame
 * instead of re-blurring every composable layer, works below Android 12 (no RenderEffect), and
 * removes the blur deterministically: the caller draws it only while the same `longPressActive`
 * state is true and drops it in the same recomposition once the finger travels.
 *
 * PixelCopy of a Window does not include SurfaceView content (a film on its own layer shows as
 * a transparent hole); [base] (the current wallpaper picture / poster) is drawn underneath so
 * the hole is filled with the wallpaper's blurred still instead of black. A TextureView film
 * is part of the window buffer and is captured normally.
 */
internal object PhoneBlurBackdrop {

    /**
     * Captures the window into a small blurred bitmap, or returns null when the snapshot cannot
     * be taken (API < 26, window not copyable, capture failed, or the gesture was cancelled).
     * Cancelling the calling coroutine recycles the full-size capture in [copyWindow] and
     * abandons the result; the caller then keeps its existing layer blur.
     */
    suspend fun capture(
        context: Context,
        rootView: View,
        base: ImageBitmap?,
        radiusPx: Float,
    ): ImageBitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val activity = context.activityOrNull() ?: return null
        val width = rootView.width
        val height = rootView.height
        if (width <= 0 || height <= 0) return null
        val location = IntArray(2)
        rootView.getLocationInWindow(location)
        val src = Rect(
            location[0],
            location[1],
            location[0] + width,
            location[1] + height,
        )
        val shot = copyWindow(activity, src, width, height) ?: return null
        val baseBitmap = base?.let { runCatching { softwareBitmapOf(it) }.getOrNull() }
        var small: Bitmap? = null
        try {
            small = withContext(Dispatchers.Default) {
                blurSmall(shot, baseBitmap, width, height, radiusPx)
            }
        } catch (t: Throwable) {
            // Cancellation (the finger moved while blurring) is rethrown; the finally below
            // still frees the full-size capture.
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.e(TAG, "blur snapshot failed", t)
        } finally {
            if (!shot.isRecycled) shot.recycle()
        }
        val result = small ?: return null
        return runCatching { result.asImageBitmap() }.getOrElse {
            Log.e(TAG, "blur snapshot wrap failed", it)
            if (!result.isRecycled) result.recycle()
            null
        }
    }

    /** Copies the window region into an ARGB_8888 bitmap. The callback owns recycling on cancel. */
    @RequiresApi(Build.VERSION_CODES.O)
    private suspend fun copyWindow(
        activity: Activity,
        src: Rect,
        width: Int,
        height: Int,
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val bitmap = runCatching {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null
        return suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            val listener = PixelCopy.OnPixelCopyFinishedListener { result ->
                if (result == PixelCopy.SUCCESS) {
                    if (cont.isActive) {
                        cont.resumeWith(Result.success(bitmap))
                    } else if (!bitmap.isRecycled) {
                        // The gesture ended before the copy landed: free it here, never while
                        // PixelCopy may still be writing into it.
                        bitmap.recycle()
                    }
                } else {
                    Log.w(TAG, "PixelCopy failed result=$result")
                    if (!bitmap.isRecycled) bitmap.recycle()
                    if (cont.isActive) cont.resumeWith(Result.success(null))
                }
            }
            try {
                PixelCopy.request(activity.window, src, bitmap, listener, handler)
            } catch (t: Throwable) {
                Log.w(TAG, "PixelCopy request rejected", t)
                if (!bitmap.isRecycled) bitmap.recycle()
                if (cont.isActive) cont.resumeWith(Result.success(null))
            }
        }
    }

    /** Draws [base] centre-cropped, overlays [shot], then box-blurs at the small size. */
    private fun blurSmall(
        shot: Bitmap,
        base: Bitmap?,
        width: Int,
        height: Int,
        radiusPx: Float,
    ): Bitmap {
        val smallW = (width / 6).coerceIn(MIN_SMALL_WIDTH, MAX_SMALL_WIDTH)
        val smallH = (height * smallW / width).coerceAtLeast(MIN_SMALL_WIDTH)
        val out = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        // Opaque base: any transparent hole (an uncaptured SurfaceView film) shows the blurred
        // wallpaper still instead of black.
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        if (base != null) drawCover(canvas, base, smallW, smallH, paint)
        canvas.drawBitmap(shot, null, Rect(0, 0, smallW, smallH), paint)
        val pixels = IntArray(smallW * smallH)
        out.getPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
        val scale = smallW.toFloat() / width
        val radius = (radiusPx * scale).roundToInt().coerceIn(2, 16)
        repeat(BOX_BLUR_PASSES) { Images.boxBlur(pixels, smallW, smallH, radius) }
        out.setPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
        return out
    }

    private fun drawCover(canvas: Canvas, src: Bitmap, dstW: Int, dstH: Int, paint: Paint) {
        val srcW = src.width
        val srcH = src.height
        if (srcW <= 0 || srcH <= 0) return
        val scale = max(dstW.toFloat() / srcW, dstH.toFloat() / srcH)
        val cropW = (dstW / scale).roundToInt().coerceIn(1, srcW)
        val cropH = (dstH / scale).roundToInt().coerceIn(1, srcH)
        val left = (srcW - cropW) / 2
        val top = (srcH - cropH) / 2
        canvas.drawBitmap(
            src,
            Rect(left, top, left + cropW, top + cropH),
            Rect(0, 0, dstW, dstH),
            paint,
        )
    }

    /** A software bitmap for drawing onto the small software canvas. */
    private fun softwareBitmapOf(image: ImageBitmap): Bitmap? {
        val bitmap = image.asAndroidBitmap()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            return bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        return bitmap
    }

    private tailrec fun Context.activityOrNull(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activityOrNull()
        else -> null
    }
}
