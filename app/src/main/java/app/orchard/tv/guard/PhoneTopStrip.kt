package app.orchard.tv.guard

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import app.orchard.tv.ProductTraits
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.NetworkStatus
import app.orchard.tv.system.PhoneNetworkControls
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.ui.phone.phoneTopInterruptedPullShouldOpen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The phone's child-mode top status strip.
 *
 * The device owner disables the system status bar and its shade in child mode, so this
 * accessibility overlay keeps a transparent full-width strip at the top of every child-mode
 * surface: over another app it shows the date and time on the left and Wi-Fi / mobile-data state
 * and the battery percentage on the right. On the child desktop it draws nothing: the big clock
 * already shows the date and time and the desktop's own status pill carries the status glyphs;
 * the window only keeps the top band touchable. A downward pull on the strip follows the finger
 * and opens the child-mode quick panel overlay ([PhoneQuickPanel]); a tap is replayed through to
 * the surface below (for example a settings page's back arrow or the desktop's own status pill)
 * by making the strip briefly touch-through and dispatching the tap as an accessibility gesture.
 * The desktop's Compose pull covers the band just below the strip and opens the same quick panel.
 *
 * Shown while child mode is active (the same condition that disables the status bar) and the
 * screen is on. Leaving child mode or switching to a parent removes it at once (synced with the
 * guard's phone overlay poll).
 */
internal object PhoneTopStrip {
    private const val TAG = "PhoneTopStrip"
    private const val BAND_DP = 30
    private const val REFRESH_MS = 2_000L

    private var strip: PhoneTopStripView? = null
    private var windowManager: WindowManager? = null
    private var lastHeight = 0
    private var lastWidth = 0
    private val main = Handler(Looper.getMainLooper())
    private var tapToken = 0

    /**
     * Shows or hides the strip for the current guard state; safe to call from any main-thread
     * event. The window is an invisible touch band over the top of the screen; the native status
     * bar above the app carries the visible status glyphs.
     */
    fun sync(service: AccessibilityService, visible: Boolean) {
        if (!ProductTraits.isPhone || !visible) {
            hide()
            return
        }
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val dm = service.resources.displayMetrics
        val topInset = topInset(service)
        val height = topInset + (BAND_DP * dm.density).toInt()
        val width = displayWidth(service, wm)
        // The native status bar is visible in the phone shell now (network, signal and battery);
        // the strip is only an invisible touch band for the child-mode top pull, so it never
        // duplicates the desktop clock or the status bar glyphs.
        val showsStatus = false
        var existing = strip
        if (existing != null && !existing.isAttachedToWindow) {
            // The system can detach an accessibility overlay window (for example when it
            // interrupts the service); drop our stale handle so the view is added again.
            strip = null
            lastHeight = 0
            lastWidth = 0
            runCatching { windowManager?.removeView(existing) }
            existing = null
        }
        if (existing != null) {
            val resized = height != lastHeight || width != lastWidth || topInset != existing.topInset
            val contentChanged = existing.showsStatus != showsStatus
            if (!resized && !contentChanged) return
            existing.topInset = topInset
            existing.showsStatus = showsStatus
            if (resized) {
                runCatching { wm.updateViewLayout(existing, layoutParams(width, height)) }
                    .onFailure { DiagLog.e("$TAG could not update the top status strip", it) }
            }
            lastHeight = height
            lastWidth = width
            if (resized || contentChanged) existing.invalidate()
            return
        }
        val view = PhoneTopStripView(service, topInset, showsStatus)
        runCatching { wm.addView(view, layoutParams(width, height)) }
            .onSuccess {
                strip = view
                windowManager = wm
                lastHeight = height
                lastWidth = width
                DiagLog.i(
                    "guard: phone top strip shown ${width}x$height topInset=$topInset status=$showsStatus",
                )
            }
            .onFailure { DiagLog.e("$TAG could not add the top status strip", it) }
    }

    fun hide() {
        val view = strip ?: return
        strip = null
        lastHeight = 0
        lastWidth = 0
        runCatching { windowManager?.removeView(view) }
            .onFailure { DiagLog.e("$TAG could not remove the top status strip", it) }
        DiagLog.i("guard: phone top strip hidden")
    }

    fun detach() {
        hide()
        windowManager = null
    }

    /** True while [view] is the live top strip window (it may be receiving a cancel as it is hidden). */
    internal fun isShowing(view: View): Boolean = strip === view && view.isAttachedToWindow

    internal fun topInset(service: AccessibilityService): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return 0
            return runCatching {
                wm.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(
                        WindowInsets.Type.displayCutout() or WindowInsets.Type.statusBars(),
                    ).top
            }.getOrDefault(0)
        }
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) service.resources.getDimensionPixelSize(id) else 0
    }

    private fun displayWidth(service: AccessibilityService, wm: WindowManager): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { return wm.currentWindowMetrics.bounds.width() }
        }
        return service.resources.displayMetrics.widthPixels
    }

    /**
     * Replays a top-band tap to the window below. The strip covers the status-bar/cutout height
     * plus a 30 dp pull band, which can overlap a settings toolbar's back arrow or the desktop's
     * status pill; while the replay runs the strip window is marked not touchable so the injected
     * tap reaches that surface instead of opening the old guard panel. Requires Android 7+.
     */
    fun passTapThrough(service: AccessibilityService, x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            Log.e(TAG, "top tap pass-through needs Android 7")
            return
        }
        val view = strip ?: return
        val wm = windowManager ?: return
        if (lastWidth <= 0 || lastHeight <= 0) return
        val token = ++tapToken
        val blocked = layoutParams(lastWidth, lastHeight).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        val updated = runCatching { wm.updateViewLayout(view, blocked) }
        if (updated.isFailure) {
            DiagLog.e("$TAG could not make the top strip touch-through", updated.exceptionOrNull()!!)
            return
        }
        fun restore() {
            if (token != tapToken || strip !== view) return
            runCatching { wm.updateViewLayout(view, layoutParams(lastWidth, lastHeight)) }
                .onFailure { DiagLog.e("$TAG could not restore the top strip touch band", it) }
        }
        val restoreRunnable = Runnable { restore() }
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 40L))
            .build()
        val accepted = runCatching {
            service.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        main.removeCallbacks(restoreRunnable)
                        restore()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        main.removeCallbacks(restoreRunnable)
                        restore()
                    }
                },
                main,
            )
        }.getOrElse {
            DiagLog.e("$TAG top tap replay threw", it)
            false
        }
        if (!accepted) {
            Log.e(TAG, "top tap pass-through was rejected by the accessibility service")
            restore()
        } else {
            main.postDelayed(restoreRunnable, 400L)
        }
    }

    private fun layoutParams(width: Int, height: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
        }
}

