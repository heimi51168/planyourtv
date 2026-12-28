package app.orchard.tv.ui.phone

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orchard.tv.ui.phoneIsTabletShortSide
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Layout facts for the child-mode quick panel. Phone and tablet share one 360dp-wide layout
 * (reference: Honor phone 118, 360x804dp); a tablet only anchors that same block to the right
 * edge. Pure values only, so the geometry and gesture thresholds stay JVM-testable.
 */
internal object PhoneQuickPanelLayout {
    val margin: Dp = 24.dp
    val cardGap: Dp = 12.dp
    val rowGap: Dp = 14.dp
    val headerHeight: Dp = 44.dp
    val quickCardHeight: Dp = 112.dp
    val bottomRowHeight: Dp = 132.dp
    val topGap: Dp = 12.dp
    val collapseGap: Dp = 16.dp
    val collapseHeight: Dp = 16.dp
    val bottomGap: Dp = 16.dp
    val tabletPanelWidth: Dp = 360.dp
    /** Vivo reference capsule on the same 360dp-wide screen: 56 x 132dp. */
    val maxSliderWidth: Dp = 56.dp
    val minSliderWidth: Dp = 44.dp
    val sliderHeight: Dp = 132.dp

    /** Top gap + header + quick-card row + bottom row + collapse hint + bottom air, below the status bar. */
    const val ContentHeightDp: Float = 376f

    /** Open when the pull passes a quarter of the panel height or is flung at 800dp/s. */
    const val OpenDistanceFraction: Float = 0.25f

    /** Close when the swipe-up passes 15% of the panel height or is flung at 800dp/s. */
    const val CloseDistanceFraction: Float = 0.15f

    const val FlingDpPerSec: Float = 800f
}

internal data class PhoneQuickPanelSpec(
    val tablet: Boolean,
    val panelWidth: Dp,
    val contentWidth: Dp,
    /** Width of one vertical brightness / volume capsule. */
    val sliderWidth: Dp,
)

/**
 * Resolves the panel geometry for the window. A short side >= 600dp is a tablet: the panel keeps
 * the 360dp phone width and the screen decides where it sits. The two sliders keep the vivo
 * capsule proportions (56dp wide at most, 132dp tall) and still shrink on a narrow phone, so on a
 * 360dp phone they total 124dp (56+12+56) and stay inside the right half of the screen.
 */
internal fun phoneQuickPanelSpec(windowWidth: Dp, windowHeight: Dp): PhoneQuickPanelSpec {
    val tablet = phoneIsTabletShortSide(min(windowWidth.value, windowHeight.value).roundToInt())
    val panelWidth = if (tablet) PhoneQuickPanelLayout.tabletPanelWidth else windowWidth
    val contentWidth = (panelWidth - PhoneQuickPanelLayout.margin * 2).coerceAtLeast(0.dp)
    val sliderWidth = minOf(
        PhoneQuickPanelLayout.maxSliderWidth,
        (contentWidth - PhoneQuickPanelLayout.cardGap * 2) * 0.25f,
    ).coerceAtLeast(PhoneQuickPanelLayout.minSliderWidth)
    return PhoneQuickPanelSpec(
        tablet = tablet,
        panelWidth = panelWidth,
        contentWidth = contentWidth,
        sliderWidth = sliderWidth,
    )
}

/** Height used to size the open pull until Compose has measured the panel. */
internal fun phoneQuickPanelEstimatedHeightPx(topInsetPx: Int, density: Float): Float =
    topInsetPx + PhoneQuickPanelLayout.ContentHeightDp * density
