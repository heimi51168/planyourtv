package app.orchard.tv.guard

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import app.orchard.tv.MainActivity
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.phone.nav.PhoneNavigation
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.Sounds
import app.orchard.tv.ui.phoneIsTabletShortSide
import kotlin.math.roundToInt

internal enum class NavBarAction { BACK, HOME, RECENTS }

/** Fallback row height when the framework navigation_bar_height dimen cannot be read. */
private const val BAR_ROW_HEIGHT_DP = 42f
private const val BUTTON_SLOT_WIDTH_DP = 80f
private const val PAD_RIGHT_MARGIN_DP = 60f
private const val PRESS_RADIUS_DP = 19f

/**
 * Replaces the phone's bottom navigation bar with the guard's own bar whenever the guard service
 * runs, in both parent and child mode.
 *
 * The native Home/Recents are SystemUI-injected and vendor Home handlers (vivo
 * com.bbk.launcher2) resume their own launcher without asking the resolver, so an accessibility
 * key filter never sees them. A TYPE_ACCESSIBILITY_OVERLAY takes the native navigation band
 * (its window matches the system band height/position exactly): it draws three white buttons
 * using the same 36dp vectors and 80dp spacing as vivo's three-button bar (Recents / Home / Back).
 * The button row height follows the device's own `android:dimen/navigation_bar_height` (e.g. 44dp
 * / 47.2dp / 60dp depending on device), and the icons are centred vertically in it like the
 * native glyphs; the opaque backing covers the full native bar height so a brief native bar
 * flash during an app launch never peeks above the redrawn bar. Phones center the cluster
 * horizontally like vivo; tablets anchor it bottom-right
 * with the Back center fixed 100dp from the right edge (the Back slot's right edge is 60dp from
 * the edge). On a 360dp phone the centered vivo positions and the tablet anchor are the same
 * slots, so the Back hit target sits at the same distance from the bottom-right corner on phones
 * and tablets in portrait and landscape. The cover swallows every other tap in the band
 * (including Lenovo's tablet taskbar entries) and replaces the vendor bar.
 *
 * Only three-button navigation is covered: gesture and two-button bars are left alone. The bar is
 * also removed while the native bar is hidden (immersive/fullscreen apps) and whenever the guard
 * service is not running.
 *
 * Home brings the shell back through [PhoneHomeShow] (the app-shrinks-into-home transition);
 * Back and Recents use the accessibility global actions, with the quick panel closed first.
 */
internal object NavBarCover {
    private const val TAG = "NavBarCover"
    private const val MODE_REFRESH_MS = 3_000L
    private const val BAR_COLOR = 0xFF000000.toInt()
    private const val PRESS_COLOR = 0x33FFFFFF
    private const val ICON_BOX_DP = 36f

    private var cover: FrameLayout? = null
    private var windowManager: WindowManager? = null
    private var lastKey: CoverKey? = null

    private var modeKnown = false
    private var modeCheckedAt = 0L
    private var coverEnabled = false
    private var modeBandHeight = -1

    private data class CoverKey(
        val band: Rect,
        val windowHeight: Int,
        val rowHeight: Int,
        val tablet: Boolean,
        val density: Float,
    )

    /** Re-evaluates the cover; safe to call from any main-thread event. */
    fun sync(service: AccessibilityService) {
        if (!ProductTraits.isPhone) {
            hide()
            return
        }
        // A posted quick-panel sync can outlive the bound guard; only the live service owns it.
        if (HomeGuardService.activeService() !== service) {
            hide()
            return
        }
        val rect = navBarBandRect(service)
        if (rect == null || rect.width() <= 0 || rect.height() <= 0) {
            hide()
            return
        }
        if (!coverableNavigation(service, rect)) {
            hide()
            return
        }
        if (!navBarVisible(service)) {
            hide()
            return
        }
        show(service, rect)
    }

    /** The height of the navigation band the cover owns (exactly the system band height). */
    internal fun coveredBandHeight(service: AccessibilityService): Int =
        navBarBandRect(service)?.height() ?: 0

    /** Removes the window when the accessibility service goes away. */
    fun detach() {
        hide()
        windowManager = null
        modeKnown = false
        modeCheckedAt = 0L
        coverEnabled = false
        modeBandHeight = -1
    }

