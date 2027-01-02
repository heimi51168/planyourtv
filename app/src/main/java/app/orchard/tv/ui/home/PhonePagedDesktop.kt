package app.orchard.tv.ui.home

import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.orchard.tv.HomeViewModel
import app.orchard.tv.R
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.guard.PhoneHomeShow
import app.orchard.tv.policy.HomeGoal
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.ui.PhoneBoundarySwipe
import app.orchard.tv.ui.PhoneHomeGrid
import app.orchard.tv.ui.PhoneHomePageSpec
import app.orchard.tv.ui.PhoneLongPressBlurRadius
import app.orchard.tv.ui.PhoneLayout
import app.orchard.tv.ui.PhonePadDockSpec
import app.orchard.tv.ui.GridInsertPlan
import app.orchard.tv.ui.PagedDropEvidence
import app.orchard.tv.ui.PagedDropMode
import app.orchard.tv.ui.PagedDropSample
import app.orchard.tv.ui.pageSlotNeighbors
import app.orchard.tv.ui.planGridInsert
import app.orchard.tv.ui.stepPagedDrop
import app.orchard.tv.ui.components.consumeTaps
import app.orchard.tv.ui.components.dismissOnTap
import app.orchard.tv.ui.components.liquidGlass
import app.orchard.tv.ui.phone.PhoneBlurBackdrop
import app.orchard.tv.ui.phone.PhonePressable
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val NEGATIVE_PAGE = PhoneLayout.NegativePage
private const val HOME_PAGE = PhoneLayout.HomePage
private const val FIRST_APP_PAGE = PhoneLayout.FirstAppPage

/** PHONE-SEAM: the dark glass cover over the wallpaper on 负一屏 (see [PhoneBoundarySwipe.veilAlpha]). */
private val NegativeVeilColor = Color(0xFF16171A)
private const val NegativeVeilMaxAlpha = 0.52f

/**
 * Edge-hold auto page flip: dwelling at the left / right edge for half a second turns one
 * neighbour page; holding on keeps turning one page per half-second dwell after each turn.
 */
private const val FLIP_FIRST_DELAY_NS = 500_000_000L
private const val FLIP_REPEAT_DELAY_NS = 500_000_000L
private const val FLIP_ANIM_MS = 220

/** Diagnostics for the long-press blur / drag state machine (logcat tag PhoneBlur). */
private fun blurLog(message: String) {
    Log.i("PhoneBlur", message)
}

/** Monotonic millisecond clock for the sample-driven drop windows (never wall time). */
private fun dragNowMs(): Long = System.nanoTime() / 1_000_000L

/**
 * PHONE-SEAM: one tile the phone / pad paged desktop draws: an app, a folder tile (its visible
 * children), or a child desktop's fixed action card.
 */
internal data class PhoneTile(
    val key: String,
    val app: AppEntry,
    val enabled: Boolean = true,
    val fixed: Boolean = false,
    val folderId: String? = null,
    val children: List<PhoneTile> = emptyList(),
    val manageable: Boolean = true,
    val removable: Boolean = false,
) {
    val isFolder: Boolean get() = folderId != null
    val folderName: String get() = app.label
    fun child(key: String): PhoneTile? = children.firstOrNull { it.key == key }
}

internal data class PhoneDesktopModel(
    val dock: List<PhoneTile>,
    /** Unified cell -> tile, for cells on the clock page (0 until the home grid's slot count). */
    val homeSlots: Map<Int, PhoneTile>,
    /** Unified cell -> tile, for cells on the app pages (>= the home grid's slot count). */
    val pageCells: Map<Int, PhoneTile>,
    val appPageCount: Int,
)

/** The pinned two-button card a long press opens in the parent / temporary-exit desktop. */
internal data class PhoneHoldMenu(
    val onInfo: (PhoneTile) -> Unit,
    val onUninstall: (PhoneTile) -> Unit,
)

/** What a drop means, shared by the parent Home and every child surface. */
internal sealed interface PhoneDesktopOp {
    /**
     * Insert [key] at grid cell [cell] (unified cells: clock page slots, then app pages).
     * [moves] maps occupied cells to the cells their occupants give way to; it is computed from
     * the page's real legal slots (including the clock cutout) and applied verbatim by the store.
     */
    data class ToCell(
        val key: String,
        val cell: Int,
        val moves: Map<Int, Int> = emptyMap(),
    ) : PhoneDesktopOp
    /** Move [key] into the dock: onto [targetKey]'s slot, or appended when null. */
    data class ToDock(val key: String, val targetKey: String?) : PhoneDesktopOp
    /** Insert [key] into the dock before app slot [index], shifting later dock apps right. */
    data class ToDockAt(val key: String, val index: Int) : PhoneDesktopOp
    /** Fold [key] into [targetKey] (a folder tile or an app), or into the folder it is in. */
    data class Merge(val key: String, val targetKey: String) : PhoneDesktopOp
    data class ReorderDock(val key: String, val targetKey: String) : PhoneDesktopOp
    data class ReorderDockAt(val key: String, val index: Int) : PhoneDesktopOp
    data class ReorderFolder(val key: String, val targetKey: String) : PhoneDesktopOp
    data class FolderOutToCell(
        val key: String,
        val cell: Int,
        val moves: Map<Int, Int> = emptyMap(),
    ) : PhoneDesktopOp
    data class FolderOutToDock(val key: String, val targetKey: String?) : PhoneDesktopOp
    data class FolderOutToDockAt(val key: String, val index: Int) : PhoneDesktopOp
    data class FolderOutMerge(val key: String, val targetKey: String) : PhoneDesktopOp
}

/** Applies a shared desktop drop to the view model the phone Home and child session both use. */
internal fun applyPhoneDesktopOp(vm: HomeViewModel, op: PhoneDesktopOp) {
    when (op) {
        is PhoneDesktopOp.ToCell -> vm.dropOnCell(op.key, op.cell, op.moves)
        is PhoneDesktopOp.ToDock -> vm.dropOnDock(op.key, op.targetKey)
        is PhoneDesktopOp.ToDockAt -> vm.dropOnDockAt(op.key, op.index)
        is PhoneDesktopOp.Merge -> vm.mergeAt(op.key, op.targetKey)
        is PhoneDesktopOp.ReorderDock -> vm.dockMove(op.key, op.targetKey)
        is PhoneDesktopOp.ReorderDockAt -> vm.dockMoveTo(op.key, op.index)
        is PhoneDesktopOp.ReorderFolder -> vm.moveInFolder(op.key, op.targetKey)
        is PhoneDesktopOp.FolderOutToCell -> vm.dropOutOfFolderOnCell(op.key, op.cell, op.moves)
        is PhoneDesktopOp.FolderOutToDock -> vm.dropOutOfFolderToDock(op.key, op.targetKey)
        is PhoneDesktopOp.FolderOutToDockAt -> vm.dropOutOfFolderToDockAt(op.key, op.index)
        is PhoneDesktopOp.FolderOutMerge -> vm.mergeOutOfFolderAt(op.key, op.targetKey)
    }
}

/** Unified grid cell of a slot on app page [pageIndex] (0-based among the app pages). */
internal fun phoneGridCell(homeCount: Int, pageSize: Int, pageIndex: Int, localSlot: Int): Int =
    homeCount + pageIndex * pageSize + localSlot

/** Builds the sparse desktop model from the layout store's cells and the visible tiles. */
internal fun phoneDesktopModel(
    homeCount: Int,
    pageSize: Int,
    cells: Map<String, Int>,
    tilesByKey: Map<String, PhoneTile>,
    dockTiles: List<PhoneTile>,
): PhoneDesktopModel {
    val homeSlots = HashMap<Int, PhoneTile>()
    val pageCells = HashMap<Int, PhoneTile>()
    var maxCell = -1
    for ((key, cell) in cells) {
        val tile = tilesByKey[key] ?: continue
        if (cell < homeCount) {
            homeSlots[cell] = tile
        } else {
            pageCells[cell] = tile
            if (cell > maxCell) maxCell = cell
        }
    }
    val appPages = if (maxCell < homeCount) 0 else (maxCell - homeCount) / pageSize + 1
    return PhoneDesktopModel(dockTiles, homeSlots, pageCells, appPages)
}

private enum class DragZone { DOCK, HOME, PAGE, FOLDER }

/** Preview derived from the time-window evidence (see [stepPagedDrop]). */
private enum class ConfirmedMode { MERGE, GAP }

/** The active grid preview used for rendering and release. */
private data class ConfirmedAim(
    val mode: ConfirmedMode,
    val page: Int,
    val cell: Int,
    val localSlot: Int,
    val key: String,
    val moves: Map<Int, Int> = emptyMap(),
)

/** The grid slot currently under the dragged icon. */
private data class SlotTarget(
    val page: Int,
    val cell: Int,
    val localSlot: Int,
    val key: String?,
    val occupant: PhoneTile?,
    val pos: Offset,
    val overlap: Float,
)

private data class DragInfo(
    val tile: PhoneTile,
    val key: String,
    val zone: DragZone,
    val fromPage: Int,
    val folderKey: String? = null,
)

private data class HoldPopup(val tile: PhoneTile, val anchor: Rect)

private enum class TargetKind { NONE, DOCK, HOME_SLOT, PAGE_CELL, MERGE, FULL_PAGE }

private data class DragResolution(
    val kind: TargetKind = TargetKind.NONE,
    val cell: Int = -1,
    val localSlot: Int = -1,
    val dockIndex: Int = -1,
    val dockKey: String? = null,
    val dockAppend: Boolean = false,
    /** PHONE-SEAM: app-slot index to insert at among dock apps when the row has room. */
    val dockInsert: Int = -1,
    val mergeKey: String? = null,
    val occupantKey: String? = null,
    /** Occupied cell -> destination cell for an insertion drop (empty for free/merge targets). */
    val moves: Map<Int, Int> = emptyMap(),
) {
    companion object {
        val None = DragResolution()
    }
}

