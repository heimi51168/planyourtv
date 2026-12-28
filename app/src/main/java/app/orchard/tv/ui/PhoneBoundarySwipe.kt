package app.orchard.tv.ui

import kotlin.math.abs

/**
 * PHONE-SEAM: drawn transform of one paged-desktop page during the 负一屏 <-> 时钟页 boundary
 * gesture (2026-12-27, option B). [translation] is the page's net horizontal displacement from
 * its resting position as a fraction of the page width (positive = to the right). Inside the
 * pager the graphicsLayer adds `(translation - (page - pos)) * width`, so a page's resting
 * layout position is `page - pos`; an out-of-pager chrome mirror (the child lock screen's
 * identity clock) uses `translation * width` directly.
 */
internal data class PhonePageStyle(
    val alpha: Float = 1f,
    val scale: Float = 1f,
    val translation: Float = 0f,
)

/** One finger drag of the boundary swipe: origin page -> other boundary page. */
internal data class PhoneBoundaryDrag(
    val origin: Int,
    val target: Int,
    /** +1 when pages move left (负一屏 -> 时钟页), -1 when they move right (时钟页 -> 负一屏). */
    val swipe: Int,
    /** Raw pager progress in the swipe direction, 0..1. */
    val progress: Float,
)

/** The boundary decision taken at finger release (see [PhoneBoundarySwipe.flingDecision]). */
internal data class PhoneBoundaryFling(
    val origin: Int,
    val target: Int,
    val swipe: Int,
    val commit: Boolean,
    /** Visual offset of the origin at release, in page-width fractions. */
    val startOffset: Float,
    /** Opacity of the origin at release (the drag fade already applied). */
    val startAlpha: Float,
)

/**
 * Active release animation between 负一屏 and 时钟页. [cancelled] means the swipe did not pass
 * the commit threshold: the origin glides back and the destination never appears.
 */
internal data class PhoneBoundarySettle(
    val origin: Int,
    val target: Int,
    val swipe: Int,
    val cancelled: Boolean,
    val startOffset: Float,
    val startAlpha: Float,
)

/**
 * PHONE-SEAM: pure model of the 负一屏 <-> 时钟页 boundary swipe (option B, 2026-12-27).
 *
 * Mature launcher-style release transition with one deliberate difference requested by the
 * owner: while the finger is still down the destination page is never shown; the origin follows
 * the finger all the way (it slides with the drag and fades continuously, so continuing to drag
 * can make it disappear completely). On release, a swipe that passes the distance or velocity
 * threshold plays one coherent exit -> pop-in animation (origin finishes sliding out and fading,
 * destination slides in with a fast alpha ramp and a gentle scale pop without any overshoot); a
 * swipe that falls short glides back and the destination stays hidden. Both directions are exact
 * mirrors. The app pages, non-boundary drags, programmatic page scrolls and reduced-motion mode
 * keep the pager's identity layout.
 */
internal object PhoneBoundarySwipe {
    /** Release commits when the drag passed this share of a page width in the swipe direction. */
    private const val commitProgress = 0.30f
    /** A release flick at or above this speed (in the swipe direction) commits regardless of size. */
    private const val commitVelocityDpPerSec = 600f
    /** Duration of the release exit -> pop-in animation. */
    const val settleMillis = 240
    /** Duration of the snap-back animation when a swipe does not commit. */
    const val cancelMillis = 200
    /** Share of the commit animation over which the destination's alpha ramps from 0 to 1. */
    private const val enterAlphaFraction = 0.35f
    /** Destination scale at the start of its pop-in; settles at 1 without overshooting. */
    private const val enterScaleFrom = 0.88f
    /** The pager is only treated as settling while its position stays on the target page. */
    private const val settlePositionEpsilon = 0.01f

    /**
     * Horizontal travel of the origin page for raw pager [progress] (0..1), in page-width
     * fractions. It follows the finger 1:1 all the way, so the origin never stalls halfway and a
     * long drag can move it completely off-screen.
     */
    internal fun dragOffset(progress: Float): Float = progress.coerceIn(0f, 1f)

    /**
     * Opacity of the origin page during the drag: starts at 1 and fades continuously to 0 as the
     * drag reaches [progress] 1, so the page dissolves toward the wallpaper instead of stopping
     * visibly halfway.
     */
    internal fun dragAlpha(progress: Float): Float = 1f - progress.coerceIn(0f, 1f)