private data class StripBattery(val percent: Int, val charging: Boolean)

/**
 * The strip's view: a transparent band with the date/time and status icons, drawn with Canvas so
 * it needs no Compose or resources. A tap or downward pull here opens the guard panel.
 */
private class PhoneTopStripView(
    private val service: AccessibilityService,
    var topInset: Int,
    var showsStatus: Boolean,
) : View(service) {
    private val density = resources.displayMetrics.density
    private val scaled = resources.displayMetrics.scaledDensity
    private val handler = Handler(Looper.getMainLooper())
    private val locale = Locale.getDefault()
    private val labelFormat = SimpleDateFormat(
        DateFormat.getBestDateTimePattern(locale, "MMMdEEEjm"),
        locale,
    )

    private var labelText = ""
    private var network = NetworkStatus()
    private var wifiEnabled: Boolean? = null
    private var hasMobileData = false
    private var mobileDataOn: Boolean? = null
    private var battery: StripBattery? = null

    private var downY = 0f
    private var downX = 0f
    private var lastDy = 0f
    private var lastDx = 0f
    private var pressed = false
    private var pulling = false
    private var pullAttempted = false
    private val touchSlop = ViewConfiguration.get(service).scaledTouchSlop
    private var tracker: VelocityTracker? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        textSize = 11.5f * scaled
        setShadowLayer(2.5f * density, 0f, 1f * density, Color.argb(170, 0, 0, 0))
    }
    private val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val refresh = object : Runnable {
        override fun run() {
            readState()
            invalidate()
            handler.postDelayed(this, 2_000L)
        }
    }

    init {
        isClickable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setBackgroundColor(Color.TRANSPARENT)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        readState()
        handler.postDelayed(refresh, 2_000L)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(refresh)
        if (pulling) {
            pulling = false
            PhoneQuickPanel.cancelPull()
        }
        tracker?.recycle()
        tracker = null
        super.onDetachedFromWindow()
    }

    private fun readState() {
        labelText = runCatching { labelFormat.format(Date()) }.getOrDefault("")
        network = runCatching { SystemProbe.network(service) }.getOrElse {
            DiagLog.e("phone top strip: network read failed", it)
            NetworkStatus()
        }
        wifiEnabled = PhoneNetworkControls.isWifiEnabled(service)
        hasMobileData = PhoneNetworkControls.hasMobileData(service)
        mobileDataOn = if (hasMobileData) PhoneNetworkControls.isMobileDataEnabled(service) else null
        battery = readBattery()
    }

    private fun readBattery(): StripBattery? {
        val intent = runCatching {
            service.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return null
        if (!intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)) return null
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val percent = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / scale
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        val charging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING
        return if (percent <= 0) null else StripBattery(percent.coerceAtMost(100), charging)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastDy = 0f
                lastDx = 0f
                pressed = true
                pulling = false
                pullAttempted = false
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                val dy = event.rawY - downY
                val dx = event.rawX - downX
                lastDy = dy
                lastDx = dx
                if (!pullAttempted && pressed && dy > touchSlop && dy > kotlin.math.abs(dx)) {
                    pullAttempted = true
                    if (PhoneQuickPanel.beginPull()) {
                        pulling = true
                        pressed = false
                        DiagLog.i("guard: phone top strip pull started dy=${dy.toInt()}")
                    } else {
                        Log.e("PhoneTopStrip", "guard: phone top strip pull could not open the quick panel")
                    }
                }
                if (pulling) {
                    PhoneQuickPanel.dragPull(dy)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (pulling) {
                    val v = tracker
                    v?.computeCurrentVelocity(1000)
                    val vy = v?.yVelocity ?: 0f
                    val dy = event.rawY - downY
                    pulling = false
                    pullAttempted = false
                    PhoneQuickPanel.endPull(dy, vy)
                } else if (pressed) {
                    pressed = false
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val tapSlop = maxOf(touchSlop, (16f * density).toInt())
                    if (Math.abs(dx) < tapSlop && Math.abs(dy) < tapSlop) {
                        PhoneTopStrip.passTapThrough(service, downX, downY)
                    }
                }
                pullAttempted = false
                tracker?.recycle()
                tracker = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                pullAttempted = false
                if (pulling) {
                    val keepOpen = shouldCommitInterruptedPull()
                    pulling = false
                    if (keepOpen && PhoneQuickPanel.commitInterruptedPull()) {
                        DiagLog.i("guard: phone top strip pull kept open after system cancel dy=${lastDy.toInt()}")
                    } else {
                        PhoneQuickPanel.cancelPull()
                    }
                }
                tracker?.recycle()
                tracker = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun shouldCommitInterruptedPull(): Boolean {
        if (!PhoneTopStrip.isShowing(this)) return false
        val power = service.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return phoneTopInterruptedPullShouldOpen(
            downY = downY,
            topInset = topInset,
            dy = lastDy,
            dx = lastDx,
            touchSlop = touchSlop,
            deviceOwner = OwnerStatus.level(service) == OwnerStatus.Level.DEVICE_OWNER,
            screenInteractive = power.isInteractive,
        )
    }

    private fun white(alpha: Float): Int =
        Color.argb((255f * alpha).toInt().coerceIn(0, 255), 255, 255, 255)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // On the child desktop the big clock already shows the date and time and the desktop's
        // own pill carries the status glyphs; the strip only keeps the top touch band there.
        if (!showsStatus) return
        val d = density
        val band = 30f * d
        val cy = topInset + band / 2f
        val fg = white(0.92f)

        val pad = 14f * d
        // Date and time on the left (over another app, where no desktop clock is visible).
        textPaint.color = fg
        textPaint.textAlign = Paint.Align.LEFT
        val baseline = cy - (textPaint.fontMetrics.ascent + textPaint.fontMetrics.descent) / 2f
        if (labelText.isNotEmpty()) canvas.drawText(labelText, pad, baseline, textPaint)

        // Right group, laid out from the right edge leftwards: [bolt] percent battery [data] wifi.
        var x = w - pad
        val icon = 14f * d
        battery?.let { b ->
            if (b.charging) {
                val bw = 7f * d
                val bh = 10f * d
                drawBolt(canvas, x - bw, cy - bh / 2f, bw, bh)
                x -= bw + 3f * d
            }
            val pct = "${b.percent}%"
            val pctW = textPaint.measureText(pct)
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = if (b.percent <= 20) Color.rgb(255, 69, 58) else fg
            canvas.drawText(pct, x - pctW, baseline, textPaint)
            x -= pctW + 3f * d
            val batW = 18.5f * d
            val batH = 11f * d
            drawBattery(canvas, x - batW, cy - batH / 2f, batW, batH, b)
            x -= batW
        }
        if (hasMobileData && mobileDataOn != null) {
            x -= 8f * d
            val color = if (mobileDataOn == true) fg else white(0.92f * 0.32f)
            drawDataArrows(canvas, x - icon, cy - icon / 2f, icon, color)
            x -= icon + 6f * d
        }
        // Wi-Fi / Ethernet / offline glyph.
        val wifiGlyphColor: Int
        val wifiKind: Int
        if (network.kind == NetKind.Wifi) {
            wifiKind = GLYPH_WIFI
            wifiGlyphColor = fg
        } else if (network.kind == NetKind.Ethernet) {
            wifiKind = GLYPH_ETHERNET
            wifiGlyphColor = fg
        } else if (wifiEnabled == true) {
            wifiKind = GLYPH_WIFI
            wifiGlyphColor = white(0.92f * 0.5f)
        } else {
            wifiKind = GLYPH_WIFI_OFF
            wifiGlyphColor = white(0.92f * 0.32f)
        }
        if (wifiKind == GLYPH_ETHERNET) {
            drawEthernet(canvas, x - icon, cy - icon / 2f, icon, wifiGlyphColor)
        } else {
            drawWifi(canvas, x - icon, cy - icon / 2f, icon, wifiGlyphColor, slash = wifiKind == GLYPH_WIFI_OFF)
        }
    }

    private fun drawWifi(canvas: Canvas, left: Float, top: Float, s: Float, color: Int, slash: Boolean) {
        iconFill.color = color
        iconStroke.color = color
        val cx = left + s / 2f
        val baseY = top + s * 0.78f
        canvas.drawCircle(cx, baseY, s * 0.075f, iconFill)
        for (f in floatArrayOf(0.26f, 0.48f, 0.70f)) {
            val r = s * f
            val rect = RectF(cx - r, baseY - r, cx + r, baseY + r)
            canvas.drawArc(rect, -135f, 90f, false, iconStroke)
        }
        if (slash) {
            canvas.drawLine(left + s * 0.10f, top + s * 0.12f, left + s * 0.90f, top + s * 0.86f, iconStroke)
        }
    }

    private fun drawEthernet(canvas: Canvas, left: Float, top: Float, s: Float, color: Int) {
        iconStroke.color = color
        val rect = RectF(left + s * 0.10f, top + s * 0.14f, left + s * 0.90f, top + s * 0.66f)
        canvas.drawRoundRect(rect, 2f * density, 2f * density, iconStroke)
        canvas.drawLine(left + s * 0.50f, top + s * 0.66f, left + s * 0.50f, top + s * 0.86f, iconStroke)
        canvas.drawLine(left + s * 0.28f, top + s * 0.88f, left + s * 0.72f, top + s * 0.88f, iconStroke)
    }

    private fun drawDataArrows(canvas: Canvas, left: Float, top: Float, s: Float, color: Int) {
        iconFill.color = color
        val down = Path().apply {
            moveTo(left + s * 0.24f, top + s * 0.08f)
            lineTo(left + s * 0.40f, top + s * 0.08f)
            lineTo(left + s * 0.40f, top + s * 0.56f)
            lineTo(left + s * 0.50f, top + s * 0.56f)
            lineTo(left + s * 0.32f, top + s * 0.92f)
            lineTo(left + s * 0.14f, top + s * 0.56f)
            lineTo(left + s * 0.24f, top + s * 0.56f)
            close()
        }
        val up = Path().apply {
            moveTo(left + s * 0.76f, top + s * 0.92f)
            lineTo(left + s * 0.60f, top + s * 0.92f)
            lineTo(left + s * 0.60f, top + s * 0.44f)
            lineTo(left + s * 0.50f, top + s * 0.44f)
            lineTo(left + s * 0.68f, top + s * 0.08f)
            lineTo(left + s * 0.86f, top + s * 0.44f)
            lineTo(left + s * 0.76f, top + s * 0.44f)
            close()
        }
        canvas.drawPath(down, iconFill)
        canvas.drawPath(up, iconFill)
    }

    private fun drawBattery(canvas: Canvas, left: Float, top: Float, bodyW: Float, bodyH: Float, b: StripBattery) {
        val outline = white(0.92f * 0.55f)
        val fill = if (b.percent <= 20) Color.rgb(255, 69, 58) else white(0.92f)
        outlinePaint.color = outline
        val radius = 3f * density
        canvas.drawRoundRect(RectF(left, top, left + bodyW, top + bodyH), radius, radius, outlinePaint)
        fillPaint.color = outline
        canvas.drawRoundRect(
            RectF(left + bodyW + 0.8f * density, top + bodyH * 0.32f, left + bodyW + 2.5f * density, top + bodyH * 0.68f),
            1f * density, 1f * density, fillPaint,
        )
        val inset = 1.2f * density + 1f * density
        val fillW = (bodyW - 2 * inset) * b.percent.coerceIn(0, 100) / 100f
        if (fillW > 0f) {
            fillPaint.color = fill
            canvas.drawRoundRect(
                RectF(left + inset, top + inset, left + inset + fillW, top + bodyH - inset),
                1.5f * density, 1.5f * density, fillPaint,
            )
        }
    }

    private fun drawBolt(canvas: Canvas, left: Float, top: Float, w: Float, h: Float) {
        fillPaint.color = Color.rgb(255, 159, 10)
        val path = Path().apply {
            moveTo(left + w * 0.62f, top)
            lineTo(left + w * 0.10f, top + h * 0.58f)
            lineTo(left + w * 0.46f, top + h * 0.58f)
            lineTo(left + w * 0.36f, top + h)
            lineTo(left + w * 0.90f, top + h * 0.42f)
            lineTo(left + w * 0.54f, top + h * 0.42f)
            close()
        }
        canvas.drawPath(path, fillPaint)
    }

    private companion object {
        const val GLYPH_WIFI = 0
        const val GLYPH_WIFI_OFF = 1
        const val GLYPH_ETHERNET = 2
    }
}