    /** The band the system draws the navigation bar in, even while it is hidden. */
    internal fun navBarBandRect(service: AccessibilityService): Rect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                ?: return null
            val metrics = runCatching { wm.currentWindowMetrics }.getOrNull() ?: return null
            val bounds = metrics.bounds
            val inset = metrics.windowInsets
                .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            if (inset <= 0) return null
            return Rect(0, bounds.bottom - inset, bounds.right, bounds.bottom)
        }
        val dm = service.resources.displayMetrics
        val id = service.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val height = if (id > 0) {
            service.resources.getDimensionPixelSize(id)
        } else {
            (48 * dm.density).toInt()
        }
        if (height <= 0) return null
        // On Android 10 and below `displayMetrics.heightPixels` is the app-usable area (the
        // display minus the navigation bar), not the full display: anchoring the band there put
        // the cover one bar-height above the real bar (two navigation bars on AGM3-W09HN /
        // Android 10, app=1200x1854 vs real 1200x1920). The real display size is the band edge.
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return null
        val real = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(real)
        val top = navBarBandTop(real.heightPixels, height) ?: return null
        return Rect(0, top, real.widthPixels, real.heightPixels)
    }

    /**
     * Whether the navigation bar is the three-button bar this cover belongs on. The catalog read
     * is throttled: it loads the vendor catalog, and the cover sync runs every 250 ms. A changed
     * band height (e.g. the gesture inset after switching navigation mode) forces a fresh read.
     * Only a mode that explicitly reads as two-button or gesture removes the cover; an unreadable
     * mode keeps the pre-existing behaviour and leaves the bar in place.
     */
    private fun coverableNavigation(service: AccessibilityService, rect: Rect): Boolean {
        val now = SystemClock.uptimeMillis()
        val stale = !modeKnown ||
            now - modeCheckedAt >= MODE_REFRESH_MS ||
            rect.height() != modeBandHeight
        if (stale) {
            val state = PhoneNavigation.read(service, log = false)
            val coverable = state.threeButton != false
            if (!modeKnown || coverable != coverEnabled) {
                DiagLog.i(
                    "guard: nav bar ${if (coverable) "enabled" else "hidden"}: " +
                        "navigation mode=${state.mode}",
                )
            }
            coverEnabled = coverable
            modeKnown = true
            modeCheckedAt = now
            modeBandHeight = rect.height()
        }
        return coverEnabled
    }

    /**
     * Whether the native navigation bar is currently shown for the focused window. Immersive
     * apps hide it; an opaque cover left behind would cover the app's video or game content.
     */
    private fun navBarVisible(service: AccessibilityService): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return true
        val metrics = runCatching { wm.currentWindowMetrics }.getOrNull() ?: return true
        return metrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom > 0
    }

    private fun show(service: AccessibilityService, rect: Rect) {
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val density = service.resources.displayMetrics.density
        // The window covers exactly the native navigation band; never force it taller than the
        // system bar (the old max(band, 42dp) could stick out above a shorter native bar).
        val windowHeight = rect.height()
        val rowHeight = resolveNavBarRowHeight(
            nativeHeightPx = frameworkNavBarHeight(service),
            fallbackPx = navBarRowHeight(density),
            bandHeightPx = windowHeight,
        )
        val windowRect = Rect(rect.left, rect.bottom - windowHeight, rect.right, rect.bottom)
        val tablet = isTablet(service)
        val slots = navBarSlots(windowRect.width(), density, tablet)
        if (slots == null) {
            DiagLog.e(
                "$TAG unusable nav bar geometry width=${windowRect.width()} density=$density tablet=$tablet",
                IllegalStateException("cannot lay out navigation buttons"),
            )
            hide()
            return
        }
        val key = CoverKey(Rect(rect), windowHeight, rowHeight, tablet, density)
        if (cover != null && key == lastKey) return
        windowManager = wm
        val bar = newBar(service, windowRect.width(), windowHeight, rowHeight, slots)
        val params = layoutParams(windowRect)
        val existing = cover
        if (existing != null) {
            runCatching { wm.removeView(existing) }
                .onFailure { DiagLog.e("$TAG could not replace the nav bar", it) }
            cover = null
            lastKey = null
        }
        runCatching { wm.addView(bar, params) }
            .onSuccess {
                cover = bar
                lastKey = key
                DiagLog.i(
                    "guard: nav bar shown ${windowRect.width()}x${windowRect.height()} " +
                        "at (${windowRect.left},${windowRect.top}) row=$rowHeight " +
                        "layout=${if (tablet) "tablet-right" else "phone-center"}",
                )
            }
            .onFailure {
                cover = null
                lastKey = null
                DiagLog.e("$TAG could not add the nav bar", it)
            }
    }

    private fun hide() {
        val view = cover ?: return
        cover = null
        lastKey = null
        runCatching { windowManager?.removeView(view) }
            .onFailure { DiagLog.e("$TAG could not remove the nav bar", it) }
        DiagLog.i("guard: nav bar hidden")
    }

    private fun layoutParams(windowRect: Rect): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            windowRect.width(),
            windowRect.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // The bar band can be taller than the window manager's "display" area: rotated
                // 180°, a 206 px inset is a 126 px bar plus the 80 px cutout strip under it, and
                // the strip is outside the frame the manager would otherwise clamp us into.
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = windowRect.left
            y = windowRect.top
            windowAnimations = 0
        }

    private fun isTablet(service: AccessibilityService): Boolean {
        val config = service.resources.configuration
        return phoneIsTabletShortSide(minOf(config.screenWidthDp, config.screenHeightDp))
    }

    /**
     * Opaque backing + three white vivo-style buttons in the bottom-right or centered phone row.
     * The button row uses the native [rowHeight] (bottom-aligned in the band) so the glyphs sit
     * where the native ones do; the black backing covers the full native bar height measured by
     * [navBarBackingHeight] so a transient native bar flash is hidden. Any touch that misses a
     * button is swallowed by the root view.
     */
    private fun newBar(
        service: AccessibilityService,
        width: Int,
        windowHeight: Int,
        rowHeight: Int,
        slots: List<IntArray>,
    ): FrameLayout {
        Sounds.init(service)
        val bar = FrameLayout(service).apply {
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { }
        }
        val backingHeight = navBarBackingHeight(
            rowHeightPx = rowHeight,
            windowHeightPx = windowHeight,
            density = service.resources.displayMetrics.density,
        )
        if (backingHeight > 0) {
            bar.addView(
                View(service).apply { setBackgroundColor(BAR_COLOR) },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    backingHeight,
                    Gravity.BOTTOM,
                ),
            )
        }
        val buttons = listOf(
            Triple(NavBarAction.RECENTS, R.drawable.nav_bar_recent, 0),
            Triple(NavBarAction.HOME, R.drawable.nav_bar_home, 1),
            Triple(NavBarAction.BACK, R.drawable.nav_bar_back, 2),
        )
        val topMargin = windowHeight - rowHeight
        for ((action, glyph, index) in buttons) {
            val bounds = slots[index]
            bar.addView(
                button(service, glyph) { onButton(service, action) },
                FrameLayout.LayoutParams(bounds[1] - bounds[0], rowHeight).apply {
                    leftMargin = bounds[0]
                    this.topMargin = topMargin
                },
            )
        }
        return bar
    }

    private fun button(
        service: AccessibilityService,
        glyph: Int,
        action: () -> Unit,
    ): View = NavGlyphView(service, glyph, PRESS_COLOR).apply {
        isClickable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener {
            Sounds.pressHaptic()
            action()
        }
    }

    private fun onButton(service: AccessibilityService, action: NavBarAction) {
        when (action) {
            NavBarAction.RECENTS -> {
                DiagLog.i("guard: nav bar Recents tapped")
                PhoneQuickPanel.hideIfShowing()
                (service as? HomeGuardService)?.onNavBarRecentsRequested()
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            }
            NavBarAction.HOME -> {
                DiagLog.i("guard: nav bar Home tapped")
                // A visible quick panel is an overlay above the desktop: closing it makes Home
                // land on the desktop page it was pulled over instead of the clock page.
                val quickPanelClosed = PhoneQuickPanel.hideIfShowing()
                // Bring the shell back instead of the vendor desktop. GLOBAL_ACTION_HOME is a
                // Home key injection, and vendors answer it with their own launcher, so start
                // the shell through the app-shrinks-into-home transition instead.
                val guard = service as? HomeGuardService
                if (guard != null) {
                    guard.onNavBarHomeRequested(keepDesktopPage = quickPanelClosed)
                } else {
                    DiagLog.e(
                        "$TAG Home tapped without HomeGuardService; starting the shell directly",
                        IllegalStateException("service ${service.javaClass.name}"),
                    )
                    runCatching {
                        service.startActivity(MainActivity.bringBackIntent(service))
                    }.onFailure {
                        DiagLog.e("$TAG could not bring the shell back", it)
                    }
                }
            }
            NavBarAction.BACK -> {
                // A visible quick panel takes the Back: close it and consume the press instead
                // of sending Back to the app underneath.
                if (PhoneQuickPanel.hideIfShowing()) {
                    DiagLog.i("guard: nav bar Back closed the quick panel")
                } else {
                    DiagLog.i("guard: nav bar Back tapped")
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                }
            }
        }
    }

    /** One white glyph on the black bar, with the system-style translucent round press highlight. */
    private class NavGlyphView(
        context: Context,
        glyph: Int,
        pressColor: Int,
    ) : View(context) {
        private val density = resources.displayMetrics.density
        private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pressColor
            style = Paint.Style.FILL
        }
        private val glyphDrawable: Drawable = checkNotNull(context.getDrawable(glyph)) {
            "missing navigation glyph resource $glyph"
        }
        private val glyphSize = (ICON_BOX_DP * density).roundToInt()

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            if (isPressed) {
                canvas.drawCircle(cx, cy, PRESS_RADIUS_DP * density, pressPaint)
            }
            val half = glyphSize / 2f
            glyphDrawable.setBounds(
                (cx - half).roundToInt(),
                (cy - half).roundToInt(),
                (cx + half).roundToInt(),
                (cy + half).roundToInt(),
            )
            glyphDrawable.draw(canvas)
        }
    }
}

