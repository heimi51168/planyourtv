package app.orchard.tv.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orchard.tv.ProductTraits
import kotlin.math.sqrt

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
 * evenly distributed gutters. The base icon size follows the window's shorter side, so rotating
 * the device never resizes the icons; columns follow the width. The actual gutter is whatever
 * width is left over, so a row always spans exactly [gridMargin] to `width - gridMargin`.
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

    /** PHONE-SEAM: a pad window (short side >= 600dp) follows the pad drawer / dock layout. */
    fun isPadWindow(width: Dp, height: Dp): Boolean =
        phoneIsTabletShortSide(minOf(width.value, height.value).toInt())

    /**
     * PHONE-SEAM: the drawer grid's columns. A pad keeps six columns in both orientations
     * (Honor Pad reference); phones keep the old width-derived count through [homeColumns].
     */
    fun drawerColumns(width: Dp, height: Dp): Int =
        if (isPadWindow(width, height)) PadDrawerColumns else homeColumns(width)

    /**
     * PHONE-SEAM: the Home "常用应用" region columns. A pad uses six compact columns in both
     * orientations (2026-12-25 update; the old five-column portrait grid was too loose); a
     * phone keeps the width-derived grid (four columns at normal phone widths).
     */
    fun favoritesColumns(width: Dp, height: Dp): Int =
        if (isPadWindow(width, height)) PadDrawerColumns else homeColumns(width)

    /** PHONE-SEAM: pad drawer constants (reference: Honor Pad 120, 686x1097 / 1097x686 dp). */
    const val PadDrawerColumns: Int = 6
    val padDrawerSideMargin: Dp = 24.dp
    val padDrawerPortraitMaxPitch: Dp = 108.dp
    val padDrawerLandscapeMaxPitch: Dp = 144.dp
    val padDockGap: Dp = 20.dp
    const val PadDockMinSlots: Int = 4
    const val PadDockMaxSlots: Int = 8

    /**
     * PHONE-SEAM: compact centered drawer grid for a pad, or null on a phone / TV window.
     * Six columns span the window minus [padDrawerSideMargin] on each side, but the pitch is
     * capped at 108dp portrait / 144dp landscape so the icons stay tight and the two sides keep
     * a moderate blank: a larger pad centers the same compact grid instead of stretching it.
     */
    internal fun padDrawerSpec(width: Dp, height: Dp): PhonePadDrawerSpec? {
        if (!isPadWindow(width, height)) return null
        val columns = PadDrawerColumns
        val tile = iconSize(width, height, columns)
        val landscape = width > height
        val maxPitch = if (landscape) padDrawerLandscapeMaxPitch else padDrawerPortraitMaxPitch
        val availablePitch = (width - padDrawerSideMargin * 2) / columns
        val pitchX = minOf(maxPitch, availablePitch).coerceAtLeast(tile)
        val x0 = (width - pitchX * columns) / 2
        return PhonePadDrawerSpec(
            columns = columns,
            tile = tile,
            pitchX = pitchX,
            x0 = x0,
            pitchY = rowPitch(tile, width),
        )
    }

    /**
     * PHONE-SEAM: the pad dock geometry: one compact icon row at the bottom, horizontally
     * centered, four apps by default and up to [PhonePadDockSpec.maxSlots] when the user drags
     * more in. Capacity follows the short side so portrait and landscape agree.
     */
    internal fun padDockSpec(
        width: Dp,
        usableHeight: Dp,
        shortSide: Dp = minOf(width, usableHeight),
    ): PhonePadDockSpec? {
        if (!isPadWindow(width, usableHeight)) return null
        val tile = iconSize(width, usableHeight, PadDrawerColumns)
        val gap = padDockGap
        val pitchX = tile + gap
        val fit = ((shortSide - padDrawerSideMargin * 2 + gap).value / pitchX.value).toInt()
        val maxSlots = fit.coerceIn(PadDockMinSlots, PadDockMaxSlots)
        return PhonePadDockSpec(
            tile = tile,
            gap = gap,
            pitchX = pitchX,
            top = dockRowTop(width, usableHeight, tile),
            maxSlots = maxSlots,
            windowWidth = width,
        )
    }

    /**
     * PHONE-SEAM: how many desktop pages a phone / pad may have in total, counting the clock
     * (home) page and the app pages, excluding the negative page. Dragging to the right edge on
     * the last page adds one more blank page up to this cap (2026-12-25 owner rule).
     */
    const val MaxPhonePages: Int = 5

    /** PHONE-SEAM: app-page row counts (Honor Pad 6x4; vivo-based phone 4x5, portrait only). */
    const val PadPageRows: Int = 4
    /** Portrait clock page keeps four rows under the clock (landscape uses [PadPageRows]). */
    const val PadClockRows: Int = 4
    const val PhonePageRows: Int = 5
    /** Phone clock (home) page keeps three rows sharing the app page bottom baseline. */
    const val PhoneClockRows: Int = 3
    /** PHONE-SEAM: name room and compact row gap inside paged app grids. */
    val pageNameRoom: Dp = 30.dp
    val pageMinRowGap: Dp = 12.dp
    /** PHONE-SEAM: phone grid row gap (mainstream pitch: 56dp tile + 30dp name + 14dp gap). */
    val phoneRowGap: Dp = 14.dp
    /** PHONE-SEAM: phone gap between the app grid's last row bottom and the dock icon top. */
    val gridDockGap: Dp = 64.dp
    /** PHONE-SEAM: lowest phone grid-to-dock gap when a short window lowers the baseline. */
    val gridDockGapMin: Dp = 24.dp
    /** PHONE-SEAM: pad dock plate padding / corner radius / fill alpha (compact TV-like box). */
    val padDockBoxPadH: Dp = 10.dp
    val padDockBoxPadV: Dp = 8.dp
    val padDockBoxCorner: Dp = 12.dp
    const val padDockBoxAlpha: Float = 0.20f

    /**
     * PHONE-SEAM: vertical placement of a fixed-row paged grid inside [available] height with a
     * [cellH] tile+name cell. Extra height is shared equally between the top margin, every row
     * gap and the bottom margin (so margins are symmetric and gaps grow with the screen); the
     * gap never drops below [pageMinRowGap] unless the window is too short to fit the rows.
     * Returns (topPad, pitchY). Rows is a parameter so a future 6x5 page adjusts automatically.
     */
    internal fun pagedRowPlacement(available: Dp, cellH: Dp, rows: Int): Pair<Dp, Dp> {
        val rowCount = rows.coerceAtLeast(1)
        val free = available - cellH * rowCount
        val uniformGap = free / (rowCount + 1)
        val gap: Dp
        val topPad: Dp
        if (rowCount <= 1) {
            gap = 0.dp
            topPad = (free / 2).coerceAtLeast(0.dp)
        } else if (uniformGap >= pageMinRowGap) {
            gap = uniformGap
            topPad = uniformGap
        } else {
            val minTotal = cellH * rowCount + pageMinRowGap * (rowCount - 1)
            if (available >= minTotal) {
                gap = pageMinRowGap
                topPad = ((available - minTotal) / 2).coerceAtLeast(0.dp)
            } else {
                gap = ((available - cellH * rowCount) / (rowCount - 1)).coerceAtLeast(0.dp)
                topPad = 0.dp
            }
        }
        return Pair(topPad, cellH + gap)
    }

    /**
     * PHONE-SEAM: paged Home geometry (2026-12-27 dock/rows revision).
     *
     * - pad: 6 columns x 4 rows both orientations, compact centered pitch from [padDrawerSpec],
     *   grid limit above the dock plate and the page indicator centered between the last row's
     *   bottom and the plate top;
     * - phone: 4 columns x 5 rows, portrait only, fixed 14dp row gap (pitch 100dp) and a shared
     *   bottom baseline 64dp above the dock icon top; the clock page's 3 rows share that
     *   baseline, so the indicator stays centered in the same spot on both pages.
     *
     * Pure arithmetic so JVM tests can cover 116 / 118 / 114 / 120 windows without Compose.
     */
    internal fun homePageSpec(
        width: Dp,
        usableHeight: Dp,
        contentTop: Dp,
    ): PhoneHomePageSpec? {
        if (width <= 0.dp || usableHeight <= 0.dp) return null
        val tablet = isPadWindow(width, usableHeight)
        val columns = if (tablet) PadDrawerColumns else homeColumns(width)
        val rows = if (tablet) PadPageRows else PhonePageRows
        val tile: Dp
        val pitchX: Dp
        val x0: Dp
        if (tablet) {
            val spec = padDrawerSpec(width, usableHeight) ?: return null
            tile = spec.tile
            pitchX = spec.pitchX
            x0 = spec.x0
        } else {
            tile = iconSize(width, usableHeight, columns)
            pitchX = tile + iconGap(width, usableHeight, columns)
            x0 = gridMargin(width)
        }
        val dockTop = dockRowTop(width, usableHeight, tile)
        val top = contentTop.coerceAtLeast(0.dp)
        val cellH = tile + pageNameRoom
        val pitchY: Dp
        val gridTop: Dp
        val gridBottom: Dp
        val indicatorY: Dp
        if (tablet) {
            val dockEdge = dockTop - padDockBoxPadV
            val limit = dockEdge - 16.dp
            val available = (limit - top).coerceAtLeast(0.dp)
            val (topPad, pitch) = pagedRowPlacement(available, cellH, rows)
            pitchY = pitch
            gridTop = top + topPad
            val lastCellBottom = gridTop + pitchY * (rows - 1) + cellH
            gridBottom = lastCellBottom
            indicatorY = (lastCellBottom + dockEdge) / 2 + 3.dp
        } else {
            val baseline = phoneGridBaseline(top, dockTop, cellH, rows)
            pitchY = baseline.pitchY
            gridBottom = baseline.gridBottom
            gridTop = gridBottom - (pitchY * (rows - 1) + cellH)
            indicatorY = (gridBottom + dockTop) / 2 + 3.dp
        }
        return PhoneHomePageSpec(
            columns = columns,
            rows = rows,
            tile = tile,
            pitchX = pitchX,
            pitchY = pitchY,
            x0 = x0,
            gridTop = gridTop,
            indicatorY = indicatorY,
            dockTop = dockTop,
            gridBottom = gridBottom,
        )
    }

    /**
     * PHONE-SEAM: the phone grid's shared bottom baseline and row pitch. Normally the baseline
     * sits [gridDockGap] above the dock icon top with [phoneRowGap] row gaps. On a short window
     * where the 5-row app block would cross [contentTop], the baseline first drops towards the
     * dock (down to [gridDockGapMin]) and then the row gap compresses (14 -> 12dp, then
     * proportionally). Rows never change.
     */
    internal fun phoneGridBaseline(
        contentTop: Dp,
        dockTop: Dp,
        cellH: Dp,
        appRows: Int = PhonePageRows,
    ): PhoneGridBaseline {
        val rowCount = appRows.coerceAtLeast(1)
        val top = contentTop.coerceAtLeast(0.dp)
        val basePitch = cellH + phoneRowGap
        val appBlock = if (rowCount <= 1) cellH else basePitch * (rowCount - 1) + cellH
        val idealBottom = dockTop - gridDockGap
        val slack = idealBottom - top - appBlock
        val gap = if (slack >= 0.dp) gridDockGap else maxOf(gridDockGapMin, gridDockGap + slack)
        val gridBottom = dockTop - gap
        val available = (gridBottom - top).coerceAtLeast(0.dp)
        val minPitch = cellH + pageMinRowGap
        val pitchY = if (rowCount <= 1) {
            cellH
        } else {
            val fitPitch = (available - cellH) / (rowCount - 1)
            when {
                fitPitch >= basePitch -> basePitch
                fitPitch >= minPitch -> fitPitch
                else -> fitPitch.coerceAtLeast(0.dp)
            }
        }
        return PhoneGridBaseline(gridBottom = gridBottom, pitchY = pitchY)
    }

    /**
     * The base (unshrunk) square icon edge, keyed on the window's shorter side: a rotated phone
     * or tablet keeps its portrait and landscape icons the same size (`shortSide < 600`, so a
     * short landscape window is a phone, not a tablet).
     */
    private fun baseIconSize(shortSide: Dp): Dp = when {
        shortSide >= 600.dp -> 68.dp
        shortSide >= 340.dp -> 56.dp
        else -> 52.dp
    }

    /**
     * Square icon edge. The base size from [baseIconSize] is used unless the window is too narrow
     * to keep at least [MinIconGap] between icons, in which case it shrinks to fit.
     */
    fun iconSize(width: Dp, height: Dp, columns: Int): Dp {
        val base = baseIconSize(minOf(width, height))
        if (columns <= 0) return base
        val available = width - gridMargin(width) * 2 - MinIconGap * (columns - 1)
        return minOf(base, (available / columns).coerceAtLeast(0.dp))
    }

    /** Evenly distributed gutter between icons; together with [iconSize] it fills the row. */
    fun iconGap(width: Dp, height: Dp, columns: Int): Dp {
        if (columns <= 1) return 0.dp
        val leftover = width - gridMargin(width) * 2 - iconSize(width, height, columns) * columns
        return (leftover / (columns - 1)).coerceAtLeast(0.dp)
    }

    /**
     * PHONE-SEAM: the dock's distance from the window's bottom edge. The pad dock floats above
     * the bottom edge (Honor Pad style, 16dp; short landscape 10dp). The phone dock sits flush
     * against the bottom edge above the system navigation bar (vivo style, 0dp).
     */
    fun dockMarginBottom(width: Dp, height: Dp): Dp {
        val pad = isPadWindow(width, height)
        return when {
            !pad -> 20.dp
            width > height && height < 540.dp -> 10.dp
            else -> 20.dp
        }
    }

    /**
     * PHONE-SEAM: top of the phone dock row's icons inside [height] (the window height above
     * the system navigation bar). Home and the child lock desktop both place their one-row dock
     * with this; on the pad the icon row sits [padDockBoxPadV] inside the dock plate. The dock
     * row shows icons only: its names are omitted, while the rows below keep theirs.
     */
    fun dockRowTop(width: Dp, height: Dp, tile: Dp): Dp =
        height - tile - dockMarginBottom(width, height) -
            if (isPadWindow(width, height)) padDockBoxPadV else 0.dp

    /**
     * PHONE-SEAM: top edge of the dock plate (pad = plate top above the icon row; phone = icon
     * top, since the phone dock has no plate). Grids and page indicators stop short of this.
     */
    fun dockTopEdge(width: Dp, height: Dp, tile: Dp): Dp =
        dockRowTop(width, height, tile) -
            if (isPadWindow(width, height)) padDockBoxPadV else 0.dp

    /**
     * PHONE-SEAM: the large clock's scale on a short landscape window. The reference clock is
     * taller than the space a landscape phone has above its one-row dock; at this scale the
     * weather line clears the plate. TV and portrait windows keep 1.0.
     */
    const val shortLandscapeClockScale = 0.8f

    /**
     * PHONE-SEAM: the large clock's scale on a portrait phone. At the reference 104sp the time
     * is about 242dp wide; the 80dp member face anchored 16dp after it then ends flush with a
     * 360dp window's right edge (owner report, 2026-12-09), clamping part of the face off screen.
     * 0.9 keeps the face fully visible with a 16dp outer margin at that width. Tablets keep 1.0.
     */
    const val portraitClockScale = 0.9f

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
     * PHONE-SEAM: the scale the picked-up icon is drawn at ([HomeScreen]'s tile and the folder
     * drag's ghost both read it). A fingertip aims the icon it sees, so the Home fold judges
     * overlap at this size rather than on the 1.0 tile the slots are laid out from.
     */
    const val dragLiftScale = 1.08f

    /**
     * PHONE-SEAM: how much of the target icon the lifted icon must cover for the drag to aim at
     * it and arm a fold. A phone Home drag holds every other tile in its slot for the whole
     * gesture (owner report, 2026-12-06, matching the reference launcher's recording), so the
     * target never slides away and the aim is judged on the tile exactly as displayed.
     *
     * Half is the owner's vivo rule (2026-12-06) and is the rule for a drag out of a folder and
     * for the lock desktop. The Home drag judges the drawn icon instead
     * ([homeMergeEntryFraction]) because the drawn icon is what the fingertip aims. Releasing
     * anywhere on a tile's cell (icon and name) used to group the two, which made dragging an
     * app out of a folder fold it into a neighbour by accident (owner report, 2026-12-05), so
     * the name under the icon, the gutters and the row gaps stay outside this band.
     */
    const val mergeOverlapFraction = 0.5f

    /**
     * PHONE-SEAM: overlap share of an existing tile needed for a paged-desktop drop to merge
     * into a folder instead of inserting next to it. Judged on the drawn (lifted) dragged icon:
     * 60% requires a clear centre aim after the 300ms confirmation; below it the move gap opens.
     * Once merged the target stays armed until the overlap falls below
     * [pagedMergeReleaseFraction]; a gap preview never switches directly back to merge.
     */
    const val pagedMergeOverlapFraction = 0.6f

    /** PHONE-SEAM: overlap needed for the paged confirmation / gap preview to stay on a tile. */
    const val pagedTargetEntryOverlapFraction = 0.10f

    /** PHONE-SEAM: overlap below which a gap placeholder starts its restore timer. */
    const val pagedGapRestoreOverlapFraction = 0.10f

    /** PHONE-SEAM: hysteresis exit threshold for an armed merge preview. */
    const val pagedMergeReleaseFraction = 0.5f

    /** PHONE-SEAM: continuous overlap windows that confirm a merge / open or restore a gap. */
    const val pagedDropConfirmMillis = 300L
    const val pagedDropRestoreMillis = 300L

    /**
     * PHONE-SEAM: how much of the target icon the drawn lifted icon must cover to arm a Home
     * fold at once. 0.45, not 0.5: the drawn icon is [dragLiftScale] larger, and an owner
     * aiming "onto the app" landed at 0.4996 of the drawn icon — a hair under half — so a
     * rounded thumb on the icon's edge must still arm (owner report, 2026-12-06, "合并能成功，
     * 但是操作很困难"). The owner's 0.4996 landing clears this by about 3dp of icon travel;
     * [homeMergeHoverFraction] catches the rest.
     */
    const val homeMergeEntryFraction = 0.45f

    /**
     * PHONE-SEAM: the lower aim that still arms a Home fold once the drawn icon has rested on
     * the tile for [mergeHoverMillis]. It sits above the drawn overlap at the centre of every
     * phone gutter — the narrowest, a 340dp-wide four-column window's 17.3dp gutter, puts the
     * drawn icon at about 0.385 of the target there — so a release aimed into the gap stays a
     * move; the hover only catches a fingertip that stopped a little short of the instant aim
     * and held still.
     */
    const val homeMergeHoverFraction = 0.42f

    /**
     * PHONE-SEAM: how much of the armed target's icon the drawn icon must keep covering to stay
     * armed. Entering a fold needs [homeMergeEntryFraction] (0.45) or the hover (0.42), but once
     * armed the icon may drift down to this share without the fold flickering off; below it the
     * fold disarms, so a release in a gutter is still a move. It stays above the drawn
     * gutter-centre overlap on every phone width (see [homeMergeHoverFraction]).
     */
    const val homeMergeReleaseFraction = 0.40f

    /**
     * PHONE-SEAM: how long the drawn icon may rest on a tile at [homeMergeHoverFraction] before
     * a fold arms. Long enough that a release in the gutter never holds that long (a move lets
     * go as the hole appears), short enough that aiming onto an app does not feel delayed; the
     * owner's own merge holds ran past a second.
     */
    const val mergeHoverMillis = 180L

    /** PHONE-SEAM: fingertip drift that still counts as resting on a tile for [mergeHoverMillis]. */
    val mergeHoverSlop: Dp = 8.dp

    /** PHONE-SEAM: paged desktop page indices: 负一屏, 时钟页, and the first app page. */
    const val NegativePage: Int = 0
    const val HomePage: Int = 1
    const val FirstAppPage: Int = 2

    /**
     * PHONE-SEAM: the share of [target]'s icon rectangle covered by [moving]'s, both anchored at
     * their top-left corners (content px). With [movingScale] the moving icon is drawn that much
     * larger, still about the same centre (as AppTile's pick-up zoom does): 1.0 is on top, 0.0
     * is clear of it.
     */
    fun iconOverlapFraction(
        moving: Offset,
        target: Offset,
        tileW: Float,
        tileH: Float,
        movingScale: Float = 1f,
    ): Float {
        if (tileW <= 0f || tileH <= 0f) return 0f
        val growW = tileW * (movingScale - 1f) / 2f
        val growH = tileH * (movingScale - 1f) / 2f
        val overlapW = (tileW + growW - kotlin.math.abs(moving.x - target.x)).coerceIn(0f, tileW)
        val overlapH = (tileH + growH - kotlin.math.abs(moving.y - target.y)).coerceIn(0f, tileH)
        return overlapW * overlapH / (tileW * tileH)
    }

    /**
     * Whether a finger at [point] is on the tile whose top-left corner is [slot] (both in content
     * px): its icon and the name under it, one unit as in AOSP Launcher3 (the item view spans the
     * whole cell). The return-to-folder checks use it — an app dragged back over its own folder
     * tile, under the finger or the lifted icon, goes home rather than next to it. Folding two
     * icons into a folder is judged by icon overlap instead ([iconOverlapFraction]).
     */
    fun fingerOnTile(point: Offset, slot: Offset, tileWidth: Float, tileHeight: Float, slopPx: Float): Boolean =
        point.x >= slot.x - slopPx && point.x <= slot.x + tileWidth + slopPx &&
            point.y >= slot.y - slopPx && point.y <= slot.y + tileHeight + slopPx
}

