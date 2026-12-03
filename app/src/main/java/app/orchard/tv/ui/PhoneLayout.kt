package app.orchard.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orchard.tv.ProductTraits

/**
 * PHONE-SEAM: the layout facts the phone shell needs.
 *
 * The TV UI is designed on a fixed 960x540dp canvas that MainActivity scales to the screen. The
 * phone shell keeps the system density and the real window size instead, so the few places that
 * place things by absolute dp ask this object for a phone value. Every TV constant stays exactly
 * as it is; a `standard` / `guard` build never reads anything here at runtime (the call sites
 * branch on [ProductTraits.isPhone] first).
 *
 * The phone home follows the iPad's home-screen look: fixed square icons, wide outer margins and
 * evenly distributed gutters. Columns pick a base icon size; the actual gutter is whatever width
 * is left over, so a row always spans exactly [gridMargin] to `width - gridMargin`.
 */
object PhoneLayout {
    val isPhone: Boolean get() = ProductTraits.isPhone

    /** Corner radius of a phone icon, as a fraction of its edge (the squircle convention). */
    const val iconCornerFraction = 0.225f

    /** How much of the square edge the foreground logo fills. */
    const val logoFraction = 0.60f

    /** Vertical room reserved under an icon for its name. */
    val nameRoom: Dp = 34.dp

    /**
     * Narrowest gutter allowed before [iconSize] starts shrinking a base size to fit. Real phone
     * and tablet widths never hit it; it only keeps a pathologically narrow window from
     * overflowing instead of silently drawing past the edge.
     */
    private val MinIconGap: Dp = 8.dp

    /**
     * Left and right margin. The glass plate drawn under the first row extends `PlatePadH` (26dp)
     * outwards on each side, so the margin has to stay clear of it: 32dp keeps 6dp of visual
     * inset on phones, 40dp gives tablets 14dp.
     */
    fun gridMargin(width: Dp): Dp = if (width >= 600.dp) 40.dp else 32.dp

    /** A row's app count for a window [width] wide. TVs keep the user's setting. */
    fun homeColumns(width: Dp): Int = when {
        width >= 900.dp -> 6
        width >= 600.dp -> 5
        width >= 340.dp -> 4
        else -> 3
    }

    /** The base (unshrunk) square icon edge for a window [width] wide. */
    private fun baseIconSize(width: Dp): Dp = when {
        width >= 600.dp -> 68.dp
        width >= 340.dp -> 56.dp
        else -> 52.dp
    }

    /**
     * Square icon edge. The base size from [baseIconSize] is used unless the window is too narrow
     * to keep at least [MinIconGap] between icons, in which case it shrinks to fit.
     */
    fun iconSize(width: Dp, columns: Int): Dp {
        if (columns <= 0) return baseIconSize(width)
        val available = width - gridMargin(width) * 2 - MinIconGap * (columns - 1)
        return minOf(baseIconSize(width), (available / columns).coerceAtLeast(0.dp))
    }

    /** Evenly distributed gutter between icons; together with [iconSize] it fills the row. */
    fun iconGap(width: Dp, columns: Int): Dp {
        if (columns <= 1) return 0.dp
        val leftover = width - gridMargin(width) * 2 - iconSize(width, columns) * columns
        return (leftover / (columns - 1)).coerceAtLeast(0.dp)
    }

    /** Air between one icon row and the next, on top of [nameRoom]. */
    fun rowGap(width: Dp): Dp = if (width >= 600.dp) 32.dp else 24.dp

    /**
     * PHONE-SEAM: the gutter between icons inside the folder popup's card. The home gutter fills
     * the window; the card is narrower and keeps the home icon size and column count, so its
     * gutter is whatever [contentWidth] leaves over (never negative).
     */
    fun folderGap(contentWidth: Dp, tile: Dp, columns: Int): Dp {
        if (columns <= 1) return 0.dp
        return ((contentWidth - tile * columns) / (columns - 1)).coerceAtLeast(0.dp)
    }

    /** Distance from one row's icon top to the next row's icon top. */
    fun rowPitch(tile: Dp, width: Dp): Dp = tile + nameRoom + rowGap(width)

    /** Phone overlay sheets keep this much air between the sheet and the screen edge. */
    val sheetMargin: Dp = 10.dp

    /** Air between a centered modal card and the window edges, wider than a sheet's margin. */
    val overlayMargin: Dp = 24.dp

    /** The widest a centered modal card grows; narrower windows keep [overlayMargin] instead. */
    val dialogMaxWidth: Dp = 560.dp

    /** Share of the window height a modal card may take before its body scrolls. */
    const val overlayMaxHeightFraction = 0.88f

    /** Top room inside a modal card for the 40dp close button in its top-right corner. */
    val overlayTitleRoom: Dp = 50.dp

    /**
     * How far outside a tile's drop area a fingertip may land and still count as being on it.
     * The gutters between phone icons stay wider than twice this, so a release between two
     * icons is still a move rather than a folder.
     */
    val mergeSlop: Dp = 4.dp

    /**
     * Whether a finger at [point] is on the tile whose top-left corner is [slot] (both in content
     * px): its icon and the name under it, one unit as in AOSP Launcher3 (the item view spans the
     * whole cell) and on the iPad. Android's launcher decides a drop by the view under the drop
     * point (`Workspace.onDrop` → `willCreateUserFolder(...)`), so the finger — not the lifted
     * icon's centre — picks the tile a release folds into.
     */
    fun fingerOnTile(point: Offset, slot: Offset, tileWidth: Float, tileHeight: Float, slopPx: Float): Boolean =
        point.x >= slot.x - slopPx && point.x <= slot.x + tileWidth + slopPx &&
            point.y >= slot.y - slopPx && point.y <= slot.y + tileHeight + slopPx
}

/**
 * The phone window's size in dp. The TV UI uses its 960x540 canvas instead; call this only when
 * [ProductTraits.isPhone] is true.
 */
@Composable
fun phoneWindowSize(): Pair<Dp, Dp> {
    val configuration = LocalConfiguration.current
    return configuration.screenWidthDp.dp to configuration.screenHeightDp.dp
}

/**
 * PHONE-SEAM: a rotated phone or tablet window is wide enough for the TV face geometry, so a
 * screen that already fits side by side on a TV keeps that geometry instead of stacking into a
 * portrait column. The TV build never calls this: its layouts are already the reference.
 */
@Composable
fun phoneIsWide(): Boolean {
    if (!ProductTraits.isPhone) return false
    val (width, height) = phoneWindowSize()
    return width > height && width >= 600.dp
}

/**
 * The tallest a phone panel may get once [reserved] is kept for the chrome around it (the
 * window's own margins and the panel's padding). A short landscape window scrolls instead of
 * drawing past the bottom edge; the floor keeps the panel usable on very small screens.
 */
@Composable
fun phoneContentMaxHeight(reserved: Dp): Dp =
    (phoneWindowSize().second - reserved).coerceAtLeast(240.dp)