/**
 * Horizontal bounds of the three navigation buttons, left to right: Recents, Home, Back.
 * Phones center the 240dp cluster like vivo's three-button bar; tablets anchor the cluster
 * bottom-right with the Back slot's right edge 60dp from the right border (Back center 100dp
 * from the edge). On a 360dp wide screen both layouts produce the same Back slot, so the
 * right-hand Back target stays in the same place on phones and tablets in both orientations.
 * Exposed for unit tests.
 */
internal fun navBarSlots(widthPx: Int, density: Float, tablet: Boolean): List<IntArray>? {
    if (widthPx <= 0 || density <= 0f) return null
    val slot = dpToPx(BUTTON_SLOT_WIDTH_DP, density)
    if (slot <= 0) return null
    val total = slot * 3
    val start = if (tablet) {
        val rightMargin = dpToPx(PAD_RIGHT_MARGIN_DP, density)
        widthPx - rightMargin - total
    } else {
        (widthPx - total) / 2
    }
    if (start < 0) return null
    return listOf(
        intArrayOf(start, start + slot),
        intArrayOf(start + slot, start + slot * 2),
        intArrayOf(start + slot * 2, start + slot * 3),
    )
}

internal fun navBarRowHeight(density: Float): Int =
    if (density > 0f) dpToPx(BAR_ROW_HEIGHT_DP, density) else 0