/** PHONE-SEAM: compact centered drawer grid geometry for a pad (pure, JVM-testable). */
internal data class PhonePadDrawerSpec(
    val columns: Int,
    val tile: Dp,
    val pitchX: Dp,
    val x0: Dp,
    val pitchY: Dp,
) {
    /** Top-left x of column [col] (0 until [columns]). */
    fun slotX(col: Int): Dp = x0 + pitchX * col

    /** Grid width across all columns. */
    val rowWidth: Dp get() = pitchX * columns
}

/** PHONE-SEAM: compact centered fixed dock geometry for a pad (pure, JVM-testable). */
internal data class PhonePadDockSpec(
    val tile: Dp,
    val gap: Dp,
    val pitchX: Dp,
    val top: Dp,
    val maxSlots: Int,
    val windowWidth: Dp,
    val boxPadH: Dp = PhoneLayout.padDockBoxPadH,
    val boxPadV: Dp = PhoneLayout.padDockBoxPadV,
    val boxCorner: Dp = PhoneLayout.padDockBoxCorner,
) {
    /** Width of the icon group with [count] items. */
    fun contentWidth(count: Int): Dp =
        if (count <= 0) 0.dp else tile * count + gap * (count - 1)

    /** Left edge of the centered group with [count] items. */
    fun groupX0(count: Int): Dp = (windowWidth - contentWidth(count)) / 2

    /** Top edge of the translucent dock plate. */
    val boxTop: Dp get() = top - boxPadV

    /** Bottom edge of the translucent dock plate. */
    val boxBottom: Dp get() = top + tile + boxPadV

    /** Height of the translucent dock plate. */
    val boxHeight: Dp get() = tile + boxPadV * 2

    /** Left edge of the translucent dock plate for [count] items. */
    fun boxLeft(count: Int): Dp = groupX0(count) - boxPadH

    /** Width of the translucent dock plate for [count] items. */
    fun boxWidth(count: Int): Dp =
        if (count <= 0) 0.dp else contentWidth(count) + boxPadH * 2

    /** Top-left of dock slot [index] when the group holds [count] items. */
    fun slotTopLeft(index: Int, count: Int): Pair<Dp, Dp> = Pair(groupX0(count) + pitchX * index, top)

    /** Centre of dock slot [index] when the group holds [count] items, in window dp. */
    fun slotCentre(index: Int, count: Int): Pair<Float, Float> {
        val (x, y) = slotTopLeft(index, count)
        return Pair((x + tile / 2).value, (y + tile / 2).value)
    }

    /** The dock band's top edge, including the gap above the plate, in window dp. */
    val bandTop: Dp get() = boxTop - 16.dp

    /** The dock band's bottom edge in window dp. */
    val bandBottom: Dp get() = boxBottom + 16.dp

    fun isOnBand(y: Dp): Boolean = y >= bandTop && y <= bandBottom
}