/**
 * PHONE-SEAM: the horizontally paged phone / pad desktop shared by the parent Home, the child
 * session (timed) Home and the child lock desktop.
 *
 * Pages are `[负一屏] [首页 / 时钟页] [应用页 1..N]`. The clock page owns a sparse grid that
 * keeps clear of the clock and the member face; the app pages are page-sized grids (20 cells
 * on a phone, 24 on a pad). All non-dock
 * icons live in ONE unified sparse cell sequence (clock page slots first, app pages after), so
 * a gap anywhere is preserved. Every sample (monotonic clock + drawn-icon overlap) runs the
 * pure [stepPagedDrop] rules: continuous overlap >= 60% for 300ms gives the merge placeholder,
 * while 300ms below the merge condition opens the insertion gap; the grid gives way along the
 * page's real legal-slot graph (the clock cutout is never crossed). A gap preview restores its
 * icons after 300ms below 10% overlap or immediately when moving to another target, and never
 * switches straight back to merge. A long press opens the pinned two-button card
 * ([holdMenu]) when one is supplied, and a finger drag that reaches within a slop still picks
 * the icon up and starts moving: the card vanishes and dragging begins. Dragging to the left /
 * right edge flips pages continuously; dropping on a page with no free cell is refused with a
 * plain toast.
 */
