package app.orchard.tv.guard

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import androidx.annotation.RequiresApi
import app.orchard.tv.MainActivity
import app.orchard.tv.ProductTraits
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.system.DiagLog
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Duration of the app-shrinks-into-home transition. */
internal const val PHONE_HOME_SHOW_MS = 640L

/** The shrink begins fading the frame out after this share of the animation. */
private const val FADE_START = 0.35f

/** Final scale when a tile target is known, and when the frame shrinks to the screen middle. */
private const val MIN_TILE_SCALE = 0.10f
private const val MAX_TILE_SCALE = 0.45f
private const val CENTER_SCALE = 0.55f

/** The shell's Motion.EaseOut curve for the window animation (PathInterpolator, API 21). */
private const val EASE_OUT_X1 = 0.23f
private const val EASE_OUT_Y1 = 1f
private const val EASE_OUT_X2 = 0.32f
private const val EASE_OUT_Y2 = 1f

/** Rectangles in window pixels (pure Kotlin so the transform can be unit-tested). */
internal data class HomeShowBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

internal data class HomeShowTransform(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val alpha: Float,
)

/** Scale, translation and alpha of the shrinking app frame at [progress] (0..1). */
internal fun homeShowTransform(progress: Float, content: HomeShowBox, target: HomeShowBox?): HomeShowTransform {
    val p = progress.coerceIn(0f, 1f)
    val finalScale = if (target != null && content.width > 0f) {
        (target.width / content.width).coerceIn(MIN_TILE_SCALE, MAX_TILE_SCALE)
    } else {
        CENTER_SCALE
    }
    val scale = 1f + (finalScale - 1f) * p
    val endX = target?.centerX ?: content.centerX
    val endY = target?.centerY ?: content.centerY
    val translationX = (endX - content.centerX) * p
    val translationY = (endY - content.centerY) * p
    val alpha = if (p <= FADE_START) {
        1f
    } else {
        (1f - (p - FADE_START) / (1f - FADE_START)).coerceIn(0f, 1f)
    }
    return HomeShowTransform(scale, translationX, translationY, alpha)
}

/**
 * PHONE-SEAM: the phone return-home transition (2026-12-27).
 *
 * Home on the phone is answered by [NavBarCover] instead of the system, so the shell is brought
 * back with a normal activity start — and the system plays its default cross-app transition over
 * the app in front (the desktop sliding in from the right). This object replaces it with the
 * shrink the stock launchers use: the app frame is captured, shown in a full-screen accessibility
 * overlay, the shell is brought back underneath it, and once the shell has focus the captured
 * frame shrinks and fades towards the app's tile (or the middle of the screen) while the desktop
 * is already underneath, without any system transition visible.
 *
 * Capture needs Android 11 (`AccessibilityService.takeScreenshot`; the phone accessibility
 * config declares `canTakeScreenshot`). On older phones, when the screenshot fails, or when the
 * app was landscape (a fullscreen video) and the phone desktop is portrait-locked, the captured
 * frame cannot be shown: the shell is then started with FLAG_ACTIVITY_NO_ANIMATION (no system
 * slide, no shrink) and the skip is logged explicitly.
 *
 * Android 14 does not honor FLAG_ACTIVITY_NO_ANIMATION (nor overrideActivityTransition /
 * ActivityOptions) for this cross-task start: the vendor shell still plays its own transition
 * from the app to the desktop underneath the overlay (measured on vivo V2162A OriginOS 4 and
 * OnePlus LE2110 Android 14, ~650-700 ms; Android 12 honors the flag and plays none). On Android
 * 14+ the app holds the global transition animation scale at 0 for this one shell start (it has
 * WRITE_SECURE_SETTINGS) and restores the previous value when the overlay is removed, so the
 * system skips the transition just like Android 12 and the shrink still reveals the live desktop
 * from the moment the shell has focus. If the scale cannot be written, the shrink instead waits
 * until the system transition has settled (shell start + TRANSITION_SETTLE_MS scaled by the
 * transition animation scale) before revealing the desktop. A left-off scale is recovered on the
 * next service start / Home press.
 *
 * Only the phone flavor arms anything: TV builds keep their existing starts untouched.
 */