/** PHONE-SEAM: phone grid shared bottom baseline and row pitch (see [PhoneLayout.phoneGridBaseline]). */
internal data class PhoneGridBaseline(
    val gridBottom: Dp,
    val pitchY: Dp,
)

/**
 * PHONE-SEAM: paged Home / app grid geometry (2026-12-25). One instance describes every app
 * page on the device: slot positions, page size and the fixed page indicator above the dock.
 */
internal data class PhoneHomePageSpec(
    val columns: Int,
    val rows: Int,
    val tile: Dp,
    val pitchX: Dp,
    val pitchY: Dp,
    val x0: Dp,
    val gridTop: Dp,
    /** Y of the page indicator dots' bottom edge, centered between grid bottom and dock. */
    val indicatorY: Dp,
    /** Top edge of the dock row icons. */
    val dockTop: Dp,
    /** Bottom edge of the grid block (phone shared baseline / pad last row bottom). */
    val gridBottom: Dp = gridTop,
) {
    val pageSize: Int get() = columns * rows

    fun pageCount(totalItems: Int): Int =
        if (totalItems <= 0) 0 else (totalItems + pageSize - 1) / pageSize

    fun slotX(col: Int): Dp = x0 + pitchX * col

    fun slotTopLeft(slot: Int): Pair<Dp, Dp> =
        Pair(slotX(slot % columns), gridTop + pitchY * (slot / columns))

    /** Global Home index of [slot] on [page], starting after the fixed [pageStart] offset. */
    fun globalIndex(page: Int, slot: Int, pageStart: Int): Int =
        pageStart + page * pageSize + slot
}