@Composable
internal fun PhonePagedDesktop(
    model: PhoneDesktopModel,
    spec: PhoneHomePageSpec,
    homeGrid: PhoneHomeGrid?,
    padDockSpec: PhonePadDockSpec?,
    windowWidth: Dp,
    interactive: Boolean,
    pagerEnabled: Boolean,
    showNames: Boolean,
    openFolderId: String?,
    focusRequester: (String) -> FocusRequester,
    onTileClick: (PhoneTile, Rect?) -> Unit,
    onFolderChildClick: (folderKey: String, child: PhoneTile, bounds: Rect?) -> Unit,
    onOpenFolder: (String?) -> Unit,
    onOp: (PhoneDesktopOp) -> Unit,
    holdMenu: PhoneHoldMenu?,
    onTileFocused: (PhoneTile) -> Unit = {},
    onPageChanged: (Int) -> Unit = {},
    /**
     * Shared boundary-swipe draw state: a host whose clock / face sits outside the pager
     * (the child lock screen) passes its controller so the chrome mirrors the home page style
     * in the same frame. Local desktop hosts omit it.
     */
    boundary: PhoneBoundarySwipeController? = null,
    /** Child lock host: true while an icon is held (before travel), so the identity chrome blurs too. */
    onLongPressActive: (Boolean) -> Unit = {},
    /**
     * Phone: current wallpaper picture (or film poster), drawn under the blurred snapshot so an
     * uncaptured SurfaceView film hole shows the wallpaper still instead of black.
     */
    blurBackdropBase: ImageBitmap? = null,
    /**
     * Reports when the blurred full-screen snapshot is actually drawn. Hosts draw their chrome
     * (status pill / lock identity) above this desktop, so they hide the live copy while the
     * snapshot (which already contains it, blurred) is on screen.
     */
    onBlurSnapshotShown: (Boolean) -> Unit = {},
    onDragKey: (String?) -> Unit = {},
    homeLayer: @Composable BoxScope.() -> Unit = {},
    negativePage: @Composable BoxScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val context = LocalContext.current
    val reducedMotion = LocalReducedMotion.current
    val windowWidthPx = with(density) { windowWidth.toPx() }
    val homeCount = homeGrid?.count ?: 0
    val pageSize = spec.pageSize
    // A drag at the right edge of the last page may add one ephemeral blank page (up to the
    // five-page desktop cap); it becomes persistent only if an icon is dropped onto it.
    var extraPages by remember { mutableStateOf(0) }
    val totalPages = FIRST_APP_PAGE + model.appPageCount + extraPages
    // A cold Home start returning from an app can seed the page that app was launched from;
    // a seed that no longer exists (layout changed while the app was open) falls back to Home.
    val pendingHomePage = remember { PolicyProduct.consumePendingHomePage() }
    val initialPage = pendingHomePage?.takeIf { it in 0 until totalPages } ?: HOME_PAGE
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { totalPages })
    val localBoundary = remember { PhoneBoundarySwipeController() }
    val swipeController = boundary ?: localBoundary
    val draggedState = pagerState.interactionSource.collectIsDraggedAsState()
    SideEffect {
        swipeController.pagerState = pagerState
        swipeController.draggedState = draggedState
        swipeController.reducedMotion = reducedMotion
    }
    LaunchedEffect(pagerState, draggedState) {
        snapshotFlow { draggedState.value }.collect { dragged ->
            // A new finger drag interrupts a release animation; the pager is already on the
            // snapped page, so simply drop the visuals back to the drag mapping.
            if (dragged) swipeController.cancelSettle()
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.distinctUntilChanged().collect {
            PhoneHomeShow.noteDesktopPage(it)
            onPageChanged(it)
        }
    }
    LaunchedEffect(totalPages) {
        if (pagerState.currentPage >= totalPages) {
            swipeController.cancelSettle()
            pagerState.scrollToPage((totalPages - 1).coerceAtLeast(0))
        }
    }
    // PHONE-SEAM: the 负一屏 <-> 时钟页 boundary swipe (option B, 2026-12-27). While the finger
    // drags, the destination page is hidden while the origin follows the finger and fades; the release
    // snaps the pager to the decided page and [PhoneBoundarySwipeController] plays the exit ->
    // pop-in animation on its own clock. The pager state is read in the graphicsLayer lambda
    // (draw phase), so no style recomposes; app pages and programmatic scrolls stay identity.
    fun pageStyleModifier(pageIndex: Int): Modifier = Modifier.graphicsLayer {
        val pos = pagerState.currentPage + pagerState.currentPageOffsetFraction
        val style = swipeController.pageStyle(pageIndex, pos)
        alpha = style.alpha
        scaleX = style.scale
        scaleY = style.scale
        translationX = (style.translation - (pageIndex - pos)) * size.width
    }

    val openFolderTile = remember(model.dock, model.homeSlots, model.pageCells, openFolderId) {
        openFolderId?.let { id ->
            (model.dock + model.homeSlots.values + model.pageCells.values)
                .firstOrNull { it.folderId == id }
        }
    }
    LaunchedEffect(openFolderId, openFolderTile) {
        if (openFolderId != null && openFolderTile == null) onOpenFolder(null)
    }

    var drag by remember { mutableStateOf<DragInfo?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    var dragGrab by remember { mutableStateOf(Offset.Zero) }
    var dragLive by remember { mutableStateOf(false) }
    // True while the dropped icon glides from the finger to its landing slot (the store has
    // already taken the new order): drop previews and the frame samplers are off during it.
    var settling by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val defaultPagerFling = PagerDefaults.flingBehavior(state = pagerState)
    val boundaryFling = remember(
        pagerState,
        defaultPagerFling,
        swipeController,
        scope,
        density,
        reducedMotion,
    ) {
        PhoneBoundaryFlingBehavior(
            state = pagerState,
            delegate = defaultPagerFling,
            controller = swipeController,
            scope = scope,
            density = density.density,
            reducedMotion = reducedMotion,
        )
    }
    // True once the held icon actually travels; the long-press blur ends at that moment so the
    // drop targets and folder targets the finger is aiming for stay sharp.
    var dragMoved by remember { mutableStateOf(false) }
    var holdPopup by remember { mutableStateOf<HoldPopup?>(null) }
    var folderCardBounds by remember { mutableStateOf(Rect.Zero) }
    var folderLeft by remember { mutableStateOf(false) }
    var dropEvidence by remember { mutableStateOf<PagedDropEvidence?>(null) }
    var dropAim by remember { mutableStateOf<ConfirmedAim?>(null) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    val spareFocus = remember { FocusRequester() }
    // A held icon blurs the desktop behind it while it is only held, and restores the sharp
    // desktop as soon as the finger starts dragging (so drop targets and merge aim stay clear).
    val longPressActive = drag != null && !dragMoved
    val latestOnLongPressActive by rememberUpdatedState(onLongPressActive)
    LaunchedEffect(longPressActive) { latestOnLongPressActive(longPressActive) }
    DisposableEffect(Unit) { onDispose { latestOnLongPressActive(false) } }

    // Plan B (phone long-press blur): one opaque, downscaled snapshot of the whole window,
    // box-blurred on a worker thread, drawn over the desktop so the wallpaper and every icon
    // blur together. Visibility is driven by the exact same [longPressActive] state that used
    // to drive Modifier.blur, with no exit animation: the instant the finger travels, moveDrag
    // clears the snapshot and recomposition removes it in that frame. Until the snapshot is
    // ready (a frame or two) or when capture is unavailable (API < 26), the existing layer
    // blur below stays as the display path, so the visual change is continuous.
    var blurSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    // Single in-flight capture; started in beginDrag BEFORE the drag state is written so
    // PixelCopy copies the pre-press frame (no lifted-tile / hold-card ghost in the blur).
    var blurCaptureJob by remember { mutableStateOf<Job?>(null) }
    val blurSnapshotShown = longPressActive && blurSnapshot != null
    val latestOnBlurSnapshotShown by rememberUpdatedState(onBlurSnapshotShown)
    LaunchedEffect(blurSnapshotShown) { latestOnBlurSnapshotShown(blurSnapshotShown) }
    DisposableEffect(Unit) {
        onDispose {
            blurCaptureJob?.cancel()
            latestOnBlurSnapshotShown(false)
        }
    }
    val rootView = LocalView.current
    val latestBlurBase by rememberUpdatedState(blurBackdropBase)
    fun startBlurCapture() {
        blurCaptureJob?.cancel()
        val base = latestBlurBase
        val radiusPx = with(density) { PhoneLongPressBlurRadius.toPx() }
        blurCaptureJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val shot = PhoneBlurBackdrop.capture(context, rootView, base, radiusPx)
            if (shot != null) {
                // The gesture may have ended or started travelling while the copy/blur ran. Never
                // adopt a late snapshot then: it must not bring the blur back after movement.
                if (drag != null && !dragMoved) {
                    blurSnapshot = shot
                    blurLog("blurSnapshot ready")
                } else {
                    blurLog("blurSnapshot dropped (gesture moved)")
                }
            } else {
                blurLog("blurSnapshot unavailable; layer blur stays")
            }
        }
    }
    // Layer blur is only the pre-snapshot / unsupported-API path; once the snapshot is ready it
    // replaces the RenderEffect so the desktop is not blurred twice.
    val useLayerBlur = longPressActive && blurSnapshot == null

    val dockTile: Dp = padDockSpec?.tile ?: spec.tile
    val tilePx = with(density) { spec.tile.toPx() }
    val fullPageToast = stringResource(R.string.phone_page_full)

    // A layout change (rotation / window resize) moves every tile at once: snap those moves
    // instead of sliding the whole desktop to the new geometry.
    val geometryKey = listOf(windowWidthPx, spec, homeGrid, padDockSpec)
    var lastGeometry by remember { mutableStateOf(geometryKey) }
    val geometryStable = geometryKey == lastGeometry
    LaunchedEffect(geometryKey) {
        if (lastGeometry != geometryKey) lastGeometry = geometryKey
    }

    fun dockSlotTopLeft(index: Int, count: Int): Pair<Dp, Dp> =
        if (padDockSpec != null) padDockSpec.slotTopLeft(index, count.coerceAtLeast(1))
        else Pair(spec.x0 + spec.pitchX * index, spec.dockTop)

    fun px(x: Dp, y: Dp): Offset = with(density) { Offset(x.toPx(), y.toPx()) }

    /** The tile's actual top-left in root coordinates (its animated slot), falling back to [x],[y]. */
    fun startPosOf(bounds: Rect?, x: Dp, y: Dp): Offset =
        if (bounds != null && bounds.width > 0f && bounds.height > 0f) {
            Offset(bounds.left - rootOrigin.x, bounds.top - rootOrigin.y)
        } else {
            px(x, y)
        }

    fun homeSlotPos(slot: Int): Offset? {
        val grid = homeGrid ?: return null
        val (x, y) = grid.slotTopLeft(slot) ?: return null
        return px(x, y)
    }

    fun pageLocalPos(local: Int): Offset {
        val (x, y) = spec.slotTopLeft(local)
        return px(x, y)
    }

    fun fingerInDockBand(finger: Offset): Boolean {
        val yDp = with(density) { finger.y.toDp() }
        if (padDockSpec != null) return padDockSpec.isOnBand(yDp)
        return phoneDockBandHit(yDp, spec.dockTop, spec.tile)
    }

    fun nearestPageSlot(finger: Offset): Int? {
        val (x, y) = with(density) { finger.x.toDp().value to finger.y.toDp().value }
        return nearestPageLocal(spec, x, y)
    }

    fun mergeOverlap(targetPos: Offset): Float =
        PhoneLayout.iconOverlapFraction(
            dragPos, targetPos, tilePx, tilePx, PhoneLayout.dragLiftScale,
        )

    fun mergeEligible(d: DragInfo, occupant: PhoneTile): Boolean =
        !d.tile.isFolder && !occupant.fixed && occupant.key != d.key &&
            !(d.zone == DragZone.FOLDER && occupant.key == d.folderKey)

    /**
     * The grid slot under [finger] on [page], or null over the dock / clock cutout / no slot.
     * The overlap is measured between the drawn dragged icon and that slot's fixed top-left
     * (before any preview shift), so it never oscillates with the preview itself.
     */
    fun slotTargetAt(d: DragInfo, finger: Offset, page: Int, leftCard: Boolean): SlotTarget? {
        if (fingerInDockBand(finger)) return null
        if (d.zone == DragZone.FOLDER && !leftCard && folderCardBounds != Rect.Zero &&
            folderCardBounds.contains(finger)
        ) return null
        if (page == HOME_PAGE) {
            val grid = homeGrid ?: return null
            val slot = grid.nearestSlot(
                with(density) { finger.x.toDp() }.value,
                with(density) { finger.y.toDp() }.value,
            ) ?: return null
            val occupant = model.homeSlots[slot]?.takeIf { it.key != d.key }
            val pos = homeSlotPos(slot) ?: return null
            return SlotTarget(
                page = HOME_PAGE,
                cell = slot,
                localSlot = slot,
                key = occupant?.key,
                occupant = occupant,
                pos = pos,
                overlap = mergeOverlap(pos),
            )
        }
        val pageIndex = page - FIRST_APP_PAGE
        if (pageIndex < 0 || pageIndex >= model.appPageCount + extraPages) return null
        val local = nearestPageSlot(finger) ?: return null
        val cell = phoneGridCell(homeCount, pageSize, pageIndex, local)
        val occupant = model.pageCells[cell]?.takeIf { it.key != d.key }
        val pos = pageLocalPos(local)
        return SlotTarget(
            page = page,
            cell = cell,
            localSlot = local,
            key = occupant?.key,
            occupant = occupant,
            pos = pos,
            overlap = mergeOverlap(pos),
        )
    }

    /**
     * The insertion plan for the current page, computed from the page's real legal slots. The
     * home page uses [PhoneHomeGrid.neighbors] (the clock/face cutout simply has no slots);
     * app pages use their regular row/column neighbours. The same plan drives the drag preview
     * and is passed verbatim to the store on drop.
     */
    fun pageInsertPlan(d: DragInfo, page: Int, targetCell: Int): GridInsertPlan? {
        if (page == HOME_PAGE) {
            val grid = homeGrid ?: return null
            val legal = (0 until grid.count).toHashSet()
            val occupied = model.homeSlots.entries
                .filter { (slot, tile) -> slot in legal && tile.key != d.key }
                .mapTo(HashSet()) { it.key }
            return planGridInsert(targetCell, occupied, legal) { grid.neighbors(it) }
        }
        val pageIndex = page - FIRST_APP_PAGE
        if (pageIndex < 0 || pageIndex >= model.appPageCount + extraPages) return null
        val pageStart = homeCount + pageIndex * pageSize
        val legal = (pageStart until pageStart + pageSize).toHashSet()
        val occupied = model.pageCells.entries
            .filter { (cell, tile) -> cell in pageStart until pageStart + pageSize && tile.key != d.key }
            .mapTo(HashSet()) { it.key }
        val columns = spec.columns
        val rows = if (columns > 0) pageSize / columns else 0
        return planGridInsert(targetCell, occupied, legal) { cell ->
            pageSlotNeighbors(cell - pageStart, columns, rows).map { pageStart + it }
        }
    }

    fun resolveDrop(d: DragInfo, finger: Offset, page: Int, leftCard: Boolean): DragResolution {
        if (fingerInDockBand(finger)) {
            val fixedCount = model.dock.count { it.fixed }
            val dockCapacity = if (padDockSpec != null) padDockSpec.maxSlots else spec.columns
            val appSlots = (dockCapacity - fixedCount).coerceAtLeast(0)
            val appsInDock = model.dock.count { !it.fixed }
            // Insertion gap: the number of remaining app icons whose centre is left of the finger.
            // It is computed before the row shifts so the ghost gap follows the finger naturally.
            fun appInsertIndex(): Int {
                val half = with(density) { dockTile.toPx() / 2f }
                var after = 0
                for (i in model.dock.indices) {
                    val t = model.dock[i]
                    if (t.fixed) continue
                    if (d.zone == DragZone.DOCK && t.key == d.key) continue
                    val (xd, _) = dockSlotTopLeft(i, model.dock.size)
                    val centreX = with(density) { xd.toPx() } + half
                    if (finger.x > centreX) after++
                }
                return after
            }
            if (d.zone == DragZone.DOCK) {
                // Reordering inside the dock always opens a gap of the same total size.
                val at = appInsertIndex()
                return DragResolution(
                    TargetKind.DOCK,
                    dockIndex = fixedCount + at,
                    dockInsert = at,
                    localSlot = fixedCount + at,
                )
            }
            if (appsInDock < appSlots) {
                // Room in the dock: insert between the icons the finger sits between, at any
                // horizontal position in the dock band (the edges included), without swapping.
                val at = appInsertIndex()
                return DragResolution(
                    TargetKind.DOCK,
                    dockIndex = fixedCount + at,
                    dockInsert = at,
                    localSlot = fixedCount + at,
                )
            }
            // Dock is full: keep replacing the nearest dock icon (its tile goes back to the grid).
            var bestIdx = -1
            var bestDist = Float.MAX_VALUE
            for (i in model.dock.indices) {
                val t = model.dock[i]
                if (t.fixed || t.key == d.key) continue
                val (xd, yd) = dockSlotTopLeft(i, model.dock.size)
                val centre = px(xd, yd) + with(density) { Offset(dockTile.toPx() / 2f, dockTile.toPx() / 2f) }
                val dd = (centre.x - finger.x) * (centre.x - finger.x) +
                    (centre.y - finger.y) * (centre.y - finger.y)
                if (dd < bestDist) {
                    bestDist = dd
                    bestIdx = i
                }
            }
            val limit = with(density) { (dockTile + 40.dp).toPx() }
            val target = if (bestIdx >= 0 && bestDist <= limit * limit) model.dock[bestIdx] else null
            if (target != null) {
                return DragResolution(TargetKind.DOCK, dockIndex = bestIdx, dockKey = target.key, localSlot = bestIdx)
            }
            return DragResolution.None
        }
        if (d.zone == DragZone.FOLDER && !leftCard && folderCardBounds != Rect.Zero &&
            folderCardBounds.contains(finger)
        ) {
            // Still over the folder card: no desktop drop yet.
            return DragResolution.None
        }
        val hit = slotTargetAt(d, finger, page, leftCard) ?: return DragResolution.None
        val occupant = hit.occupant
        if (occupant != null) {
            if (d.zone == DragZone.FOLDER && occupant.key == d.folderKey) {
                return DragResolution.None
            }
            val aim = dropAim
            val matchesTarget = aim != null && aim.page == hit.page && aim.cell == hit.cell &&
                aim.key == occupant.key
            if (matchesTarget && aim != null && aim.mode == ConfirmedMode.GAP) {
                return if (hit.page == HOME_PAGE) {
                    DragResolution(
                        TargetKind.HOME_SLOT,
                        cell = hit.cell,
                        localSlot = hit.localSlot,
                        occupantKey = occupant.key,
                        moves = aim.moves,
                    )
                } else {
                    DragResolution(
                        TargetKind.PAGE_CELL,
                        cell = hit.cell,
                        localSlot = hit.localSlot,
                        occupantKey = occupant.key,
                        moves = aim.moves,
                    )
                }
            }
            if (matchesTarget && aim != null && aim.mode == ConfirmedMode.MERGE &&
                mergeEligible(d, occupant) &&
                hit.overlap >= PhoneLayout.pagedMergeReleaseFraction
            ) {
                return DragResolution(
                    TargetKind.MERGE,
                    mergeKey = occupant.key,
                    localSlot = hit.localSlot,
                    occupantKey = occupant.key,
                )
            }
            if (hit.page == HOME_PAGE) {
                val grid = homeGrid ?: return DragResolution.None
                val occupied = model.homeSlots.count { it.value.key != d.key }
                val full = grid.count > 0 && occupied >= grid.count
                if (full && d.zone != DragZone.HOME) {
                    return DragResolution(TargetKind.FULL_PAGE, localSlot = hit.localSlot, occupantKey = occupant.key)
                }
            } else {
                val pageIndex = hit.page - FIRST_APP_PAGE
                val pageStart = homeCount + pageIndex * pageSize
                val occupiedOnPage = model.pageCells.count { entry ->
                    entry.key >= pageStart && entry.key < pageStart + pageSize && entry.value.key != d.key
                }
                val full = occupiedOnPage >= pageSize
                val samePage = d.zone == DragZone.PAGE && d.fromPage == hit.page
                if (full && !samePage) {
                    return DragResolution(TargetKind.FULL_PAGE, localSlot = hit.localSlot, occupantKey = occupant.key)
                }
            }
            // Not confirmed yet (still inside the 300ms hover): release means nothing moves.
            return DragResolution.None
        }
        // Empty target cells need no giving-way confirmation: show the target placeholder at once.
        return if (hit.page == HOME_PAGE) {
            DragResolution(TargetKind.HOME_SLOT, cell = hit.cell, localSlot = hit.localSlot)
        } else {
            DragResolution(TargetKind.PAGE_CELL, cell = hit.cell, localSlot = hit.localSlot)
        }
    }

    /**
     * Samples the current gesture once (called on every frame while dragging and once more on
     * release). All decisions come from [stepPagedDrop]'s monotonic timestamps and the drawn
     * overlap; no asynchronous timer can race or leave a stale preview behind.
     */
    fun evaluateDrop(nowMs: Long) {
        val d = drag
        if (d == null || !dragLive) {
            if (dropEvidence != null) dropEvidence = null
            if (dropAim != null) dropAim = null
            return
        }
        val finger = dragPos + dragGrab
        val page = pagerState.currentPage
        val leftCard = d.zone == DragZone.FOLDER &&
            (folderLeft || (folderCardBounds != Rect.Zero && !folderCardBounds.contains(finger)))
        val hit = slotTargetAt(d, finger, page, leftCard)
        val occupant = hit?.occupant?.takeIf {
            !(d.zone == DragZone.FOLDER && it.key == d.folderKey)
        }
        val sample = if (hit != null && occupant != null) {
            val canInsert = if (hit.page == HOME_PAGE) {
                val grid = homeGrid
                if (grid == null) false else {
                    val occupied = model.homeSlots.count { it.value.key != d.key }
                    !(grid.count > 0 && occupied >= grid.count)
                }
            } else {
                val pageIndex = hit.page - FIRST_APP_PAGE
                if (pageIndex < 0 || pageIndex >= model.appPageCount + extraPages) {
                    false
                } else {
                    val pageStart = homeCount + pageIndex * pageSize
                    val occupied = model.pageCells.count { entry ->
                        entry.key >= pageStart && entry.key < pageStart + pageSize &&
                            entry.value.key != d.key
                    }
                    occupied < pageSize
                }
            }
            PagedDropSample(
                page = hit.page,
                cell = hit.cell,
                localSlot = hit.localSlot,
                key = occupant.key,
                overlap = hit.overlap,
                mergeEligible = mergeEligible(d, occupant),
                canInsert = canInsert,
            )
        } else null
        val decision = stepPagedDrop(dropEvidence, sample, nowMs)
        if (decision.evidence != dropEvidence) dropEvidence = decision.evidence
        val mode = decision.mode
        val keyNow = hit?.key
        if (mode == null || hit == null || keyNow == null) {
            if (dropAim != null) dropAim = null
            return
        }
        val previous = dropAim
        val sameTarget = previous != null && previous.page == hit.page &&
            previous.cell == hit.cell && previous.key == keyNow
        when (mode) {
            PagedDropMode.MERGE -> {
                if (!sameTarget || previous?.mode != ConfirmedMode.MERGE) {
                    dropAim = ConfirmedAim(
                        mode = ConfirmedMode.MERGE,
                        page = hit.page,
                        cell = hit.cell,
                        localSlot = hit.localSlot,
                        key = keyNow,
                    )
                    blurLog("mergeArm key=$keyNow cell=${hit.cell}")
                }
            }
            PagedDropMode.GAP -> {
                if (!sameTarget || previous?.mode != ConfirmedMode.GAP) {
                    val plan = pageInsertPlan(d, hit.page, hit.cell)
                    if (plan == null) {
                        dropEvidence = null
                        dropAim = null
                    } else {
                        dropAim = ConfirmedAim(
                            mode = ConfirmedMode.GAP,
                            page = hit.page,
                            cell = hit.cell,
                            localSlot = hit.localSlot,
                            key = keyNow,
                            moves = plan.moves,
                        )
                        blurLog("gapOpen key=$keyNow cell=${hit.cell} moves=${plan.moves.size}")
                    }
                }
            }
        }
    }

    fun pendingPopupAllowed(tile: PhoneTile): Boolean =
        holdMenu != null && !tile.isFolder && tile.manageable && (tile.app.shortcut == null || tile.removable)

    fun beginDrag(
        tile: PhoneTile,
        zone: DragZone,
        page: Int,
        startPos: Offset,
        grab: Offset,
        bounds: Rect?,
        folderKey: String? = null,
    ) {
        if (!interactive || drag != null) return
        if (tile.fixed || drag != null) return
        swipeController.cancelSettle()
        extraPages = 0
        dragMoved = false
        // A fresh hold starts sharp until its own snapshot arrives; never reuse the last one.
        blurSnapshot = null
        // Issue the window copy before any drag state changes so it captures the sharp pre-press
        // frame (without the lifted tile or hold card); its result is adopted only if still held.
        startBlurCapture()
        dropEvidence = null
        dropAim = null
        val popup = pendingPopupAllowed(tile)
        blurLog("beginDrag key=${tile.key} zone=$zone page=$page popup=$popup folder=$folderKey")
        drag = DragInfo(tile = tile, key = tile.key, zone = zone, fromPage = page, folderKey = folderKey)
        dragPos = startPos
        dragGrab = grab
        folderLeft = false
        if (pendingPopupAllowed(tile)) {
            dragLive = false
            val anchor = bounds?.let {
                Rect(it.left - rootOrigin.x, it.top - rootOrigin.y, it.right - rootOrigin.x, it.bottom - rootOrigin.y)
            } ?: Rect(startPos.x, startPos.y, startPos.x + tilePx, startPos.y + tilePx)
            holdPopup = HoldPopup(tile, anchor)
        } else {
            dragLive = true
            holdPopup = null
            onDragKey(tile.key)
        }
    }

    fun clearDrag(keepPopup: Boolean) {
        val wasLive = dragLive
        blurLog("clearDrag key=${drag?.key} wasLive=$wasLive keepPopup=$keepPopup moved=$dragMoved")
        drag = null
        dragLive = false
        dragMoved = false
        // Blur snapshot is per-hold; drop it with the gesture (no fade-out) and stop any capture.
        blurSnapshot = null
        blurCaptureJob?.cancel()
        // Restore the host's live chrome in the same event (not one frame later via LaunchedEffect).
        latestOnLongPressActive(false)
        latestOnBlurSnapshotShown(false)
        settling = false
        folderLeft = false
        dropEvidence = null
        dropAim = null
        extraPages = 0
        if (!keepPopup) holdPopup = null
        if (wasLive) onDragKey(null)
    }

    /**
     * PHONE-SEAM: a tile's drag detector calls AppTile.onDragCancel not only for the tile being
     * dragged but for ANY tile whose pointer-input coroutine Compose cancels — e.g. the previously
     * focused page loses its focus pin when the new long press moves focus to the dragged tile,
     * or a page leaves the pager's beyond-viewport window during an edge-flip drag. Clearing the
     * active drag from such an unrelated cancel made the lifted icon vanish while the finger was
     * still down (and the release then had no drag left to resolve, so the full-page toast never
     * showed). Only the tile that owns the active drag may cancel it, matching the key check in
     * HomeScreen.cancelPhoneDrag(key) and PhoneLockDesktop's dragKey comparison.
     */
    fun cancelTileDrag(key: String) {
        if (drag?.key != key) return
        clearDrag(false)
    }

    fun moveDrag(delta: Offset) {
        val d = drag ?: return
        if (!dragMoved) {
            blurLog("moveStart key=${d.key} zone=${d.zone}")
            // Hard requirement of the snapshot blur: once the gesture travels, the blur must be
            // gone (no residual frame, no exit animation). Clearing the snapshot together with
            // dragMoved removes it in this same recomposition, and longPressActive flips false
            // while the capture coroutine (if still running) is cancelled and frees its bitmap.
            blurSnapshot = null
            blurCaptureJob?.cancel()
            // Tell the host synchronously so its live chrome (status pill / lock identity) is
            // restored in the very same recomposition that removes the snapshot — no frame lag.
            latestOnLongPressActive(false)
            latestOnBlurSnapshotShown(false)
        }
        dragMoved = true
        if (!dragLive) {
            dragLive = true
            if (holdPopup != null) holdPopup = null
            onDragKey(d.key)
        }
        dragPos += delta
        if (d.zone == DragZone.FOLDER && !folderLeft && folderCardBounds != Rect.Zero &&
            !folderCardBounds.contains(dragPos + dragGrab)
        ) {
            folderLeft = true
        }
    }

    fun dispatch(d: DragInfo, res: DragResolution) {
        when (res.kind) {
            TargetKind.NONE -> {}
            TargetKind.FULL_PAGE -> Toast.makeText(context, fullPageToast, Toast.LENGTH_SHORT).show()
            TargetKind.DOCK -> {
                if (res.dockInsert >= 0) {
                    when (d.zone) {
                        DragZone.DOCK -> onOp(PhoneDesktopOp.ReorderDockAt(d.key, res.dockInsert))
                        DragZone.FOLDER -> onOp(PhoneDesktopOp.FolderOutToDockAt(d.key, res.dockInsert))
                        else -> onOp(PhoneDesktopOp.ToDockAt(d.key, res.dockInsert))
                    }
                } else {
                    val target = res.dockKey
                    when (d.zone) {
                        DragZone.DOCK -> if (target != null) onOp(PhoneDesktopOp.ReorderDock(d.key, target))
                        DragZone.FOLDER -> onOp(PhoneDesktopOp.FolderOutToDock(d.key, target))
                        else -> onOp(PhoneDesktopOp.ToDock(d.key, target))
                    }
                }
            }
            TargetKind.HOME_SLOT, TargetKind.PAGE_CELL -> {
                when (d.zone) {
                    DragZone.FOLDER -> onOp(PhoneDesktopOp.FolderOutToCell(d.key, res.cell, res.moves))
                    else -> onOp(PhoneDesktopOp.ToCell(d.key, res.cell, res.moves))
                }
            }
            TargetKind.MERGE -> {
                val target = res.mergeKey ?: return
                when (d.zone) {
                    DragZone.FOLDER -> onOp(PhoneDesktopOp.FolderOutMerge(d.key, target))
                    else -> onOp(PhoneDesktopOp.Merge(d.key, target))
                }
            }
        }
    }

    /**
     * The top-left of the dropped tile's landing slot in root coordinates for [res], or null when
     * the drop lands on no tile (cancelled / full page).
     */
    fun dropLanding(res: DragResolution, d: DragInfo, page: Int): Offset? = when (res.kind) {
        TargetKind.HOME_SLOT -> if (res.cell >= 0) homeSlotPos(res.cell) else null
        TargetKind.PAGE_CELL -> if (res.localSlot >= 0) pageLocalPos(res.localSlot) else null
        TargetKind.MERGE -> if (res.localSlot >= 0) {
            if (page == HOME_PAGE) homeSlotPos(res.localSlot) else pageLocalPos(res.localSlot)
        } else null
        TargetKind.DOCK -> {
            val fixedCount = model.dock.count { it.fixed }
            val slot = when {
                res.dockInsert >= 0 -> fixedCount + res.dockInsert
                res.dockIndex >= 0 -> res.dockIndex
                else -> -1
            }
            if (slot < 0) {
                null
            } else {
                // Inserting an app from the grid / folder grows the dock row by one; a dock
                // reorder or a full-dock replacement keeps its count.
                val count = if (d.zone != DragZone.DOCK && res.dockInsert >= 0) {
                    model.dock.size + 1
                } else {
                    model.dock.size
                }
                val (x, y) = dockSlotTopLeft(slot, count.coerceAtLeast(1))
                px(x, y)
            }
        }
        else -> null
    }

    fun endDrag() {
        val d = drag ?: return
        if (!dragLive) {
            // The long-press card stays up; the release that follows a hold without travel ends
            // only the gesture state.
            clearDrag(keepPopup = true)
            return
        }
        evaluateDrop(dragNowMs())
        val finger = dragPos + dragGrab
        val page = pagerState.currentPage
        val leftCard = d.zone == DragZone.FOLDER &&
            (folderLeft || (folderCardBounds != Rect.Zero && !folderCardBounds.contains(finger)))
        val res = resolveDrop(d, finger, page, leftCard)
        blurLog(
            "endDrag key=${d.key} page=$page finger=$finger kind=${res.kind} cell=${res.cell} " +
                "local=${res.localSlot} dock=${res.dockKey}/${res.dockIndex}/${res.dockInsert} " +
                "merge=${res.mergeKey} moves=${res.moves.size} aim=${dropAim?.mode}/${dropAim?.key}",
        )
        val leftFolder = d.zone == DragZone.FOLDER &&
            res.kind != TargetKind.NONE && res.kind != TargetKind.FULL_PAGE
        val landing = dropLanding(res, d, page)
        if (landing == null) {
            dispatch(d, res)
            clearDrag(keepPopup = false)
            // Once an app is carried out of a folder the folder card closes; only a cancelled drag
            // (dropped back on the card / nowhere valid) leaves it open for the next pick.
            if (leftFolder) onOpenFolder(null)
            return
        }
        // The store takes the new order at once (the tiles that were making way slide into their
        // slots) while the carried icon glides from the finger to its landing slot, then the drag
        // clears — the same settle the non-paged phone Home uses, so a dropped icon never snaps
        // from its old slot.
        dispatch(d, res)
        if (leftFolder) onOpenFolder(null)
        settling = true
        dropEvidence = null
        dropAim = null
        val start = dragPos
        if (start == landing) {
            dragPos = landing
            clearDrag(keepPopup = false)
            return
        }
        scope.launch {
            try {
                val delta = landing - start
                animate(
                    0f,
                    1f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                ) { f, _ ->
                    if (drag === d) {
                        dragPos = Offset(start.x + delta.x * f, start.y + delta.y * f)
                    }
                }
            } finally {
                if (drag === d) {
                    dragPos = landing
                    clearDrag(keepPopup = false)
                }
            }
        }
    }

    // The phone's bottom navigation Home key brings the shell forward with a Home intent; the
    // activity bumps [PolicyProduct.homeRequests] with where Home should land. Close any
    // long-press card, then go to the clock page, back to the page an app was launched from, or
    // leave the pager where it is (returns from apps with no recorded launch page).
    val homeRequest by PolicyProduct.homeRequests.collectAsState()
    var handledHomeRequest by remember { mutableStateOf(homeRequest) }
    LaunchedEffect(homeRequest) {
        if (homeRequest == handledHomeRequest) return@LaunchedEffect
        blurLog("homeRequest=$homeRequest page=${pagerState.currentPage} drag=${drag?.key} popup=${holdPopup != null}")
        handledHomeRequest = homeRequest
        if (drag != null) clearDrag(false)
        holdPopup = null
        val pagesNow = pagerState.pageCount
        val target = when (val goal = PolicyProduct.homeGoal.value) {
            HomeGoal.Clock -> HOME_PAGE
            HomeGoal.Keep -> pagerState.currentPage
            is HomeGoal.Page -> if (goal.page in 0 until pagesNow) {
                goal.page
            } else {
                blurLog("homeRequest page=${goal.page} out of range (pages=$pagesNow); using the clock page")
                HOME_PAGE
            }
        }
        if (target != pagerState.currentPage) {
            swipeController.cancelSettle()
            pagerState.animateScrollToPage(
                target,
                animationSpec = androidx.compose.animation.core.tween(FLIP_ANIM_MS),
            )
        }
    }

    // Continuous cross-page drag: holding near the left / right edge flips page after page (never
    // into the negative page). At the right edge of the last page a fresh blank page is added and
    // entered, up to PhoneLayout.MaxPhonePages desktop pages in total; leaving the edge stops.
    // The dragged tile stays at the finger's screen position across the turn (only the page
    // underneath changes), and every turn demands a fresh half-second dwell.
    LaunchedEffect(drag?.key, dragLive, settling) {
        if (drag == null || !dragLive || settling) return@LaunchedEffect
        val edgePx = with(density) { 48.dp.toPx() }
        val widthPx = with(density) { windowWidth.toPx() }
        val maxTotalPages = 1 + PhoneLayout.MaxPhonePages
        var dir = 0
        var readyAt = 0L
        // One new page per arrival at the right edge: holding still on the fresh last page must
        // not create a second blank page; leave the edge and come back to create the next one.
        var createdOnEdge = false
        while (true) {
            val frame = withFrameNanos { it }
            val d = drag
            if (d == null || !dragLive || settling) break
            val finger = dragPos + dragGrab
            val page = pagerState.currentPage
            val pages = FIRST_APP_PAGE + model.appPageCount + extraPages
            val inRightEdge = finger.x >= widthPx - edgePx && !fingerInDockBand(finger)
            if (!inRightEdge) createdOnEdge = false
            val canCreate = page >= pages - 1 && pages < maxTotalPages && !createdOnEdge
            val flipDir = when {
                fingerInDockBand(finger) -> 0
                finger.x <= edgePx && page > HOME_PAGE -> -1
                inRightEdge && (page < pages - 1 || canCreate) -> 1
                else -> 0
            }
            if (flipDir == 0) {
                dir = 0
                readyAt = 0L
                continue
            }
            if (flipDir != dir) {
                dir = flipDir
                blurLog("edgeDwell dir=$flipDir page=$page finger=$finger")
                readyAt = frame + FLIP_FIRST_DELAY_NS
                continue
            }
            if (frame >= readyAt && !pagerState.isScrollInProgress) {
                val current = pagerState.currentPage
                val pagesNow = FIRST_APP_PAGE + model.appPageCount + extraPages
                if (flipDir > 0 && current >= pagesNow - 1) {
                    if (pagesNow < maxTotalPages && !createdOnEdge) {
                        createdOnEdge = true
                        extraPages += 1
                        // Let the pager pick up the added page before scrolling into it.
                        var waited = 0
                        while (pagerState.pageCount <= current && waited < 12) {
                            withFrameNanos { it }
                            waited++
                        }
                        if (pagerState.pageCount > current + 1) {
                            blurLog("edgeFlip newPage from=$current to=${current + 1} pages=$pagesNow")
                            pagerState.animateScrollToPage(
                                current + 1,
                                animationSpec = androidx.compose.animation.core.tween(FLIP_ANIM_MS),
                            )
                            readyAt = withFrameNanos { it } + FLIP_REPEAT_DELAY_NS
                        } else {
                            readyAt = frame + FLIP_FIRST_DELAY_NS
                        }
                    } else {
                        readyAt = frame + FLIP_FIRST_DELAY_NS
                    }
                } else {
                    val next = (current + flipDir).coerceIn(HOME_PAGE, (pagesNow - 1).coerceAtLeast(0))
                    if (next != current) {
                        blurLog("edgeFlip from=$current to=$next dir=$flipDir")
                        pagerState.animateScrollToPage(
                            next,
                            animationSpec = androidx.compose.animation.core.tween(FLIP_ANIM_MS),
                        )
                        readyAt = withFrameNanos { it } + FLIP_REPEAT_DELAY_NS
                    } else {
                        readyAt = frame + FLIP_FIRST_DELAY_NS
                    }
                }
            }
        }
    }

    // Frame sampler for the time-window drop preview: one loop re-evaluates the pure
    // [stepPagedDrop] model while dragging; there are no independent timer jobs to race or
    // leave a stale state, and endDrag samples once more synchronously before resolving.
    LaunchedEffect(drag?.key, dragLive, settling) {
        val active = drag
        if (active == null || !dragLive || settling) {
            dropEvidence = null
            dropAim = null
            return@LaunchedEffect
        }
        try {
            while (true) {
                withFrameNanos { }
                val d = drag
                if (d == null || !dragLive || settling) break
                evaluateDrop(dragNowMs())
            }
        } finally {
            dropEvidence = null
            dropAim = null
        }
    }

    val finger = if (dragLive) dragPos + dragGrab else null
    val currentPage = pagerState.currentPage
    val folderCardLeftNow = drag?.zone == DragZone.FOLDER && dragLive &&
        (folderLeft || (folderCardBounds != Rect.Zero && finger != null && !folderCardBounds.contains(finger)))
    val resolution = if (drag != null && dragLive && !settling && finger != null) {
        resolveDrop(drag!!, finger, currentPage, folderCardLeftNow)
    } else DragResolution.None
    val mergeKey = if (resolution.kind == TargetKind.MERGE) resolution.mergeKey else null
    val desktopEnabled = interactive && openFolderTile == null
    val blurDiag = "state longPress=$longPressActive drag=${drag?.key} live=$dragLive moved=$dragMoved " +
        "popup=${holdPopup?.tile?.key} page=$currentPage folder=$openFolderId interactive=$interactive " +
        "holdMenu=${holdMenu != null} dockTiles=${model.dock.size} aim=${dropAim?.mode}/${dropAim?.key}"
    LaunchedEffect(blurDiag) { blurLog(blurDiag) }

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { rootOrigin = it.positionInWindow() },
    ) {
        // PHONE-SEAM: 负一屏's dark glass veil, under the pager so it dims only the wallpaper (and
        // a moving film beneath it): the dock, page indicator, host status pill and search box
        // all draw above it. Its progress follows the same boundary coordinate as the page styles
        // (drag progress, release animation, raw pager position while idle).
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val pos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                    val veil = swipeController.veilAlpha(pos)
                    if (veil > 0.001f) {
                        drawRect(NegativeVeilColor, alpha = veil * NegativeVeilMaxAlpha)
                    }
                },
        )
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            flingBehavior = boundaryFling,
            userScrollEnabled = interactive && pagerEnabled && drag == null && openFolderTile == null,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (useLayerBlur) {
                        Modifier.blur(PhoneLongPressBlurRadius, BlurredEdgeTreatment.Unbounded)
                    } else {
                        Modifier
                    },
                ),
        ) { page ->
            when (page) {
                NEGATIVE_PAGE -> {
                    Box(Modifier.fillMaxSize().then(pageStyleModifier(NEGATIVE_PAGE))) { negativePage() }
                }
                HOME_PAGE -> {
                    Box(Modifier.fillMaxSize().then(pageStyleModifier(HOME_PAGE))) {
                        homeLayer()
                        val grid = homeGrid
                        if (grid != null) {
                            val dragKey = drag?.takeIf { dragLive }?.key
                            val onDragPage = drag != null && dragLive && !settling && page == currentPage
                            val moves = if (onDragPage && resolution.kind == TargetKind.HOME_SLOT) {
                                resolution.moves
                            } else emptyMap()
                            if (onDragPage) {
                                val targetSlot = if (resolution.kind == TargetKind.HOME_SLOT) resolution.cell else null
                                val placeholders = homeSlotPlaceholders(
                                    grid = grid,
                                    occupiedSlots = model.homeSlots.mapValues { it.value.key },
                                    draggingKey = dragKey,
                                    moves = moves,
                                    targetSlot = targetSlot,
                                )
                                for (ph in placeholders) {
                                    PlaceholderCell(ph.x, ph.y, ph.size, ph.target)
                                }
                            }
                            // Keep every tile composed (the dragged one hidden by hideKey) so its
                            // pointer-input drag coroutine is not cancelled mid-gesture; only the
                            // other tiles move to the planned slots while the gap preview runs.
                            for ((slot, tile) in model.homeSlots) {
                                val displaySlot = if (dragLive && tile.key != dragKey) moves[slot] ?: slot else slot
                                val (x, y) = grid.slotTopLeft(displaySlot) ?: continue
                                key("home:${tile.key}") {
                                    DesktopTileView(
                                        tile = tile,
                                        x = x,
                                        y = y,
                                        size = grid.tile,
                                        requester = focusRequester(tile.key),
                                        interactive = interactive,
                                        desktopEnabled = desktopEnabled,
                                        showNames = showNames,
                                        rowEnd = grid.rowEnd(displaySlot),
                                        mergeTarget = mergeKey == tile.key,
                                        hideKey = if (dragLive) drag?.key else null,
                                        animateSlot = geometryStable,
                                        reportHomeTarget = true,
                                        onFocused = { onTileFocused(tile) },
                                        onClick = { bounds ->
                                            PhoneHomeShow.noteLaunchPage(tile.app.packageName, page)
                                            onTileClick(tile, bounds)
                                        },
                                        onOpenFolder = { onOpenFolder(it) },
                                        onDragStart = if (interactive && !tile.fixed) {
                                            { bounds, grab ->
                                                beginDrag(tile, DragZone.HOME, page, startPosOf(bounds, x, y), grab, bounds)
                                            }
                                        } else null,
                                        onDrag = if (interactive && !tile.fixed) { { delta -> moveDrag(delta) } } else null,
                                        onDragEnd = if (interactive && !tile.fixed) { { endDrag() } } else null,
                                        onDragCancel = if (interactive && !tile.fixed) { { cancelTileDrag(tile.key) } } else null,
                                    )
                                }
                            }
                            if (onDragPage) {
                                when (resolution.kind) {
                                    TargetKind.MERGE -> if (resolution.localSlot >= 0) {
                                        grid.slotTopLeft(resolution.localSlot)?.let { (x, y) ->
                                            MergePlaceholder(x, y, grid.tile)
                                        }
                                    }
                                    TargetKind.FULL_PAGE -> if (resolution.localSlot >= 0) {
                                        grid.slotTopLeft(resolution.localSlot)?.let { (x, y) ->
                                            TargetOutline(x, y, grid.tile)
                                        }
                                    }
                                    else -> {}
                                }
                            }
                        }
                    }
                }
                else -> {
                    val pageIndex = page - FIRST_APP_PAGE
                    Box(Modifier.fillMaxSize()) {
                        val dragKey = drag?.takeIf { dragLive }?.key
                        val onDragPage = drag != null && dragLive && !settling && page == currentPage &&
                            pageIndex >= 0 && pageIndex < model.appPageCount + extraPages
                        val moves = if (onDragPage && resolution.kind == TargetKind.PAGE_CELL) {
                            resolution.moves
                        } else emptyMap()
                        val pageStart = homeCount + pageIndex * pageSize
                        if (onDragPage) {
                            val targetLocal = if (resolution.kind == TargetKind.PAGE_CELL) {
                                resolution.localSlot
                            } else {
                                null
                            }
                            val placeholders = pageSlotPlaceholders(
                                spec = spec,
                                pageStart = pageStart,
                                pageCells = model.pageCells.mapValues { it.value.key },
                                draggingKey = dragKey,
                                moves = moves,
                                targetLocal = targetLocal,
                            )
                            for (ph in placeholders) {
                                PlaceholderCell(ph.x, ph.y, ph.size, ph.target)
                            }
                        }
                        for ((cell, tile) in model.pageCells) {
                            val local = cell - pageStart
                            if (local !in 0 until pageSize) continue
                            val destCell = if (dragLive && tile.key != dragKey) moves[cell] ?: cell else cell
                            val destLocal = destCell - pageStart
                            if (destLocal !in 0 until pageSize) continue
                            val (x, y) = spec.slotTopLeft(destLocal)
                            key("page:$pageIndex:${tile.key}") {
                                DesktopTileView(
                                    tile = tile,
                                    x = x,
                                    y = y,
                                    size = spec.tile,
                                    requester = focusRequester(tile.key),
                                    interactive = interactive,
                                    desktopEnabled = desktopEnabled,
                                    showNames = showNames,
                                    rowEnd = (destLocal % spec.columns) == spec.columns - 1 ||
                                        destLocal == pageSize - 1,
                                    mergeTarget = mergeKey == tile.key,
                                    hideKey = if (dragLive) drag?.key else null,
                                    animateSlot = geometryStable,
                                    reportHomeTarget = true,
                                    onFocused = { onTileFocused(tile) },
                                    onClick = { bounds ->
                                        PhoneHomeShow.noteLaunchPage(tile.app.packageName, page)
                                        onTileClick(tile, bounds)
                                    },
                                    onOpenFolder = { onOpenFolder(it) },
                                    onDragStart = if (interactive && !tile.fixed) {
                                        { bounds, grab ->
                                            beginDrag(tile, DragZone.PAGE, page, startPosOf(bounds, x, y), grab, bounds)
                                        }
                                    } else null,
                                    onDrag = if (interactive && !tile.fixed) { { delta -> moveDrag(delta) } } else null,
                                    onDragEnd = if (interactive && !tile.fixed) { { endDrag() } } else null,
                                    onDragCancel = if (interactive && !tile.fixed) { { cancelTileDrag(tile.key) } } else null,
                                )
                            }
                        }
                        if (onDragPage) {
                            when (resolution.kind) {
                                TargetKind.MERGE -> if (resolution.localSlot >= 0) {
                                    val (x, y) = spec.slotTopLeft(resolution.localSlot)
                                    MergePlaceholder(x, y, spec.tile)
                                }
                                TargetKind.FULL_PAGE -> if (resolution.localSlot >= 0) {
                                    val (x, y) = spec.slotTopLeft(resolution.localSlot)
                                    TargetOutline(x, y, spec.tile)
                                }
                                else -> {}
                            }
                        }
                    }
                }
            }
        }

        // Fixed dock: independent of the pager (pad floats, phone sits above the navigation bar).
        // While a drop would insert at app slot N, the row opens a real gap there: existing icons
        // shift aside and a translucent placeholder fills the spot (dock reorder removes the
        // carried icon first; a grid/folder drop grows the row by one within its slot limit).
        val dockFixedCount = model.dock.count { it.fixed }
        val dockGapSlot = if (drag != null && dragLive && resolution.kind == TargetKind.DOCK &&
            resolution.dockInsert >= 0
        ) {
            dockFixedCount + resolution.dockInsert
        } else -1
        val dockGapFromDock = drag?.zone == DragZone.DOCK
        val dockDisplayCount = (model.dock.size + if (dockGapSlot >= 0 && !dockGapFromDock) 1 else 0)
            .coerceAtLeast(1)
        // Pad-only translucent dock plate under the icons; its width follows the visible slot
        // count so a dragged-in icon opens the row and the plate grows with the gap preview.
        if (padDockSpec != null && model.dock.isNotEmpty()) {
            Box(
                Modifier
                    .offset(
                        x = padDockSpec.boxLeft(dockDisplayCount),
                        y = padDockSpec.boxTop,
                    )
                    .size(padDockSpec.boxWidth(dockDisplayCount), padDockSpec.boxHeight)
                    .background(
                        Color.White.copy(alpha = PhoneLayout.padDockBoxAlpha),
                        RoundedCornerShape(padDockSpec.boxCorner),
                    ),
            )
        }
        for (index in model.dock.indices) {
            val tile = model.dock[index]
            val draggedDockTile = dockGapFromDock && drag?.key == tile.key
            // Keep the carried dock tile composed (hidden by hideKey): removing it from the
            // composition would cancel its own pointer-input drag coroutine mid-gesture.
            val slot = when {
                draggedDockTile -> index
                dockGapSlot < 0 -> index
                dockGapFromDock -> {
                    var rank = 0
                    for (j in 0 until index) if (model.dock[j].key != drag?.key) rank++
                    if (rank < dockGapSlot) rank else rank + 1
                }
                else -> if (index < dockGapSlot) index else index + 1
            }
            val (dx, dy) = dockSlotTopLeft(slot, dockDisplayCount)
            key("dock:${tile.key}") {
                DesktopTileView(
                    tile = tile,
                    x = dx,
                    y = dy,
                    size = dockTile,
                    requester = focusRequester(tile.key),
                    interactive = interactive,
                    desktopEnabled = desktopEnabled,
                    showNames = false,
                    rowEnd = slot == dockDisplayCount - 1,
                    mergeTarget = false,
                    hideKey = if (dragLive) drag?.key else null,
                    animateSlot = geometryStable,
                    reportHomeTarget = true,
                    onFocused = { onTileFocused(tile) },
                    onClick = { bounds ->
                        PhoneHomeShow.noteLaunchPage(tile.app.packageName, pagerState.currentPage)
                        onTileClick(tile, bounds)
                    },
                    onOpenFolder = { onOpenFolder(it) },
                    onDragStart = if (interactive && !tile.fixed) {
                        { bounds, grab ->
                            beginDrag(tile, DragZone.DOCK, pagerState.currentPage, startPosOf(bounds, dx, dy), grab, bounds)
                        }
                    } else null,
                    onDrag = if (interactive && !tile.fixed) { { delta -> moveDrag(delta) } } else null,
                    onDragEnd = if (interactive && !tile.fixed) { { endDrag() } } else null,
                    onDragCancel = if (interactive && !tile.fixed) { { cancelTileDrag(tile.key) } } else null,
                    blurred = useLayerBlur,
                )
            }
        }
        if (dockGapSlot >= 0) {
            val (dx, dy) = dockSlotTopLeft(dockGapSlot, dockDisplayCount)
            PlaceholderCell(dx, dy, dockTile, target = true)
        } else if (drag != null && dragLive && resolution.kind == TargetKind.DOCK &&
            resolution.dockKey != null && resolution.dockIndex >= 0
        ) {
            val (dx, dy) = dockSlotTopLeft(
                resolution.dockIndex.coerceIn(0, model.dock.lastIndex.coerceAtLeast(0)),
                model.dock.size.coerceAtLeast(1),
            )
            TargetOutline(dx, dy, dockTile)
        }

        // Page indicator dots centered above the dock.
        if (totalPages > 1) {
            val current = pagerState.currentPage.coerceIn(0, totalPages - 1)
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = spec.indicatorY - 6.dp)
                    .height(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (page in 0 until totalPages) {
                    val active = page == current
                    Box(
                        Modifier
                            .size(6.dp)
                            .background(
                                if (active) Color.White else Color.White.copy(alpha = 0.45f),
                                RoundedCornerShape(3.dp),
                            ),
                    )
                }
            }
        }

        // Open folder card: floats over the desktop, stays composed while an app is carried out.
        val folderTile = openFolderTile
        if (folderTile != null) {
            val children = folderTile.children
            // While a child is held, blur the folder card with the desktop; the lifted tile drawn
            // above stays sharp so only the held icon is clear.
            Box(
                Modifier.fillMaxSize().then(
                    if (useLayerBlur) {
                        Modifier.blur(PhoneLongPressBlurRadius, BlurredEdgeTreatment.Unbounded)
                    } else {
                        Modifier
                    },
                ),
            ) {
            PhoneFolderPopup(
                name = folderTile.folderName,
                apps = children.map { it.app },
                visible = true,
                enabled = interactive,
                tileW = spec.tile,
                tileH = spec.tile,
                columns = spec.columns,
                dragKey = drag?.takeIf { it.zone == DragZone.FOLDER && dragLive }?.key,
                canDrag = interactive,
                dragHidden = drag?.zone == DragZone.FOLDER && dragLive && folderLeft,
                onDragStart = { app, bounds, grab ->
                    val child = folderTile.child(app.key)?.takeIf { it.enabled }
                    if (drag == null && child != null) {
                        val anchor = Rect(
                            bounds.left - rootOrigin.x,
                            bounds.top - rootOrigin.y,
                            bounds.right - rootOrigin.x,
                            bounds.bottom - rootOrigin.y,
                        )
                        beginDrag(
                            tile = child,
                            zone = DragZone.FOLDER,
                            page = pagerState.currentPage,
                            startPos = Offset(anchor.left, anchor.top),
                            grab = grab,
                            bounds = anchor,
                            folderKey = folderTile.key,
                        )
                    }
                },
                onDrag = { app, delta ->
                    val d = drag
                    if (d != null && d.zone == DragZone.FOLDER && d.key == app.key) moveDrag(delta)
                },
                onDragEnd = { app, _ ->
                    val d = drag
                    if (d != null && d.zone == DragZone.FOLDER && d.key == app.key) {
                        if (!dragLive) clearDrag(keepPopup = true) else endDrag()
                    }
                },
                onDragCancel = { app ->
                    val d = drag
                    if (d != null && d.zone == DragZone.FOLDER && d.key == app.key) clearDrag(false)
                },
                onCardBounds = { folderCardBounds = it },
                onLaunch = { app, bounds ->
                    if (drag == null) {
                        val child = folderTile.child(app.key)
                        if (child != null && child.enabled) {
                            PhoneHomeShow.noteLaunchPage(child.app.packageName, pagerState.currentPage)
                            onFolderChildClick(folderTile.key, child, bounds)
                        }
                    }
                },
                onLongPress = { app, bounds ->
                    if (drag == null) {
                        val child = folderTile.child(app.key)
                        if (child != null && pendingPopupAllowed(child)) {
                            val anchor = bounds?.let {
                                Rect(
                                    it.left - rootOrigin.x,
                                    it.top - rootOrigin.y,
                                    it.right - rootOrigin.x,
                                    it.bottom - rootOrigin.y,
                                )
                            } ?: Rect.Zero
                            holdPopup = HoldPopup(child, anchor)
                        }
                    }
                },
                onDismiss = { if (drag == null) onOpenFolder(null) },
            )
            }
        }

        // Back (including the bottom navigation Back key) closes the long-press card first,
        // before the page / activity back action runs.
        if (holdPopup != null) {
            BackHandler(enabled = drag == null) { holdPopup = null }
        }

        // Plan B blurred backdrop: covers the desktop, dock, folder card and the wallpaper
        // behind them; the lifted tile and the hold card drawn below stay sharp. The condition is
        // evaluated synchronously from [longPressActive], so the first travel frame already has
        // no snapshot (moveDrag clears it and flips dragMoved in one event).
        val snapshot = blurSnapshot
        if (longPressActive && snapshot != null) {
            Canvas(Modifier.fillMaxSize()) {
                drawImage(
                    image = snapshot,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.Low,
                )
            }
        }

        // The lifted tile follows the finger above the pages, the dock and the folder card; it
        // is also shown while only held so the held icon stays the one sharp element under the blur.
        val dragged = drag
        if (dragged != null) {
            AppTile(
                app = dragged.tile.app,
                width = spec.tile,
                height = spec.tile,
                focusRequester = spareFocus,
                enabled = false,
                moving = false,
                onFocused = {},
                onClick = {},
                onLongPress = {},
                modifier = Modifier.offset {
                    IntOffset(dragPos.x.roundToInt(), dragPos.y.roundToInt())
                },
                showName = false,
                nameOnPlate = false,
                nameAlways = false,
                lifted = true,
            )
        }

        // The pinned long-press card (parent / temporary exit): Uninstall + App details only.
        val popup = holdPopup
        val menu = holdMenu
        if (popup != null && menu != null) {
            if (drag == null) {
                Box(Modifier.fillMaxSize().dismissOnTap { holdPopup = null })
            }
            HoldMenuCard(
                popup = popup,
                menu = menu,
                onDismiss = { holdPopup = null },
            )
        }
    }
}

