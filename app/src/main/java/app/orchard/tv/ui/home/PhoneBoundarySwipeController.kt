package app.orchard.tv.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.orchard.tv.ui.PhoneBoundaryFling
import app.orchard.tv.ui.PhoneBoundarySettle
import app.orchard.tv.ui.PhoneBoundarySwipe
import app.orchard.tv.ui.PhoneLayout
import app.orchard.tv.ui.PhonePageStyle
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * PHONE-SEAM: shared draw-phase state of the 负一屏 <-> 时钟页 boundary swipe (option B,
 * 2026-12-27). While a finger drags, the destination page is hidden and the origin follows the
 * finger while fading out (see [PhoneBoundarySwipe.pageStyle]). On release the pager snaps to the
 * decided page immediately while this controller runs the exit -> pop-in animation on its own
 * clock; the desktop pages and a child-lock host's out-of-pager identity clock both read
 * [pageStyle] / [veilAlpha] inside their graphicsLayer lambdas, so they always draw the same
 * frame.
 */
internal class PhoneBoundarySwipeController {
    var pagerState: PagerState? = null
    var draggedState: State<Boolean>? = null
    var reducedMotion: Boolean = false

    /** The active release animation, or null when idle / user dragging. */
    var settle: PhoneBoundarySettle? by mutableStateOf(null)
        private set

    /** Raw 0..1 animation clock for [settle]. */
    var settleProgress: Float by mutableFloatStateOf(0f)
        private set

    private var settleJob: Job? = null
    private var settleGeneration = 0

    fun startSettle(scope: CoroutineScope, data: PhoneBoundarySettle) {
        val generation = ++settleGeneration
        settleJob?.cancel()
        settle = data
        settleProgress = 0f
        val duration = if (data.cancelled) {
            PhoneBoundarySwipe.cancelMillis
        } else {
            PhoneBoundarySwipe.settleMillis
        }
        settleJob = scope.launch {
            try {
                animate(0f, 1f, animationSpec = tween(duration, easing = LinearEasing)) { t, _ ->
                    if (generation == settleGeneration) settleProgress = t
                }
                if (generation == settleGeneration) {
                    settle = null
                    settleProgress = 0f
                }
            } catch (_: CancellationException) {
                // Replaced by a newer settle or cancelled by a new gesture; the owner clears state.
            }
        }
    }

    fun cancelSettle() {
        settleGeneration++
        settleJob?.cancel()
        settleJob = null
        settle = null
        settleProgress = 0f
    }

    private fun currentPos(): Float {
        val state = pagerState ?: return PhoneLayout.HomePage.toFloat()
        return state.currentPage + state.currentPageOffsetFraction
    }

    private fun origin(): Int = pagerState?.settledPage ?: PhoneLayout.HomePage

    private fun dragged(): Boolean = draggedState?.value == true

    fun pageStyle(page: Int, pos: Float): PhonePageStyle =
        PhoneBoundarySwipe.pageStyle(
            page = page,
            pos = pos,
            origin = origin(),
            dragged = dragged(),
            settle = settle,
            settleProgress = settleProgress,
            reducedMotion = reducedMotion,
        )

    fun homePageStyle(pos: Float = currentPos()): PhonePageStyle =
        pageStyle(PhoneLayout.HomePage, pos)

    fun veilAlpha(pos: Float): Float =
        PhoneBoundarySwipe.veilAlpha(
            pos = pos,
            origin = origin(),
            dragged = dragged(),
            settle = settle,
            settleProgress = settleProgress,
            reducedMotion = reducedMotion,
        )
}

/**
 * Fling behavior for the paged desktop: boundary swipes between 负一屏 and 时钟页 resolve on
 * release (see [PhoneBoundarySwipe.flingDecision]). The decided page is snapped immediately
 * while the visual exit/pop-in runs through [PhoneBoundarySwipeController], so the user never
 * sees the snap. Every other fling delegates to the stock pager behavior, keeping 时钟页 <->
 * 应用页 and 应用页 <-> 应用页 exactly as before.
 */
internal class PhoneBoundaryFlingBehavior(
    private val state: PagerState,
    private val delegate: TargetedFlingBehavior,
    private val controller: PhoneBoundarySwipeController,
    private val scope: CoroutineScope,
    private val density: Float,
    private val reducedMotion: Boolean,
) : TargetedFlingBehavior {
    override suspend fun ScrollScope.performFling(
        initialVelocity: Float,
        onRemainingDistanceUpdated: (Float) -> Unit,
    ): Float {
        val decision = PhoneBoundarySwipe.flingDecision(
            origin = state.settledPage,
            pos = state.currentPage + state.currentPageOffsetFraction,
            velocityDpPerSec = initialVelocity / density,
            reducedMotion = reducedMotion,
        )
        if (decision != null) return applyBoundaryFling(decision, onRemainingDistanceUpdated)
        val scrollScope = this
        return with(delegate) {
            scrollScope.performFling(initialVelocity, onRemainingDistanceUpdated)
        }
    }

    private fun ScrollScope.applyBoundaryFling(
        decision: PhoneBoundaryFling,
        onRemainingDistanceUpdated: (Float) -> Unit,
    ): Float {
        val pageWidth = (state.layoutInfo.pageSize + state.layoutInfo.pageSpacing).toFloat()
        val currentPos = state.currentPage + state.currentPageOffsetFraction
        val remaining = (decision.target - currentPos) * pageWidth
        onRemainingDistanceUpdated(remaining)
        if (abs(remaining) > 0.5f) scrollBy(remaining)
        onRemainingDistanceUpdated(0f)
        controller.startSettle(
            scope = scope,
            data = PhoneBoundarySwipe.settleFor(decision),
        )
        return 0f
    }
}
