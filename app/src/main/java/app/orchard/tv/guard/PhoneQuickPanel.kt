package app.orchard.tv.guard

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.orchard.tv.ProductTraits
import app.orchard.tv.system.DiagLog
import app.orchard.tv.ui.phone.PhoneQuickPanelBackdrop
import app.orchard.tv.ui.phone.PhoneQuickPanelContent
import app.orchard.tv.ui.phone.phoneQuickPanelEstimatedHeightPx
import app.orchard.tv.ui.phone.phoneQuickPanelOpenOnRelease
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The child-mode quick panel overlay: an accessibility overlay window owned by the guard service.
 *
 * The system status bar and its shade are disabled by the device owner in child mode, so a
 * downward pull from the top edge opens this panel instead of the system shade. Because it is a
 * `TYPE_ACCESSIBILITY_OVERLAY` window that is not focusable and does not steal focus, the app
 * under it (a playing video, the child desktop) stays resumed. The window stops above the
 * navigation-bar band so [NavBarCover] stays tappable; while the panel is up the cover expands
 * over the band and Home, Back and Recents all close the panel first, Back being consumed when
 * it closed it. Screen off, leaving child mode, a display
 * geometry change, the guard service going away, or the shell coming to the front all remove the
 * window, so the panel can never be left covering the screen with no way out.
 */
internal object PhoneQuickPanel {
    private const val TAG = "PhoneQuickPanel"
    private const val REVEAL_ANIM_MS = 180L

    /** 0..1 open progress; the Compose panel translates itself by `-(1 - reveal) * height`. */
    internal val reveal = mutableFloatStateOf(0f)

    /** Panel height in px measured by Compose; 0 uses the estimated content height. */
    private var panelHeightPx = 0f