/**
 * PHONE-SEAM: the clock page's sparse grid. Slots are listed in row-major order with the band
 * the large clock and the member face use left out; a slot's index in [slots] is the unified
 * cell index (cells 0 until [count]), and the app pages' page-sized blocks start at [count].
 */
internal data class PhoneHomeGrid(
    val columns: Int,
    val rows: Int,
    val tile: Dp,
    val pitchX: Dp,
    val pitchY: Dp,
    val x0: Dp,
    val gridTop: Dp,
    val slots: List<Pair<Dp, Dp>>,
    /** (row, column) grid coordinate of each legal slot in [slots], clock band removed. */
    val slotCoords: List<Pair<Int, Int>> = emptyList(),
    val gridBottom: Dp,
) {
    val count: Int get() = slots.size

    private val slotByCoord: Map<Pair<Int, Int>, Int> =
        slotCoords.withIndex().associate { (index, coord) -> coord to index }

    fun slotTopLeft(slot: Int): Pair<Dp, Dp>? = slots.getOrNull(slot)

    fun slotCoord(slot: Int): Pair<Int, Int>? = slotCoords.getOrNull(slot)

    /** Legal orthogonal neighbours of [slot] in reading order: right, left, down, up. */
    fun neighbors(slot: Int): List<Int> {
        val (row, col) = slotCoords.getOrNull(slot) ?: return emptyList()
        val result = ArrayList<Int>(4)
        slotByCoord[row to (col + 1)]?.let { result += it }
        slotByCoord[row to (col - 1)]?.let { result += it }
        slotByCoord[(row + 1) to col]?.let { result += it }
        slotByCoord[(row - 1) to col]?.let { result += it }
        return result
    }

    fun rowEnd(slot: Int): Boolean = slot == slots.lastIndex

    /**
     * The slot nearest to a finger at ([x], [y]) (dp, window coordinates): the tile square with
     * a strip under it for its name, reached within [slop] dp of its edge. Null when the finger
     * is nowhere near an allowed slot (e.g. over the clock).
     */
    fun nearestSlot(x: Float, y: Float, slop: Float = 32f): Int? {
        val t = tile.value
        var best = -1
        var bestCentre = Float.MAX_VALUE
        for (i in slots.indices) {
            val (sx, sy) = slots[i]
            val left = sx.value
            val top = sy.value
            val dx = maxOf(left - x, 0f, x - (left + t))
            val dy = maxOf(top - y, 0f, y - (top + t + 24f))
            if (sqrt(dx * dx + dy * dy) > slop) continue
            val cx = left + t / 2f - x
            val cy = top + t / 2f - y
            val centre = cx * cx + cy * cy
            if (centre < bestCentre) {
                bestCentre = centre
                best = i
            }
        }
        return best.takeIf { it >= 0 }
    }
}

/**
 * PHONE-SEAM: geometry of the clock page's grid, or null when the window cannot hold a slot.
 *
 * - phone: the same four-column grid as the app pages, filling the room between the clock's
 *   date/time/weather block and the dock;
 * - pad portrait: six compact columns from the clock's top line down to the dock, keeping clear
 *   of the clock band and the member face right of it;
 * - pad landscape: six compact columns x four rows from the clock's top line down, again with
 *   the clock band and face kept clear.
 *
 * Pure arithmetic so JVM tests can cover the reference windows without Compose.
 */
