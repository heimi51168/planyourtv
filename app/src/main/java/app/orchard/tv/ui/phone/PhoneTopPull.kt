package app.orchard.tv.ui.phone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.orchard.tv.ProductTraits
import app.orchard.tv.system.DiagLog
import app.orchard.tv.ui.phoneIsTablet
import kotlin.math.abs

private const val VELOCITY_WINDOW_MS = 100L

private class PullSample(val timeMs: Long, val x: Float, val y: Float)

/**
 * PHONE-SEAM: the phone's own pull-down for the child-mode quick panel.
 *
 * The device owner takes the system status bar and its shade away in child mode, so the phone
 * desktop answers a downward swipe from the whole top band (the status pill and the room around
 * it) by sliding the guard's accessibility quick-panel overlay down under the finger: [onStart]
 * adds the hidden overlay window, every move reports the distance from touch down through
 * [onDrag], and [onEnd] settles it open or closed. A temporary exit (parent mode) and parent mode
 * keep the system pull, so this modifier is only enabled while child mode owns the top edge.
 *
 * The band is claimed in the Initial pass before the desktop's scroll drag sees the touch, so a
 * pull from the top never scrolls Home or the lock desktop. The touch down is left unconsumed: a
 * tap on the pill or an icon under the band still reaches it, and only a vertical downward drag
 * claims the gesture. Touches that start below the band are left alone. TV builds never install
 * this modifier.
 */
@Composable
fun Modifier.phoneTopPullToPanel(
    enabled: Boolean,
    onStart: () -> Boolean,
    onDrag: (dyPx: Float) -> Unit,
    onEnd: (dyPx: Float, velocityPxPerSec: Float) -> Unit,
    onCancel: () -> Unit,
): Modifier {
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    val active by rememberUpdatedState(enabled)
    if (!ProductTraits.isPhone) return this
    // The tablet pill is larger and sits lower (34 dp top + 44 dp tall): keep headroom below it.
    val zone = if (phoneIsTablet()) 120.dp else 96.dp
    // Keyed only on the band: opening the panel flips `enabled` while the finger is still down.
    // Restarting pointerInput then cancels the live gesture, and the next pull after closing the
    // panel was dropped; reading `active` inside keeps this gesture loop alive.
    return this.pointerInput(zone) {
        val zonePx = zone.toPx()
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!active || down.position.y > zonePx) return@awaitEachGesture
            val samples = ArrayDeque<PullSample>()
            fun addSample(timeMs: Long, x: Float, y: Float) {
                samples.addLast(PullSample(timeMs, x, y))
                while (samples.size > 2 && timeMs - samples.first().timeMs > VELOCITY_WINDOW_MS) {
                    samples.removeFirst()
                }
            }
            fun axisVelocity(horizontal: Boolean): Float {
                if (samples.size < 2) return 0f
                val first = samples.first()
                val last = samples.last()
                val dt = last.timeMs - first.timeMs
                if (dt <= 0L) return 0f
                val delta = if (horizontal) last.x - first.x else last.y - first.y
                return delta * 1000f / dt
            }
            addSample(down.uptimeMillis, down.position.x, down.position.y)
            var claimed = false
            var started = false
            var finished = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    addSample(change.uptimeMillis, change.position.x, change.position.y)
                    if (!change.pressed) {
                        if (claimed) {
                            if (started) {
                                end(change.position.y - down.position.y, axisVelocity(horizontal = false))
                                finished = true
                            }
                            change.consume()
                        }
                        break
                    }
                    val offset = change.position - down.position
                    val dy = offset.y
                    val dx = offset.x
                    if (!claimed) {
                        // Leave taps, upward moves, sideways swipes and multi-touch to the desktop.
                        if (event.changes.size > 1) break
                        if (-dy > slop) break
                        if (abs(dx) > slop && abs(dx) > abs(dy)) break
                        if (dy <= slop || dy <= abs(dx)) continue
                        if (!start()) {
                            DiagLog.i("phone top pull could not start the quick panel")
                            break
                        }
                        claimed = true
                        started = true
                        DiagLog.i(
                            "phone top pull started x=${down.position.x.toInt()} y=${down.position.y.toInt()}",
                        )
                    }
                    // The top band owns a downward pull: consume so the desktop under it does not scroll.
                    change.consume()
                    drag(dy)
                }
            } finally {
                if (claimed && started && !finished) cancel()
            }
        }
    }
}