@Composable
private fun DesktopTileView(
    tile: PhoneTile,
    x: Dp,
    y: Dp,
    size: Dp,
    requester: FocusRequester,
    interactive: Boolean,
    desktopEnabled: Boolean,
    showNames: Boolean,
    rowEnd: Boolean,
    mergeTarget: Boolean,
    hideKey: String?,
    onFocused: () -> Unit,
    onClick: (Rect?) -> Unit,
    onOpenFolder: (String) -> Unit,
    onDragStart: ((Rect?, Offset) -> Unit)?,
    onDrag: ((Offset) -> Unit)?,
    onDragEnd: ((Boolean) -> Unit)?,
    onDragCancel: (() -> Unit)?,
    blurred: Boolean = false,
    /** False snaps slot changes (layout changes); a hidden carried tile always snaps. */
    animateSlot: Boolean = true,
    /** Phone: report this tile's bounds so the return-home transition can shrink into it. */
    reportHomeTarget: Boolean = false,
) {
    val canDrag = tile.enabled && !tile.fixed
    val density = LocalDensity.current
    val reduced = LocalReducedMotion.current
    if (reportHomeTarget) {
        DisposableEffect(tile.app.packageName) {
            onDispose { PhoneHomeShow.noteHomeTile(tile.app.packageName, null) }
        }
    }
    val slotTarget = with(density) { IntOffset(x.roundToPx(), y.roundToPx()) }
    // PHONE-SEAM: a gap preview or a drop moves tile slots; draw the tile sliding to its new slot
    // on the spring the non-paged Home uses for its slots (2026-12-26). The carried tile is hidden
    // during the drag and snaps to its landing slot so the settling ghost hands over in place.
    val slot = animateIntOffsetAsState(
        targetValue = slotTarget,
        animationSpec = if (animateSlot && !reduced && hideKey != tile.key) {
            spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
        } else {
            snap()
        },
        label = "phone-tile-slot",
    )
    AppTile(
        app = tile.app,
        width = size,
        height = size,
        focusRequester = requester,
        enabled = interactive && tile.enabled && desktopEnabled,
        moving = false,
        opacity = {
            when {
                hideKey == tile.key -> 0f
                !tile.enabled && !tile.fixed -> 0.35f
                else -> 1f
            }
        },
        onFocused = onFocused,
        onClick = { bounds ->
            if (desktopEnabled) {
                if (tile.isFolder && tile.folderId != null) onOpenFolder(tile.folderId) else onClick(bounds)
            }
        },
        onLongPress = {},
        modifier = Modifier
            .offset { slot.value }
            .then(
                if (reportHomeTarget) {
                    Modifier.onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInWindow()
                        PhoneHomeShow.noteHomeTile(
                            tile.app.packageName,
                            android.graphics.Rect(
                                bounds.left.roundToInt(),
                                bounds.top.roundToInt(),
                                bounds.right.roundToInt(),
                                bounds.bottom.roundToInt(),
                            ),
                        )
                    }
                } else {
                    Modifier
                },
            )
            .then(
                if (blurred) Modifier.blur(PhoneLongPressBlurRadius, BlurredEdgeTreatment.Unbounded) else Modifier,
            ),
        rowEnd = rowEnd,
        showName = showNames,
        nameOnPlate = false,
        nameAlways = showNames,
        mergeTarget = mergeTarget,
        onDragStart = if (interactive && canDrag && desktopEnabled) onDragStart else null,
        onDrag = if (interactive && canDrag && desktopEnabled) onDrag else null,
        onDragEnd = if (interactive && canDrag && desktopEnabled) onDragEnd else null,
        onDragCancel = if (interactive && canDrag && desktopEnabled) onDragCancel else null,
    )
}