    /**
     * Whether releasing at raw [progress] with [velocityInSwipeDpPerSec] (positive = toward the
     * other boundary page) commits the page change. A strong reverse flick always snaps back.
     */
    internal fun commit(progress: Float, velocityInSwipeDpPerSec: Float): Boolean = when {
        velocityInSwipeDpPerSec >= commitVelocityDpPerSec -> true
        velocityInSwipeDpPerSec <= -commitVelocityDpPerSec -> false
        else -> progress >= commitProgress
    }

    /**
     * The boundary gesture the pager is in at [pos], or null when the pager is not between the
     * two boundary pages in the draggable direction. Only 负一屏 -> 时钟页 (left swipe) and
     * 时钟页 -> 负一屏 (right swipe) are boundary gestures; 时钟页 -> 应用页, 应用页 -> 时钟页
     * and every app page keep the pager's normal behavior.
     */
    internal fun dragProgress(origin: Int, pos: Float): PhoneBoundaryDrag? = when (origin) {
        PhoneLayout.NegativePage -> {
            if (pos > 0f) {
                PhoneBoundaryDrag(
                    origin = PhoneLayout.NegativePage,
                    target = PhoneLayout.HomePage,
                    swipe = 1,
                    progress = pos.coerceIn(0f, 1f),
                )
            } else null
        }
        PhoneLayout.HomePage -> {
            if (pos < 1f) {
                PhoneBoundaryDrag(
                    origin = PhoneLayout.HomePage,
                    target = PhoneLayout.NegativePage,
                    swipe = -1,
                    progress = (1f - pos).coerceIn(0f, 1f),
                )
            } else null
        }
        else -> null
    }

    /**
     * Resolves a release of a user drag. [velocityDpPerSec] is the pager's scroll velocity in
     * dp/s (positive = toward higher page indices). Returns null when the release is not a
     * boundary gesture (delegate to the stock pager fling) or when reduced motion is active.
     */
    internal fun flingDecision(
        origin: Int,
        pos: Float,
        velocityDpPerSec: Float,
        reducedMotion: Boolean,
    ): PhoneBoundaryFling? {
        if (reducedMotion) return null
        val drag = dragProgress(origin, pos) ?: return null
        val commit = commit(drag.progress, velocityDpPerSec * drag.swipe)
        return PhoneBoundaryFling(
            origin = drag.origin,
            target = if (commit) drag.target else drag.origin,
            swipe = drag.swipe,
            commit = commit,
            startOffset = dragOffset(drag.progress),
            startAlpha = dragAlpha(drag.progress),
        )
    }

    /** The release animation for a resolved boundary fling. */
    internal fun settleFor(fling: PhoneBoundaryFling): PhoneBoundarySettle = PhoneBoundarySettle(
        origin = fling.origin,
        target = fling.target,
        swipe = fling.swipe,
        cancelled = !fling.commit,
        startOffset = fling.startOffset,
        startAlpha = fling.startAlpha,
    )

    /**
     * Draw-phase style of [page] at continuous pager position [pos].
     *
     * - [origin] is the pager's settled page during a drag (and the current page otherwise).
     * - While [dragged] a boundary drag hides the destination completely (`alpha = 0`); the
     *   origin follows the finger 1:1 ([dragOffset]) while fading with [dragAlpha], so dragging
     *   far enough makes it vanish off-screen.
     * - While [settle] is active (and the pager is on its target page) the release animation
     *   runs from [settleProgress] 0..1: on commit the origin finishes sliding out (`-swipe`)
     *   and fading while the destination slides from off-screen (`swipe`) to rest, alpha ramps
     *   over [enterAlphaFraction] and scale eases from [enterScaleFrom] to 1; on cancel the
     *   origin returns to rest (translation 0, alpha 1) and the destination stays hidden.
     * - Everything else (idle, programmatic scrolls, app pages, non-boundary drags, reduced
     *   motion) returns the identity style whose translation is the page's pager layout
     *   `page - pos`.
     */
    internal fun pageStyle(
        page: Int,
        pos: Float,
        origin: Int,
        dragged: Boolean,
        settle: PhoneBoundarySettle?,
        settleProgress: Float,
        reducedMotion: Boolean,
    ): PhonePageStyle {
        if (reducedMotion) return identityStyle(page, pos)
        val activeSettle = settle?.takeIf {
            abs(pos - it.target.toFloat()) <= settlePositionEpsilon
        }
        if (activeSettle != null) {
            return settleStyle(page, activeSettle, settleProgress.coerceIn(0f, 1f), pos)
        }
        if (dragged) {
            val drag = dragProgress(origin, pos)
            if (drag != null) return dragStyle(page, drag, pos)
        }
        return identityStyle(page, pos)
    }