    /**
     * Heavily blurred screenshot of what was on screen when the panel opened, treated as a
     * wallpaper-tinted frosted glass (wallpaper colors remain visible). Null until the screenshot
     * arrives, or when the display could not be captured (then the Compose panel paints an opaque
     * neutral frosted fallback).
     */
    internal val backdrop = mutableStateOf<ImageBitmap?>(null)
    // Memory fix: keep the Bitmap behind [backdrop] so the full-screen blurred frame can be
    // recycled when the panel closes or another frame replaces it.
    private var backdropBitmap: Bitmap? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val backdropExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "quick-panel-backdrop").apply { isDaemon = true }
    }
    private var backdropToken = 0

    private var service: AccessibilityService? = null
    private var host: QuickPanelHost? = null
    private var width = 0
    private var height = 0
    private var topInset = 0
    private var pulling = false
    private var animator: ValueAnimator? = null

    /** Registers the service that owns the overlay window. */
    fun attach(service: AccessibilityService) {
        this.service = service
    }

    /**
     * Syncs the panel with the guard state on the phone overlay poll: the service reference is
     * kept fresh, child mode leaving closes the panel, and a changed display geometry (rotation,
     * cutout or navigation bar change) closes it instead of leaving a stale window behind.
     */
    fun sync(service: AccessibilityService, visible: Boolean) {
        if (!ProductTraits.isPhone) {
            detach()
            return
        }
        if (!visible) {
            if (host != null || pulling || animator != null) hide()
            return
        }
        this.service = service
        if (host != null) {
            val geometry = panelGeometry(service) ?: return
            if (geometry.width != width || geometry.height != height || geometry.topInset != topInset) {
                DiagLog.i("$TAG display geometry changed; closing panel")
                hide()
            }
        }
    }

    /**
     * Adds the (still fully hidden) panel window for a pull that just started. Returns false when
     * the service or display geometry is unavailable; the pull then does nothing and is logged.
     */
    fun beginPull(): Boolean {
        if (!ProductTraits.isPhone) return false
        val svc = resolveService() ?: return false
        if (!ensureWindow(svc)) return false
        cancelAnimator()
        pulling = true
        reveal.value = 0f
        return true
    }

    /** Follows the finger during a pull from the top edge; [dyPx] is the distance from touch down. */
    fun dragPull(dyPx: Float) {
        if (!pulling || host == null) return
        val panelHeight = effectiveHeightPx()
        if (panelHeight <= 0f) return
        reveal.value = (dyPx / panelHeight).coerceIn(0f, 1f)
    }

    /** Settles a pull on release: open past the threshold or fling, otherwise slide back out. */
    fun endPull(dyPx: Float, velocityPxPerSec: Float) {
        if (!pulling) return
        pulling = false
        val panelHeight = effectiveHeightPx()
        val density = service?.resources?.displayMetrics?.density ?: 1f
        if (phoneQuickPanelOpenOnRelease(dyPx, velocityPxPerSec, panelHeight, density)) {
            animateReveal(1f)
        } else {
            animateReveal(0f) { removeWindow() }
        }
    }

    /**
     * Completes a pull interrupted by the system status-bar gesture (EMUI transfers touch focus
     * when a pull from the status-bar band leaves it), leaving the panel open instead of
     * dropping it. Returns false when no live pull window exists.
     */
    fun commitInterruptedPull(): Boolean {
        if (!pulling || host == null) return false
        pulling = false
        animateReveal(1f)
        return true
    }

    /** Cancels an interrupted pull and hides the window. */
    fun cancelPull() {
        if (!pulling) return
        pulling = false
        animateReveal(0f) { removeWindow() }
    }

    /** Opens the panel without a pull, e.g. for a programmatic show. */
    fun requestShow() {
        if (!ProductTraits.isPhone) return
        val svc = resolveService() ?: return
        if (!ensureWindow(svc)) return
        cancelAnimator()
        pulling = false
        reveal.value = 0f
        animateReveal(1f)
    }

    /** Closes the panel and removes its window at once. */
    fun hide() {
        cancelAnimator()
        pulling = false
        reveal.value = 0f
        removeWindow()
    }

    /** Closes the panel if it is up; true when it was. */
    fun hideIfShowing(): Boolean {
        if (host == null) return false
        hide()
        return true
    }

    /** Whether the panel window is currently up; the navigation-bar cover reads this. */
    fun isShowing(): Boolean = host != null

    /** Called when the guard service goes away. */
    fun detach() {
        hide()
        service = null
    }

    /** Lets the navigation-bar cover expand over the band while the panel is up, and collapse. */
    private fun notifyNavBarCover() {
        val svc = service ?: return
        mainHandler.post {
            if (service === svc) NavBarCover.sync(svc)
        }
    }

    private fun resolveService(): AccessibilityService? =
        service ?: HomeGuardService.activeService()?.also { service = it }

    private fun effectiveHeightPx(): Float {
        if (panelHeightPx > 0f) return panelHeightPx
        val density = service?.resources?.displayMetrics?.density ?: 1f
        return phoneQuickPanelEstimatedHeightPx(topInset, density).coerceAtLeast(1f)
    }

    private fun ensureWindow(svc: AccessibilityService): Boolean {
        val geometry = panelGeometry(svc)
        if (geometry == null || geometry.width <= 0 || geometry.height <= 0) {
            Log.e(TAG, "display geometry unavailable")
            return false
        }
        if (host != null) {
            if (geometry.width == width && geometry.height == height && geometry.topInset == topInset) {
                return true
            }
            removeWindow()
        }
        val wm = svc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            Log.e(TAG, "WindowManager unavailable")
            return false
        }
        val panelHost = QuickPanelHost(svc)
        panelHost.setContent {
            PhoneQuickPanelContent(
                windowWidthPx = geometry.width,
                windowHeightPx = geometry.height,
                topInsetPx = geometry.topInset,
                reveal = { reveal.value },
                backdrop = { backdrop.value },
                onPanelHeight = { px -> if (px > 0f) panelHeightPx = px },
                onHide = { hide() },
            )
        }
        val lp = layoutParams(geometry, svc)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val blurOn = runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)
            DiagLog.i("$TAG cross-window blur enabled=$blurOn")
        }
        return runCatching { wm.addView(panelHost, lp) }
            .onSuccess {
                host = panelHost
                width = geometry.width
                height = geometry.height
                topInset = geometry.topInset
                panelHeightPx = phoneQuickPanelEstimatedHeightPx(
                    geometry.topInset,
                    svc.resources.displayMetrics.density,
                )
                DiagLog.i(
                    "$TAG window added ${geometry.width}x${geometry.height} topInset=${geometry.topInset}",
                )
                notifyNavBarCover()
                requestBackdrop(svc)
            }
            .onFailure {
                DiagLog.e("$TAG could not add the panel window", it)
                panelHost.dispose()
            }
            .isSuccess
    }

    private fun removeWindow() {
        val panelHost = host ?: return
        host = null
        val wm = service?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        panelHost.dispose()
        runCatching { wm?.removeView(panelHost) }
            .onFailure { DiagLog.e("$TAG could not remove the panel window", it) }
        width = 0
        height = 0
        topInset = 0
        panelHeightPx = 0f
        backdropToken += 1
        // Memory fix: the panel window is detached; drop and recycle the full-screen backdrop.
        clearBackdrop()
        DiagLog.i("$TAG window removed")
        notifyNavBarCover()
    }

    /**
     * Memory fix: clears the Compose backdrop state and recycles its full-screen Bitmap
     * (about 10 MB at 1080x2400). The recycle is posted so a DrawTransaction already in
     * flight on RenderThread finishes before the pixels are freed. Main thread only.
     */
    private fun clearBackdrop() {
        backdrop.value = null
        val old = backdropBitmap
        backdropBitmap = null
        if (old != null) {
            mainHandler.post { runCatching { if (!old.isRecycled) old.recycle() } }
        }
    }

    private fun animateReveal(target: Float, onEnd: (() -> Unit)? = null) {
        cancelAnimator()
        val from = reveal.value
        if (abs(target - from) < 0.001f) {
            reveal.value = target
            onEnd?.invoke()
            return
        }
        val anim = ValueAnimator.ofFloat(from, target)
        anim.duration = (REVEAL_ANIM_MS * abs(target - from)).toLong().coerceAtLeast(60L)
        anim.addUpdateListener { reveal.value = it.animatedValue as Float }
        anim.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false

            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled) onEnd?.invoke()
            }
        })
        animator = anim
        anim.start()
    }

    private fun cancelAnimator() {
        val anim = animator ?: return
        animator = null
        anim.cancel()
    }

    private data class PanelGeometry(val width: Int, val height: Int, val topInset: Int)

    /**
     * Full display width and the display height minus the navigation-bar band, so the window
     * covers the whole screen except the bar that [NavBarCover] answers the Home taps on.
     */
    private fun panelGeometry(svc: AccessibilityService): PanelGeometry? {
        val navHeight = NavBarCover.coveredBandHeight(svc)
        val top = PhoneTopStrip.topInset(svc)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = svc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return null
            val metrics = runCatching { wm.currentWindowMetrics }.getOrNull() ?: return null
            val bounds = metrics.bounds
            return PanelGeometry(
                width = bounds.width(),
                height = (bounds.height() - navHeight).coerceAtLeast(1),
                topInset = top,
            )
        }
        val wm = svc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return null
        val real = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(real)
        val dm = svc.resources.displayMetrics
        val fullWidth = if (real.widthPixels > 0) real.widthPixels else dm.widthPixels
        val fullHeight = if (real.heightPixels > 0) real.heightPixels else dm.heightPixels
        return PanelGeometry(
            width = fullWidth,
            height = (fullHeight - navHeight).coerceAtLeast(1),
            topInset = top,
        )
    }

    /**
     * Captures the current display once and stores a heavily blurred copy as the panel backdrop.
     * Cross-window blur (FLAG_BLUR_BEHIND) is disabled by some ROMs (Honor MagicOS reports
     * isCrossWindowBlurEnabled=false), so the blur is done on the captured frame instead: the
     * frame is downscaled to [PhoneQuickPanelBackdrop.SMALL_WIDTH], box-blurred four times,
     * graded into a frosted glass that keeps the wallpaper's color clouds visible (like
     * OriginOS's wallpaper-aware blur) and stretched back. Failure is logged; the Compose panel
     * then keeps its opaque neutral frosted fallback so no sharp wallpaper shows.
     */
    private fun requestBackdrop(svc: AccessibilityService) {
        backdropToken += 1
        // Memory fix: recycle any previous backdrop instead of only dropping the reference.
        clearBackdrop()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Log.e(TAG, "backdrop capture needs Android 11; using the frosted fallback")
            return
        }
        captureBackdrop(svc, backdropToken)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureBackdrop(svc: AccessibilityService, token: Int) {
        runCatching {
            svc.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                backdropExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val source = try {
                            val buffer = result.hardwareBuffer
                            try {
                                Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                    ?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                buffer.close()
                            }
                        } catch (error: Exception) {
                            Log.e(TAG, "backdrop screenshot conversion failed", error)
                            null
                        }
                        if (source == null) {
                            Log.e(TAG, "backdrop screenshot produced no bitmap")
                            return
                        }
                        val blurred = runCatching { blurBackdrop(source) }
                            .onFailure { Log.e(TAG, "backdrop blur failed", it) }
                            .getOrNull()
                        source.recycle()
                        if (blurred == null) {
                            Log.e(TAG, "backdrop blur produced no bitmap")
                            return
                        }
                        mainHandler.post {
                            if (token == backdropToken && host != null) {
                                // Memory fix: adopt this frame and recycle any previous one.
                                clearBackdrop()
                                backdropBitmap = blurred
                                backdrop.value = blurred.asImageBitmap()
                            } else {
                                // Memory fix: the panel closed or a newer capture won; recycle
                                // this otherwise unreferenced full-screen frame.
                                mainHandler.post { runCatching { if (!blurred.isRecycled) blurred.recycle() } }
                            }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.e(TAG, "backdrop screenshot failed code=$errorCode; using the frosted fallback")
                    }
                },
            )
        }.onFailure {
            Log.e(TAG, "backdrop screenshot request was rejected; using the frosted fallback", it)
        }
    }

    private fun blurBackdrop(source: Bitmap): Bitmap {
        val smallWidth = PhoneQuickPanelBackdrop.SMALL_WIDTH
            .coerceAtMost(source.width.coerceAtLeast(1))
        val smallHeight = (source.height.toFloat() * smallWidth / source.width)
            .roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
        val pixels = IntArray(smallWidth * smallHeight)
        small.getPixels(pixels, 0, smallWidth, 0, 0, smallWidth, smallHeight)
        repeat(PhoneQuickPanelBackdrop.BOX_BLUR_PASSES) {
            boxBlur(pixels, smallWidth, smallHeight, PhoneQuickPanelBackdrop.BOX_BLUR_RADIUS)
        }
        val tint = PhoneQuickPanelBackdrop.grade(pixels, smallWidth, smallHeight)
        Log.i(
            TAG,
            "backdrop adaptive tint top=${tint.topRed.toInt()},${tint.topGreen.toInt()},${tint.topBlue.toInt()} " +
                "bottom=${tint.bottomRed.toInt()},${tint.bottomGreen.toInt()},${tint.bottomBlue.toInt()}",
        )
        small.setPixels(pixels, 0, smallWidth, 0, 0, smallWidth, smallHeight)
        val blurred = Bitmap.createScaledBitmap(small, source.width, source.height, true)
        small.recycle()
        return blurred
    }

    private fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int) {
        val temp = IntArray(pixels.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                for (dx in -radius..radius) {
                    val xx = (x + dx).coerceIn(0, width - 1)
                    val p = pixels[row + xx]
                    a += (p ushr 24) and 0xFF
                    r += (p shr 16) and 0xFF
                    g += (p shr 8) and 0xFF
                    b += p and 0xFF
                    n += 1
                }
                temp[row + x] = ((a / n) shl 24) or ((r / n) shl 16) or
                    ((g / n) shl 8) or (b / n)
            }
        }
        for (y in 0 until height) {
            for (x in 0 until width) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                for (dy in -radius..radius) {
                    val yy = (y + dy).coerceIn(0, height - 1)
                    val p = temp[yy * width + x]
                    a += (p ushr 24) and 0xFF
                    r += (p shr 16) and 0xFF
                    g += (p shr 8) and 0xFF
                    b += p and 0xFF
                    n += 1
                }
                pixels[y * width + x] = ((a / n) shl 24) or ((r / n) shl 16) or
                    ((g / n) shl 8) or (b / n)
            }
        }
    }

    private fun layoutParams(geometry: PanelGeometry, svc: AccessibilityService): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Frosted glass: blur whatever is behind the full-screen scrim (cross-window blur,
            // Android 12+). The heavier scrim and card tint below keep the panel opaque enough
            // when a ROM has cross-window blur switched off.
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        }
        return WindowManager.LayoutParams(
            geometry.width,
            geometry.height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = (30f * svc.resources.displayMetrics.density).toInt()
            }
        }
    }

    /**
     * Hosts the panel's Compose view in an accessibility overlay window. A plain WindowManager
     * window has no activity, so the view carries its own lifecycle and saved-state owners for
     * Compose (the same pattern [app.orchard.tv.dream.AerialDream] uses).
     */
    private class QuickPanelHost(context: Context) : FrameLayout(context), LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        private val compose = ComposeView(context)
        private var disposed = false

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

        init {
            savedState.performRestore(null)
            registry.currentState = Lifecycle.State.CREATED
            compose.setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool,
            )
            // A WindowManager root view has no activity owner: the window's root view carries
            // the owners, as AerialDream's decor view does.
            setViewTreeLifecycleOwner(this)
            setViewTreeSavedStateRegistryOwner(this)
            addView(compose, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }

        fun setContent(content: @Composable () -> Unit) {
            compose.setContent(content)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (registry.currentState == Lifecycle.State.CREATED) {
                registry.currentState = Lifecycle.State.RESUMED
            }
        }

        override fun onDetachedFromWindow() {
            destroyLifecycle()
            super.onDetachedFromWindow()
        }

        fun dispose() {
            if (disposed) return
            disposed = true
            destroyLifecycle()
        }

        private fun destroyLifecycle() {
            if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
                registry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }
}