/** PHONE-SEAM: pure drop-band hit test for the phone dock (no plate); pad uses [PhonePadDockSpec.isOnBand]. */
internal fun phoneDockBandHit(yDp: Dp, dockTop: Dp, tile: Dp): Boolean =
    yDp >= dockTop - 16.dp && yDp <= dockTop + tile + 16.dp

/**
 * PHONE-SEAM: pure nearest app-page slot for a finger at ([xDp], [yDp]) in window dp, with the
 * same tile square + 24dp name strip + 32dp slop the Compose drag target uses.
 */
internal fun nearestPageLocal(
    spec: PhoneHomePageSpec,
    xDp: Float,
    yDp: Float,
    slop: Float = 32f,
    nameRoom: Float = 24f,
): Int? {
    val t = spec.tile.value
    var best = -1
    var bestCentre = Float.MAX_VALUE
    val slop2 = slop * slop
    for (local in 0 until spec.pageSize) {
        val (posX, posY) = spec.slotTopLeft(local)
        val left = posX.value
        val top = posY.value
        val dx = maxOf(left - xDp, 0f, xDp - (left + t))
        val dy = maxOf(top - yDp, 0f, yDp - (top + t + nameRoom))
        if (dx * dx + dy * dy > slop2) continue
        val cx = left + t / 2f - xDp
        val cy = top + t / 2f - yDp
        val centre = cx * cx + cy * cy
        if (centre < bestCentre) {
            bestCentre = centre
            best = local
        }
    }
    return best.takeIf { it >= 0 }
}