internal fun phoneHomeGrid(
    windowWidth: Dp,
    usableHeight: Dp,
    clockTop: Dp,
    clockScale: Float,
    clockRight: Boolean,
    columns: Int = PhoneLayout.favoritesColumns(windowWidth, usableHeight),
    contentTop: Dp? = null,
): PhoneHomeGrid? {
    if (windowWidth <= 0.dp || usableHeight <= 0.dp || columns <= 0) return null
    val tablet = PhoneLayout.isPadWindow(windowWidth, usableHeight)
    val landscape = windowWidth > usableHeight
    val tile: Dp
    val pitchX: Dp
    val x0: Dp
    if (tablet) {
        val spec = PhoneLayout.padDrawerSpec(windowWidth, usableHeight) ?: return null
        tile = spec.tile
        pitchX = spec.pitchX
        x0 = spec.x0
    } else {
        tile = PhoneLayout.iconSize(windowWidth, usableHeight, columns)
        pitchX = tile + PhoneLayout.iconGap(windowWidth, usableHeight, columns)
        x0 = PhoneLayout.gridMargin(windowWidth)
    }
    val cellH = tile + PhoneLayout.pageNameRoom
    val minPitch = cellH + PhoneLayout.pageMinRowGap
    val maxPitch = PhoneLayout.rowPitch(tile, windowWidth)
    val dockTop = PhoneLayout.dockRowTop(windowWidth, usableHeight, tile)
    val dockEdge = PhoneLayout.dockTopEdge(windowWidth, usableHeight, tile)
    val regionBottom = dockEdge - 16.dp
    val clockBottom = clockTop + phoneClockBlockHeight(clockScale)
    val top: Dp
    val rows: Int
    val pitchY: Dp
    val gridTop: Dp
    val gridBottom: Dp
    if (tablet && landscape) {
        // Landscape pad: a 6x4 grid from the clock's top line to above the dock plate; the slots
        // under the clock band are then removed, leaving four rows on the clock's right and two
        // rows below it (2026-12-25 owner layout).
        top = clockTop
        val available = (regionBottom - top).coerceAtLeast(cellH)
        rows = PhoneLayout.PadPageRows
        val (topPad, pitch) = PhoneLayout.pagedRowPlacement(available, cellH, rows)
        pitchY = pitch
        gridTop = top + topPad
        gridBottom = regionBottom
    } else if (tablet) {
        // Portrait pad: only the fixed four rows under the clock; the space right of the clock
        // and the face stays clear.
        top = clockBottom + 16.dp
        val available = (regionBottom - top).coerceAtLeast(cellH)
        rows = PhoneLayout.PadClockRows
        pitchY = if (rows <= 1) cellH else ((available - cellH) / (rows - 1)).coerceIn(minPitch, maxPitch)
        val used = if (rows <= 1) cellH else pitchY * (rows - 1) + cellH
        gridTop = top + ((available - used) / 2).coerceAtLeast(0.dp)
        gridBottom = regionBottom
    } else {
        // Phone: fixed three rows sharing the app page's bottom baseline and row pitch.
        rows = PhoneLayout.PhoneClockRows
        val baseline = PhoneLayout.phoneGridBaseline(
            contentTop = contentTop ?: 0.dp,
            dockTop = dockTop,
            cellH = cellH,
            appRows = PhoneLayout.PhonePageRows,
        )
        pitchY = baseline.pitchY
        gridBottom = baseline.gridBottom
        gridTop = gridBottom - (pitchY * (rows - 1) + cellH)
        top = gridTop
    }
    // The clock band and the member face beside it: the time is about 242dp wide at scale 1,
    // the face sits 16dp after it and is 80dp across.
    val reserve = phoneClockReserve(windowWidth, clockTop, clockScale, clockRight)
    val slots = ArrayList<Pair<Dp, Dp>>(rows * columns)
    val slotCoords = ArrayList<Pair<Int, Int>>(rows * columns)
    for (row in 0 until rows) {
        val y = gridTop + pitchY * row
        for (col in 0 until columns) {
            val x = x0 + pitchX * col
            if (reserve.overlaps(x, y, tile)) continue
            slots += Pair(x, y)
            slotCoords += row to col
        }
    }
    if (slots.isEmpty()) return null
    return PhoneHomeGrid(
        columns = columns,
        rows = rows,
        tile = tile,
        pitchX = pitchX,
        pitchY = pitchY,
        x0 = x0,
        gridTop = gridTop,
        slots = slots,
        slotCoords = slotCoords,
        gridBottom = gridBottom,
    )
}

/**
 * PHONE-SEAM: the reserved rectangle of the clock page, shared by slot rejection and tests.
 * [gap] is the extra margin kept around the clock/face band before a slot is allowed.
 */
internal data class PhoneClockReserve(
    val left: Dp,
    val top: Dp,
    val right: Dp,
    val bottom: Dp,
    val gap: Dp,
) {
    fun overlaps(x: Dp, y: Dp, tile: Dp): Boolean =
        x + tile > left - gap && x < right + gap &&
            y + tile > top - gap && y < bottom + gap
}

/** PHONE-SEAM: exact clock / member-face band for [windowWidth], [clockTop], [clockScale]. */
internal fun phoneClockReserve(
    windowWidth: Dp,
    clockTop: Dp,
    clockScale: Float,
    clockRight: Boolean,
): PhoneClockReserve {
    val margin = PhoneLayout.gridMargin(windowWidth)
    val reserveW = 250.dp * clockScale + 16.dp + 80.dp + 12.dp
    val reserveLeft = if (clockRight) windowWidth - margin - reserveW else margin
    return PhoneClockReserve(
        left = reserveLeft,
        top = clockTop,
        right = reserveLeft + reserveW,
        bottom = clockTop + phoneClockBlockHeight(clockScale) + 8.dp,
        gap = 6.dp,
    )
}

/**
 * PHONE-SEAM: an explicit grid insertion plan computed from the actual legal page slots.
 * [moves] maps each occupied cell to the cell its occupant gives way to; the dragged tile
 * takes the target cell. Empty [moves] means the target cell itself was free.
 */
internal data class GridInsertPlan(val moves: Map<Int, Int>) {
    companion object {
        val Empty = GridInsertPlan(emptyMap())
    }
}

/**
 * PHONE-SEAM: plans an insertion into a page whose legal slots are [legalCells].
 *
 * When [targetCell] is occupied, a breadth-first walk runs only through occupied legal slots
 * to the nearest empty legal slot; those occupants then shift one step towards that gap. The
 * walk follows [neighbors] (right, left, down, up) and never steps into a slot the geometry
 * omitted (such as the clock / face cutout). Returns null when the page is full and the target
 * cannot be opened. The UI and the store use this one plan, so preview and drop cannot drift.
 */
internal fun planGridInsert(
    targetCell: Int,
    occupiedCells: Set<Int>,
    legalCells: Set<Int>,
    neighbors: (Int) -> List<Int>,
): GridInsertPlan? {
    if (targetCell !in legalCells) return null
    if (targetCell !in occupiedCells) return GridInsertPlan.Empty
    val previous = HashMap<Int, Int>()
    val queue = java.util.ArrayDeque<Int>()
    previous[targetCell] = -1
    queue.addLast(targetCell)
    var empty = -1
    while (queue.isNotEmpty() && empty < 0) {
        val current = queue.removeFirst()
        for (next in neighbors(current)) {
            if (next !in legalCells || previous.containsKey(next)) continue
            previous[next] = current
            if (next !in occupiedCells) {
                empty = next
                break
            }
            queue.addLast(next)
        }
    }
    if (empty < 0) return null
    val moves = LinkedHashMap<Int, Int>()
    var current = empty
    while (true) {
        val parent = previous[current] ?: break
        if (parent < 0) break
        moves[parent] = current
        current = parent
    }
    return GridInsertPlan(moves)
}

/**
 * PHONE-SEAM: one sample of the dragged icon over a grid target. Kept separate from Compose
 * state so the time-window rules can be JVM-tested with synthetic clock samples.
 */
internal data class PagedDropSample(
    val page: Int,
    val cell: Int,
    val localSlot: Int,
    val key: String,
    val overlap: Float,
    val mergeEligible: Boolean,
    val canInsert: Boolean,
)

/**
 * PHONE-SEAM: the small timestamp record behind the paged drop preview. Nothing is driven by
 * asynchronous timers: every sample compares [nowMs] with these timestamps and the preview is
 * the direct result of the current inputs.
 */
internal data class PagedDropEvidence(
    val page: Int,
    val cell: Int,
    val localSlot: Int,
    val key: String,
    /** Continuous overlap >= merge entry start; null when not qualifying. */
    val mergeSinceMs: Long? = null,
    /** Continuous below-merge (or merge-ineligible) start; opens the gap after 300ms. */
    val notMergeSinceMs: Long? = null,
    /** Merge preview is armed (hysteresis up to [PhoneLayout.pagedMergeReleaseFraction]). */
    val mergeHeld: Boolean = false,
    /** The gap preview has opened; it never transitions directly back to merge. */
    val gapOpen: Boolean = false,
    /** Continuous overlap with the opened placeholder below the restore threshold. */
    val leaveGapSinceMs: Long? = null,
)

internal data class PagedDropDecision(
    val evidence: PagedDropEvidence?,
    val mode: PagedDropMode? = null,
)

internal enum class PagedDropMode { MERGE, GAP }

/**
 * PHONE-SEAM: derives the drop preview from the current sample and the previous timestamp
 * record. A target lasts while (page, cell, key) match; moving to another target drops the old
 * record immediately. Rules:
 * - overlap < entry (10%) before a gap opens -> no target (record cleared);
 * - continuous >= 60% (merge eligible) for 300ms -> merge preview; once armed it holds until
 *   overlap falls below 50% (hysteresis), then the 300ms window restarts;
 * - continuous below merge condition for 300ms -> gap open (if the page can insert);
 * - gap open: overlap >= 10% keeps it; overlap < 10% continuously for 300ms restores it.
 * A gap open record never returns merge without being cleared first.
 */