    /**
     * Veil coordinate over the wallpaper: 0 = 负一屏 fully shown (veil at full strength), 1 = 时钟页
     * fully shown. It follows the drag progress and the release animation continuously, and the raw
     * pager position for idle / programmatic scrolls.
     */
    internal fun boundaryCoordinate(
        pos: Float,
        origin: Int,
        dragged: Boolean,
        settle: PhoneBoundarySettle?,
        settleProgress: Float,
        reducedMotion: Boolean,
    ): Float {
        if (reducedMotion) return pos.coerceIn(0f, 1f)
        val activeSettle = settle?.takeIf {
            abs(pos - it.target.toFloat()) <= settlePositionEpsilon
        }
        if (activeSettle != null) {
            val t = settleProgress.coerceIn(0f, 1f)
            val eased = easeOutCubic(t)
            val originC = if (activeSettle.origin == PhoneLayout.NegativePage) 0f else 1f
            val destinationC = if (activeSettle.target == PhoneLayout.NegativePage) 0f else 1f
            val startC = if (activeSettle.origin == PhoneLayout.NegativePage) {
                activeSettle.startOffset
            } else {
                1f - activeSettle.startOffset
            }
            val endC = if (activeSettle.cancelled) originC else destinationC
            return lerp(startC, endC, eased)
        }
        if (dragged) {
            val drag = dragProgress(origin, pos)
            if (drag != null) {
                val offset = dragOffset(drag.progress)
                return if (drag.origin == PhoneLayout.NegativePage) offset else 1f - offset
            }
        }
        return pos.coerceIn(0f, 1f)
    }

    /** Dark glass veil alpha (0..1) from a [boundaryCoordinate] value. */
    internal fun veilAlphaForCoordinate(coordinate: Float): Float {
        val x = (1f - coordinate).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** Veil alpha for the current pager / gesture state (see [boundaryCoordinate]). */
    internal fun veilAlpha(
        pos: Float,
        origin: Int,
        dragged: Boolean,
        settle: PhoneBoundarySettle?,
        settleProgress: Float,
        reducedMotion: Boolean,
    ): Float = veilAlphaForCoordinate(
        boundaryCoordinate(pos, origin, dragged, settle, settleProgress, reducedMotion),
    )

    /** The pager's identity page transform: translation equals its layout position `page - pos`. */
    internal fun identityStyle(page: Int, pos: Float): PhonePageStyle =
        PhonePageStyle(translation = page.toFloat() - pos)

    private fun dragStyle(page: Int, drag: PhoneBoundaryDrag, pos: Float): PhonePageStyle = when (page) {
        drag.origin -> PhonePageStyle(
            alpha = dragAlpha(drag.progress),
            scale = 1f,
            translation = -drag.swipe * dragOffset(drag.progress),
        )
        drag.target -> PhonePageStyle(
            alpha = 0f,
            scale = 1f,
            translation = drag.swipe.toFloat(),
        )
        else -> identityStyle(page, pos)
    }

    private fun settleStyle(page: Int, settle: PhoneBoundarySettle, t: Float, pos: Float): PhonePageStyle {
        val eased = easeOutCubic(t)
        val destination = if (settle.origin == PhoneLayout.NegativePage) {
            PhoneLayout.HomePage
        } else {
            PhoneLayout.NegativePage
        }
        return when {
            page == settle.origin -> if (settle.cancelled) {
                PhonePageStyle(
                    alpha = lerp(settle.startAlpha, 1f, eased),
                    scale = 1f,
                    translation = -settle.swipe * settle.startOffset * (1f - eased),
                )
            } else {
                PhonePageStyle(
                    alpha = lerp(settle.startAlpha, 0f, eased),
                    scale = 1f,
                    translation = -settle.swipe * lerp(settle.startOffset, 1f, eased),
                )
            }
            page == destination -> if (settle.cancelled) {
                PhonePageStyle(
                    alpha = 0f,
                    scale = 1f,
                    translation = settle.swipe.toFloat(),
                )
            } else {
                PhonePageStyle(
                    alpha = (t / enterAlphaFraction).coerceIn(0f, 1f),
                    scale = enterScaleFrom + (1f - enterScaleFrom) * eased,
                    translation = settle.swipe * (1f - eased),
                )
            }
            else -> identityStyle(page, pos)
        }
    }

    private fun easeOutCubic(t: Float): Float {
        val u = 1f - t.coerceIn(0f, 1f)
        return 1f - u * u * u
    }

    private fun lerp(start: Float, stop: Float, t: Float): Float = start + (stop - start) * t
}