/**
 * Native three-button navigation-bar height in px from the framework dimen, or 0 when the
 * device does not expose it. Android 15 reports values in mm (e.g. 7.5mm); getDimensionPixelSize
 * resolves them against the display density to the pixel height the system bar uses.
 */
private fun frameworkNavBarHeight(service: AccessibilityService): Int {
    val res = service.resources
    val id = res.getIdentifier("navigation_bar_height", "dimen", "android")
    if (id <= 0) return 0
    return runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0).coerceAtLeast(0)
}

/**
 * Button-row height inside the navigation band: the native bar height when known, otherwise the
 * 42dp fallback, clamped to the band so the redrawn bar can never be taller than the system
 * navigation band. Exposed for unit tests.
 */
internal fun resolveNavBarRowHeight(nativeHeightPx: Int, fallbackPx: Int, bandHeightPx: Int): Int {
    val chosen = if (nativeHeightPx > 0) nativeHeightPx else fallbackPx
    if (chosen <= 0) return 0
    return if (bandHeightPx > 0) chosen.coerceIn(1, bandHeightPx) else chosen
}

/**
 * Height of the opaque black backing from the bottom of the navigation band. It covers the
 * full native bar height (the band itself is already adaptive per device, so no extra
 * percentage padding is needed): the native bar can briefly flash during an app launch, and a
 * backing shorter than the native bar would let its top edge peek out above the redrawn bar.
 * Exposed for unit tests.
 */
internal fun navBarBackingHeight(rowHeightPx: Int, windowHeightPx: Int, density: Float): Int {
    if (rowHeightPx <= 0) return 0
    return windowHeightPx.coerceAtLeast(rowHeightPx)
}

private fun dpToPx(dp: Float, density: Float): Int = (dp * density).roundToInt()

/**
 * Top edge of the navigation-bar band on a full display: `displayHeight - barHeight`.
 * Exposed for unit tests; null when the inputs cannot describe a band.
 */
internal fun navBarBandTop(displayHeight: Int, barHeight: Int): Int? {
    if (displayHeight <= 0 || barHeight <= 0 || barHeight > displayHeight) return null
    return displayHeight - barHeight
}