internal fun stepPagedDrop(
    previous: PagedDropEvidence?,
    sample: PagedDropSample?,
    nowMs: Long,
): PagedDropDecision {
    if (sample == null) return PagedDropDecision(null)
    var ev = if (previous != null && previous.page == sample.page &&
        previous.cell == sample.cell && previous.key == sample.key
    ) {
        previous
    } else {
        if (sample.overlap < PhoneLayout.pagedTargetEntryOverlapFraction) {
            return PagedDropDecision(null)
        }
        PagedDropEvidence(
            page = sample.page,
            cell = sample.cell,
            localSlot = sample.localSlot,
            key = sample.key,
        )
    }
    if (ev.gapOpen) {
        if (sample.overlap >= PhoneLayout.pagedTargetEntryOverlapFraction) {
            if (ev.leaveGapSinceMs != null) ev = ev.copy(leaveGapSinceMs = null)
            return PagedDropDecision(ev, PagedDropMode.GAP)
        }
        val since = ev.leaveGapSinceMs ?: nowMs
        if (nowMs - since >= PhoneLayout.pagedDropRestoreMillis) {
            return PagedDropDecision(null)
        }
        return PagedDropDecision(ev.copy(leaveGapSinceMs = since), PagedDropMode.GAP)
    }
    if (ev.mergeHeld) {
        if (sample.overlap >= PhoneLayout.pagedMergeReleaseFraction) {
            return PagedDropDecision(ev, PagedDropMode.MERGE)
        }
        ev = ev.copy(
            mergeHeld = false,
            mergeSinceMs = null,
            notMergeSinceMs = nowMs,
        )
        return PagedDropDecision(ev)
    }
    if (sample.overlap < PhoneLayout.pagedTargetEntryOverlapFraction) {
        return PagedDropDecision(null)
    }
    val mergeQualified = sample.mergeEligible &&
        sample.overlap >= PhoneLayout.pagedMergeOverlapFraction
    if (mergeQualified) {
        val since = ev.mergeSinceMs ?: nowMs
        ev = ev.copy(mergeSinceMs = since, notMergeSinceMs = null)
        if (nowMs - since >= PhoneLayout.pagedDropConfirmMillis) {
            return PagedDropDecision(ev.copy(mergeHeld = true), PagedDropMode.MERGE)
        }
        return PagedDropDecision(ev)
    }
    val since = ev.notMergeSinceMs ?: nowMs
    ev = ev.copy(mergeSinceMs = null, notMergeSinceMs = since)
    if (nowMs - since >= PhoneLayout.pagedDropConfirmMillis && sample.canInsert) {
        return PagedDropDecision(
            ev.copy(gapOpen = true, notMergeSinceMs = null),
            PagedDropMode.GAP,
        )
    }
    return PagedDropDecision(ev)
}