/** PHONE-SEAM: one white drop placeholder drawn at a slot's fixed top-left (dp, window coords). */
internal data class SlotPlaceholder(
    val slot: Int,
    val x: Dp,
    val y: Dp,
    val size: Dp,
    val target: Boolean,
)

/**
 * PHONE-SEAM: the white placeholder slots on the clock page while dragging. Every legal slot
 * that no stationary tile occupies after the planned [moves] shift gets a placeholder; the
 * resolved target slot is marked [SlotPlaceholder.target]. The dragged tile keeps no occupant
 * so its old cell opens as a placeholder and a planned insertion opens the target slot too.
 */
internal fun homeSlotPlaceholders(
    grid: PhoneHomeGrid,
    occupiedSlots: Map<Int, String>,
    draggingKey: String?,
    moves: Map<Int, Int>,
    targetSlot: Int?,
): List<SlotPlaceholder> {
    val stationaryDest = HashSet<Int>()
    for ((slot, key) in occupiedSlots) {
        if (key == draggingKey) continue
        stationaryDest += moves[slot] ?: slot
    }
    val out = ArrayList<SlotPlaceholder>()
    for (slot in 0 until grid.count) {
        if (slot in stationaryDest) continue
        val (x, y) = grid.slotTopLeft(slot) ?: continue
        out += SlotPlaceholder(slot, x, y, grid.tile, slot == targetSlot)
    }
    return out
}