internal object PhoneHomeShow {
    private const val TAG = "PhoneHomeShow"

    /** How long the capture may take before the shell is brought back without it. */
    private const val CAPTURE_TIMEOUT_MS = 350L

    /** How long to wait for the shell window's focus before starting the shrink anyway. */
    private const val FOCUS_TIMEOUT_MS = 700L

    /** How long to wait for the overlay's first frame to commit before starting the shell anyway. */
    private const val FRAME_TIMEOUT_MS = 200L

    /**
     * Time the system's own cross-task transition takes after the shell start on Android 14+
     * (scaled by the system transition animation scale). The overlay must stay opaque for this
     * long before the shrink starts revealing the desktop underneath.
     */
    private const val TRANSITION_SETTLE_MS = 800L

    /** How long a held transition animation scale may stay off before it is force-restored. */
    private const val TRANSITION_HOLD_TIMEOUT_MS = 2500L

    private const val PREFS_NAME = "phone_home_show"
    private const val KEY_HELD_TRANSITION_SCALE = "held_transition_scale"
    private const val UNSET_TRANSITION_SCALE = "__unset__"

    private val main = Handler(Looper.getMainLooper())
    private val captureExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "phone-home-show").apply { isDaemon = true }
    }
    private var generation = 0L

    /** Home-page / dock tile bounds by package, reported by the desktop layout (main thread). */
    private val visibleTargets = HashMap<String, Rect>()

    /** Desktop pager page each app was last launched from (phone desktop, main thread only). */
    private val launchPages = HashMap<String, Int>()

    /** Last desktop page shown, used when an external app was not launched from the desktop. */
    private var lastDesktopPage: Int? = null

    private var overlayView: HomeFrameView? = null
    private var overlayWindowManager: WindowManager? = null
    private var overlayAnimator: ValueAnimator? = null
    private var overlayGeneration = 0L
    private var overlayPackage: String? = null
    private var overlayScreen: Rect? = null
    private var waitingForFocus = false
    private var shellStartedAt = 0L
    private var holdingTransitionScale = false
    private var heldTransitionScaleOriginal: String? = null
    private var heldTransitionContext: Context? = null
    private val restoreTransitionTimeout = Runnable {
        DiagLog.i("$TAG restoring the transition animation scale after the hold timeout")
        releaseHeldTransitionScale()
    }
    private var overlayShellStarted = false
    private var overlayStartShell: (() -> Unit)? = null
    private val frameTimeout = Runnable {
        if (overlayView == null || overlayShellStarted) return@Runnable
        DiagLog.i("$TAG overlay first frame did not commit in ${FRAME_TIMEOUT_MS} ms; starting the shell")
        overlayStartShell?.invoke()
    }
    private val focusTimeout = Runnable {
        if (!waitingForFocus) return@Runnable
        DiagLog.i("$TAG shell window did not focus in ${FOCUS_TIMEOUT_MS} ms; starting the shrink")
        scheduleShrink()
    }
    private val shrinkGate = Runnable {
        if (!waitingForFocus) return@Runnable
        startShrink()
    }

    /**
     * Records the on-screen bounds of a home-page or dock tile, so the return-home shrink can
     * target the icon the app was opened from. A null [bounds] removes the package (the tile
     * left the layout). Main thread only; the desktop layout reports on every layout pass.
     */
    fun noteHomeTile(packageName: String, bounds: Rect?) {
        if (!ProductTraits.isPhone) return
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            visibleTargets.remove(packageName)
        } else {
            visibleTargets[packageName] = Rect(bounds)
        }
    }

    /**
     * Records the desktop pager page an app was launched from, so pressing Home in that app
     * returns to that page instead of the clock page. Main thread only; the desktop reports it
     * on every tile / folder / dock / search launch.
     */
    fun noteLaunchPage(packageName: String, page: Int) {
        if (!ProductTraits.isPhone || page < 0) return
        launchPages[packageName] = page
    }

    /** Records the desktop page currently shown, the fallback for apps not launched from here. */
    fun noteDesktopPage(page: Int) {
        if (!ProductTraits.isPhone || page < 0) return
        lastDesktopPage = page
    }

    /**
     * Extra value for a Home returning from an external app: the page that app was launched from,
     * else the last desktop page, else keep the pager page as it is.
     */
    private fun returnPageFor(packageName: String?): Int =
        packageName?.let { launchPages[it] } ?: lastDesktopPage ?: MainActivity.HOME_RETURN_PAGE_KEEP

    /** Same as [returnPageFor] when the caller no longer knows the foreground package. */
    fun externalReturnPage(): Int = lastDesktopPage ?: MainActivity.HOME_RETURN_PAGE_KEEP

    /** Called from MainActivity.onWindowFocusChanged(true) once the shell window is in front. */
    fun onShellFocused() {
        if (!ProductTraits.isPhone || !waitingForFocus) return
        scheduleShrink()
    }

    /**
     * Starts the shrink once the system's cross-task transition has settled (its transition
     * animation scale can shorten it; 0 disables it). On Android 12 and older the shell start is
     * not animated at all, so the shrink starts right away.
     */
    private fun scheduleShrink() {
        if (!waitingForFocus) return
        main.removeCallbacks(focusTimeout)
        val settle = transitionSettleMs()
        val wait = shellStartedAt + settle - SystemClock.uptimeMillis()
        main.removeCallbacks(shrinkGate)
        if (wait <= 0L) {
            shrinkGate.run()
        } else {
            DiagLog.i("$TAG holding the overlay ${wait} ms for the system transition to settle")
            main.postDelayed(shrinkGate, wait)
        }
    }

    private fun transitionSettleMs(): Long {
        if (Build.VERSION.SDK_INT < 34) return 0L
        val resolver = overlayView?.context?.contentResolver
        if (resolver == null) {
            Log.w(TAG, "overlay context missing; waiting the full transition settle")
            return TRANSITION_SETTLE_MS
        }
        val scale = try {
            Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
        } catch (e: Exception) {
            Log.w(TAG, "could not read transition animation scale; waiting the full transition settle", e)
            return TRANSITION_SETTLE_MS
        }
        if (scale == 0f) return 0L
        if (!scale.isFinite() || scale < 0f) {
            Log.w(TAG, "transition animation scale is invalid: $scale; waiting the full transition settle")
            return TRANSITION_SETTLE_MS
        }
        return (TRANSITION_SETTLE_MS * scale.coerceAtMost(2f)).toLong()
    }

    /**
     * Temporarily sets the global transition animation scale to 0 so the shell start on Android
     * 14+ skips the vendor cross-task transition. The previous raw value is persisted first so it
     * can be restored after the overlay is gone (and recovered after a crash via
     * [recoverHeldTransitionScale]). Explicit failure logs and leaves the scale untouched; the
     * shrink then waits for the transition to settle instead.
     */
    private fun holdSystemTransitions(service: AccessibilityService) {
        if (holdingTransitionScale) return
        val resolver = service.contentResolver
        val original = try {
            Settings.Global.getString(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE)
        } catch (e: Exception) {
            Log.w(TAG, "could not read the transition animation scale; the shrink will wait for the system transition", e)
            return
        }
        if (original != null && original.toFloatOrNull() == 0f) {
            DiagLog.i("$TAG system transitions are already off")
            return
        }
        val stored = original ?: UNSET_TRANSITION_SCALE
        val prefs = service.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_HELD_TRANSITION_SCALE, stored).commit()
        val written = runCatching {
            Settings.Global.putString(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, "0")
        }.onFailure {
            Log.w(TAG, "could not turn system transitions off for the return-home start; the shrink will wait for the transition", it)
        }.isSuccess
        if (!written) {
            prefs.edit().remove(KEY_HELD_TRANSITION_SCALE).apply()
            return
        }
        holdingTransitionScale = true
        heldTransitionScaleOriginal = stored
        heldTransitionContext = service.applicationContext
        main.removeCallbacks(restoreTransitionTimeout)
        main.postDelayed(restoreTransitionTimeout, TRANSITION_HOLD_TIMEOUT_MS)
        DiagLog.i("$TAG holding system transitions off for the return-home start (was $stored)")
    }

    /** Restores the transition animation scale held by [holdSystemTransitions], if any. */
    private fun releaseHeldTransitionScale() {
        main.removeCallbacks(restoreTransitionTimeout)
        if (!holdingTransitionScale) return
        holdingTransitionScale = false
        val stored = heldTransitionScaleOriginal
        val context = heldTransitionContext
        heldTransitionScaleOriginal = null
        heldTransitionContext = null
        if (context == null) {
            Log.w(TAG, "held transition animation scale has no context to restore into")
            return
        }
        restoreTransitionScale(context, stored, "release")
    }

    /** Keeps a held transition scale off for one transition before restoring it (fallback path). */
    private fun releaseHeldTransitionScaleAfterTransition() {
        if (!holdingTransitionScale) return
        main.removeCallbacks(restoreTransitionTimeout)
        main.postDelayed(restoreTransitionTimeout, TRANSITION_SETTLE_MS)
    }

    /**
     * Restores a transition animation scale left off by an interrupted return-home transition
     * (process death while holding it). Called from HomeGuardService.onCreate and every bringHome.
     */
    fun recoverHeldTransitionScale(context: Context) {
        if (!ProductTraits.isPhone || holdingTransitionScale) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_HELD_TRANSITION_SCALE, null) ?: return
        Log.w(TAG, "recovering a transition animation scale left off by an interrupted return-home")
        restoreTransitionScale(context, stored, "recover")
    }

    private fun restoreTransitionScale(context: Context, stored: String?, reason: String) {
        val resolver = context.contentResolver
        val target = if (stored == null || stored == UNSET_TRANSITION_SCALE) "1.0" else stored
        runCatching {
            Settings.Global.putString(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, target)
        }.onSuccess {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_HELD_TRANSITION_SCALE)
                .apply()
            DiagLog.i("$TAG system transitions restored ($reason, value=$target)")
        }.onFailure {
            Log.e(TAG, "could not restore the transition animation scale ($reason); value=$target", it)
        }
    }

    /** Starts the shell without an overlay; a held transition scale is restored after the start. */
    private fun fallbackStartShell(service: AccessibilityService, returnPage: Int?) {
        startShell(service, noAnimation = true, returnPage = returnPage)
        releaseHeldTransitionScaleAfterTransition()
    }

    /**
     * Stops the system's cross-app animation for the shell start that is about to show the
     * overlay, so the shell settles underneath it immediately.
     */
    fun suppressSystemTransitionIfArmed(activity: android.app.Activity) {
        if (!ProductTraits.isPhone || !waitingForFocus) return
        @Suppress("DEPRECATION")
        runCatching { activity.overridePendingTransition(0, 0) }
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                activity.overrideActivityTransition(android.app.Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
                activity.overrideActivityTransition(android.app.Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
            }
        }
    }

    /** Called when the accessibility service goes away. */
    fun detach() {
        cancel()
        overlayWindowManager = null
    }

    /** Abandons a return-home transition in flight (e.g. the screen turned off). */
    fun cancel() {
        generation++
        removeOverlay()
    }

    /**
     * Brings the shell back with the app-shrinks-into-home transition. Called from the phone
     * navigation bar's Home slot (via HomeGuardService) for every Home press. [keepDesktopPage]
     * marks a press that also closed an overlay (the quick panel), so Home lands on the desktop
     * page it was on instead of the clock page.
     */
    fun bringHome(service: AccessibilityService, keepDesktopPage: Boolean = false) {
        if (!ProductTraits.isPhone) {
            startShell(service)
            return
        }
        if (HomeGuardService.isAerialResumed()) {
            // Home on Home: no transition; the in-app reset runs through onNewIntent. A page or
            // sheet above the desktop (Control Center, guard panel, quick panel) closes and lands
            // back on the desktop page it was opened from; the bare desktop goes to the clock page.
            val overlayOpen = keepDesktopPage || PolicyProduct.shellOverlayOpen()
            startShell(
                service,
                returnPage = if (overlayOpen) {
                    MainActivity.HOME_RETURN_PAGE_KEEP
                } else {
                    MainActivity.HOME_RETURN_PAGE_CLOCK
                },
            )
            return
        }
        val gen = ++generation
        val foreground = HomeGuardService.currentForegroundPackage()
        val returnPage = returnPageFor(foreground)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            DiagLog.i("$TAG screenshot transition needs Android 11; starting the shell without a transition")
            fallbackStartShell(service, returnPage)
            return
        }
        recoverHeldTransitionScale(service)
        if (Build.VERSION.SDK_INT >= 34) holdSystemTransitions(service)
        val timeout = Runnable {
            if (gen != generation) return@Runnable
            generation++
            DiagLog.i("$TAG screenshot did not arrive in ${CAPTURE_TIMEOUT_MS} ms; starting the shell without a transition")
            fallbackStartShell(service, returnPage)
        }
        main.postDelayed(timeout, CAPTURE_TIMEOUT_MS)
        runCatching {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                captureExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val bitmap = convertScreenshot(result)
                        main.post {
                            if (gen != generation) return@post
                            main.removeCallbacks(timeout)
                            if (bitmap == null) {
                                Log.w(TAG, "screenshot produced no bitmap; starting the shell without a transition")
                                fallbackStartShell(service, returnPage)
                                return@post
                            }
                            arm(service, gen, bitmap, foreground, returnPage)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        main.post {
                            if (gen != generation) return@post
                            main.removeCallbacks(timeout)
                            Log.w(TAG, "screenshot failed code=$errorCode; starting the shell without a transition")
                            fallbackStartShell(service, returnPage)
                        }
                    }
                },
            )
        }.onFailure {
            main.removeCallbacks(timeout)
            generation++
            Log.w(TAG, "screenshot request was rejected; starting the shell without a transition", it)
            fallbackStartShell(service, returnPage)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun convertScreenshot(result: AccessibilityService.ScreenshotResult): Bitmap? =
        runCatching {
            val buffer = result.hardwareBuffer
            try {
                Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
            } finally {
                buffer.close()
            }
        }.onFailure { Log.e(TAG, "screenshot conversion failed", it) }.getOrNull()

    private fun arm(
        service: AccessibilityService,
        gen: Long,
        bitmap: Bitmap,
        foreground: String?,
        returnPage: Int?,
    ) {
        val screen = Rect(0, 0, bitmap.width, bitmap.height)
        if (isPortraitShellPhone(service) && bitmap.width > bitmap.height) {
            // Returning from a landscape app (a fullscreen video) to the portrait-locked phone
            // desktop: the captured frame cannot shrink in place.
            DiagLog.i("$TAG landscape capture on a portrait shell; starting the shell without a transition")
            // Memory fix: the full-screen capture is never shown on this path; recycle it now
            // instead of waiting for GC.
            if (!bitmap.isRecycled) bitmap.recycle()
            fallbackStartShell(service, returnPage)
            return
        }
        val content = contentRect(service, screen)
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            Log.e(TAG, "WindowManager unavailable; starting the shell without a transition")
            // Memory fix: release the full-screen capture on every early return.
            if (!bitmap.isRecycled) bitmap.recycle()
            fallbackStartShell(service, returnPage)
            return
        }
        removeOverlay(keepTransitionHold = true)
        val view = HomeFrameView(service, bitmap, screen, content)
        val params = WindowManager.LayoutParams(
            screen.width(),
            screen.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screen.left
            y = screen.top
            windowAnimations = 0
        }
        val added = runCatching { wm.addView(view, params) }
            .onFailure { Log.e(TAG, "could not add the return-home overlay", it) }
            .isSuccess
        if (!added) {
            // Memory fix: the view was never attached; free the captured frame.
            if (!bitmap.isRecycled) bitmap.recycle()
            fallbackStartShell(service, returnPage)
            return
        }
        overlayView = view
        overlayWindowManager = wm
        overlayGeneration = gen
        overlayPackage = foreground
        overlayScreen = screen
        overlayShellStarted = false
        val bringShell: () -> Unit = {
            if (overlayView === view && !overlayShellStarted) {
                overlayShellStarted = true
                main.removeCallbacks(frameTimeout)
                waitingForFocus = true
                shellStartedAt = SystemClock.uptimeMillis()
                main.postDelayed(focusTimeout, FOCUS_TIMEOUT_MS)
                // Start the shell without the system animation where the platform honors the flag.
                // On Android 14+ the scale hold keeps the vendor transition off for this start, so
                // the shrink reveals the live desktop right at focus; if the hold failed the shrink
                // waits for the transition to settle via scheduleShrink instead.
                startShell(service, noAnimation = true, returnPage = returnPage)
            }
        }
        overlayStartShell = bringShell
        view.onFirstFrameCommitted = {
            if (overlayView === view && !overlayShellStarted) {
                DiagLog.i("$TAG overlay first frames shown; starting the shell")
                bringShell()
            }
        }
        main.postDelayed(frameTimeout, FRAME_TIMEOUT_MS)
        DiagLog.i(
            "$TAG armed ${bitmap.width}x${bitmap.height} content=$content from=${foreground ?: "unknown"}",
        )
    }

    private fun startShrink() {
        val view = overlayView ?: return
        if (overlayAnimator != null) return
        waitingForFocus = false
        main.removeCallbacks(focusTimeout)
        val reduced = runCatching {
            Settings.Global.getFloat(view.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
        if (reduced) {
            DiagLog.i("$TAG reduced motion; ending the return-home transition at once")
            removeOverlay()
            return
        }
        val screen = overlayScreen
        val target = overlayPackage?.let { pkg ->
            visibleTargets[pkg]?.takeIf { screen != null && Rect.intersects(it, screen) }?.let { bounds ->
                HomeShowBox(
                    bounds.left.toFloat(),
                    bounds.top.toFloat(),
                    bounds.right.toFloat(),
                    bounds.bottom.toFloat(),
                )
            }
        }
        view.setTarget(target)
        DiagLog.i("$TAG shrink start gen=$overlayGeneration target=$target")
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PHONE_HOME_SHOW_MS
            interpolator = PathInterpolator(EASE_OUT_X1, EASE_OUT_Y1, EASE_OUT_X2, EASE_OUT_Y2)
        }
        animator.addUpdateListener { view.progress = it.animatedValue as Float }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (overlayAnimator !== animation) return
                overlayAnimator = null
                DiagLog.i("$TAG shrink done gen=$overlayGeneration")
                removeOverlay()
            }
        })
        overlayAnimator = animator
        animator.start()
    }

    private fun removeOverlay(keepTransitionHold: Boolean = false) {
        main.removeCallbacks(focusTimeout)
        main.removeCallbacks(frameTimeout)
        main.removeCallbacks(shrinkGate)
        if (!keepTransitionHold) releaseHeldTransitionScale()
        waitingForFocus = false
        overlayShellStarted = false
        overlayStartShell = null
        val animator = overlayAnimator
        overlayAnimator = null
        animator?.let { runCatching { it.cancel() } }
        val view = overlayView ?: return
        overlayView = null
        view.onFirstFrameCommitted = null
        overlayPackage = null
        overlayScreen = null
        val removed = runCatching { overlayWindowManager?.removeView(view) }
            .onFailure { Log.e(TAG, "could not remove the return-home overlay", it) }
        // Memory fix: only once the overlay is detached and the animator is cancelled can the
        // full-screen ARGB_8888 frame (about 10 MB at 1080x2400) be recycled instead of waiting
        // for the GC. Posted so a RenderThread frame already in flight finishes first.
        if (removed.isSuccess) main.post { runCatching { view.releaseFrame() } }
        // Hygiene: do not keep the WindowManager reference once the overlay is gone.
        overlayWindowManager = null
    }

    /** The visible part of the screen that shows the app: the captured frame minus system bars. */
    private fun contentRect(service: AccessibilityService, screen: Rect): Rect {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return screen
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return screen
        val insets = runCatching {
            wm.currentWindowMetrics.windowInsets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
        }.getOrNull() ?: return screen
        val rect = Rect(
            screen.left + insets.left.coerceAtLeast(0),
            screen.top + insets.top.coerceAtLeast(0),
            screen.right - insets.right.coerceAtLeast(0),
            screen.bottom - insets.bottom.coerceAtLeast(0),
        )
        return if (rect.width() > 0 && rect.height() > 0) rect else screen
    }

    /** The phone desktop is portrait-locked unless the device is a tablet (>= 600 dp). */
    private fun isPortraitShellPhone(service: AccessibilityService): Boolean =
        service.resources.configuration.smallestScreenWidthDp < 600

    private fun startShell(service: AccessibilityService, noAnimation: Boolean = false, returnPage: Int? = null) {
        val intent = MainActivity.bringBackIntent(service)
        if (noAnimation) intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (returnPage != null) intent.putExtra(MainActivity.EXTRA_HOME_RETURN_PAGE, returnPage)
        runCatching { service.startActivity(intent) }.onFailure {
            removeOverlay()
            Log.e(TAG, "could not bring the shell back", it)
        }
    }

    /**
     * The captured app frame as an overlay: the captured system-bar bands stay fixed and the app
     * content shrinks and fades towards the tile, revealing the desktop underneath.
     */
    private class HomeFrameView(
        context: Context,
        private val bitmap: Bitmap,
        private val screen: Rect,
        private val content: Rect,
    ) : View(context) {
        private val contentBox = HomeShowBox(
            content.left.toFloat(),
            content.top.toFloat(),
            content.right.toFloat(),
            content.bottom.toFloat(),
        )
        private var targetBox: HomeShowBox? = null
        private val contentRectF = RectF(content)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var registeredFirstFrame = false

        /** Runs once the overlay's first frame has been committed to the display. */
        var onFirstFrameCommitted: (() -> Unit)? = null

        var progress: Float = 0f
            set(value) {
                field = value
                invalidate()
            }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            isClickable = true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean = true

        /** Memory fix: frees the full-screen captured frame after the overlay is removed. */
        fun releaseFrame() {
            if (!bitmap.isRecycled) bitmap.recycle()
        }

        /** Sets the tile the frame shrinks towards; called when the shrink starts. */
        fun setTarget(target: HomeShowBox?) {
            targetBox = target
        }

        override fun onDraw(canvas: Canvas) {
            // Keep the captured system-bar bands fixed so the full screen stays the app until the
            // shrink finishes (the bar bands are outside the animated content).
            paint.alpha = 255
            drawBand(canvas, Rect(0, 0, screen.width(), content.top))
            drawBand(canvas, Rect(0, content.bottom, screen.width(), screen.height()))
            drawBand(canvas, Rect(0, content.top, content.left, content.bottom))
            drawBand(canvas, Rect(content.right, content.top, screen.width(), content.bottom))

            val t = homeShowTransform(progress, contentBox, targetBox)
            paint.alpha = (t.alpha * 255f).roundToInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(t.translationX, t.translationY)
            canvas.scale(t.scale, t.scale, contentBox.centerX, contentBox.centerY)
            canvas.drawBitmap(bitmap, content, contentRectF, paint)
            canvas.restore()
            if (!registeredFirstFrame) {
                registeredFirstFrame = true
                DiagLog.i("PhoneHomeShow overlay first draw")
                // Bring the shell up only after the overlay is actually on screen: otherwise the
                // shell's home window can show for a frame before the overlay covers it, flashing
                // the desktop between the app and the shrink. Two vsyncs after the first draw give
                // RenderThread the time to finish uploading the bitmap and SurfaceFlinger to latch
                // the overlay frame.
                Choreographer.getInstance().postFrameCallback {
                    Choreographer.getInstance().postFrameCallback {
                        main.post { onFirstFrameCommitted?.invoke() }
                    }
                }
            }
        }

        private fun drawBand(canvas: Canvas, band: Rect) {
            if (band.width() <= 0 || band.height() <= 0) return
            canvas.drawBitmap(bitmap, band, RectF(band), paint)
        }
    }
}