/** Legal orthogonal neighbours of app-page local slot [local], right, left, down, up. */
internal fun pageSlotNeighbors(local: Int, columns: Int, rows: Int): List<Int> {
    if (columns <= 0 || rows <= 0 || local < 0 || local >= columns * rows) return emptyList()
    val row = local / columns
    val col = local % columns
    val result = ArrayList<Int>(4)
    if (col + 1 < columns) result += local + 1
    if (col > 0) result += local - 1
    if (row + 1 < rows) result += local + columns
    if (row > 0) result += local - columns
    return result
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
 * PHONE-SEAM: top offset for phone chrome pinned to the top edge (the status pill, the small
 * clock row, the child desktop's guard badge and the control-center panel). The reference
 * [base] assumes an ordinary ~24dp status bar; a taller system status bar or display cutout
 * would cover the top of that chrome, so the offset stays below the window's safe drawing
 * inset with [gap] air (Huawei ELS-AN00: 154px = 46.5dp at 530dpi, while the pill started at
 * 28dp and its gear was cut off). [WindowInsets.safeDrawing] covers both the status bar and a
 * display cutout, not only the status-bar height, and recomposes when the window or its insets
 * change. Ordinary devices keep [base] exactly, and TV returns [base] untouched without reading
 * any insets.
 */
@Composable
fun phoneTopChromeTop(base: Dp, gap: Dp): Dp {
    if (!ProductTraits.isPhone) return base
    val density = LocalDensity.current
    val safeTop = with(density) { WindowInsets.safeDrawing.getTop(density).toDp() }
    return phoneTopChromeOffset(base, safeTop, gap)
}

/** Pure arithmetic behind [phoneTopChromeTop], kept separate for JVM tests. */
internal fun phoneTopChromeOffset(base: Dp, safeTop: Dp, gap: Dp): Dp =
    maxOf(base, safeTop + gap)

/**
 * PHONE-SEAM: bottom inset of the phone's always-visible system navigation bar (three-button
 * keys or gesture strip). Full-screen phone content — parent-center pages and the child timer's
 * footer text — uses it instead of assuming a 24dp dialog margin; TVs hide the navigation bar
 * and return 0 without reading any insets.
 */
@Composable
fun phoneBottomSafeInset(): Dp {
    if (!ProductTraits.isPhone) return 0.dp
    val density = LocalDensity.current
    return with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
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
 * PHONE-SEAM: a landscape phone window is wide but short. The TV exam geometry stacks every
 * answer in one scrollable column, which needs ~250dp for four answers and ~376dp for six —
 * more than these windows have. The quiz page wraps its answer list into a grid when this is
 * true. Tablets keep the TV geometry even when rotated, because their landscape height starts
 * where a phone's ends, so the check is the real window height, not just the orientation.
 */
@Composable
fun phoneShortLandscape(): Boolean {
    if (!ProductTraits.isPhone) return false
    val (width, height) = phoneWindowSize()
    return width > height && height < 540.dp
}

/**
 * PHONE-SEAM: the tablet share of the phone shell. A tablet keeps the TV exam geometry when
 * rotated — its landscape height leaves room for the full-height figure — while a phone's
 * short landscape window takes the compact grid instead. Keyed on the shorter side so both
 * orientations agree; a phone (775x411dp landscape) stays below the line, a tablet
 * (1152x720dp) above it. The TV build never calls this.
 */
@Composable
fun phoneIsTablet(): Boolean {
    if (!ProductTraits.isPhone) return false
    val configuration = LocalConfiguration.current
    return phoneIsTabletShortSide(minOf(configuration.screenWidthDp, configuration.screenHeightDp))
}

/**
 * Shared phone/tablet split (short side >= 600dp). The composable [phoneIsTablet] and the
 * launcher's portrait lock in MainActivity both use this predicate so a device never gets one
 * answer for its layout and another for its screen orientation.
 */
internal fun phoneIsTabletShortSide(shortSideDp: Int): Boolean = shortSideDp >= 600

/**
 * PHONE-SEAM: the large clock's scale for the window in front (see `ShelfClock`). The phone
 * home and the child lock desktop both draw the same clock and the same member face beside it,
 * so they read this one function: a short landscape phone keeps
 * [PhoneLayout.shortLandscapeClockScale], a portrait phone takes
 * [PhoneLayout.portraitClockScale] so the face stays clear of the screen edge, and TV / tablets
 * keep the reference size.
 */
@Composable
fun phoneClockScale(): Float = when {
    !ProductTraits.isPhone -> 1f
    phoneShortLandscape() -> PhoneLayout.shortLandscapeClockScale
    phoneIsTablet() -> 1f
    else -> PhoneLayout.portraitClockScale
}

/**
 * The tallest a phone panel may get once [reserved] is kept for the chrome around it (the
 * window's own margins and the panel's padding). A short landscape window scrolls instead of
 * drawing past the bottom edge; the floor keeps the panel usable on very small screens.
 */
@Composable
fun phoneContentMaxHeight(reserved: Dp): Dp =
    (phoneWindowSize().second - reserved).coerceAtLeast(240.dp)

// ---------------------------------------------------------------------------------------------
// PHONE-SEAM: chrome sizing shared by the status pill, the shelf clock and Control Center.
// Everything here is phone / tablet only; TV call sites keep their own literals and never read
// these values.
// ---------------------------------------------------------------------------------------------

/** One status pill's phone / tablet measurements; TV keeps its own 34dp / 14dp / 17dp pill. */
internal data class PhonePillSpec(
    val height: Dp,
    val horizontalPadding: Dp,
    val spacing: Dp,
    val gearSize: Dp,
    /** The permission alert triangle left of the gear (slightly smaller than the gear). */
    val alertGlyphSize: Dp,
    val trailingSpacing: Dp,
    val dividerHeight: Dp,
    val badgeGlyphSize: Dp,
    val ringSize: Dp,
    val ringStroke: Dp,
    val ringFontSizeSp: Float,
)

internal fun phonePillSpec(tablet: Boolean): PhonePillSpec =
    if (tablet) {
        PhonePillSpec(
            height = 50.dp, horizontalPadding = 20.dp, spacing = 12.dp, gearSize = 26.dp,
            alertGlyphSize = 24.dp,
            trailingSpacing = 9.dp, dividerHeight = 20.dp, badgeGlyphSize = 22.dp,
            ringSize = 44.dp, ringStroke = 3.4.dp, ringFontSizeSp = 13f,
        )
    } else {
        PhonePillSpec(
            height = 48.dp, horizontalPadding = 18.dp, spacing = 11.dp, gearSize = 24.dp,
            alertGlyphSize = 22.dp,
            trailingSpacing = 8.dp, dividerHeight = 18.dp, badgeGlyphSize = 20.dp,
            ringSize = 40.dp, ringStroke = 3.2.dp, ringFontSizeSp = 12.5f,
        )
    }

/** PHONE-SEAM: the shelf clock's date, time and weather block drawn at [scale] (see ShelfClock). */
internal fun phoneClockBlockHeight(scale: Float): Dp = 135.dp * scale

/**
 * PHONE-SEAM: the phone clock's top once it clears the enlarged status pill. The shelf clock's
 * date, time and weather move together; the lock desktop shifts its info band by the same delta
 * ([phoneLockInfoTop]) so the gap under the clock is unchanged. TV keeps its 80dp.
 */
internal fun phoneShelfClockTop(base: Dp, pillTop: Dp, pillHeight: Dp, gap: Dp = 8.dp): Dp =
    maxOf(base, pillTop + pillHeight + gap)

/** PHONE-SEAM: the lock desktop info band follows the clock by the same delta (TV keeps 232dp). */
internal fun phoneLockInfoTop(base: Dp, baseClockTop: Dp, clockTop: Dp): Dp =
    base + (clockTop - baseClockTop)

/** PHONE-SEAM: inner padding of the phone / tablet Control Center panel. */
internal val PhonePanelInnerPadding: Dp = 18.dp

/** PHONE-SEAM: blur applied to the desktop behind an icon being held / dragged. */
internal val PhoneLongPressBlurRadius: Dp = 22.dp

/** PHONE-SEAM: Control Center panel width: a phone fills the window minus symmetric edges; a tablet is half the portrait width. */
internal fun phonePanelWidth(windowWidth: Dp, windowHeight: Dp, tablet: Boolean): Dp =
    if (tablet) minOf(windowWidth, windowHeight) / 2 else windowWidth - PhoneLayout.sheetMargin * 2

/**
 * PHONE-SEAM: a tablet's panel keeps a 4:3 height/width ratio across both orientations (the
 * portrait width is the shorter side, so rotating does not resize it); a short window clamps it.
 */
internal fun phonePanelHeight(
    windowWidth: Dp,
    windowHeight: Dp,
    topOffset: Dp,
    bottomInset: Dp,
): Dp {
    val width = phonePanelWidth(windowWidth, windowHeight, true)
    val maxHeight = (windowHeight - topOffset - bottomInset - 12.dp).coerceAtLeast(240.dp)
    return minOf(width * 4f / 3f, maxHeight)
}

/** PHONE-SEAM: tallest page content inside the Control Center panel (fixed on a tablet, window-fit on a phone). */
internal fun phonePanelContentMaxHeight(
    windowHeight: Dp,
    topOffset: Dp,
    bottomInset: Dp,
    innerPadding: Dp,
    fixedHeight: Dp?,
): Dp {
    val available = if (fixedHeight != null) {
        fixedHeight - innerPadding * 2
    } else {
        windowHeight - topOffset - bottomInset - 24.dp - innerPadding * 2
    }
    return available.coerceAtLeast(240.dp)
}

/** PHONE-SEAM: quick-tile column width so five tiles fill the panel content width, capped at 60dp. */
internal fun phoneQuickTileWidth(contentWidth: Dp): Dp = (contentWidth / 5).coerceAtMost(60.dp)

// ---------------------------------------------------------------------------------------------
// PHONE-SEAM: the Home "常用应用" block under the shelf clock. It reuses the Home order (the apps
// after the dock row, apps[columns .. columns + count - 1]) and lives in the same content dp
// coordinates as the grid slots, so the overlay and the drag mapping share one geometry.
// ---------------------------------------------------------------------------------------------

/**
 * One rectangular block of favorite slots (columns × rows) in Home content dp (top-left of each
 * tile). A phone / portrait tablet has one block; a landscape tablet has the right-half block
 * and a second block under the clock in the left half.
 */
internal data class PhoneFavoritesBlock(
    val x0: Dp,
    val y0: Dp,
    val cols: Int,
    val rows: Int,
    val pitchX: Dp,
    val pitchY: Dp,
) {
    val count: Int get() = cols * rows

    /** Top-left of a block-local favorite slot [slot] (0 until [count]), or null. */
    fun slot(slot: Int): Pair<Dp, Dp>? {
        if (slot !in 0 until count) return null
        val col = slot % cols
        val row = slot / cols
        return Pair(x0 + pitchX * col, y0 + pitchY * row)
    }
}

/**
 * A phone / tablet Home favorites region: the [blocks] of square icons under the shelf clock,
 * plus the dock row's geometry so the shelf-aware drag mapping can pick between the dock slots
 * and the favorite slots. Slot indices run consecutively through [blocks] in order. All
 * coordinates are Home content dp (top-left of each tile).
 */
internal data class PhoneFavoritesRegion(
    val blocks: List<PhoneFavoritesBlock>,
    val tile: Dp,
    val dockColumns: Int,
    val dockX0: Dp,
    val dockPitchX: Dp,
    val dockY: Dp,
) {
    val count: Int get() = blocks.sumOf { it.count }

    /** First Home apps index shown in the favorites block (the apps after the dock row). */
    val firstIndex: Int get() = dockColumns

    // The primary block's geometry stays directly readable for callers and tests; the portrait
    // phone / tablet has only this block and the landscape tablet's right half is also this one.
    val x0: Dp get() = blocks.first().x0
    val y0: Dp get() = blocks.first().y0
    val cols: Int get() = blocks.first().cols
    val rows: Int get() = blocks.first().rows
    val pitchX: Dp get() = blocks.first().pitchX
    val pitchY: Dp get() = blocks.first().pitchY

    private fun locate(slot: Int): Pair<PhoneFavoritesBlock, Int>? {
        var rest = slot
        if (rest < 0) return null
        for (block in blocks) {
            if (rest < block.count) return block to rest
            rest -= block.count
        }
        return null
    }

    /** Top-left of a favorites slot [slot] (0 until [count]) in content dp, or null. */
    fun slot(slot: Int): Pair<Dp, Dp>? {
        val (block, local) = locate(slot) ?: return null
        return block.slot(local)
    }

    /** The column of favorites slot [slot] inside its block, or 0 when out of range. */
    fun columnOf(slot: Int): Int {
        val (block, local) = locate(slot) ?: return 0
        return local % block.cols
    }

    /** Whether [slot] ends a row inside its block (or is the grid's last tile). */
    fun rowEnd(slot: Int, last: Boolean): Boolean {
        val (block, local) = locate(slot) ?: return last
        return local % block.cols == block.cols - 1 || last
    }

    /** Top-left of a Home apps [index] on the shelf (dock slot or favorites slot), or null. */
    fun shelfSlot(index: Int): Pair<Dp, Dp>? = when {
        index in 0 until dockColumns -> Pair(dockX0 + dockPitchX * index, dockY)
        index in dockColumns until dockColumns + count -> slot(index - dockColumns)
        else -> null
    }

    /**
     * The shelf drop index nearest to [pointX], [pointY] (content dp): a dock slot
     * (0 until [dockColumns]) or a favorites slot ([dockColumns] until [dockColumns] + [count]),
     * limited to [appCount] apps. [dockAllowed] lets the child desktop skip the fixed action slots
     * its dock row holds (default every dock slot is an app). -1 when nothing is available.
     */
    fun nearestIndex(
        pointX: Float,
        pointY: Float,
        appCount: Int,
        dockAllowed: (Int) -> Boolean = { true },
    ): Int {
        val half = tile.value / 2f
        var best = -1
        var bestDist = Float.MAX_VALUE
        fun consider(index: Int, x: Dp, y: Dp) {
            val dx = x.value + half - pointX
            val dy = y.value + half - pointY
            val d = dx * dx + dy * dy
            if (d < bestDist) {
                bestDist = d
                best = index
            }
        }
        for (i in 0 until minOf(dockColumns, appCount)) {
            if (!dockAllowed(i)) continue
            consider(i, dockX0 + dockPitchX * i, dockY)
        }
        var base = dockColumns
        for (block in blocks) {
            for (s in 0 until minOf(block.count, (appCount - base).coerceAtLeast(0))) {
                val (x, y) = block.slot(s) ?: continue
                consider(base + s, x, y)
            }
            base += block.count
        }
        return best
    }
}

/** The phone name strip under an icon: AppTile draws it 10dp under the tile in a 20dp box. */
private val FavoritesNameRoom: Dp = 30.dp

/** Closest two favorite rows sit: 12dp between the name strip and the next icon. */
private val FavoritesMinRowGap: Dp = 12.dp

/** One block packed into the rectangle [x0]..[x1] × [top]..[bottom], or null when it cannot fit a row. */
private fun favoritesBlock(
    x0: Dp,
    x1: Dp,
    top: Dp,
    bottom: Dp,
    columns: Int,
    tile: Dp,
    cellH: Dp,
    minPitch: Dp,
    maxPitch: Dp,
): PhoneFavoritesBlock? {
    val regionW = x1 - x0
    if (regionW <= 0.dp) return null
    val minGap = 20.dp
    val fitCols = ((regionW.value + minGap.value) / (tile.value + minGap.value))
        .toInt().coerceAtLeast(1)
    val cols = minOf(columns, fitCols)
    val gap = if (cols > 1) (regionW - tile * cols) / (cols - 1) else 0.dp
    val available = bottom - top
    if (available < cellH) return null
    val rows = 1 + ((available.value - cellH.value) / minPitch.value).toInt()
    val pitchY = if (rows <= 1) cellH else
        ((available - cellH) / (rows - 1)).coerceIn(minPitch, maxPitch)
    val usedH = if (rows <= 1) cellH else pitchY * (rows - 1) + cellH
    val y0 = top + ((available - usedH) / 2).coerceAtLeast(0.dp)
    return PhoneFavoritesBlock(x0 = x0, y0 = y0, cols = cols, rows = rows, pitchX = tile + gap, pitchY = pitchY)
}

/**
 * PHONE-SEAM: geometry of the Home favorites region under the shelf clock, or null when it is not
 * shown (TV, short landscape phone, or no room for a single row). A portrait phone / tablet fills
 * the whole space from under the clock's date/time/weather block down to just above the dock; a
 * landscape tablet fills the right half from the clock's top line down and adds a second block
 * under the clock in the left half. Rows pack on the phone name strip (30dp under the tile) with a
 * 12dp minimum gap and stretch at most to the Home grid's row pitch. Columns follow [columns] and
 * shrink when the 20dp minimum gutter cannot be kept; the gutters fill each block evenly like the
 * Home grid.
 */
internal fun phoneFavoritesRegion(
    isPhone: Boolean,
    windowWidth: Dp,
    usableHeight: Dp,
    columns: Int,
    tablet: Boolean,
    landscape: Boolean,
    shortLandscape: Boolean,
    clockTop: Dp,
    clockScale: Float,
): PhoneFavoritesRegion? {
    if (!isPhone || shortLandscape || columns <= 0 || usableHeight <= 0.dp) return null
    val tile = PhoneLayout.iconSize(windowWidth, usableHeight, columns)
    val cellH = tile + FavoritesNameRoom
    val minPitch = cellH + FavoritesMinRowGap
    val maxPitch = PhoneLayout.rowPitch(tile, windowWidth)
    val margin = PhoneLayout.gridMargin(windowWidth)
    val clockBottom = clockTop + phoneClockBlockHeight(clockScale)
    val dockTop = PhoneLayout.dockRowTop(windowWidth, usableHeight, tile)
    val regionBottom = dockTop - 16.dp
    val blocks = mutableListOf<PhoneFavoritesBlock>()
    if (tablet && landscape) {
        // The clock lives on the left, so the right half starts on its top line and runs to the
        // dock; the left half below the clock fills the rest of the screen (2026-12-25).
        favoritesBlock(
            x0 = windowWidth / 2 + 16.dp,
            x1 = windowWidth - margin,
            top = clockTop,
            bottom = regionBottom,
            columns = columns,
            tile = tile,
            cellH = cellH,
            minPitch = minPitch,
            maxPitch = maxPitch,
        )?.let { blocks += it }
        favoritesBlock(
            x0 = margin,
            x1 = windowWidth / 2 - 16.dp,
            top = clockBottom + 16.dp,
            bottom = regionBottom,
            columns = columns,
            tile = tile,
            cellH = cellH,
            minPitch = minPitch,
            maxPitch = maxPitch,
        )?.let { blocks += it }
    } else {
        favoritesBlock(
            x0 = margin,
            x1 = windowWidth - margin,
            top = clockBottom + 16.dp,
            bottom = regionBottom,
            columns = columns,
            tile = tile,
            cellH = cellH,
            minPitch = minPitch,
            maxPitch = maxPitch,
        )?.let { blocks += it }
    }
    if (blocks.isEmpty()) return null
    return PhoneFavoritesRegion(
        blocks = blocks,
        tile = tile,
        dockColumns = columns,
        dockX0 = margin,
        dockPitchX = tile + PhoneLayout.iconGap(windowWidth, usableHeight, columns),
        dockY = dockTop,
    )
}

/** PHONE-SEAM: width of the Control Center panel's inner content on a phone or tablet. */
@Composable
fun phonePanelContentWidth(): Dp {
    val (width, height) = phoneWindowSize()
    return phonePanelWidth(width, height, phoneIsTablet()) - PhonePanelInnerPadding * 2
}

/** PHONE-SEAM: content height of the phone / tablet Control Center pages (see [phonePanelContentMaxHeight]). */
@Composable
fun phoneControlCenterContentMaxHeight(): Dp {
    val (width, height) = phoneWindowSize()
    val tablet = phoneIsTablet()
    val top = phoneTopChromeTop(base = 24.dp, gap = 0.dp)
    val bottom = phoneBottomSafeInset()
    val fixed = if (tablet) phonePanelHeight(width, height, top, bottom) else null
    return phonePanelContentMaxHeight(height, top, bottom, PhonePanelInnerPadding, fixed)
}