/**
 * PHONE-SEAM: the white placeholder slots on an app page while dragging. [pageCells] maps global
 * cells to tile keys; [moves] maps global cells to their planned destinations (same page).
 */
internal fun pageSlotPlaceholders(
    spec: PhoneHomePageSpec,
    pageStart: Int,
    pageCells: Map<Int, String>,
    draggingKey: String?,
    moves: Map<Int, Int>,
    targetLocal: Int?,
): List<SlotPlaceholder> {
    val stationaryDest = HashSet<Int>()
    for ((cell, key) in pageCells) {
        if (key == draggingKey) continue
        val local = cell - pageStart
        if (local !in 0 until spec.pageSize) continue
        val destLocal = (moves[cell] ?: cell) - pageStart
        if (destLocal in 0 until spec.pageSize) stationaryDest += destLocal
    }
    val out = ArrayList<SlotPlaceholder>()
    for (local in 0 until spec.pageSize) {
        if (local in stationaryDest) continue
        val (x, y) = spec.slotTopLeft(local)
        out += SlotPlaceholder(local, x, y, spec.tile, local == targetLocal)
    }
    return out
}

/** PHONE-SEAM: scaled white merge frame around the target icon (tile scaled 1.12 by AppTile). */
internal data class MergeFrame(val x: Dp, val y: Dp, val size: Dp)
internal const val MergePlaceholderScale: Float = 1.12f

internal fun mergePlaceholderFrame(x: Dp, y: Dp, size: Dp): MergeFrame {
    val scaled = size * MergePlaceholderScale
    val inset = (scaled - size) / 2f
    return MergeFrame(x - inset, y - inset, scaled)
}

@Composable
private fun PlaceholderCell(x: Dp, y: Dp, size: Dp, target: Boolean) {
    val shape = RoundedCornerShape(percent = 24)
    val fill = if (target) Color.White.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.12f)
    val stroke = if (target) Color.White.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.22f)
    Box(
        Modifier
            .offset { IntOffset(x.roundToPx(), y.roundToPx()) }
            .size(size)
            .background(fill, shape)
            .border(if (target) 2.dp else 1.dp, stroke, shape),
    )
}

/**
 * PHONE-SEAM: the merge confirmation on an existing tile. Unlike the move gap (an empty slot),
 * this frames the existing icon itself: the tile underneath is scaled to 1.12 by AppTile's
 * mergeTarget, so the placeholder is drawn at the same scaled bounds with a white veil and frame.
 */
@Composable
private fun MergePlaceholder(x: Dp, y: Dp, size: Dp) {
    val frame = mergePlaceholderFrame(x, y, size)
    val shape = RoundedCornerShape(percent = 24)
    Box(
        Modifier
            .offset { IntOffset(frame.x.roundToPx(), frame.y.roundToPx()) }
            .size(frame.size)
            .background(Color.White.copy(alpha = 0.20f), shape)
            .border(3.dp, Color.White.copy(alpha = 0.95f), shape),
    )
}

@Composable
private fun TargetOutline(x: Dp, y: Dp, size: Dp) {
    Box(
        Modifier
            .offset { IntOffset(x.roundToPx(), y.roundToPx()) }
            .size(size)
            .border(2.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(percent = 24)),
    )
}

@Composable
private fun HoldMenuCard(
    popup: HoldPopup,
    menu: PhoneHoldMenu,
    onDismiss: () -> Unit,
) {
    val tile = popup.tile
    val showUninstall = tile.manageable && tile.removable
    val showInfo = tile.manageable && tile.app.shortcut == null
    val anchor = popup.anchor
    Box(
        Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                val margin = 12.dp.roundToPx()
                val p = measurable.measure(
                    Constraints(
                        maxWidth = (constraints.maxWidth - margin * 2).coerceAtLeast(0),
                        maxHeight = (constraints.maxHeight - margin * 2).coerceAtLeast(0),
                    ),
                )
                val gap = 14.dp.roundToPx().toFloat()
                val below = anchor.top - gap - p.height < margin
                val x = (anchor.center.x - p.width / 2f).roundToInt()
                    .coerceIn(margin, (constraints.maxWidth - margin - p.width).coerceAtLeast(margin))
                val y = (if (below) anchor.bottom + gap else anchor.top - gap - p.height).roundToInt()
                    .coerceIn(margin, (constraints.maxHeight - margin - p.height).coerceAtLeast(margin))
                layout(constraints.maxWidth, constraints.maxHeight) { p.place(x, y) }
            },
    ) {
        Row(
            Modifier
                .consumeTaps()
                .liquidGlass(22.dp)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showUninstall) {
                HoldMenuButton(
                    glyph = Glyph.Trash,
                    text = stringResource(R.string.menu_uninstall),
                    destructive = true,
                    onClick = {
                        onDismiss()
                        menu.onUninstall(tile)
                    },
                )
            }
            if (showInfo) {
                HoldMenuButton(
                    glyph = Glyph.Info,
                    text = stringResource(R.string.menu_app_details),
                    destructive = false,
                    onClick = {
                        onDismiss()
                        menu.onInfo(tile)
                    },
                )
            }
        }
    }
}

@Composable
private fun HoldMenuButton(
    glyph: Glyph,
    text: String,
    destructive: Boolean,
    onClick: () -> Unit,
) {
    val color = if (destructive) Palette.Red else Palette.Label
    PhonePressable(
        onClick = onClick,
        contentAlignment = Alignment.Center,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GlyphIcon(glyph, color, 22.dp)
            BasicText(
                text,
                style = Type.Caption.copy(color = color),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
