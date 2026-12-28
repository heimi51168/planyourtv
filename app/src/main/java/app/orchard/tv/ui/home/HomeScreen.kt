package app.orchard.tv.ui.home

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent as NativeKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.orchard.tv.ui.components.frozenDisplay
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.orchard.tv.CcPage
import app.orchard.tv.ControlCenterFocus
import app.orchard.tv.ProductTraits
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.apps.SourceLooks
import app.orchard.tv.HomeViewModel
import app.orchard.tv.Overlay
import app.orchard.tv.WallpaperFocus
import app.orchard.tv.R
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.Restricted
import app.orchard.tv.guard.KidsWatch
import app.orchard.tv.guard.PhoneHomeShow
import app.orchard.tv.guard.PhoneQuickPanel
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.ui.PhoneLayout
import app.orchard.tv.ui.PhonePadDockSpec
import app.orchard.tv.ui.PhonePadDrawerSpec
import app.orchard.tv.ui.phoneTopChromeTop
import app.orchard.tv.ui.phone.phoneTopPullToPanel
import app.orchard.tv.ui.phoneClockScale
import app.orchard.tv.ui.phoneFavoritesRegion
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.phone.compat.QsTileGuard
import app.orchard.tv.ui.control.ControlCenter
import app.orchard.tv.ui.control.GuardStatusTvScreen
import app.orchard.tv.ui.phoneShortLandscape
import app.orchard.tv.ui.phonePillSpec
import app.orchard.tv.ui.phoneShelfClockTop
import app.orchard.tv.ui.phoneWindowSize
import app.orchard.tv.ui.wallpaper.SheetCovers
import app.orchard.tv.ui.owner.SuperControlSheet
import app.orchard.tv.ui.wallpaper.WallpaperSheet
import app.orchard.tv.wallpaper.AerialFormats
import app.orchard.tv.wallpaper.ScreensaverMode
import app.orchard.tv.wallpaper.Wallpapers
import app.orchard.tv.ui.components.liquidGlass
import app.orchard.tv.ui.policy.LocalPolicyFocusNames
import app.orchard.tv.ui.policy.LocalPolicyHomeWallpaper
import app.orchard.tv.ui.policy.PolicyHomeFilm
import app.orchard.tv.ui.policy.PolicyHomeSubjectBadge
import app.orchard.tv.ui.policy.lockdesktop.AppSearchBar
import app.orchard.tv.ui.policy.lockdesktop.AppSearchHit
import app.orchard.tv.ui.policy.lockdesktop.AppSearchOverlay
import app.orchard.tv.ui.policy.lockdesktop.LockDockSearchBarClearance
import app.orchard.tv.ui.policy.lockdesktop.LockDockSearchPillHeight
import app.orchard.tv.ui.policy.lockdesktop.fixedBottomContentClip
import app.orchard.tv.ui.policy.lockdesktop.phoneSearchBarBottom
import app.orchard.tv.ui.policy.lockdesktop.searchBarContentClip
import app.orchard.tv.ui.policy.lockdesktop.searchHomeApps
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.ui.theme.Type
import app.orchard.tv.ui.components.diagLayer
import app.orchard.tv.ui.components.smoothBackground
import app.orchard.tv.ui.components.smoothBorder
import androidx.compose.runtime.snapshotFlow
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.LaunchFallback
import app.orchard.tv.system.PhoneMoveLog
import app.orchard.tv.system.Sounds
import app.orchard.tv.system.SystemProbe
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The plate's distance from the bottom edge with no second row peeking: as from the sides. */
private val PlateMarginBottom = 30.dp

/**
 * The gap between the two rows on one plate in two-row mode, with no names under them there: the
 * 50 dp the grid keeps for names left a wide empty band across the glass, and with four a row
 * pushed the plate up into the weather line.
 */
private val ShelfRowGap = 30.dp

/**
 * Under the second row in two-row mode without a plate: its names and a margin. As much as the
 * plate's margin and padding, so with and without the plate the rows take the same height: at
 * 70 dp the rows without one stood 20 dp higher and, four a row, pushed the clock up.
 */
private val RowNameRoom = 50.dp

/** Where the large clock's date sits: just under the status pill. */
private val LargeClockTop = 80.dp

/**
 * From the large clock's top to where the shelf may start: its weather line ends some 136 dp down
 * (216 dp from the top, MiTV-MFTR0, 1.65), and a gap.
 */
private val LargeClockHeight = 152.dp

/** PHONE-SEAM: the widest the search box grows, as on the child desktop. */
private val HomeSearchMaxWidth = 600.dp

/**
 * The highest the large clock may go to make room for two rows, level with the status pill. Only
 * at the left: at the right it would run into the pill.
 */
private val LargeClockTopMin = 28.dp

// The child's identity on the active session's Home (2026-11-28). The sizes and gaps match the
// lock desktop so the face does not move or resize when a session replaces the lock screen.
private val HomeSubjectLargeAvatar = 80.dp
private val HomeSubjectLargeTopInset = 28.dp
private val HomeSubjectAvatarGap = 16.dp
private val HomeSubjectSmallAvatar = 34.dp
private val HomeSubjectSmallAvatarGap = 14.dp

/** How much taller the glass plate grows to hold the top row's names, with the second row kept clear of it. */
private val PlateNameRoom = 28.dp

/** Control Center has been drawn once in this process (HomeScreen's warm-up). */
private object ControlCenterWarmed { var done = false }

private const val CC_WARM_AFTER_MS = 3_000L

private val GridMargin = 56.dp

/** The highest the row above may sit once Home has scrolled into the grid: clear of the status pill. */
private val RowAboveTop = 72.dp

/**
 * The gap between tiles for [columns] a row (AerialSettings.homeColumns): about a fifth of a tile,
 * as tvOS keeps it when it fits six, so four or six look like five scaled rather than packed.
 * The TV geometry only; the phone shell asks [gridGap] with the window's height too.
 */
internal fun gridGap(columns: Int, screenW: Dp): Dp = when (columns) {
    4 -> 34.dp
    6 -> 24.dp
    else -> 28.dp
}

/** [gridGap] for the window at hand: the phone shell sizes its own from the shorter side. */
internal fun gridGap(columns: Int, screenW: Dp, screenH: Dp): Dp =
    // PHONE-SEAM: the TV gaps are sized for the 960dp canvas; the phone shell uses its own,
    // evenly distributing whatever width the fixed square icons leave in a row.
    if (ProductTraits.isPhone) PhoneLayout.iconGap(screenW, screenH, columns) else gridGap(columns, screenW)

/** A tile's width at rest on a TV screen [screenW] wide; TileFaces works out the same size. */
internal fun restTileWidth(screenW: Dp, columns: Int): Dp =
    (screenW - GridMargin * 2 - gridGap(columns, screenW) * (columns - 1)) / columns

/** [restTileWidth] for the window at hand, which the phone measures with both sides. */
internal fun restTileWidth(screenW: Dp, screenH: Dp, columns: Int): Dp {
    // PHONE-SEAM: a phone icon is a fixed square, not a share of the row.
    if (ProductTraits.isPhone) return PhoneLayout.iconSize(screenW, screenH, columns)
    return restTileWidth(screenW, columns)
}

/**
 * A row's app count on the screen at hand. TV keeps the user's setting; the phone shell derives
 * it from the window width (3–4 on phones, 5–6 on tablets).
 */
@Composable
internal fun homeGridColumns(): Int =
    if (ProductTraits.isPhone) {
        val (width, height) = phoneWindowSize()
        PhoneLayout.drawerColumns(width, height)
    } else AerialSettings.homeColumns

/** Grid geometry for the screen at hand. On a 1080p TV this is a 960×540 dp canvas. */
private class GridMetrics(
    screenW: Dp,
    screenH: Dp,
    val columns: Int,
    oneRow: Boolean,
    plateNames: Boolean,
    peek: Boolean,
    plate: Boolean,
    largeClock: Boolean,
    clockRight: Boolean,
    /** PHONE-SEAM: the compact centered pad drawer geometry; null on phones and TV. */
    private val padDrawer: PhonePadDrawerSpec? = null,
) {
    // PHONE-SEAM: phones place the grid by the system window, not the 960dp TV canvas, and use
    // fixed square icons with a name under each one.
    val margin = if (ProductTraits.isPhone) PhoneLayout.gridMargin(screenW) else GridMargin
    val gap = if (padDrawer != null) padDrawer.pitchX - padDrawer.tile else gridGap(columns, screenW, screenH)
    val tileW = if (padDrawer != null) padDrawer.tile else restTileWidth(screenW, screenH, columns)
    val tileH = if (ProductTraits.isPhone) tileW else tileW * 9f / 16f

    /** The TV plate's distance from the bottom edge; the phone shell draws no plate. */
    private val plateMarginBottom = PlateMarginBottom
    val pitchX = if (padDrawer != null) padDrawer.pitchX else tileW + gap
    /** Left edge of the drawer grid: the compact pad grid centers between margins; phone/TV keep margin. */
    val gridX0 = padDrawer?.x0 ?: margin
    val pitchY = if (ProductTraits.isPhone) PhoneLayout.rowPitch(tileH, screenW) else tileH + 50.dp

    /**
     * Extra room under the top row while it is the one in focus, for names on a plate grown to
     * hold them. Down in the grid the plate is gone and the rows close up to even spacing.
     */
    val firstGap = if (plateNames) PlateNameRoom else 0.dp

    /**
     * How far the second row sits under the top row in two-row mode while both are on the shelf:
     * a grid row where names go between them (no plate, or every name shown), closer on a plate
     * with none. Not the grid's row plus [firstGap]: that stacked two names' room between them.
     */
    val shelfSecond = if (plate && !plateNames) tileH + ShelfRowGap else pitchY

    /**
     * Two rows, laid from the bottom up: under the second row the plate's margin (and its names'
     * room), or without a plate room for names; then both rows.
     */
    private val twoRowFit = screenH - (if (plate) plateMarginBottom + PlatePadV + firstGap else RowNameRoom) - shelfSecond - tileH

    /**
     * Top of the large clock: just under the status pill, left or right, in both layouts, as on the
     * lock screen. Hung from the row it floated mid-screen in one-row mode and pressed on the plate
     * in two-row mode; up here the middle of the screen stays the wallpaper's. This is the date's
     * cap top: the clock's lines are boxed to their capitals. Two rows that do not fit under it
     * (four a row with every name) take it up beside the pill, at the left.
     */
    val clockY = if (oneRow || !largeClock) LargeClockTop else
        (twoRowFit - (if (plate) PlatePadV else 0.dp) - LargeClockHeight)
            .coerceIn(if (clockRight) LargeClockTop else LargeClockTopMin, LargeClockTop)

    /** The highest two rows may start: under the large clock's weather line. What does not fit lifts in on the second row ([shelfLift]). */
    private val twoRowFloor = if (largeClock) clockY + LargeClockHeight + if (plate) PlatePadV else 0.dp else 0.dp

    /**
     * In two-row mode both rows sit low, laid from the bottom up ([twoRowFit]). In one-row mode, or
     * when every app fits in one row, the row sits low, with only the top of any second row showing
     * under the focused app's name. Every name shown changes nothing there: the names fit in the gap
     * between the rows, or on the plate, which grows by [firstGap]. Lifting the row for them as
     * well showed the second row nearly three times as far (issue #540).
     */
    val topRowY = when {
        // PHONE-SEAM: the phone shell has no glass plate; Home and the child lock desktop share
        // PhoneLayout.dockRowTop so both show the dock row at the same place.
        ProductTraits.isPhone -> PhoneLayout.dockRowTop(screenW, screenH, tileH)
        !oneRow -> maxOf(twoRowFit, twoRowFloor)
        peek -> screenH - pitchY - 12.dp - firstGap
        // Nothing peeks under the row, so it goes as low as it fits: the plate as far from the
        // bottom edge as from the sides, or without a plate, room for the focused app's name.
        plate -> screenH - tileH - (plateMarginBottom + PlatePadV) - firstGap
        else -> screenH - tileH - 70.dp
    }

    /**
     * Where a row rests once you go down into the grid: the row above stays in view, its top under
     * the status pill (28 dp down, 34 tall). Four a row are tall enough that 37% of the screen put
     * that row over the pill; six still rest at 37%, five some 5 dp lower.
     */
    val restY = maxOf(screenH * 0.37f, RowAboveTop + pitchY)
    val screenH = screenH

    /**
     * How far the grid scrolls before the shelf has given way: the clock and the plate fade over
     * it, the grid's glass comes in, the film stops past half of it. The top row's way up to
     * [restY], but never less than half a row: two rows four a row sit as high as [restY] or
     * higher, and at zero or less Home counted as scrolled past the shelf while still on it,
     * and the aerial film never played.
     */
    val collapse = (topRowY - restY).coerceAtLeast(pitchY / 2)

    /**
     * How far Home lifts, still on its shelf, for the second row in two-row mode: what did not fit
     * under the large clock, so the second row and its names clear the bottom edge. Nothing in
     * almost every layout; it used to lift whenever a name went under the second row.
     */
    val shelfLift = if (oneRow) 0.dp else topRowY - twoRowFit

    /** The rows on the shelf, over the plate: the top row, and in two-row mode the second too. */
    val shelfRows = if (oneRow) 1 else 2

    fun slot(index: Int, onTop: Boolean): Pair<Dp, Dp> {
        val row = index / columns
        val y = when {
            row == 1 && onTop && shelfRows > 1 -> topRowY + shelfSecond
            else -> topRowY + pitchY * row + if (row > 0 && onTop) firstGap else 0.dp
        }
        return Pair(gridX0 + pitchX * (index % columns), y)
    }

    /**
     * PHONE-SEAM: room under the last row at the end of the scroll. 36dp keeps it clear of the
     * screen edge; a phone adds [LockDockSearchBarClearance] so the bottom search box that
     * slides in at that point never sits over the row's name.
     */
    private val bottomRoom = when {
        padDrawer != null -> tileH + 52.dp
        ProductTraits.isPhone -> 36.dp + LockDockSearchBarClearance
        else -> 36.dp
    }

    fun scrollFor(row: Int, rows: Int): Dp {
        if (row <= 0) return 0.dp
        val wanted = topRowY + pitchY * row - restY
        val bottom = topRowY + pitchY * rows + bottomRoom - screenH
        return minOf(wanted, maxOf(bottom, topRowY + pitchY - restY))
    }
}

/** PHONE-SEAM: the app slot whose centre is nearest [center] (content px), for the finger drag. */
private fun GridMetrics.nearestSlot(center: Offset, count: Int, onTop: Boolean, density: Density): Int {
    var best = 0
    var bestDist = Float.MAX_VALUE
    for (i in 0 until count) {
        val (x, y) = slot(i, onTop)
        val dx = with(density) { (x + tileW / 2).toPx() } - center.x
        val dy = with(density) { (y + tileH / 2).toPx() } - center.y
        val d = dx * dx + dy * dy
        if (d < bestDist) {
            bestDist = d
            best = i
        }
    }
    return best
}

/** How long the screensaver waits for the wallpaper's film to move before playing its own. */
private const val FILM_SAVER_WAIT_MS = 10_000L

/** How long the large clock's time takes back from the screensaver's corner (ShelfClock waits for it). */
internal const val CLOCK_BACK_MS = 1000

/** How long Control Center takes to come in before a picture of Home stands in for it. */
private const val HOME_SHOT_AFTER_MS = 450L

/** How often that picture is taken again while Control Center stays open, for the clock. */
private const val HOME_SHOT_EVERY_MS = 30_000L

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onLaunch: (AppEntry, Rect?) -> Unit,
    onOpen: (Intent) -> Unit,
    onAppInfo: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onStartScreensaver: () -> Unit,
) {
    val apps = vm.apps
    val overlay = vm.overlay
    val moving = vm.movingKey
    // PHONE-SEAM: report pages / sheets above the desktop (Control Center, folder, menu, move
    // mode) so Home closes them and returns to the desktop page it was on instead of the clock
    // page (PhoneHomeShow / MainActivity read this).
    val shellOverlayOpen = overlay != Overlay.None || moving != null
    SideEffect {
        if (ProductTraits.isPhone) PolicyProduct.setShellOverlayOpen(shellOverlayOpen)
    }
    DisposableEffect(Unit) {
        onDispose { if (ProductTraits.isPhone) PolicyProduct.setShellOverlayOpen(false) }
    }
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val now by rememberNow()
    val scope = rememberCoroutineScope()

    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    // PHONE-SEAM: the favorites shelf draws its own tile for an app that also lives in the grid,
    // so it keeps its own requester map (a FocusRequester belongs to one node).
    val favoriteRequesters = remember { HashMap<String, FocusRequester>() }
    fun favoriteRequester(key: String) = favoriteRequesters.getOrPut(key) { FocusRequester() }
    // PHONE-SEAM: the pad's fixed dock has its own focus nodes (a tile it shows is not in the
    // drawer grid, so it never shares a requester with another node).
    val dockRequesters = remember { HashMap<String, FocusRequester>() }
    fun dockRequester(key: String) = dockRequesters.getOrPut(key) { FocusRequester() }
    val padDragRequester = remember { FocusRequester() }
    val pillRequester = remember { FocusRequester() }
    val appContext = LocalContext.current
    val firmwareInputPanel = remember {
        SystemProbe.tclInputPanel(appContext) != null || SystemProbe.coocaaInputPanel(appContext) ||
            SystemProbe.tianciInputPanel(appContext) || SystemProbe.tclSourceManagerPanel(appContext) ||
            SystemProbe.tclQuickPanel(appContext)
    }

    var focusedKey by remember { mutableStateOf<String?>(null) }
    // Where focus goes when the overlay closes, when that is not the tile it was on. Kept apart
    // from focusedKey: a closing menu hands focus to whatever tile lies under it first.
    var focusAfterOverlay by remember { mutableStateOf<String?>(null) }
    var indexAfterOverlay by remember { mutableStateOf(0) }
    var pillFocused by remember { mutableStateOf(false) }
    var lastFocusedIndex by remember { mutableStateOf(0) }
    // PHONE-SEAM: the shared app search over Home. While it is open the grid takes no taps and
    // no drags, and the bottom search box becomes the field.
    var searchOpen by remember { mutableStateOf(false) }
    // PHONE-SEAM: the current page of the horizontal pager (0 负一屏, 1 首页, 2+ 应用页).
    var pagedPage by remember { mutableStateOf(1) }
    val focusedIndex = apps.indexOfFirst { it.key == focusedKey }
    val columns = homeGridColumns()
    // PHONE-SEAM: one read for the branches below that only the phone shell takes.
    val isPhone = ProductTraits.isPhone
    // PHONE-SEAM: the status pill's seat, read once for both the pill row and the clock below it.
    val pillTablet = phoneIsTablet()
    val pillTop = phoneTopChromeTop(
        base = if (PhoneLayout.isPhone || pillTablet) 34.dp else 28.dp,
        gap = if (pillTablet) 10.dp else if (PhoneLayout.isPhone) 8.dp else 4.dp,
    )
    // The top pull belongs to child mode only (not parent home or a temporary exit).
    val policyState by PolicyModeCoordinator.state.collectAsState()
    val phoneChildMode = QsTileGuard.childModeActiveOrNull(policyState) == true
    // PHONE-SEAM: on the pad the fixed dock is not part of the drawer rows; focused rows are
    // counted from the first drawer tile so the scroll/saver fences agree with the layout.
    val topPadDockCount = if (isPhone && pillTablet) {
        vm.dockKeys.count { key -> apps.any { it.key == key } }
    } else 0
    val focusedRow = when {
        pillFocused || focusedIndex < 0 -> 0
        isPhone && pillTablet -> {
            if (focusedIndex < topPadDockCount) 0
            else (focusedIndex - topPadDockCount) / columns
        }
        else -> focusedIndex / columns
    }
    // Kids mode's lock covers Home: nothing under it takes focus.
    val kidsLock = if (Restricted.active) Restricted.lock else null
    val gridEnabled = overlay == Overlay.None && kidsLock == null && !searchOpen

    // A policy child session owns Home's wallpaper (its film and poster) for the length of the
    // session. This hook is null for parent Home, study mode, parent override and policy-off Home.
    val policyWallpaper = LocalPolicyHomeWallpaper.current
    val policyActive = policyWallpaper != null
    // Every child desktop names the focused app. In an active session and in Study mode this is
    // true; parent Home and policy-off Home keep Aerial's own name behavior.
    val policyFocusNames = LocalPolicyFocusNames.current

    // The aerial wallpaper's film, and how far it shows through.
    val filmCover = remember { Animatable(0f) }
    val liveFilm = remember { LiveFilm() }
    DisposableEffect(liveFilm) {
        LiveFilm.onHome = liveFilm
        onDispose { if (LiveFilm.onHome === liveFilm) LiveFilm.onHome = null }
    }
    val homeVideo = remember { HomeVideo() }
    DisposableEffect(homeVideo) {
        HomeVideo.onHome = homeVideo
        onDispose { if (HomeVideo.onHome === homeVideo) HomeVideo.onHome = null }
    }
    // A screensaver of aerials over the aerial wallpaper, or of the owner's videos over their video
    // wallpaper, carries the wallpaper's film on, one shot from Home to screensaver: the apps fade,
    // the clock moves to the corner (saverCarriesWallpaper). Whether the film is moving already or
    // still on its frame (Back on the top row), as long as Home shows it: on the top row with
    // nothing over it. A film that does not move within FILM_SAVER_WAIT_MS hands over to the
    // screensaver's own films.
    var filmFailed by remember(vm.screensaverVisible) { mutableStateOf(false) }
    val filmSaverChosen = remember(vm.screensaverVisible, policyActive) {
        !policyActive && vm.screensaverVisible && saverCarriesWallpaper(appContext) &&
            (filmCover.value > 0.5f || focusedRow == 0 && overlay == Overlay.None && moving == null)
    }
    val filmSaver = filmSaverChosen && !filmFailed
    LaunchedEffect(filmSaverChosen) {
        if (!filmSaverChosen) return@LaunchedEffect
        val moved = withTimeoutOrNull(FILM_SAVER_WAIT_MS) { snapshotFlow { filmCover.value > 0.99f }.first { it } }
        if (moved == null) {
            DiagLog.i("wallpaper film did not move for the screensaver; its own films instead")
            filmFailed = true
        }
    }
    // The plate over a stopped film, once its glass is ready; out as the film moves again.
    val filmStopped by animateFloatAsState(
        if (liveFilm.stopped) 1f else 0f,
        tween(if (liveFilm.stopped) 250 else 900, easing = Motion.EaseOut), label = "film-stopped",
    )
    // A photo screensaver over a picture wallpaper carries the picture on the same way: its shading
    // lifts and it slowly draws in from just as Home shows it (HomeBackground), and the photos move
    // on from it.
    val stillSaver = remember(vm.screensaverVisible, policyActive) {
        if (!policyActive && vm.screensaverVisible && focusedRow == 0 && overlay == Overlay.None &&
            moving == null && Wallpapers.backdrop != null
        ) {
            Wallpapers.screensaverPicture()
        } else null
    }
    val stillCarry = remember(stillSaver) { stillSaver?.let { SaverCarry.Still(it) } }
    var saverImage by remember { mutableStateOf<ImageBitmap?>(null) }
    val saverReveal = remember { Animatable(0f) }
    val saverPush = remember { Animatable(0f) }
    LaunchedEffect(stillSaver) {
        if (stillSaver != null) {
            saverPush.snapTo(0f)
            saverImage = withContext(Dispatchers.Default) {
                Wallpapers.picture(stillSaver, Wallpapers.screenW, Wallpapers.screenH)?.frozenDisplay()?.asImageBitmap()
            } ?: return@LaunchedEffect
            coroutineScope {
                val pushing = if (reduced || AerialSettings.lite) null else launch { drawIn(saverPush) }
                launch { saverReveal.animateTo(1f, tween(1800, easing = Motion.EaseInOut)) }
                // Covered by the next photo: nothing of it shows, so it stops drawing and drops the bitmap.
                snapshotFlow { stillCarry?.covered == true }.first { it }
                pushing?.cancel()
                saverReveal.snapTo(0f)
                saverPush.snapTo(0f)
                saverImage = null
            }
        } else if (saverImage != null) {
            // Back to Home: the picture settles back as the shading returns.
            coroutineScope {
                launch { saverPush.animateTo(0f, tween(380, easing = Motion.EaseOut)) }
                saverReveal.animateTo(0f, tween(380, easing = Motion.EaseOut))
            }
            saverImage = null
        }
    }
    val carrying = filmSaver || stillSaver != null
    // When a full-screen opaque screensaver covers Home (after its fade-in, or once PhotoSaver's
    // second slide covers Home's carried photo), Home skips drawing completely to prevent 100%
    // occluded overdraw on every screensaver frame.
    var saverOpaque by remember { mutableStateOf(false) }
    LaunchedEffect(vm.screensaverVisible, carrying, stillCarry?.covered) {
        saverOpaque = when {
            !vm.screensaverVisible -> false
            stillCarry != null -> stillCarry.covered
            carrying -> false
            else -> {
                delay(1_100)
                true
            }
        }
    }
    val toSaver = remember { Animatable(0f) }
    LaunchedEffect(carrying) {
        when {
            reduced -> toSaver.snapTo(if (carrying) 1f else 0f)
            carrying -> toSaver.animateTo(1f, tween(2000, easing = Motion.EaseInOut))
            // A key woke it: Home comes back at once and settles in, the way it went. At 380 ms the
            // apps' part of it (60% of the way) was over in a blink and read as a cut (issue #357).
            else -> toSaver.animateTo(0f, tween(650, easing = Motion.EaseOut))
        }
    }
    // The large clock's time goes back the way it came, at half the pace. On Home's 650 ms ease-out
    // it was most of the way back in two or three frames (Xiaomi MiTV-MFTR0: 45-57 ms a frame as it
    // wakes) and leapt; out of the corner and back are one motion run both ways.
    val clockToSaver = remember { Animatable(0f) }
    LaunchedEffect(carrying) {
        when {
            reduced -> clockToSaver.snapTo(if (carrying) 1f else 0f)
            carrying -> clockToSaver.animateTo(1f, tween(2000, easing = Motion.EaseInOut))
            else -> clockToSaver.animateTo(0f, tween(CLOCK_BACK_MS, easing = Motion.EaseInOut))
        }
    }

    // Grid scroll offset (px). The remote sets it from the focused row; a finger drags it freely
    // (issue #60), and then it stays where the finger left it until the next key press.
    val scroll = remember { Animatable(0f) }
    var dragged by remember { mutableStateOf(false) }
    // PHONE-SEAM: an icon dragged to a screen edge scrolled the grid. The grid must stay where
    // the finger released it; the focus-follow spring below returns only after an explicit
    // focus move (onFocused clears this). Phone tile drags are the only writers, so the TV's
    // focus-driven scroll is unchanged.
    var dragScrolled by remember { mutableStateOf(false) }
    // PHONE-SEAM: uptime (ms) of the last edge-scroll step. A finger held at a screen edge pages
    // the grid silently, as on the child desktop; the fold cue marks an aim at a tile, not the
    // grid moving underneath it. Read in the drag effect, never in composition.
    val lastEdgeScrollAtMs = remember { longArrayOf(0L) }
    val movingNow by rememberUpdatedState(moving)

    fun focusApp(index: Int) {
        val app = apps.getOrNull(index.coerceIn(0, (apps.size - 1).coerceAtLeast(0))) ?: return
        runCatching { requester(app.key).requestFocus() }
    }

    // First focus once the apps are in; afterwards, put focus back wherever it was when an overlay closes.
    LaunchedEffect(vm.loaded, overlay) {
        if (!vm.loaded || overlay != Overlay.None) return@LaunchedEffect
        withFrameNanos { }
        val wanted = focusAfterOverlay
        focusAfterOverlay = null
        if (wanted != null) { focusedKey = wanted; pillFocused = false }
        val index = apps.indexOfFirst { it.key == focusedKey }
        // A tile that went while the overlay was up (hidden, put in a folder, a folder ungrouped)
        // leaves focus where it was.
        if (pillFocused && focusedKey != null) runCatching { pillRequester.requestFocus() }
        else focusApp(if (index >= 0) index else if (wanted != null) indexAfterOverlay else lastFocusedIndex)
    }
    // A folder whose last app left closes.
    LaunchedEffect(overlay, vm.folderApps) {
        val open = (overlay as? Overlay.Folder)?.id ?: (overlay as? Overlay.AppMenu)?.inFolder ?: return@LaunchedEffect
        if (vm.folderApps[open].isNullOrEmpty()) vm.overlay = Overlay.None
    }
    // An app vanished from under the focus (uninstalled or hidden): take its neighbour.
    LaunchedEffect(apps) {
        if (focusedKey != null && apps.none { it.key == focusedKey } && overlay == Overlay.None) {
            withFrameNanos { }
            focusApp(lastFocusedIndex)
        }
        // While moving, focus follows the app to its new slot.
        moving?.let { withFrameNanos { }; runCatching { requester(it).requestFocus() } }
    }
    // Moving starts from the menu, which is still on screen for a frame: focus the app once it is gone.
    LaunchedEffect(moving) {
        val key = moving ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { requester(key).requestFocus() }
    }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, vm.homeResetPending, vm.loaded) {
        if (windowFocused && vm.homeResetPending && vm.loaded) {
            withFrameNanos { }
            dragged = false
            focusApp(0)
            vm.homeResetPending = false
        }
    }

    BackHandler(enabled = overlay == Overlay.None && moving == null) {
        // tvOS: Back from inside the grid returns to the top row; Back on the top row starts the
        // screensaver. A grid scrolled by touch counts as being inside it.
        val scrolled = dragged && scroll.value > 1f
        dragged = false
        // Handled even when that is turned off: unhandled, Back would close Home itself.
        if (focusedRow > 0 || scrolled) focusApp(focusedIndex.coerceAtLeast(0) % columns)
        else if (AerialSettings.backStartsScreensaver) onStartScreensaver()
    }

    // PHONE-SEAM: the accessibility top strip asks for the guard panel while another app is in
    // front; when the shell comes back to Home (an active session), open Control Center instead
    // of dropping the request that the lock desktop would consume.
    val guardPanelRequest by PolicyProduct.guardPanelRequests.collectAsState()
    LaunchedEffect(guardPanelRequest) {
        if (guardPanelRequest == 0) return@LaunchedEffect
        PolicyProduct.consumeGuardPanelRequest()
        vm.overlay = Overlay.ControlCenter()
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // PHONE-SEAM: a downward swipe from the top area opens the child-mode quick panel
            // overlay under the finger; the system shade is disabled in child mode. Only child
            // mode owns this pull: a temporary exit or parent mode leaves the top edge to the
            // system. The status pill and the guard panel request below still open Control Center.
            .phoneTopPullToPanel(
                enabled = isPhone && phoneChildMode && overlay == Overlay.None && moving == null &&
                    kidsLock == null && !searchOpen && !vm.screensaverVisible,
                onStart = { PhoneQuickPanel.beginPull() },
                onDrag = { dy -> PhoneQuickPanel.dragPull(dy) },
                onEnd = { dy, velocity -> PhoneQuickPanel.endPull(dy, velocity) },
                onCancel = { PhoneQuickPanel.cancelPull() },
            )
            .onPreviewKeyEvent { e ->
                // The remote takes the grid back from the finger: scroll follows focus again.
                // Back leaves it to BackHandler, which needs to know the grid was dragged
                // (gesture navigation sends Back as a key too).
                if (e.nativeKeyEvent.keyCode != NativeKeyEvent.KEYCODE_BACK) dragged = false
                // Moving takes the remote here rather than on the moving tile: the tile does not
                // always get focus back when the menu closes, and focus then landed on the first
                // tile, which moved focus instead of the app (#58).
                if (moving != null) {
                    val code = e.nativeKeyEvent.keyCode
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent code != NativeKeyEvent.KEYCODE_HOME
                    when (code) {
                        NativeKeyEvent.KEYCODE_DPAD_LEFT -> vm.moveBy(-1)
                        NativeKeyEvent.KEYCODE_DPAD_RIGHT -> vm.moveBy(1)
                        NativeKeyEvent.KEYCODE_DPAD_UP -> vm.moveBy(-columns)
                        NativeKeyEvent.KEYCODE_DPAD_DOWN -> vm.moveBy(columns)
                        NativeKeyEvent.KEYCODE_BACK, NativeKeyEvent.KEYCODE_DPAD_CENTER,
                        NativeKeyEvent.KEYCODE_ENTER, NativeKeyEvent.KEYCODE_NUMPAD_ENTER -> vm.endMove()
                        else -> return@onPreviewKeyEvent false
                    }
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.nativeKeyEvent.keyCode) {
                    NativeKeyEvent.KEYCODE_MENU -> {
                        if (kidsLock != null) return@onPreviewKeyEvent true
                        // The status page owns its keys; Menu must not swap it for Control Center.
                        if (overlay is Overlay.StatusCheck) return@onPreviewKeyEvent true
                        // On an app tile, Menu opens that app's menu (AppTile): remotes whose held
                        // OK never reads as held had no other way to it (issue #28). Control
                        // Center stays one press up, on the status pill, where Menu still opens it.
                        if (overlay == Overlay.None && !pillFocused && focusedIndex >= 0) return@onPreviewKeyEvent false
                        // Inside a folder, Menu is the focused app's, as on Home.
                        if (overlay is Overlay.Folder) return@onPreviewKeyEvent false
                        vm.overlay = if (overlay is Overlay.ControlCenter) Overlay.None else Overlay.ControlCenter()
                        true
                    }
                    NativeKeyEvent.KEYCODE_SETTINGS -> {
                        // The remote's gear key reaches Home where no firmware answers it: a stock
                        // Android TV launcher opens the settings on it, and with Aerial as Home it did
                        // nothing (Riviera RLED-GLT32TPQ10, MediaTek, Android 14, issue #1190).
                        // Kids and Elders mode keeps the settings shut, as Control Center does.
                        if (kidsLock != null || Restricted.active) return@onPreviewKeyEvent true
                        vm.whenUnlocked {
                            LaunchFallback.arm(SystemProbe.settingsFallbacks(appContext))
                            onOpen(SystemProbe.settingsIntent(appContext))
                        }
                        true
                    }
                    NativeKeyEvent.KEYCODE_TV_INPUT -> {
                        // Kids and Elders mode switches only to the inputs it shows, as tiles.
                        if (Restricted.active && !firmwareInputPanel) return@onPreviewKeyEvent true
                        // TCL's firmware opens its own input panel on this key; answering it here
                        // as well drew both panels at once (TCL MT5879, PR #334). With the parent
                        // switch off, consume the key instead of opening that panel from Aerial.
                        if (firmwareInputPanel) {
                            return@onPreviewKeyEvent !PolicyModeCoordinator.sourceEntriesAllowed()
                        }
                        if (!PolicyModeCoordinator.sourceEntriesAllowed()) return@onPreviewKeyEvent true
                        // With no inputs listed to Android, the key opens the TV's own input panel,
                        // as Control Center's Inputs button does: the key reached Aerial and only
                        // showed an empty Inputs page (Philips 75PUF6393/T3, TV838, MStar, Android
                        // 6, issue #1580, the reporter's log on 1.99).
                        vm.overlay = if (vm.sources.isEmpty() && SystemProbe.openInputPicker(appContext)) Overlay.None
                        else Overlay.ControlCenter(CcPage.Inputs)
                        true
                    }
                    else -> false
                }
            },
    ) {
        val navBottom = if (ProductTraits.isPhone) {
            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        } else 0.dp
        val screenW = maxWidth
        val screenH = maxHeight
        // PHONE-SEAM: the tablet's compact six-column drawer and fixed compact dock. Null on
        // phones and TV, keeping their old grid geometry untouched.
        val padDrawerSpec = remember(screenW, screenH, navBottom) {
            if (ProductTraits.isPhone) PhoneLayout.padDrawerSpec(screenW, screenH - navBottom) else null
        }
        val padDockSpec = remember(screenW, screenH, navBottom) {
            if (ProductTraits.isPhone) {
                PhoneLayout.padDockSpec(screenW, screenH - navBottom, minOf(screenW, screenH))
            } else null
        }
        // PHONE-SEAM: the pad drawer / fixed-dock mode (only the tablet shell; phone and TV keep
        // their old geometry and code paths).
        val padMode = padDockSpec != null && !Restricted.active
        val padDockKeys = if (padMode) vm.dockKeys else emptyList()
        val padDockCount = if (padMode) padDockKeys.count { key -> apps.any { it.key == key } } else 0
        val padFocusedRow = focusedRow
        val rows = if (padMode) {
            ((apps.size - padDockCount + columns - 1) / columns).coerceAtLeast(1)
        } else (apps.size + columns - 1) / columns
        // With a single row of apps the two-row layout would leave the bottom of the screen empty.
        // PHONE-SEAM: the phone launcher always shows one dock row; the rest live in the grid.
        val oneRow = ProductTraits.isPhone || AerialSettings.oneRowHome || rows <= 1
        // PHONE-SEAM: paged Home geometry (phone / tablet). The search box on 负一屏 and the
        // overlay field share this seat; the app pages and fixed dock cover every visible app
        // once, with no duplicates. Kept before [inGrid] so the phone paged shell never follows
        // the TV grid's focus scroll (which would frost the wallpaper when a tile is focused).
        val pagedContentTop = pillTop + phonePillSpec(pillTablet).height + 12.dp
        val pagedSpec = if (isPhone) {
            remember(screenW, screenH, navBottom, pagedContentTop) {
                PhoneLayout.homePageSpec(screenW, screenH - navBottom, pagedContentTop)
            }
        } else null
        val pagedHome = isPhone && pagedSpec != null
        // In two rows the second is on screen already: down to it stays on the shelf, under the
        // same picture and plate, and only the row after it goes into the grid (issue #633: the
        // grid's frosted picture flashed up on the way to an app in the second row).
        val inGrid = !pagedHome && padFocusedRow >= if (oneRow) 1 else 2
        // With every name shown, or on a child desktop where the focused app must be named on the
        // plate, the top row's names go on the glass plate, which grows to hold them.
        // PHONE-SEAM: the phone shell draws no glass plate (its names sit under the icons on the
        // wallpaper, matching the phone launcher), so the plate-only name room does not apply.
        val plateNames = AerialSettings.homePlate && !isPhone &&
            (AerialSettings.showAllNames || policyFocusNames)
        // PHONE-SEAM: no next-row peek on the phone; the hidden row stays at alpha 0 under the dock.
        val peek = AerialSettings.peekNextRow && !ProductTraits.isPhone
        val hasPlate = AerialSettings.homePlate && !isPhone
        val largeClock = AerialSettings.largeClock
        val clockRightNow = AerialSettings.clockRight
        val metrics = remember(screenW, screenH, navBottom, columns, oneRow, plateNames, peek, hasPlate, largeClock, clockRightNow, padDrawerSpec) {
            GridMetrics(screenW, screenH - navBottom, columns, oneRow, plateNames, peek, hasPlate, largeClock, clockRightNow, padDrawerSpec)
        }
        // PHONE-SEAM: the drawer grid ends above the fixed dock (or above the search box that
        // slides in over the dock), measured from the window bottom.
        val padClipHidden = if (padDockSpec != null) screenH - (padDockSpec.boxTop - 16.dp) else 0.dp
        val padClipShown = if (padDockSpec != null) {
            screenH - (padDockSpec.boxTop - 12.dp - LockDockSearchPillHeight - 8.dp)
        } else 0.dp
        // PHONE-SEAM: the pad search box slides in above the fixed dock (the phone keeps its
        // bottom seat). Both the box and its opened field use the same seat and drawer width.
        val phoneSearchBottom = phoneSearchBarBottom()
        val padSearchStart = if (padMode) padDrawerSpec?.x0 ?: metrics.margin else metrics.margin
        val padSearchWidth = if (padMode) {
            minOf(HomeSearchMaxWidth, padDrawerSpec?.rowWidth ?: (screenW - metrics.margin * 2))
        } else minOf(HomeSearchMaxWidth, screenW - metrics.margin * 2)
        val padSearchBottom = if (padMode && padDockSpec != null) {
            maxOf(screenH - (padDockSpec.boxTop - 12.dp), phoneSearchBottom)
        } else phoneSearchBottom
        // PHONE-SEAM: the larger phone / tablet pill pushes the shelf clock (and the weather line
        // under it) down; TV keeps the 80 dp clock top exactly.
        val clockTop = if (isPhone) {
            phoneShelfClockTop(metrics.clockY, pillTop, phonePillSpec(pillTablet).height)
        } else {
            metrics.clockY
        }
        val clockScale = phoneClockScale()
        // PHONE-SEAM: the "常用应用" block under the shelf clock. The apps after the dock row
        // fill it while the shelf is home; the grid below is unchanged. Child policy Home (the
        // active session) uses the same block; only legacy restricted (Kids / Elders) mode, TV
        // and short landscape phones go without one.
        // PHONE-SEAM: the pad drawer has its own six-column grid and independent fixed dock;
        // Home's favorites block stays on its legacy column count / geometry (5 portrait, 6
        // landscape) so it is unchanged by the drawer work.
        val favoritesColumns = if (padMode) PhoneLayout.favoritesColumns(screenW, screenH) else columns
        val favoritesRegion = phoneFavoritesRegion(
            isPhone = isPhone && !Restricted.active,
            windowWidth = screenW,
            usableHeight = screenH - navBottom,
            columns = favoritesColumns,
            tablet = pillTablet,
            landscape = screenW > screenH,
            shortLandscape = phoneShortLandscape(),
            clockTop = clockTop,
            clockScale = clockScale,
        )
        val collapsePx = with(density) { metrics.collapse.toPx() }
        val pagedSearchStart = pagedSpec?.x0 ?: metrics.margin
        val pagedSearchWidth = minOf(HomeSearchMaxWidth, screenW - pagedSearchStart * 2)

        // Into the grid as from one row: the first row whole at the top. Two rows go in a row
        // further down, from the second shelf row to the third, so they scroll a row less; scrolled
        // for the focused row itself, they opened on the first row cut in half under the pill.
        // The paged phone shell never scrolls this TV grid: the wallpaper stays sharp and the
        // focused tile never drives [scroll] into the frosted grid glass.
        val target = if (pagedHome) 0f else with(density) {
            metrics.scrollFor(if (inGrid) padFocusedRow - (metrics.shelfRows - 1) else 0, rows).toPx()
        }
        val lift by animateFloatAsState(
            with(density) { if (!pagedHome && padFocusedRow > 0 && !inGrid) metrics.shelfLift.toPx() else 0f },
            if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 280f), label = "shelf-lift",
        )
        val maxScroll = with(density) { metrics.scrollFor(rows - 1, rows).toPx() }.coerceAtLeast(0f)
        LaunchedEffect(maxScroll) { scroll.updateBounds(0f, maxScroll) }
        val pastShelf by remember(collapsePx) { derivedStateOf { scroll.value > collapsePx / 2 } }
        // PHONE-SEAM: whether Home holds anything the search can find. The policy and Hidden
        // filters already ran over both lists, so what the grid shows is what the search offers.
        val searchable = remember(apps, vm.folderApps) {
            apps.any { entry -> entry.folder?.let { vm.folderApps[it.id].orEmpty().isNotEmpty() } ?: true }
        }
        // PHONE-SEAM: the bottom search box slides in once the shelf has scrolled away and back
        // down when the clock returns, as on the child desktop.
        val searchBarRevealed by remember(searchable, collapsePx) {
            derivedStateOf { searchable && scroll.value >= collapsePx * 0.62f }
        }
        val decay = rememberSplineBasedDecay<Float>()

        // PHONE-SEAM: holding an icon on the phone home picks it up (iPad style) and the finger
        // moves it alone: every other tile holds its slot for the whole drag (owner report,
        // 2026-12-06, matching the reference launcher's recording — "目标app不动，只有从空隙
        // 过来的图标才会动"). Aiming the drawn icon onto a tile arms a fold, and the target pops
        // in place with a tick; a release on an app folds (the hold band decides), a release in
        // a gutter is a reorder into the slot under the finger. The order changes when the drop
        // lands, so the tiles shift only after the release. A hold that never travels opens the
        // app's menu on release.
        val appCount = apps.size
        val tileWpx = with(density) { metrics.tileW.toPx() }
        val tileHpx = with(density) { metrics.tileH.toPx() }
        // PHONE-SEAM: fingertip drift that still counts as resting on a tile while a fold waits
        // for its hover.
        val hoverSlopPx = with(density) { PhoneLayout.mergeHoverSlop.toPx() }
        // PHONE-SEAM: the drop area of one app — its icon plus the name under it. A tile is one
        // unit on the iPad and in AOSP Launcher3 (the item view spans the whole cell), so landing
        // on the name counts as landing on the app; the finger often ends there because the grab
        // point is not the lifted icon's centre.
        val cellHpx = with(density) { (metrics.tileH + PhoneLayout.nameRoom).toPx() }
        val canDragTiles = isPhone && moving == null && !Restricted.active && !AerialSettings.homeLocked &&
            !searchOpen
        var dragKey by remember { mutableStateOf<String?>(null) }
        var dragFrom by remember { mutableStateOf(-1) }
        // PHONE-SEAM: whether the current drag was picked up from the favorites shelf. Kept
        // until the drag gesture ends (the settle animation still belongs to the shelf) so the
        // grid tile does not draw a second copy.
        var dragFromFavorites by remember { mutableStateOf(false) }
        var dragBounds by remember { mutableStateOf<Rect?>(null) }
        var dragLive by remember { mutableStateOf(false) }
        // Plain state, not an Animatable: the finger's deltas and the edge scroll's
        // compensation are written in place. Two coroutines animating one Animatable would
        // cancel each other, and a cancelled snap that another one computed from a stale
        // position drops that move — the icon lagged the finger and landed a slot off.
        var dragPos by remember { mutableStateOf(Offset.Zero) }
        // PHONE-SEAM: where inside the tile the finger grabbed it. The lifted icon keeps that
        // point under the finger for the whole drag, so the finger is not the icon's centre and
        // where the tile was grabbed must not skew what a release means.
        var dragGrab by remember { mutableStateOf(Offset.Zero) }
        // PHONE-SEAM: the tile a position-armed fold is on; the tile pops and letting go folds
        // the two into a folder instead of reordering. -1 until the lifted icon is aimed at a
        // tile, and again once it slips off that tile's hysteresis band.
        var mergeHover by remember { mutableStateOf(-1) }
        // PHONE-SEAM: the folder a finger drag started inside, or null for a drag from Home.
        // The app leaves the folder on release; the folder popup stays composed (only faded) for
        // the whole gesture, because the dragged tile inside it owns the pointer coroutine.
        var dragFolder by remember { mutableStateOf<String?>(null) }
        // PHONE-SEAM: the folder app that follows the finger above everything, drawn at the root
        // so it can cross the popup's edge. Set only by a drag out of a folder.
        var dragGhost by remember { mutableStateOf<AppEntry?>(null) }
        // PHONE-SEAM: the popup card's window bounds, reported by PhoneFolderPopup. A finger
        // outside them has left the folder, as Launcher3 closes it when a drag exits the popup.
        var folderCardBounds by remember { mutableStateOf(Rect.Zero) }
        // PHONE-SEAM: whether the folder drag has been outside the card at least once. Leaving
        // is one-way for the rest of the gesture: the live geometry alone faded the popup back
        // in when the carried icon crossed the card's old place again, though the app had
        // already left the folder (owner report, 2026-12-05). Reset when a drag starts.
        var folderLeft by remember { mutableStateOf(false) }
        // PHONE-SEAM: the focus requester of the root ghost a folder drag draws.
        val ghostRequester = remember { FocusRequester() }
        val haptic = LocalHapticFeedback.current
        // PHONE-SEAM: the favorites overlay is shown while the shelf is home (scroll at most half
        // the shelf collapse, the same fence as pastShelf) or while one of its icons is being
        // dragged. The drop mapping follows [favoriteShelfShown]: once the grid has scrolled in
        // past half the collapse, the ordinary grid slots are the drop targets again. State
        // objects, because the drag callbacks read them after the gesture starts.
        val favoriteShelfShown = remember(favoritesRegion, collapsePx) {
            derivedStateOf { favoritesRegion != null && scroll.value <= collapsePx / 2f }
        }
        val favoriteDragActive = remember(favoritesRegion) {
            derivedStateOf { favoritesRegion != null && dragKey != null && dragFromFavorites }
        }
        LaunchedEffect(dragKey) { if (dragKey == null) dragFromFavorites = false }
        val favoriteStart = if (padMode) maxOf(favoritesColumns, padDockCount) else columns
        val favoriteCount = if (padMode && favoritesRegion != null) {
            minOf(favoritesRegion.count, (appCount - favoriteStart).coerceAtLeast(0))
        } else 0
        val favoriteEnd = if (padMode) favoriteStart + favoriteCount else
            if (isPhone && favoritesRegion != null) columns + favoritesRegion.count else columns
        val favoriteKeys = if (padMode) {
            (favoriteStart until favoriteEnd).mapTo(HashSet()) { apps.getOrNull(it)?.key ?: "" }
        } else emptySet()
        // PHONE-SEAM: the top-left of a favorite-slot apps index (favoriteStart until favoriteEnd)
        // in content coordinates, or null for any other index.
        fun favoriteSlotAt(index: Int): Offset? {
            val region = favoritesRegion ?: return null
            val start = if (padMode) favoriteStart else columns
            val end = if (padMode) favoriteEnd else appCount
            if (index < start || index >= end) return null
            val (x, y) = region.slot(index - start) ?: return null
            return with(density) { Offset(x.toPx(), y.toPx()) }
        }
        // PHONE-SEAM: a dock slot on the pad lives in fixed window coordinates; drag positions
        // are stored in content coordinates (screen + scroll + shelf lift), so convert by adding
        // the current scroll and lift, exactly as the grid layer does in reverse.
        fun padDockSlotAt(index: Int): Offset {
            val spec = padDockSpec ?: return Offset.Zero
            val count = padDockCount.coerceAtLeast(1)
            val (x, y) = spec.slotTopLeft(index.coerceIn(0, count - 1), count)
            return with(density) {
                Offset(x.toPx(), y.toPx() + scroll.value + lift)
            }
        }
        fun slotAt(index: Int): Offset {
            val at = index.coerceIn(0, (appCount - 1).coerceAtLeast(0))
            if (padMode) {
                if (at < padDockCount && padDockSpec != null) return padDockSlotAt(at)
                if (favoritesRegion != null && favoriteShelfShown.value) {
                    favoriteSlotAt(at)?.let { return it }
                }
                val local = (at - padDockCount).coerceAtLeast(0)
                val (x, y) = metrics.slot(local, onTop = !inGrid)
                return with(density) { Offset(x.toPx(), y.toPx()) }
            }
            if (isPhone && favoritesRegion != null && favoriteShelfShown.value) {
                favoriteSlotAt(at)?.let { return it }
            }
            val (x, y) = metrics.slot(at, onTop = !inGrid)
            return with(density) { Offset(x.toPx(), y.toPx()) }
        }
        /** PHONE-SEAM: the pad's nearest drop target among the fixed dock and the visible items. */
        fun padNearestIndex(point: Offset, shelfOnly: Boolean): Int {
            val spec = padDockSpec ?: return -1
            val region = favoritesRegion
            var best = -1
            var bestDist = Float.MAX_VALUE
            val tilePx = with(density) { spec.tile.toPx() }
            val half = tilePx / 2f
            val dockLift = scroll.value + lift
            fun consider(index: Int, cx: Float, cy: Float) {
                val dx = cx - point.x
                val dy = cy - point.y
                val d = dx * dx + dy * dy
                if (d < bestDist) {
                    bestDist = d
                    best = index
                }
            }
            val liftPx = lift
            val pointScreenY = point.y - scroll.value - liftPx
            val inDockBand = spec.isOnBand(
                with(density) { pointScreenY.toDp() },
            )
            if (inDockBand && padDockCount > 0) {
                val x0 = with(density) { spec.groupX0(padDockCount).toPx() }
                val pitch = with(density) { spec.pitchX.toPx() }
                val y = with(density) { spec.top.toPx() } + dockLift + half
                for (i in 0 until padDockCount) consider(i, x0 + pitch * i + half, y)
            }
            val onShelf = region != null && (shelfOnly || favoriteShelfShown.value)
            if (onShelf && region != null) {
                val favTilePx = with(density) { region.tile.toPx() }
                val favHalf = favTilePx / 2f
                for (s in 0 until favoriteCount) {
                    val (fx, fy) = region.slot(s) ?: continue
                    consider(
                        favoriteStart + s,
                        with(density) { fx.toPx() } + favHalf,
                        with(density) { fy.toPx() } + favHalf,
                    )
                }
                return best
            }
            if (inDockBand) return best
            for (g in padDockCount until appCount) {
                val local = g - padDockCount
                val (x, y) = metrics.slot(local, onTop = !inGrid)
                consider(g, with(density) { x.toPx() } + half, with(density) { y.toPx() } + half)
            }
            return best
        }
        // PHONE-SEAM: the shelf drop index nearest to [point] (content px): the dock row plus the
        // favorites block while it is shown, otherwise the full grid.
        fun shelfNearestSlot(point: Offset): Int {
            val region = favoritesRegion ?: return -1
            if (padMode) return padNearestIndex(point, shelfOnly = true)
            return with(density) {
                region.nearestIndex(point.x.toDp().value, point.y.toDp().value, appCount)
            }
        }
        /** PHONE-SEAM: nearest drop target for the pad drawer/dock or the old phone grid. */
        fun nearestHomeSlot(point: Offset): Int =
            if (padMode) padNearestIndex(point, shelfOnly = false)
            else metrics.nearestSlot(point, appCount, !inGrid, density)
        // PHONE-SEAM: the drop target under [point] while the favorites shelf is home.
        fun shelfDropNear(point: Offset): Int? =
            if (isPhone && favoritesRegion != null && favoriteShelfShown.value) shelfNearestSlot(point) else null
        fun startPhonePick(app: AppEntry, index: Int, bounds: Rect?, grab: Offset, fromFavorites: Boolean) {
            if (dragKey != null) return
            dragBounds = bounds
            dragKey = app.key
            dragFrom = index
            dragFromFavorites = fromFavorites
            dragGrab = grab
            dragLive = true
            // PHONE-SEAM: a drag on the favorites shelf has no grid focus change of its own; the
            // focus-follow scroll must stay where the finger left it instead of snapping to a
            // previously focused grid row (which would jump to the bottom search box).
            dragScrolled = fromFavorites || (padMode && index < padDockCount)
            mergeHover = -1
            val start = slotAt(index)
            dragPos = start
            PhoneMoveLog.i(
                "home pick key=${app.key} index=$index slot=$start " +
                    "grab=$grab tile=${metrics.tileW}x${metrics.tileH} " +
                    "cellH=${metrics.tileH + PhoneLayout.nameRoom} cols=$columns " +
                    "rows=${(appCount + columns - 1) / columns} " +
                    "screen=${screenW}x${screenH} nav=$navBottom " +
                    "topRowY=${metrics.topRowY} restY=${metrics.restY} " +
                    "pitchY=${metrics.pitchY} scroll=${scroll.value} " +
                    "maxScroll=$maxScroll lift=$lift oneRow=$oneRow inGrid=$inGrid " +
                    "fav=$fromFavorites",
            )
        }
        // PHONE-SEAM: the finger in the slots' content coordinates: the lifted icon's top-left
        // plus the point it was grabbed by. The shelf lift (and the scroll) move the finger and
        // every slot together, so they cancel out of the comparisons below.
        fun fingerNow(): Offset = dragPos + dragGrab
        /** PHONE-SEAM: whether the pad finger sits in the fixed dock band (window coordinates). */
        fun padFingerInDockBand(): Boolean {
            val spec = padDockSpec ?: return false
            val finger = fingerNow()
            val screenY = finger.y - scroll.value - lift
            return screenY >= with(density) { spec.bandTop.toPx() } &&
                screenY <= with(density) { spec.bandBottom.toPx() }
        }
        // PHONE-SEAM: whether a drag from inside the folder has left its card, in window
        // coordinates: the popup reports window bounds, while the drag lives in the grid's
        // content coordinates, where the shelf lift and the scroll move both planes together.
        val folderExitSlop = with(density) { PhoneLayout.mergeSlop.toPx() }
        val folderDragOut = derivedStateOf {
            if (dragFolder == null || folderCardBounds.width <= 0f) false
            else {
                val fingerWindow = fingerNow() - Offset(0f, lift + scroll.value)
                !folderCardBounds.inflate(folderExitSlop).contains(fingerWindow)
            }
        }
        // The popup and the release read the one-way value: once out, the card stays hidden and
        // the Home tiles behind its old place are ordinary drop targets.
        val folderAway = derivedStateOf { folderDragOut.value || folderLeft }
        // The slot under the finger: the nearest slot centre, where a drop lands. While the
        // favorites shelf is home, its dock row and favorites block are the candidate slots.
        val dragTo = remember(metrics, inGrid, appCount, density, favoritesRegion, isPhone, padMode, padDockSpec, padDockCount, favoriteStart, favoriteEnd) {
            derivedStateOf {
                if (dragKey == null || dragFrom !in 0 until appCount) -1
                else shelfDropNear(fingerNow()) ?: nearestHomeSlot(fingerNow())
            }
        }
        // PHONE-SEAM: the tile a release would fold into, or -1. A fold needs the lifted icon to
        // sit on the target icon: releasing anywhere on a tile's cell (icon and name) used to
        // group the two, which made an app dragged out of a folder fold into a neighbour by
        // accident (owner report, 2026-12-05). Anything short of that is a plain move to the
        // nearest slot — a gutter is a move, as in AOSP Launcher3's Workspace.onDrop, and a
        // folder tile only ever moves. A Home drag judges the icon as drawn ([movingScale]); a
        // drag out of a folder keeps the shared base-tile rule.
        fun folderTargetAt(
            fraction: Float = PhoneLayout.homeMergeEntryFraction,
            movingScale: Float = PhoneLayout.dragLiftScale,
        ): Int {
            val key = dragKey ?: return -1
            val from = dragFrom
            val folder = dragFolder
            if (folder == null) {
                val dragged = apps.firstOrNull { it.key == key } ?: return -1
                if (dragged.folder != null) return -1
            } else if (!folderAway.value) {
                // The icon has not left the card yet: the tiles under it are not the drop's target.
                return -1
            }
            val centre = Offset(dragPos.x + tileWpx / 2f, dragPos.y + tileHpx / 2f)
            val onShelf = isPhone && favoritesRegion != null && favoriteShelfShown.value
            val to = if (onShelf) shelfNearestSlot(centre) else nearestHomeSlot(centre)
            if (to !in apps.indices) return -1
            // PHONE-SEAM: the favorites shelf folds exactly like the drawer grid (2026-12-25):
            // a drop on another app or an existing folder forms/joins a folder.
            // A drag within Home never folds a tile into its own slot; an app out of a folder
            // may land on any Home tile except the folder it came from, which is a return.
            if (folder == null && to == from) return -1
            if (folder != null && apps[to].key == FOLDER_KEY_PREFIX + folder) return -1
            val overlap = PhoneLayout.iconOverlapFraction(
                dragPos, slotAt(to), tileWpx, tileHpx, movingScale,
            )
            return if (overlap >= fraction) to else -1
        }
        fun movePhonePick(key: String, delta: Offset) {
            if (dragKey == key) {
                dragPos += delta
                PhoneMoveLog.throttled("home-move-$key", 200) {
                    "home move key=$key delta=$delta pos=$dragPos " +
                        "finger=${fingerNow()} scroll=${scroll.value} " +
                        "to=${dragTo.value} " +
                        "merge=${folderTargetAt()} lift=$lift"
                }
            } else {
                PhoneMoveLog.throttled("home-miss-$key", 500) {
                    "home move ignored key=$key dragKey=$dragKey"
                }
            }
        }
        // PHONE-SEAM: whether the finger lines up, vertically, with any row of tiles (icons and
        // their names). An icon held over the rows is aiming at the grid — to fold into a tile or
        // to swap with one — so the edge scroll leaves the grid alone there; the finger has to be
        // in an open gap (above the first row, below the last one, or between rows) to scroll it.
        fun fingerOnARow(finger: Offset): Boolean {
            val slop = with(density) { PhoneLayout.mergeSlop.toPx() }
            if (padMode) {
                val drawerCount = (appCount - padDockCount).coerceAtLeast(0)
                val rows = (drawerCount + columns - 1) / columns
                for (row in 0 until rows) {
                    val local = row * columns
                    if (local >= drawerCount) break
                    val (x, yDp) = metrics.slot(local, onTop = !inGrid)
                    val y = with(density) { yDp.toPx() }
                    if (finger.y >= y - slop && finger.y <= y + cellHpx + slop) return true
                }
                return false
            }
            val rows = (appCount + columns - 1) / columns
            for (row in 0 until rows) {
                val y = slotAt(row * columns).y
                if (finger.y >= y - slop && finger.y <= y + cellHpx + slop) return true
            }
            return false
        }
        // The tile a folder drag is aimed at for a fold, or -1. Only a drag out of a folder reads
        // this: the fragment under the finger is at its base size, so it keeps the original
        // base-tile aim. A Home drag arms in its own effect below, on the drawn icon and with
        // the hover fallback, so this does not recompose the grid on every dragged pixel.
        val mergeTarget = if (dragFolder != null) {
            folderTargetAt(PhoneLayout.mergeOverlapFraction, 1f)
        } else {
            -1
        }
        // PHONE-SEAM: a drag out of a folder pops its target at once — the immediate pop and the
        // 180 ms tick it always had. The target comes from the composition because the pop
        // follows the finger as it moves across Home.
        LaunchedEffect(dragLive, dragKey, dragFolder, mergeTarget) {
            if (!dragLive || dragKey == null || dragFolder == null) return@LaunchedEffect
            mergeHover = mergeTarget
            if (mergeTarget !in apps.indices) return@LaunchedEffect
            delay(180)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (!ProductTraits.isPhone) Sounds.select()
        }
        // PHONE-SEAM: position decides a Home fold. Aiming the drawn icon onto a tile arms it at
        // once: every other tile has held its slot for the whole drag, so the target is exactly
        // under the icon when it pops and ticks. Just short of that, resting the icon on the
        // tile's edge for a moment arms it too — the owner's merge landing was a hair under the
        // instant threshold, and a fingertip does not land dead on a line. Once armed it stays
        // so until the icon slips below PhoneLayout.homeMergeReleaseFraction of the target, so a
        // small drift does not flicker between fold and reorder; a release in a gutter stays a
        // reorder. This effect is not keyed on the target: the hysteresis has to survive the aim
        // crossing a tile edge. A folder drag is handled by the effect above instead.
        LaunchedEffect(dragLive, dragKey, dragFolder) {
            if (dragKey == null) {
                mergeHover = -1
                return@LaunchedEffect
            }
            if (!dragLive || dragFolder != null) return@LaunchedEffect
            mergeHover = -1
            var armed = -1
            var hoverAnchor: Offset? = null
            var hoverJob: Job? = null
            fun arm(target: Int, hovered: Boolean) {
                armed = target
                mergeHover = target
                hoverJob?.cancel()
                hoverAnchor = null
                PhoneMoveLog.i(
                    "home arm key=$dragKey target=$target targetKey=${apps[target].key} " +
                        "hover=$hovered pos=$dragPos finger=${fingerNow()}",
                )
                // PHONE-SEAM: while an edge scroll is paging the grid, the target under the
                // icon changes frame by frame; the child desktop stays silent there, and so
                // does this one. A cue still plays when the icon is aimed at a tile without
                // the grid moving (the merge feedback itself is unchanged).
                if (SystemClock.uptimeMillis() - lastEdgeScrollAtMs[0] >= 250L) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!ProductTraits.isPhone) Sounds.select()
                }
            }
            snapshotFlow { dragPos }.collect { pos ->
                val entry = folderTargetAt()
                val held = armed >= 0 &&
                    PhoneLayout.iconOverlapFraction(
                        dragPos, slotAt(armed), tileWpx, tileHpx, PhoneLayout.dragLiftScale,
                    ) >= PhoneLayout.homeMergeReleaseFraction
                val next = when {
                    held -> armed
                    entry >= 0 -> entry
                    else -> -1
                }
                if (next != armed) {
                    armed = next
                    mergeHover = next
                    hoverJob?.cancel()
                    hoverAnchor = null
                    if (next < 0) return@collect
                    arm(next, hovered = false)
                }
                if (armed >= 0) return@collect
                // Not armed: resting the drawn icon on a tile's edge for a moment folds it too,
                // so a fingertip that stops a few dp short of the instant aim still works.
                val soft = folderTargetAt(
                    PhoneLayout.homeMergeHoverFraction,
                    PhoneLayout.dragLiftScale,
                )
                if (soft < 0) {
                    hoverJob?.cancel()
                    hoverJob = null
                    hoverAnchor = null
                    return@collect
                }
                val anchor = hoverAnchor
                if (anchor != null && (pos - anchor).getDistance() <= hoverSlopPx) return@collect
                hoverJob?.cancel()
                hoverAnchor = pos
                hoverJob = launch {
                    delay(PhoneLayout.mergeHoverMillis)
                    if (armed >= 0) return@launch
                    if ((dragPos - pos).getDistance() > hoverSlopPx) return@launch
                    val target = folderTargetAt(
                        PhoneLayout.homeMergeHoverFraction,
                        PhoneLayout.dragLiftScale,
                    )
                    if (target < 0) return@launch
                    arm(target, hovered = true)
                }
            }
        }
        /** Puts the picked-up icon back where it came from, without dropping it anywhere. */
        fun cancelPhoneDrag(key: String) {
            if (dragKey != key) return
            val from = dragFrom
            PhoneMoveLog.i(
                "home cancel key=$key from=$from pos=$dragPos finger=${fingerNow()} " +
                    "scroll=${scroll.value} maxScroll=$maxScroll lift=$lift folder=$dragFolder",
            )
            dragLive = false
            dragKey = null
            dragFrom = -1
            dragFolder = null
            dragGhost = null
            mergeHover = -1
            folderLeft = false
            if (from >= 0) dragPos = slotAt(from)
        }
        fun endPhoneDrag(key: String, moved: Boolean) {
            if (dragKey != key) return
            val from = dragFrom
            dragLive = false
            PhoneMoveLog.i(
                "home end key=$key moved=$moved from=$from pos=$dragPos finger=${fingerNow()} " +
                    "scroll=${scroll.value} maxScroll=$maxScroll lift=$lift dragTo=${dragTo.value} " +
                    "mergeHover=$mergeHover folder=$dragFolder exit=${folderDragOut.value}",
            )
            if (!moved) {
                // Held without travelling: the menu, exactly where the long press opened it.
                dragKey = null
                dragFrom = -1
                mergeHover = -1
                if (from >= 0) dragPos = slotAt(from)
                if (!Restricted.active && !vm.noteHomeLocked()) {
                    // A favorite's grid tile is hidden below the shelf, so closing its menu must
                    // not hand focus there (that would scroll the shelf away); focus stays where it was.
                    if (!dragFromFavorites) {
                        focusAfterOverlay = key
                        indexAfterOverlay = from.coerceAtLeast(0)
                    }
                    vm.overlay = Overlay.AppMenu(key, dragBounds ?: Rect.Zero)
                }
                return
            }
            // Let go while a tile is still armed as the fold target: fold the two into a folder.
            // A release in a gutter (or after slipping out of the hold band) is a reorder into
            // the hole under the icon. The icon settles onto the tile first, so the folder forms
            // where it visibly landed.
            val merge = if (
                mergeHover in apps.indices &&
                PhoneLayout.iconOverlapFraction(
                    dragPos, slotAt(mergeHover), tileWpx, tileHpx, PhoneLayout.dragLiftScale,
                ) >= PhoneLayout.homeMergeReleaseFraction
            ) mergeHover else -1
            if (merge in apps.indices && merge != from && apps[merge].key != key) {
                val targetKey = apps[merge].key
                PhoneMoveLog.i("home end merge key=$key onto=$targetKey slot=$merge")
                dragFrom = -1
                val start = dragPos
                val settle = slotAt(merge)
                scope.launch {
                    animate(
                        0f,
                        1f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                    ) { f, _ ->
                        dragPos = Offset(
                            start.x + (settle.x - start.x) * f,
                            start.y + (settle.y - start.y) * f,
                        )
                    }
                    mergeHover = -1
                    dragKey = null
                    vm.dropOnTile(key, targetKey)
                }
                return
            }
            mergeHover = -1
            val to = dragTo.value
            val target = if (to >= 0) to else from
            PhoneMoveLog.i(
                "home end move key=$key to=$to target=$target from=$from " +
                    (if (target >= 0) "targetKey=${apps.getOrNull(target)?.key}" else ""),
            )
            // The grid takes its new order at once; the icon settles into its slot from under
            // the finger, so it never snaps back to where the drag started.
            val shelfDrop = isPhone && favoritesRegion != null && favoriteShelfShown.value
            dragFrom = -1
            var settleAt: Offset? = null
            if (padMode) {
                val spec = padDockSpec!!
                val fromDock = from in 0 until padDockCount
                val inBand = padFingerInDockBand()
                val dockFull = padDockCount >= spec.maxSlots
                if (fromDock) {
                    if (inBand) {
                        if (to in 0 until padDockCount && to != from) {
                            vm.dockMove(key, apps[to].key)
                            settleAt = slotAt(to)
                        } else {
                            settleAt = slotAt(from)
                        }
                    } else if (to >= padDockCount && to != from) {
                        vm.dockRemoveTo(key, apps[to].key)
                        settleAt = slotAt(to)
                    } else if (to < 0) {
                        vm.dockRemoveToEnd(key)
                        val local = (appCount - padDockCount).coerceAtLeast(0)
                        val (x, y) = metrics.slot(local, onTop = false)
                        settleAt = with(density) { Offset(x.toPx(), y.toPx()) }
                    } else {
                        settleAt = slotAt(from)
                    }
                } else if (inBand) {
                    if (!dockFull) {
                        val newCount = (padDockCount + 1).coerceAtMost(spec.maxSlots)
                        val (sx, sy) = spec.slotTopLeft(newCount - 1, newCount)
                        settleAt = with(density) {
                            Offset(sx.toPx(), sy.toPx() + scroll.value + lift)
                        }
                        vm.dockAppend(key)
                    } else if (to in 0 until padDockCount && apps[to].key != key) {
                        vm.dockSwap(key, apps[to].key)
                        settleAt = slotAt(to)
                    } else {
                        settleAt = slotAt(from)
                    }
                } else if (to >= 0 && to != from) {
                    vm.dropMove(key, to)
                    settleAt = slotAt(to)
                }
            } else {
                if (target >= 0 && target != from) vm.dropMove(key, target)
                settleAt = slotAt(target)
            }
            // A favorite that stayed in the favorites block keeps settling through its overlay
            // tile; one dropped on the dock or in the grid row hands the settle to its real tile.
            val favRange = if (padMode) favoriteStart until favoriteEnd else columns until favoriteEnd
            if (dragFromFavorites && !(shelfDrop && target in favRange)) {
                dragFromFavorites = false
            }
            if (padMode && dragFromFavorites) dragFromFavorites = false
            val start = dragPos
            val settle = settleAt ?: slotAt(target)
            scope.launch {
                animate(
                    0f,
                    1f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                ) { f, _ ->
                    dragPos = Offset(
                        start.x + (settle.x - start.x) * f,
                        start.y + (settle.y - start.y) * f,
                    )
                }
                dragKey = null
            }
        }
        /** PHONE-SEAM: puts an app dragged out of the folder back on its tile inside it. */
        fun returnFolderDrag(key: String) {
            if (dragKey != key) return
            PhoneMoveLog.i(
                "home folder return pkg=$key pos=$dragPos finger=${fingerNow()} " +
                    "scroll=${scroll.value} exit=${folderDragOut.value}",
            )
            val start = dragPos
            val home = dragBounds?.let { Offset(it.left, it.top + scroll.value + lift) }
            dragFrom = -1
            // The drop means "stay": the card is back on screen at once, the app flies home.
            dragFolder = null
            mergeHover = -1
            if (home == null) {
                dragKey = null
                dragGhost = null
                return
            }
            scope.launch {
                animate(
                    0f,
                    1f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                ) { f, _ ->
                    dragPos = Offset(
                        start.x + (home.x - start.x) * f,
                        start.y + (home.y - start.y) * f,
                    )
                }
                dragGhost = null
                dragKey = null
            }
        }
        /**
         * PHONE-SEAM: letting go of an app picked up inside the open folder. A hold that never
         * travelled opens its menu with the folder under it; a drop back on the card or on the
         * folder's own tile leaves the app where it was (as AOSP Launcher3 returns an invalid
         * drop to its container); a drop on a Home tile folds into that folder, or makes one with
         * the app there; any other drop on Home takes the slot under the icon.
         */
        fun endFolderDrag(key: String, moved: Boolean) {
            if (dragKey != key) return
            val folder = dragFolder ?: return
            dragLive = false
            PhoneMoveLog.i(
                "home folder end pkg=$key moved=$moved folder=$folder pos=$dragPos " +
                    "finger=${fingerNow()} scroll=${scroll.value} exit=${folderDragOut.value}",
            )
            if (!moved) {
                // Held without travelling: the app's menu, the folder still open underneath.
                dragKey = null
                dragFrom = -1
                dragFolder = null
                dragGhost = null
                mergeHover = -1
                if (!Restricted.active && !vm.noteHomeLocked()) {
                    focusAfterOverlay = key
                    vm.overlay = Overlay.AppMenu(key, dragBounds ?: Rect.Zero, inFolder = folder)
                }
                return
            }
            if (!folderAway.value) {
                // The drag never left the card: the drop means "stay". Once it has left,
                // folderAway stays true, so a release back over the card's old place is an
                // ordinary Home drop rather than a silent return.
                returnFolderDrag(key)
                return
            }
            val finger = fingerNow()
            // Back on the folder's own tile, under finger or lifted icon, the app only returns.
            val sourceAt = apps.indexOfFirst { it.key == FOLDER_KEY_PREFIX + folder }
            val slop = with(density) { PhoneLayout.mergeSlop.toPx() }
            val onSource = sourceAt in apps.indices && (
                PhoneLayout.fingerOnTile(finger, slotAt(sourceAt), tileWpx, cellHpx, slop) ||
                    PhoneLayout.fingerOnTile(
                        Offset(dragPos.x + tileWpx / 2f, dragPos.y + tileHpx / 2f),
                        slotAt(sourceAt), tileWpx, cellHpx, slop,
                    )
                )
            if (onSource) {
                returnFolderDrag(key)
                return
            }
            val merge = folderTargetAt()
            val start = dragPos
            // The app has left the folder from here on; no second gesture reaches these states.
            dragFrom = -1
            PhoneMoveLog.i("home folder end merge=$merge finger=$finger")
            if (merge in apps.indices) {
                // Onto another tile: the folder it makes (or joins) takes the target's slot.
                val targetKey = apps[merge].key
                val settle = slotAt(merge)
                scope.launch {
                    animate(
                        0f,
                        1f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                    ) { f, _ ->
                        dragPos = Offset(
                            start.x + (settle.x - start.x) * f,
                            start.y + (settle.y - start.y) * f,
                        )
                    }
                    mergeHover = -1
                    dragKey = null
                    dragGhost = null
                    vm.dropOutOfFolderOnTile(key, targetKey)
                    vm.overlay = Overlay.None
                    // The card is already invisible; it stays composed through its exit so a
                    // frame of it cannot flash back over Home after the drop.
                    delay(220)
                    if (dragKey == null) dragFolder = null
                }
                return
            }
            // Open Home: the app takes the slot under the lifted icon.
            val to = shelfDropNear(finger) ?: nearestHomeSlot(finger)
            PhoneMoveLog.i("home folder drop pkg=$key to=$to")
            if (to !in apps.indices || apps[to].key == FOLDER_KEY_PREFIX + folder) {
                returnFolderDrag(key)
                return
            }
            if (padMode && (to < padDockCount || padFingerInDockBand())) {
                // PHONE-SEAM: carrying an app out of a folder onto the pad's fixed dock adds it
                // there; a full dock swaps it with the target dock tile instead.
                val spec = padDockSpec!!
                val dockFull = padDockCount >= spec.maxSlots
                val targetItem = apps.getOrNull(to)
                val targetKey = targetItem?.key
                val canSwap = dockFull && to in 0 until padDockCount && targetKey != null &&
                    targetKey != FOLDER_KEY_PREFIX + folder
                if (!dockFull || canSwap) {
                    val start = dragPos
                    val newCount = (padDockCount + 1).coerceAtMost(spec.maxSlots)
                    val settle = if (!dockFull) {
                        val (sx, sy) = spec.slotTopLeft(newCount - 1, newCount)
                        with(density) { Offset(sx.toPx(), sy.toPx() + scroll.value + lift) }
                    } else slotAt(to)
                    scope.launch {
                        animate(
                            0f, 1f,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                        ) { f, _ ->
                            dragPos = Offset(
                                start.x + (settle.x - start.x) * f,
                                start.y + (settle.y - start.y) * f,
                            )
                        }
                        mergeHover = -1
                        dragKey = null
                        dragGhost = null
                        if (!dockFull) vm.dockFromFolder(key)
                        else vm.dockSwapFromFolder(key, targetKey!!)
                        vm.overlay = Overlay.None
                        delay(220)
                        if (dragKey == null) dragFolder = null
                    }
                    return
                }
                returnFolderDrag(key)
                return
            }
            val settle = slotAt(to)
            scope.launch {
                animate(
                    0f,
                    1f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                ) { f, _ ->
                    dragPos = Offset(
                        start.x + (settle.x - start.x) * f,
                        start.y + (settle.y - start.y) * f,
                    )
                }
                mergeHover = -1
                dragKey = null
                dragGhost = null
                if (padMode) vm.dropOutOfFolderTo(key, apps[to].key)
                else vm.dropOutOfFolder(key, to)
                vm.overlay = Overlay.None
                delay(220)
                if (dragKey == null) dragFolder = null
            }
        }
        // The shelf returns as the focus moves; while an icon is picked up the finger owns the
        // scroll (only the edge scroll may move it), so the grid does not glide out from under
        // the icon mid-drag and bias where it lands.
        LaunchedEffect(target, dragged, dragLive) {
            if (pagedHome) {
                scroll.snapTo(0f)
                return@LaunchedEffect
            }
            if (dragged || dragLive) return@LaunchedEffect
            // PHONE-SEAM: a picked-up icon's edge scroll left the grid somewhere on release.
            // Retargeting to the focused row here sprang it back (usually to the bottom row the
            // icon came from); the finger's position stands until an explicit focus move.
            if (dragScrolled) return@LaunchedEffect
            if (reduced) scroll.snapTo(target)
            // A spring keeps its velocity when a quick second press retargets it mid-flight. At 170
            // a row took about 300 ms to get 90% of the way and half a second to settle.
            else scroll.animateTo(target, spring(dampingRatio = 1f, stiffness = 280f))
        }
        // A finger held near the top or bottom edge scrolls the grid while an icon is picked up;
        // the icon stays under the finger, because its content offset moves with the scroll
        // (the tiles draw at `content - scroll`, so the icon's own offset must grow by the same
        // amount the scroll grew). The scroll follows the drag position alone, like AOSP
        // Launcher3's scroll zones (Workspace's DragScroller); it used to stop whenever the
        // finger lined up with a row, because a release there folds into the tile (Launcher3's
        // Workspace.onDrop). On the phone a row fills almost the whole pitch (icon, name, a
        // narrow gutter), so that rule stalled the drag at the screen edge and the dock row —
        // row 0, scrolled off above the grid — could never be brought back down (`PhoneMove`
        // report, 2026-12-04). While a fold is armed the scroll holds still: the grid sliding
        // under the icon would drag the target out of the hold band and turn the release into a
        // move. Moving off the tile disarms the fold and the dwell starts again.
        LaunchedEffect(dragLive, maxScroll) {
            if (!dragLive) return@LaunchedEffect
            val edge = with(density) { 110.dp.toPx() }
            val speed = with(density) { 1000.dp.toPx() }
            val viewport = with(density) { (maxHeight - navBottom).toPx() }
            val dwell = 400_000_000L
            var inZoneSince = -1L
            var lastState = ""
            var lastLog = 0L
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                // PHONE-SEAM: a drag from the folder may scroll Home only once it has left the
                // card; while the finger is still over the popup, the popup owns the finger.
                // One-way: after an exit the card is gone, so its old place no longer blocks.
                val folderBlocked = dragFolder != null && !folderAway.value
                // The finger, not the lifted icon: the shelf lift moves icon and finger together.
                val centre = dragPos.y + dragGrab.y - lift - scroll.value
                val direction = when {
                    centre < edge -> -((edge - centre) / edge)
                    centre > viewport - edge -> (centre - (viewport - edge)) / edge
                    else -> 0f
                }.coerceIn(-1f, 1f)
                val onRow = fingerOnARow(fingerNow())
                // The child desktop's port (PhoneLockDesktop) deliberately keeps scrolling at an
                // edge even when a fold target sits under the lifted icon: a phone row fills
                // almost the whole pitch, so an armed fold used to stall the grid at the top
                // edge (the dock row could not be reached). The release still folds into the
                // tile under the icon; only the scroll is not gated. Keep both shells the same.
                // TEMPORARY (vivo top-edge report): every decision the scroll makes is repeated
                // on a change and once a second while the finger is at an edge, so a gesture
                // that stalls in the edge zone says why — folder overlay, dwell, or clamp.
                // `onRow` is logged but does not gate the scroll either.
                val state = when {
                    folderBlocked -> "folder"
                    direction == 0f -> "idle"
                    inZoneSince < 0L -> "enter"
                    now - inZoneSince < dwell -> "dwell"
                    else -> "scroll"
                }
                if (state != lastState || (direction != 0f && now - lastLog > 1_000_000_000L)) {
                    PhoneMoveLog.i(
                        "home edge state=$state centre=${with(density) { centre.toDp() }}dp " +
                            "dir=$direction onRow=$onRow finger=${fingerNow()} " +
                            "scroll=${scroll.value} maxScroll=$maxScroll lift=$lift " +
                            "inZoneMs=${if (inZoneSince < 0L) -1 else (now - inZoneSince) / 1_000_000} " +
                            "viewport=${with(density) { viewport.toDp() }}dp merge=$mergeHover",
                    )
                    lastState = state
                    lastLog = now
                }
                if (folderBlocked) {
                    inZoneSince = -1L
                    continue
                }
                if (direction == 0f) {
                    inZoneSince = -1L
                    continue
                }
                if (inZoneSince < 0L) {
                    inZoneSince = now
                    continue
                }
                if (now - inZoneSince < dwell) continue
                val next = (scroll.value + direction * speed * dt).coerceIn(0f, maxScroll)
                val applied = next - scroll.value
                if (applied == 0f) {
                    PhoneMoveLog.throttled("home-edge-clamp", 500) {
                        "home edge clamp scroll=${scroll.value} maxScroll=$maxScroll " +
                            "dir=$direction centre=${with(density) { centre.toDp() }}dp"
                    }
                    continue
                }
                PhoneMoveLog.throttled("home-edge-scroll", 150) {
                    "home edge scroll applied=${with(density) { applied.toDp() }}dp " +
                        "scroll=${scroll.value} dir=$direction " +
                        "centre=${with(density) { centre.toDp() }}dp"
                }
                scroll.snapTo(next)
                dragPos += Offset(0f, applied)
                dragScrolled = true
                lastEdgeScrollAtMs[0] = SystemClock.uptimeMillis()
            }
        }

        // The folder open, or under its app's menu.
        val openFolder = (overlay as? Overlay.Folder)?.id ?: (overlay as? Overlay.AppMenu)?.inFolder
        val folderOpen = overlay is Overlay.HiddenApps || openFolder != null
        // PHONE-SEAM: the phone Control Center is now a small top-right popup; the TV stand-in
        // picture (which hides Home while its whole-screen panel is up) would leave only the
        // wallpaper behind it on a phone, so keep Home drawn and drop the extra veil there.
        val ccOpen = overlay is Overlay.ControlCenter && !isPhone
        var sheetIn by remember { mutableStateOf(false) }
        var sheetWarm by remember { mutableStateOf(false) }
        // Folders open on Home frosted, as on tvOS; Control Center keeps Home sharp, dimmed.
        // PHONE-SEAM: the phone folder is a popup over Home, not a full screen (as AOSP
        // Launcher3's PopupContainer): Home stays sharp under it and the popup's own scrim dims
        // it, so an app can be dragged out of the folder onto the grid it is dropped on.
        val frostHome = folderOpen && (!isPhone || overlay is Overlay.HiddenApps)
        val backdropFrost by animateFloatAsState(
            if (frostHome) 1f else 0f,
            tween(320, easing = Motion.EaseOut), label = "backdrop-frost",
        )
        val backdropVeil by animateFloatAsState(
            if (ccOpen) 1f else 0f,
            tween(320, easing = Motion.EaseOut), label = "backdrop-veil",
        )
        // With Control Center open, Home is still: once the panel is in, a picture of it stands in
        // for it, one full-screen image a frame instead of every tile again under the panel
        // (MiTV-MFTR0: GPU 18-21 ms a frame drawing Home under it, as against 9-15 ms frosted).
        // Taken again now and then for the clock. Not before Android 7: on Android 6 the picture's
        // ImageReader surface leaves a RenderNode that the finalizer thread later frees together
        // with GPU layers, and hwui aborts with "Wrong thread!" (MiTV4-ANSM0, Android 6.0.1,
        // issue #466: the reporter rebuilt the same steps in a small app and got the same 16 frames).
        val homeLayer = rememberGraphicsLayer()
        var homeShot by remember { mutableStateOf<ImageBitmap?>(null) }
        // PHONE-SEAM: true while the phone paged desktop draws its full-screen blurred long-press
        // snapshot. The snapshot already contains this top-right pill (blurred), so the live pill
        // is hidden for as long as the snapshot covers the screen (and returns as soon as the
        // drag starts, because the snapshot is removed in that same recomposition).
        var phoneBlurSnapshotShown by remember { mutableStateOf(false) }
        LaunchedEffect(ccOpen) {
            homeShot = null
            if (!ccOpen || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return@LaunchedEffect
            delay(HOME_SHOT_AFTER_MS)
            while (true) {
                homeShot = runCatching { homeLayer.toImageBitmap() }.getOrNull()
                delay(HOME_SHOT_EVERY_MS)
            }
        }

        val ambientApp = apps.getOrNull(focusedIndex) ?: apps.firstOrNull()

        // PHONE-SEAM: the bottom search box is out only when Home is in its grid with nothing
        // over it. The box's seat is also the grid's bottom edge: the rows are cut there while
        // it is out, so no icon or name shows under the glass (the phone's own launcher keeps
        // its grid above the search box the same way). Both the clip and the box read this.
        val searchBarShown = isPhone && searchBarRevealed && !phoneShortLandscape() &&
            overlay == Overlay.None && moving == null && dragKey == null && kidsLock == null &&
            !searchOpen

        val dragState = rememberDraggableState { delta ->
            dragged = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) { scroll.snapTo(scroll.value - delta) }
        }
        // A moving wallpaper's film, under everything; it moves only on the shelf with nothing
        // over it (in two rows the second row too, which is on screen over the same film, issue
        // #810); the owner's videos there only once Home is still unless set to keep moving.
        // Beside Home rather than in it: Home is not drawn (alpha 0) under a whole frost or once
        // its picture stands in under Control Center, and a SurfaceView in a layer that is not
        // drawn cuts no hole in the window, so the paused film showed as the window's black
        // (Xiaomi MiTV-MFTR0, the aerial wallpaper under Control Center).
        val filmMoves = !policyActive && vm.filmFront && !vm.screenOff && overlay == Overlay.None && !vm.screensaverVisible &&
            !pastShelf && !inGrid && moving == null
        val sourceInput = Wallpapers.sourceInput
        // Nothing over Home blurs it: a paused film stays (why: at LiveWallpaper below).
        val filmStandsIn = overlay == Overlay.None || overlay is Overlay.ControlCenter || overlay is Overlay.Wallpaper ||
            overlay is Overlay.About || (overlay is Overlay.AppMenu && overlay.inFolder == null)
        when {
            // The child session's film replaces every Home film. Its player stays composed while
            // the screensaver shows but is released there, so only the screensaver decodes.
            policyActive -> policyWallpaper?.let {
                PolicyHomeFilm(it, active = !vm.screensaverVisible)
            }
            Wallpapers.selectedId == Wallpapers.LIVE -> LiveWallpaper(
                moving = filmMoves,
                keep = vm.filmFront && (!vm.screensaverVisible || filmSaver),
                cover = filmCover,
                hold = filmSaver && vm.filmFront,
                // Control Center, Personalize and an app's menu on Home leave Home sharp (dimmed,
                // above the sheet, beside the menu): the paused film stays. Swapped for its picture
                // there, the background jumped (another plane and processing; a key frame a second
                // off where the exact frame did not decode, Xiaomi MiTV-MFTR0 and TCL MT5879); the
                // menu flashed so as it opened (the owner, MFTR0). In a folder Home is frosted.
                standIn = filmStandsIn,
                panel = overlay != Overlay.None,
                otherFormatSaver = vm.screensaverVisible && !filmSaver && Wallpapers.screensaver == ScreensaverMode.Aerial &&
                    !AerialFormats.screensaverCarriesWallpaper(appContext),
                lastInputAt = { vm.lastInputAt },
                live = liveFilm,
            )
            // Anew for each choice, so another of the owner's videos does not keep the last one's player.
            Wallpapers.isVideo() -> key(Wallpapers.selectedId) {
                VideoWallpaper(
                    moving = filmMoves,
                    keep = vm.filmFront && (!vm.screensaverVisible || filmSaver),
                    hold = filmSaver && vm.filmFront,
                    home = homeVideo,
                    standIn = filmStandsIn,
                    lastInputAt = vm.lastInputAt,
                    cover = filmCover,
                    behindApp = !vm.filmFront,
                )
            }
            sourceInput != null -> SourceWallpaper(sourceInput, show = vm.resumed && !vm.screensaverVisible, cover = filmCover)
        }
        Box(
            Modifier
                .fillMaxSize()
                .draggable(
                    dragState,
                    Orientation.Vertical,
                    enabled = gridEnabled && rows > 1 && pagedSpec == null,
                    onDragStopped = { velocity ->
                        if (!reduced) scroll.animateDecay(-velocity, decay)
                    },
                )
                // While moving an app, a tap on empty space ends the move, as OK does.
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { if (movingNow != null) vm.endMove() },
                    )
                }
                .graphicsLayer {
                    // Under the frost or an opaque screensaver, Home is not drawn at all: on MFTR0
                    // drawing the occluded backdrop, plate and tiles underneath PhotoSaver doubled GPU cost.
                    alpha = if (backdropFrost > 0.999f || homeShot != null || saverOpaque) 0f else 1f
                }
                // Recorded while Control Center is open, for the picture that stands in for Home.
                .drawWithContent {
                    if (ccOpen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        homeLayer.record { this@drawWithContent.drawContent() }
                        drawLayer(homeLayer)
                    } else if (sheetIn) {
                        // Under Personalize's settled sheet, only what shows above it.
                        clipRect(bottom = size.height - SheetCovers.toPx()) { this@drawWithContent.drawContent() }
                    } else drawContent()
                },
        ) {
            // The glass plate under the top row (tvOS 26), the row's full width however few apps
            // there are, which sit at its left: sized to three apps it read as a stray panel (#284).
            // In two rows it holds both: under the top row alone, the second sat beside it on the
            // bare wallpaper, as if left off the shelf.
            val plate = if (apps.isEmpty() || !AerialSettings.homePlate || isPhone) null else with(density) {
                val second = if (metrics.shelfRows > 1) metrics.shelfSecond else 0.dp
                Rect(
                    (metrics.margin - PlatePadH).toPx(),
                    (metrics.topRowY - PlatePadV).toPx(),
                    (metrics.margin + metrics.pitchX * (columns - 1) + metrics.tileW + PlatePadH).toPx(),
                    (metrics.topRowY + metrics.tileH + PlatePadV + metrics.firstGap + second).toPx(),
                )
            }
            // Another wallpaper chosen: nothing shows through until the new one has a frame.
            LaunchedEffect(Wallpapers.selectedId) { filmCover.snapTo(0f) }
            // The aerial film's own glass for the grid: the one playing or stopped, else the one
            // the picture was taken from.
            val pictureClip = remember(Wallpapers.backdrop) { Wallpapers.livePictureSpot()?.first }
            val clip = if (!policyActive && Wallpapers.selectedId == Wallpapers.LIVE) {
                liveFilm.film?.id ?: pictureClip
            } else null
            LaunchedEffect(clip) { Wallpapers.showClipGlass(clip) }
            val clipGlass = Wallpapers.clipGlass?.takeIf { it.first == clip }?.second
            HomeBackground(
                // The chosen wallpaper; in "Follow App" mode, light from the focused app. An
                // active child session replaces all of it with the lock role's still.
                backdrop = if (policyActive) policyWallpaper?.image
                    else Wallpapers.backdrop ?: ambientApp?.art?.backdrop,
                frosted = if (policyActive) policyWallpaper?.frosted
                    else Wallpapers.frosted.takeIf { Wallpapers.backdrop != null },
                plate = plate,
                scroll = { scroll.value },
                collapse = collapsePx,
                cover = when {
                    !policyActive -> ({ filmCover.value })
                    // The film's player is released under a screensaver; the poster is the picture.
                    vm.screensaverVisible -> ({ 0f })
                    else -> policyWallpaper?.cover ?: ({ 0f })
                },
                // An input's picture gets the shade a picture has; in the grid it gives way to the
                // glass, as any wallpaper does (it cannot be blurred). Not a film, moving or not
                // (the owner, 2026-10-29): since the aerial wallpaper keeps moving under keys
                // (Wallpapers.keepsMoving) it was still shaded here, a full-screen draw each frame
                // (Xiaomi MiTV-MFTR0: GPU 9.8 -> 6.9 ms a frame moving focus over the film).
                shadeMoving = !policyActive && sourceInput != null,
                filmStopped = if (policyActive) ({ 0f }) else ({ filmStopped }),
                toSaver = { if (policyActive) 0f else toSaver.value },
                filmGlass = if (policyActive) null
                    else (Wallpapers.filmFrost ?: Wallpapers.frosted)
                        .takeIf { Wallpapers.moves() && Wallpapers.backdrop != null },
                saverImage = if (policyActive) null else saverImage,
                saverReveal = { saverReveal.value },
                saverPush = { saverPush.value },
                lift = { lift },
                wallpaper = if (policyActive) "policy:child" else Wallpapers.selectedId,
                glassAwaitsStop = !policyActive && Wallpapers.selectedId == Wallpapers.LIVE && clipGlass == null,
                gridGlass = if (policyActive) null else clipGlass,
            )

            // Before Android 7 there is no picture of Home under Control Center (issue #466), so the
            // GPU draws every tile again under the panel each frame. Lite there once let the clock and
            // tiles fade out under the veil; Home looked gone behind the panel (issue #823), so they stay.
            if (!isPhone) {
            Box(
                Modifier
                    .fillMaxSize()
                    // PHONE-SEAM: while the bottom search box is out, the grid ends at its top
                    // edge instead of scrolling under the glass. The cut is anchored to the
                    // window, so it must stay outside the scroll offset: applied after it, the
                    // cut travelled up with the rows and hid the whole grid whenever the search
                    // box was out (owner report, 2026-12-09).
                    .then(
                        when {
                            padMode -> Modifier.fixedBottomContentClip(searchBarShown, padClipHidden, padClipShown)
                            isPhone -> Modifier.searchBarContentClip(searchBarShown)
                            else -> Modifier
                        },
                    )
                    .offset { IntOffset(0, -scroll.value.roundToInt()) },
            ) {
                val clockRight = AerialSettings.clockRight
                // The large clock stands over the top row; the small one is the time and weather in
                // one line, top left or beside the pill, so the wallpaper keeps the screen.
                if (AerialSettings.largeClock) {
                    // The active session's Home keeps the child's face beside the clock. Anchor it
                    // to the measured time, not the column, so the wider date/weather lines do not
                    // push it away; the 320 ms slide follows the hour growing a digit, as on the
                    // lock desktop.
                    val clockTime = timeText(now)
                    val measurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val timeWidth = remember(measurer, density, clockTime, clockScale) {
                        with(density) {
                            measurer.measure(
                                AnnotatedString(clockTime),
                                style = shelfClockTimeStyle(clockScale),
                                softWrap = false,
                                maxLines = 1,
                            ).size.width.toDp()
                        }
                    }
                    val faceAnchor by animateDpAsState(
                        targetValue = timeWidth + HomeSubjectAvatarGap,
                        animationSpec = if (reduced) snap() else tween(320, easing = Motion.EaseOut),
                        label = "home-subject-anchor",
                    )
                    val phoneAvatar = remember(clockScale, density.fontScale) {
                        phoneClockAvatarGeometry(clockScale, density.fontScale)
                    }
                    ShelfClock(
                        now = now,
                        alignEnd = clockRight,
                        scale = clockScale,
                        phoneTimeStyle = ProductTraits.isPhone,
                        modifier = Modifier
                            .diagLayer("clock")
                            .align(if (clockRight) Alignment.TopEnd else Alignment.TopStart)
                            .padding(horizontal = metrics.margin)
                            .padding(top = clockTop)
                            // No offscreen buffer while it fades: it would be the clock's capBox, and the
                            // Chinese, the icon and the shadows above and below it were cut off (#727).
                            .graphicsLayer {
                                alpha = if (stillCarry?.covered == true) 0f else 1f - (scroll.value / collapsePx * 1.6f).coerceIn(0f, 1f)
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            },
                        toSaver = { clockToSaver.value },
                        saving = vm.screensaverVisible,
                        away = carrying,
                    )
                    PolicyHomeSubjectBadge(
                        diameter = if (ProductTraits.isPhone) phoneAvatar.diameter else HomeSubjectLargeAvatar,
                        modifier = Modifier
                            .align(if (clockRight) Alignment.TopEnd else Alignment.TopStart)
                            .padding(
                                start = if (clockRight) 0.dp else metrics.margin + faceAnchor,
                                top = clockTop + if (ProductTraits.isPhone) phoneAvatar.topInset else HomeSubjectLargeTopInset,
                                end = if (clockRight) metrics.margin + faceAnchor else 0.dp,
                            )
                            .graphicsLayer {
                                alpha = (1f - (scroll.value / collapsePx * 1.6f).coerceIn(0f, 1f)) *
                                    (1f - clockToSaver.value).coerceIn(0f, 1f)
                            },
                    )
                } else if (!clockRight) {
                    Row(
                        modifier = Modifier
                            .padding(
                                start = metrics.margin,
                                top = phoneTopChromeTop(base = 28.dp, gap = 4.dp),
                            )
                            .height(34.dp)
                            .graphicsLayer {
                                alpha = if (stillCarry?.covered == true) 0f else 1f - (scroll.value / collapsePx * 1.6f).coerceIn(0f, 1f)
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CornerClock(
                            now = now,
                            modifier = Modifier.diagLayer("clock"),
                            toSaver = { toSaver.value },
                            saving = vm.screensaverVisible,
                        )
                        PolicyHomeSubjectBadge(
                            diameter = HomeSubjectSmallAvatar,
                            modifier = Modifier
                                .padding(start = HomeSubjectSmallAvatarGap)
                                .graphicsLayer {
                                    alpha = (1f - toSaver.value).coerceIn(0f, 1f)
                                },
                        )
                    }
                }

                // The rows below the shelf stay out of sight until Home scrolls to them: in one row
                // unless set to peek; in two rows always, as the second row already shows there are more.
                val hiddenFrom = when {
                    !oneRow -> columns * 2
                    !peek -> columns
                    else -> Int.MAX_VALUE
                }
                // PHONE-SEAM: the white hole the lifted icon left behind, as on the reference
                // launcher — a squircle of the icon's size with a thin white border and a faint
                // white fill. A Home drag holds every tile in its slot, so this hole is the only
                // grid mark that stays put while the icon travels; after the drop it rides the
                // slot spring to the landing slot and stays under the icon until it settles.
                // There is no hole while a fold is armed (the target pops in place instead), and
                // a drag out of a folder is not a Home drag.
                val holeIndex = when {
                    !isPhone || dragKey == null || dragFolder != null || mergeHover >= 0 -> -1
                    dragFrom >= 0 -> dragFrom
                    else -> apps.indexOfFirst { it.key == dragKey }
                }
                if (holeIndex in apps.indices && !(padMode && holeIndex < padDockCount)) {
                    val holeOffset = slotAt(holeIndex)
                    val holePx = IntOffset(holeOffset.x.roundToInt(), holeOffset.y.roundToInt())
                    val hole = animateIntOffsetAsState(
                        holePx,
                        spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                        label = "hole",
                    )
                    val holeOnShelf = isPhone && favoritesRegion != null &&
                        favoriteShelfShown.value &&
                        (if (padMode) apps.getOrNull(holeIndex)?.key in favoriteKeys
                        else holeIndex in columns until favoriteEnd)
                    val holeRadius = minOf(metrics.tileW, metrics.tileH) * PhoneLayout.iconCornerFraction
                    Box(
                        Modifier
                            .offset { hole.value - IntOffset(0, lift.roundToInt()) }
                            .size(metrics.tileW, metrics.tileH)
                            .smoothBackground(Color.White.copy(alpha = 0.12f), holeRadius)
                            .smoothBorder(1.5.dp, Color.White.copy(alpha = 0.65f), holeRadius)
                            .then(
                                if (holeOnShelf) Modifier
                                else if (holeIndex >= hiddenFrom) Modifier.graphicsLayer {
                                    alpha = (scroll.value / collapsePx * 2.5f).coerceIn(0f, 1f)
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                } else Modifier,
                            ),
                    )
                }
                val favoriteDrag = favoriteDragActive.value
                val gridFirst = if (padMode) padDockCount else 0
                for (index in gridFirst until appCount) {
                    val app = apps[index]
                    key(app.key) {
                        val padSourceDrag = padMode && dragKey == app.key
                        val draggedFromFavorites = dragKey == app.key && dragFromFavorites
                        val dragging = dragKey == app.key && !dragFromFavorites
                        val drawIndex = if (padMode) index - padDockCount else index
                        // PHONE-SEAM: a Home drag carries the lifted icon alone — every other
                        // tile holds its slot until the release, so the tile the finger aims at
                        // never slides away (owner report, 2026-12-06). The order changes in
                        // endPhoneDrag; these slot springs animate the grid into its new places
                        // only after the drop. The pad draws every carried icon in the root
                        // overlay so it can cross above the fixed dock.
                        val (x, y) = metrics.slot(drawIndex, onTop = !inGrid)
                        val slotPx = with(density) { IntOffset(x.roundToPx(), y.roundToPx()) }
                        val slot = animateIntOffsetAsState(
                            slotPx,
                            spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                            label = "slot",
                        )
                        val col = drawIndex % columns
                        val saverFade = remember(col) { { ((toSaver.value - 0.05f * col) / 0.6f).coerceIn(0f, 1f) } }
                        // PHONE-SEAM: the grid rows drawn by the favorites block fade in only
                        // after the shelf is past half its collapse, so the overlay and the grid
                        // never show two copies of the same app at once.
                        val sliceTile = if (padMode) app.key in favoriteKeys
                        else isPhone && favoritesRegion != null && index in columns until favoriteEnd
                        val hiddenFromLocal = if (padMode) drawIndex else index
                        AppTile(
                            app = app,
                            width = metrics.tileW,
                            height = metrics.tileH,
                            focusRequester = requester(app.key),
                            enabled = gridEnabled,
                            moving = moving == app.key,
                            opacity = { 1f - saverFade() },
                            onFocused = {
                                focusedKey = app.key
                                lastFocusedIndex = index
                                pillFocused = false
                                // An explicit focus move takes the scroll back from a drag.
                                dragScrolled = false
                            },
                            onClick = { bounds ->
                                val mover = moving
                                if (mover == null) {
                                    val folder = app.folder
                                    if (folder == null) onLaunch(app, bounds)
                                    else {
                                        // Closing the folder comes back to its tile.
                                        focusAfterOverlay = app.key
                                        indexAfterOverlay = index
                                        vm.overlay = Overlay.Folder(folder.id)
                                    }
                                }
                                // While moving, tapping a tile puts the app there; tapping the app
                                // itself is done.
                                else if (mover == app.key) vm.endMove()
                                else {
                                    vm.moveBy(index - apps.indexOfFirst { it.key == mover })
                                    runCatching { requester(mover).requestFocus() }
                                }
                            },
                            onLongPress = { bounds ->
                                // Nothing to rearrange in Kids and Elders mode (#1013), nor on a locked Home.
                                if (moving == null && !Restricted.active && !vm.noteHomeLocked()) {
                                    focusAfterOverlay = app.key
                                    indexAfterOverlay = index
                                    vm.overlay = Overlay.AppMenu(app.key, bounds ?: Rect.Zero)
                                }
                            },
                            modifier = Modifier
                                .diagLayer("tiles")
                                // PHONE-SEAM: a picked-up icon draws over its neighbours and
                                // follows the finger; every other tile stays on its slot.
                                .zIndex(if (dragging) 1f else 0f)
                                .offset {
                                    if (dragging && !padMode) {
                                        IntOffset(
                                            dragPos.x.roundToInt(),
                                            dragPos.y.roundToInt() - lift.roundToInt(),
                                        )
                                    } else {
                                        // Lifted on the shelf with the plate; the clock above stays put.
                                        slot.value - IntOffset(0, lift.roundToInt())
                                    }
                                }
                                // Into the screensaver, the apps go left to right, sinking a little.
                                // Opacity lives in the tile's own layers: another layer around it dropped
                                // the focus zoom and rounded clip on Android 9 (issue #725).
                                .offset { IntOffset(0, (saverFade() * 18.dp.toPx()).roundToInt()) }
                                .then(
                                    // The fade follows the row the tile shows in, not its stored
                                    // place: a drop can move it across the fold. The lifted
                                    // icon never fades, or it would vanish under the finger.
                                    when {
                                        padSourceDrag -> Modifier.graphicsLayer {
                                            alpha = 0f
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                        }
                                        dragging -> Modifier
                                        // An app carried by the favorites overlay stays hidden in
                                        // the grid until its drop settles.
                                        draggedFromFavorites -> Modifier.graphicsLayer {
                                            alpha = 0f
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                        }
                                        sliceTile -> Modifier.graphicsLayer {
                                            alpha = ((scroll.value / collapsePx - 0.5f) / 0.25f)
                                                .coerceIn(0f, 1f)
                                            // No offscreen buffer: it would clip the focus frame to the tile.
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                        }
                                        hiddenFromLocal >= hiddenFrom -> Modifier.graphicsLayer {
                                            alpha = (scroll.value / collapsePx * 2.5f).coerceIn(0f, 1f)
                                            // No offscreen buffer: it would clip the focus frame to the tile.
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                        }
                                        else -> Modifier
                                    },
                                ),
                            rowEnd = drawIndex % columns == columns - 1 || index == apps.lastIndex,
                            // On the glass plate only with every name shown, or on a child desktop
                            // that asks for the focused name there; the plate has grown by
                            // PlateNameRoom, so the name sits on its glass instead of on the row below.
                            // PHONE-SEAM: the phone keeps every name on while a tile is picked up
                            // (owner report 2026-12-25); the dock row stays icons-only.
                            showName = if (padMode) true else (isPhone || policyFocusNames || plate == null ||
                                index >= columns * metrics.shelfRows || plateNames) &&
                                !(isPhone && index < columns),
                            nameOnPlate = plate != null && index < columns * metrics.shelfRows,
                            // PHONE-SEAM: an iPad-style home names every non-dock app, focused or not.
                            nameAlways = isPhone,
                            lifted = dragging && !padMode,
                            // PHONE-SEAM: the tile under a held icon pops, saying a drop here
                            // makes a folder rather than swapping places.
                            mergeTarget = mergeHover == index,
                            onDragStart = if (canDragTiles) {
                                { b, grab -> startPhonePick(app, index, b, grab, fromFavorites = false) }
                            } else null,
                            onDrag = if (canDragTiles) {
                                { delta -> movePhonePick(app.key, delta) }
                            } else null,
                            onDragEnd = if (canDragTiles) {
                                { moved -> endPhoneDrag(app.key, moved) }
                            } else null,
                            onDragCancel = if (canDragTiles) { { cancelPhoneDrag(app.key) } } else null,
                        )
                    }
                }
                // PHONE-SEAM: the "常用应用" block drawn over the shelf clock's lower half on a
                // phone / tablet. It is the Home order right after the dock row: the overlay
                // tiles are the same apps at the block's slots, so a drop reorders the Home
                // order through the existing drag state. Drawn while the shelf is home (`scroll`
                // at most half the collapse); past that the grid rows take over.
                val region = favoritesRegion
                val shelfShown = favoriteShelfShown.value || favoriteDrag
                if (isPhone && region != null && shelfShown) {
                    val favStart = if (padMode) favoriteStart else columns
                    val favTotal = if (padMode) favoriteCount
                    else minOf(region.count, (appCount - columns).coerceAtLeast(0))
                    for (slot in 0 until favTotal) {
                        val index = favStart + slot
                        val app = apps.getOrNull(index) ?: continue
                        key("fav:" + app.key) {
                            // Only a drag picked up from the shelf draws through this overlay
                            // tile; a drag picked up from the grid is carried by its grid tile,
                            // and this copy stays hidden until the settle lands here. The pad
                            // draws every carried icon in the root overlay instead.
                            val padSourceDrag = padMode && dragKey == app.key
                            val draggingFromShelf = dragFromFavorites && dragKey == app.key
                            val gridDragCarries = !dragFromFavorites && dragKey == app.key
                            // slot < region.count by the take() above; the null branch of slot()
                            // only guards out-of-range callers.
                            val (fx, fy) = region.slot(slot)!!
                            val favPx = with(density) { IntOffset(fx.roundToPx(), fy.roundToPx()) }
                            val favSlot = animateIntOffsetAsState(
                                favPx,
                                spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                                label = "fav-slot",
                            )
                            val col = region.columnOf(slot)
                            val saverFade = remember(col) { { ((toSaver.value - 0.05f * col) / 0.6f).coerceIn(0f, 1f) } }
                            AppTile(
                                app = app,
                                width = region.tile,
                                height = region.tile,
                                focusRequester = favoriteRequester(app.key),
                                enabled = gridEnabled,
                                moving = moving == app.key,
                                opacity = {
                                    when {
                                        padSourceDrag -> 0f
                                        gridDragCarries -> 0f
                                        draggingFromShelf -> 1f
                                        else -> 1f - saverFade()
                                    }
                                },
                                // Touch only: a phone has no focus navigation, and taking focus
                                // here would move focusedKey into the hidden grid rows and scroll
                                // the shelf away. The tile opens its app, menu and folder as the
                                // grid tile does.
                                onFocused = {},
                                onClick = { bounds ->
                                    val mover = moving
                                    if (mover == null) {
                                        val folder = app.folder
                                        if (folder == null) onLaunch(app, bounds)
                                        else vm.overlay = Overlay.Folder(folder.id)
                                    } else if (mover == app.key) vm.endMove()
                                    else vm.moveBy(index - apps.indexOfFirst { it.key == mover })
                                },
                                onLongPress = { bounds ->
                                    if (moving == null && !Restricted.active && !vm.noteHomeLocked()) {
                                        vm.overlay = Overlay.AppMenu(app.key, bounds ?: Rect.Zero)
                                    }
                                },
                                modifier = Modifier
                                    .diagLayer("favorites")
                                    .zIndex(if (draggingFromShelf && !padMode) 1f else 0f)
                                    .offset {
                                        if (draggingFromShelf && !padMode) {
                                            IntOffset(
                                                dragPos.x.roundToInt(),
                                                dragPos.y.roundToInt() - lift.roundToInt(),
                                            )
                                        } else {
                                            favSlot.value - IntOffset(0, lift.roundToInt())
                                        }
                                    }
                                    .offset { IntOffset(0, (saverFade() * 18.dp.toPx()).roundToInt()) }
                                    .graphicsLayer {
                                        alpha = when {
                                            padSourceDrag -> 0f
                                            stillCarry?.covered == true -> 0f
                                            gridDragCarries -> 0f
                                            draggingFromShelf -> 1f
                                            else -> (1f - scroll.value / collapsePx * 2f).coerceIn(0f, 1f)
                                        }
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                    },
                                rowEnd = region.rowEnd(slot, index == apps.lastIndex),
                                // PHONE-SEAM: names stay visible while a favorite is carried or
                                // hovered for a folder fold (same as the drawer grid).
                                showName = true,
                                nameOnPlate = false,
                                nameAlways = true,
                                lifted = draggingFromShelf && !padMode,
                                mergeTarget = mergeHover == index,
                                onDragStart = if (canDragTiles) {
                                    { b, grab -> startPhonePick(app, index, b, grab, fromFavorites = true) }
                                } else null,
                                onDrag = if (canDragTiles) {
                                    { delta -> movePhonePick(app.key, delta) }
                                } else null,
                                onDragEnd = if (canDragTiles) {
                                    { moved -> endPhoneDrag(app.key, moved) }
                                } else null,
                                onDragCancel = if (canDragTiles) { { cancelPhoneDrag(app.key) } } else null,
                            )
                        }
                    }
                }
            }
        }

        // PHONE-SEAM: the pad's fixed dock: an independent compact row centered above the
        // navigation bar, unchanged by the drawer's scroll and the same in both orientations.
        // The drawer grid excludes these keys, so no tile appears twice while the grid is open.
        // Hidden in the paged phone / pad shell: PhonePagedDesktop draws the one dock, so the
        // old dock does not leave residual icons at its fixed positions when the paged dock opens
        // an insertion gap (120 pad reported 2026-12-26).
        if (!pagedHome && padMode && padDockSpec != null && padDockCount > 0) {
            val spec = padDockSpec
            for (index in 0 until padDockCount) {
                val app = apps[index]
                key("dock:" + app.key) {
                    val (dx, dy) = spec.slotTopLeft(index, padDockCount)
                    val dragging = dragKey == app.key
                    AppTile(
                        app = app,
                        width = spec.tile,
                        height = spec.tile,
                        focusRequester = dockRequester(app.key),
                        enabled = gridEnabled,
                        moving = moving == app.key,
                        opacity = { if (padMode && dragKey == app.key) 0f else 1f },
                        onFocused = {},
                        onClick = { bounds ->
                            val mover = moving
                            if (mover == null) {
                                val folder = app.folder
                                if (folder == null) onLaunch(app, bounds)
                                else {
                                    focusAfterOverlay = app.key
                                    indexAfterOverlay = index
                                    vm.overlay = Overlay.Folder(folder.id)
                                }
                            } else if (mover == app.key) vm.endMove()
                            else {
                                vm.moveBy(index - apps.indexOfFirst { it.key == mover })
                                runCatching { dockRequester(mover).requestFocus() }
                            }
                        },
                        onLongPress = { bounds ->
                            if (moving == null && !Restricted.active && !vm.noteHomeLocked()) {
                                focusAfterOverlay = app.key
                                indexAfterOverlay = index
                                vm.overlay = Overlay.AppMenu(app.key, bounds ?: Rect.Zero)
                            }
                        },
                        modifier = Modifier
                            .diagLayer("dock")
                            .zIndex(if (dragging) 2f else 1f)
                            .offset {
                                with(density) {
                                    IntOffset(dx.roundToPx(), dy.roundToPx())
                                }
                            },
                        showName = false,
                        nameOnPlate = false,
                        nameAlways = false,
                        lifted = false,
                        mergeTarget = mergeHover == index,
                        rowEnd = index == padDockCount - 1,
                        onDragStart = if (canDragTiles) {
                            { b, grab -> startPhonePick(app, index, b, grab, fromFavorites = false) }
                        } else null,
                        onDrag = if (canDragTiles) {
                            { delta -> movePhonePick(app.key, delta) }
                        } else null,
                        onDragEnd = if (canDragTiles) {
                            { moved -> endPhoneDrag(app.key, moved) }
                        } else null,
                        onDragCancel = if (canDragTiles) { { cancelPhoneDrag(app.key) } } else null,
                    )
                }
            }
        }

        // PHONE-SEAM: the pad drag is drawn once at the root so a tile picked up from the dock
        // or the drawer crosses above the fixed dock and the grid clip. Phone drags keep their
        // tile in the scroll layer as before.
        if (!pagedHome && padMode && dragKey != null && dragFolder == null) {
            val dragged = apps.firstOrNull { it.key == dragKey }
            if (dragged != null) {
                AppTile(
                    app = dragged,
                    width = metrics.tileW,
                    height = metrics.tileH,
                    focusRequester = padDragRequester,
                    enabled = false,
                    moving = false,
                    onFocused = {},
                    onClick = {},
                    onLongPress = {},
                    modifier = Modifier
                        .zIndex(3f)
                        .offset {
                            IntOffset(
                                dragPos.x.roundToInt(),
                                (dragPos.y - scroll.value - lift).roundToInt(),
                            )
                        },
                    showName = true,
                    nameOnPlate = false,
                    nameAlways = true,
                    lifted = true,
                    mergeTarget = false,
                )
            }
        }
            }
        if (isPhone && pagedSpec != null) {
                LaunchedEffect(
                    policyActive, overlay, openFolder, folderOpen, frostHome, ccOpen,
                    homeShot != null, Wallpapers.selectedId,
                ) {
                    Log.i(
                        "PhoneBlur",
                        "HomeScreen paged policy=$policyActive overlay=$overlay openFolder=$openFolder " +
                            "folderOpen=$folderOpen frostHome=$frostHome ccOpen=$ccOpen " +
                            "homeShot=${homeShot != null} wallpaper=${Wallpapers.selectedId}",
                    )
                }
                PhonePagedHome(
                    apps = apps,
                    dockKeys = vm.dockKeys,
                    cells = vm.cells,
                    folderApps = vm.folderApps,
                    spec = pagedSpec,
                    padDockSpec = padDockSpec,
                    usableHeight = screenH - navBottom,
                    margin = metrics.margin,
                    now = now,
                    clockTop = clockTop,
                    clockScale = clockScale,
                    clockRight = AerialSettings.clockRight,
                    searchTop = pagedContentTop,
                    contentTop = pagedContentTop,
                    searchStart = pagedSearchStart,
                    searchWidth = pagedSearchWidth,
                    windowWidth = screenW,
                    interactive = gridEnabled || (openFolder != null && canDragTiles),
                    searchEnabled = gridEnabled && searchable,
                    toSaver = { clockToSaver.value },
                    saving = vm.screensaverVisible,
                    away = carrying,
                    stillCarried = stillCarry?.covered == true,
                    focusRequester = ::favoriteRequester,
                    onFocused = { app ->
                        focusedKey = app.key
                        pillFocused = false
                    },
                    onSearchClick = { searchOpen = true },
                    onLaunch = { app, bounds -> onLaunch(app, bounds) },
                    onAppInfo = { app -> onAppInfo(app.key) },
                    onUninstall = { app -> onUninstall(app.key) },
                    openFolderId = openFolder,
                    onOpenFolder = { id ->
                        vm.overlay = if (id != null) Overlay.Folder(id) else Overlay.None
                    },
                    onOp = { op -> applyPhoneDesktopOp(vm, op) },
                    onPageChanged = { pagedPage = it },
                    onGridGeometry = { home, block -> vm.updateGridGeometry(home, block) },
                    holdMenuEnabled = !AerialSettings.homeLocked,
                    // PHONE-SEAM: wallpaper still / film poster drawn under the blurred snapshot
                    // so an uncaptured SurfaceView film hole is filled instead of black.
                    blurBackdropBase = if (policyActive) policyWallpaper?.image
                        else Wallpapers.backdrop ?: ambientApp?.art?.backdrop,
                    onBlurSnapshotShown = { phoneBlurSnapshotShown = it },
                )
            }

        homeShot?.let { shot -> Canvas(Modifier.fillMaxSize()) { drawImage(shot) } }
        PanelBackdrop(Wallpapers.frosted.takeIf { Wallpapers.backdrop != null }, { backdropFrost }, { backdropVeil })

        // The pill holds only the network and Control Center. The time joins it once the clock
        // above the top row has scrolled away, so the screen never shows the time twice. The small
        // clock on the right puts the time and weather just left of the pill.
        // PHONE-SEAM: the pill's outer edge sits one horizontal padding inside the grid margin,
        // so the gear lines up with the clock's left edge; TV keeps its 14 dp offset.
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(
                    top = pillTop,
                    end = if (isPhone) {
                        metrics.margin - phonePillSpec(pillTablet).horizontalPadding
                    } else {
                        metrics.margin - 14.dp
                    },
                )
                // PHONE-SEAM: hide the live pill while the phone's blurred long-press snapshot
                // (which already shows this pill, blurred) stands in for the desktop.
                .graphicsLayer {
                    alpha = if (overlay is Overlay.ControlCenter || phoneBlurSnapshotShown) 0f else 1f
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!AerialSettings.largeClock && AerialSettings.clockRight) {
                PolicyHomeSubjectBadge(
                    diameter = HomeSubjectSmallAvatar,
                    modifier = Modifier
                        .padding(end = HomeSubjectSmallAvatarGap)
                        .graphicsLayer {
                            alpha = (1f - (scroll.value / collapsePx * 1.6f).coerceIn(0f, 1f)) *
                                (1f - toSaver.value).coerceIn(0f, 1f)
                        },
                )
                CornerClock(
                    now = now,
                    modifier = Modifier
                        .diagLayer("clock")
                        .padding(end = 14.dp)
                        .graphicsLayer {
                            alpha = 1f - (scroll.value / collapsePx * 1.6f).coerceIn(0f, 1f)
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
                    toSaver = { toSaver.value },
                    saving = vm.screensaverVisible,
                )
            }
            StatusPill(
                now = now,
                network = vm.network,
                showTime = if (isPhone) pagedPage != 1 else if (dragged) pastShelf else inGrid,
                enabled = gridEnabled && moving == null,
                focusRequester = pillRequester,
                modifier = Modifier
                    .diagLayer("pill")
                    // Down goes back to the top-row tile Up came from, not to the nearest one,
                    // which under the pill is the last of the row (issue #703). Left and right do
                    // too: an elder who strayed up here pressed them and nothing moved (#1215).
                    // Without that tile, left is the row's last and right its first.
                    .focusProperties {
                        val key = focusedKey
                        val rowEnd = minOf(apps.size, columns) - 1
                        if (key != null && apps.indexOfFirst { it.key == key } in 0..rowEnd) {
                            down = requester(key); left = requester(key); right = requester(key)
                        } else if (rowEnd >= 0) {
                            left = requester(apps[rowEnd].key); right = requester(apps[0].key)
                        }
                    }
                    .graphicsLayer {
                        alpha = 1f - (toSaver.value * 2f).coerceIn(0f, 1f)
                        // No offscreen buffer: it would cut the focused pill's 8% growth to a box.
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    },
                onFocused = { gained ->
                    // The window hands its first focus to the top-most control; the top row is where Home starts.
                    if (gained) {
                        if (focusedKey == null) {
                            if (apps.isNotEmpty()) focusApp(0)
                        } else {
                            pillFocused = true
                        }
                    }
                },
                onClick = {
                    // A tap focuses the pill and opens Control Center in the same frame, before
                    // onFocused hears of it: note it here so focus comes back to the pill.
                    pillFocused = true
                    vm.overlay = Overlay.ControlCenter()
                },
            )
        }

        // Once per process, while Home is idle: Control Center, then Personalize, drawn for a few
        // frames, nearly transparent, so that their first opening is not their first draw (see
        // ControlCenter, WallpaperSheet).
        var ccWarm by remember { mutableStateOf(false) }
        LaunchedEffect(vm.loaded) {
            if (!vm.loaded || ControlCenterWarmed.done) return@LaunchedEffect
            while (true) {
                delay(CC_WARM_AFTER_MS)
                val idle = SystemClock.uptimeMillis() - vm.lastInputAt > CC_WARM_AFTER_MS
                if (idle && vm.overlay == Overlay.None && !vm.screensaverVisible && vm.resumed) break
            }
            ControlCenterWarmed.done = true
            ccWarm = true
            repeat(3) { withFrameNanos { } }
            ccWarm = false
            // A frame apart, so that the two first draws do not land in the same frame.
            withFrameNanos { }
            if (vm.overlay != Overlay.None) return@LaunchedEffect
            sheetWarm = true
            repeat(3) { withFrameNanos { } }
            sheetWarm = false
        }
        ControlCenter(
            visible = overlay is Overlay.ControlCenter,
            page = (overlay as? Overlay.ControlCenter)?.page ?: CcPage.Main,
            vm = vm,
            now = now,
            onOpen = { vm.overlay = Overlay.None; onOpen(it) },
            onClose = { vm.overlay = Overlay.None },
            warm = ccWarm,
            onShelf = !pastShelf,
            focusInputSettings = (overlay as? Overlay.ControlCenter)?.focusInputSettings == true,
            focus = (overlay as? Overlay.ControlCenter)?.focus ?: ControlCenterFocus.Default,
        )

        SuperControlSheet(
            visible = overlay is Overlay.SuperControl,
            onDismiss = vm::closeSuperControl,
        )

        if (overlay is Overlay.StatusCheck) {
            GuardStatusTvScreen(
                vm = vm,
                onBack = { vm.overlay = Overlay.None },
            )
        }

        if (isPhone && pagedSpec == null) {
            // PHONE-SEAM: on the phone a folder opens as a card over Home (as the iPad opens one,
            // and as AOSP Launcher3's PopupContainer floats over the workspace), so an app can be
            // carried out of it and dropped anywhere on the grid behind. The TV keeps FolderView's
            // full screen exactly as it is.
            PhoneFolderPopup(
                name = openFolder?.let { id -> apps.firstOrNull { it.folder?.id == id }?.label },
                apps = openFolder?.let { vm.folderApps[it] }.orEmpty(),
                visible = openFolder != null,
                enabled = overlay is Overlay.Folder,
                tileW = metrics.tileW,
                tileH = metrics.tileH,
                columns = columns,
                dragKey = dragKey,
                canDrag = canDragTiles && overlay is Overlay.Folder,
                // The card hides as the drag leaves it, and stays hidden until the drop is over —
                // crossing its old place again must not bring it back. Its content remains
                // composed for the whole gesture (R1).
                dragHidden = dragFolder != null && (folderAway.value || dragKey == null),
                onDragStart = { app, bounds, grab ->
                    if (dragKey == null) {
                        dragBounds = bounds
                        dragKey = app.key
                        dragFrom = -1
                        dragFolder = openFolder
                        dragGhost = app
                        dragGrab = grab
                        dragLive = true
                        // PHONE-SEAM: a folder carried out onto the favorites shelf keeps the
                        // shelf where it is on release (no focus-follow jump to the drawer).
                        dragScrolled = isPhone && favoritesRegion != null && favoriteShelfShown.value
                        mergeHover = -1
                        folderLeft = false
                        // The popup reports window bounds; the drag lives in the grid's content
                        // coordinates, where the shelf lift and the scroll move both planes.
                        dragPos = Offset(bounds.left, bounds.top + scroll.value + lift)
                        PhoneMoveLog.i(
                            "home folder pick pkg=${app.key} folder=$openFolder grab=$grab " +
                                "bounds=$bounds pos=$dragPos scroll=${scroll.value} lift=$lift",
                        )
                    }
                },
                onDrag = { app, delta ->
                    if (dragKey == app.key) {
                        dragPos += delta
                        if (folderDragOut.value) folderLeft = true
                        PhoneMoveLog.throttled("home-folder-move-${app.key}", 200) {
                            "home folder move pkg=${app.key} delta=$delta pos=$dragPos " +
                                "finger=${fingerNow()} scroll=${scroll.value} " +
                                "merge=${folderTargetAt(PhoneLayout.mergeOverlapFraction, 1f)} " +
                                "exit=${folderDragOut.value} left=$folderLeft"
                        }
                    }
                },
                onDragEnd = { app, moved -> endFolderDrag(app.key, moved) },
                onDragCancel = { app -> cancelPhoneDrag(app.key) },
                onCardBounds = { folderCardBounds = it },
                // While an app moves (the menu's Move), a tap opens nothing, as in FolderView.
                onLaunch = { app, bounds -> if (moving == null) onLaunch(app, bounds) },
                onLongPress = { app, bounds ->
                    if (moving == null && !vm.noteHomeLocked()) {
                        vm.overlay = Overlay.AppMenu(app.key, bounds ?: Rect.Zero, inFolder = openFolder)
                    }
                },
                // Nothing may close the card mid-drag: its tile owns the pointer, and disposing
                // it would drop every MOVE and the UP with it.
                onDismiss = { if (dragKey == null) vm.overlay = Overlay.None },
            )
        } else if (!isPhone) {
            FolderView(
                name = openFolder?.let { id -> apps.firstOrNull { it.folder?.id == id }?.label },
                apps = openFolder?.let { vm.folderApps[it] }.orEmpty(),
                visible = openFolder != null,
                enabled = overlay is Overlay.Folder,
                movingKey = moving?.takeIf { vm.movingInFolder != null },
                tileW = metrics.tileW,
                tileH = metrics.tileH,
                gap = metrics.gap,
                columns = columns,
                margin = metrics.margin,
                nameAlways = isPhone,
                onLaunch = onLaunch,
                onLongPress = { app, bounds ->
                    if (!vm.noteHomeLocked()) vm.overlay = Overlay.AppMenu(app.key, bounds ?: Rect.Zero, inFolder = openFolder)
                },
                onDismiss = { vm.overlay = Overlay.None },
            )
        }

        // PHONE-SEAM: the app carried out of the folder follows the finger above everything. It
        // is drawn at the root, after the popup, so it can cross the card's edge; the tile it
        // left stays composed inside the popup (opacity 0) because it owns the drag's pointer.
        val ghost = dragGhost
        if (ghost != null) {
            AppTile(
                app = ghost,
                width = metrics.tileW,
                height = metrics.tileH,
                focusRequester = ghostRequester,
                enabled = false,
                moving = false,
                onFocused = {},
                onClick = {},
                onLongPress = {},
                modifier = Modifier.offset {
                    IntOffset(
                        dragPos.x.roundToInt(),
                        (dragPos.y - scroll.value - lift).roundToInt(),
                    )
                },
                showName = false,
                lifted = true,
            )
        }

        // PHONE-SEAM: the app search box's seat at the bottom of the desktop, as the child desktop
        // has it. It rides in only after the shelf has scrolled away, so the clock's band keeps
        // its air and the box is where the thumb already is; the kids lock, an overlay, a menu,
        // a carried tile or the search itself hides it, and a short landscape window keeps the
        // reference layout. Only the phone shell composes it.
        if (isPhone && pagedSpec == null) {
            AppSearchBar(
                visible = searchBarShown,
                onClick = { searchOpen = true },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = padSearchStart, bottom = padSearchBottom)
                    .width(padSearchWidth),
            )
        }

        val menu = overlay as? Overlay.AppMenu
        // A menu opened in a folder closes back to the folder.
        fun closeMenu() { vm.overlay = menu?.inFolder?.let { Overlay.Folder(it) } ?: Overlay.None }
        AppMenu(
            app = menu?.let { vm.entry(it.key) },
            anchor = menu?.anchor,
            inFolder = menu?.inFolder != null,
            folders = vm.folders(),
            onMove = { vm.startMove(it, menu?.inFolder) },
            onHide = { key ->
                closeMenu()
                vm.hide(key)
            },
            onInfo = { closeMenu(); onAppInfo(it) },
            onUninstall = { closeMenu(); onUninstall(it) },
            onUnpin = { key ->
                closeMenu()
                vm.entry(key)?.source?.let { vm.setSourcePinned(it, false) }
            },
            onResetIcon = { key ->
                closeMenu()
                vm.resetIcon(key)
            },
            onBootTarget = { key ->
                closeMenu()
                val entry = vm.entry(key)
                val source = entry?.source
                when {
                    source != null -> vm.chooseBootTarget(sourceId = source.id.takeIf { it != AerialSettings.bootSource })
                    entry != null -> vm.chooseBootTarget(pkg = key.takeIf { it != AerialSettings.bootApp })
                }
            },
            onSourceDevice = { id, device ->
                closeMenu()
                SourceLooks.chooseDevice(id, device)
            },
            onToFolder = { key, id ->
                val folderKey = vm.putInFolder(key, id)
                // From Home, focus goes to the folder the app went into.
                if (menu?.inFolder == null) focusAfterOverlay = folderKey
                closeMenu()
            },
            onOutOfFolder = { key ->
                vm.takeOutOfFolder(key)
                closeMenu()
            },
            onRenameFolder = { id, name ->
                vm.renameFolder(id, name)
                closeMenu()
            },
            onUngroup = { id ->
                vm.ungroup(id)
                closeMenu()
            },
            onDismiss = { closeMenu() },
        )

        // Over an open folder too, where an app can move as well (issue #1344).
        AnimatedVisibility(
            visible = moving != null,
            enter = fadeIn(tween(200, easing = Motion.EaseOut)) + slideInVertically(tween(260, easing = Motion.EaseOut)) { it / 2 },
            exit = fadeOut(tween(150, easing = Motion.EaseOut)) + slideOutVertically(tween(150, easing = Motion.EaseOut)) { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
        ) {
            // Screens that can be touched also say how to move with a finger.
            val touch = LocalConfiguration.current.touchscreen != Configuration.TOUCHSCREEN_NOTOUCH
            BasicText(
                stringResource(if (touch) R.string.move_hint_touch else R.string.move_hint),
                style = Type.Body,
                modifier = Modifier
                    .liquidGlass(20.dp)
                    .height(40.dp)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }

        KidsSetupSheet(
            visible = overlay is Overlay.Kids,
            candidates = vm.kidsCandidates,
            onStart = {
                if (!Restricted.enabled) Restricted.chooseEnabled(true)
                Restricted.start()
                vm.overlay = Overlay.None
                vm.homeResetPending = true
                KidsWatch.poke()
            },
            onDismiss = { vm.overlay = Overlay.Wallpaper() },
        )

        // Locked mid-panel (the day's time ran out with Control Center open): the lock is all there is.
        LaunchedEffect(kidsLock != null) {
            if (kidsLock != null) {
                // PHONE-SEAM: the lock also ends an open search, which would otherwise wait
                // under it with the keyboard up.
                searchOpen = false
                if (vm.overlay !is Overlay.Pin) vm.overlay = Overlay.None
            }
        }
        KidsLockScreen(
            lock = kidsLock,
            pinOpen = overlay is Overlay.Pin,
            onParent = { right -> vm.overlay = Overlay.Pin(PinMode.Verify) { vm.overlay = Overlay.None; right() } },
            onLeave = { Restricted.suspend(); KidsWatch.poke() },
        )

        HiddenAppsSheet(
            visible = overlay is Overlay.HiddenApps,
            apps = vm.hiddenApps,
            onUnhide = { key ->
                vm.unhide(key)
                if (vm.hiddenApps.isEmpty()) vm.overlay = Overlay.Wallpaper(WallpaperFocus.HiddenApps)
            },
            // Hidden apps are reached from Personalization, and Back returns there.
            onDismiss = { vm.overlay = Overlay.Wallpaper(WallpaperFocus.HiddenApps) },
        )

        WallpaperSheet(
            visible = overlay is Overlay.Wallpaper,
            focusTarget = (overlay as? Overlay.Wallpaper)?.focus ?: WallpaperFocus.Default,
            onSettled = { sheetIn = it },
            warm = sheetWarm,
            onDismiss = { vm.overlay = Overlay.ControlCenter(CcPage.Main, focus = ControlCenterFocus.Personalize) },
            hiddenCount = vm.hiddenApps.size,
            onHiddenApps = { vm.whenUnlocked { vm.overlay = Overlay.HiddenApps } },
            // Locking needs nothing; unlocking, the PIN where one is set.
            onHomeLock = { on ->
                if (on == AerialSettings.homeLocked) Unit
                else if (on) AerialSettings.chooseHomeLocked(true)
                else vm.whenUnlocked { AerialSettings.chooseHomeLocked(false); vm.overlay = Overlay.Wallpaper() }
            },
            onKids = vm::setUpKidsMode,
            onAbout = { vm.overlay = Overlay.About },
            onStartScreensaver = {
                vm.overlay = Overlay.None
                onStartScreensaver()
            },
            onPin = { on ->
                if (on) vm.overlay = Overlay.Pin(PinMode.Create) { vm.overlay = Overlay.Wallpaper() }
                // Kids mode cannot be left without a PIN: it goes with it.
                else vm.whenUnlocked { AerialSettings.choosePin(null); Restricted.chooseEnabled(false); vm.overlay = Overlay.Wallpaper() }
            },
        )

        // From Personalize; Back returns to the sheet it was opened from.
        AboutSheet(
            visible = overlay is Overlay.About,
            onDismiss = { vm.overlay = Overlay.Wallpaper() },
        )

        val pin = overlay as? Overlay.Pin
        PinPad(
            visible = pin != null,
            mode = pin?.mode,
            onDone = { pin?.onDone?.invoke() },
            onCancel = { vm.overlay = Overlay.None },
        )

        // PHONE-SEAM: the shared app search, the same overlay the child desktop composes. It
        // closes before the app is launched, so the launch route — a session app, a watched app,
        // a plain launch — draws over Home as it always does. The field takes the box's seat, so
        // the box that was tapped is the one that starts typing.
        if (searchOpen) {
            val searchHome = remember(apps, vm.folderApps) {
                { query: String ->
                    searchHomeApps(apps, vm.folderApps, query)
                        .map { AppSearchHit(it, enabled = true, value = it) }
                }
            }
            AppSearchOverlay(
                fieldStart = if (pagedSpec != null) pagedSearchStart else padSearchStart,
                fieldBottom = padSearchBottom,
                fieldWidth = if (pagedSpec != null) pagedSearchWidth else padSearchWidth,
                fieldTop = if (pagedSpec != null) pagedContentTop else null,
                search = searchHome,
                onDismiss = { searchOpen = false },
                onLaunch = { hit ->
                    searchOpen = false
                    PhoneHomeShow.noteLaunchPage(hit.value.packageName, pagedPage)
                    onLaunch(hit.value, null)
                },
            )
        }

        NoticeBanner(
            vm.notice,
            Modifier.align(Alignment.TopCenter).padding(
                top = phoneTopChromeTop(base = 24.dp, gap = 0.dp),
            ),
            vm.noticeGlyph,
        )

        Screensaver(visible = vm.screensaverVisible, apps = apps, now = now, skips = vm.screensaverSkips, carry = when {
                filmSaver -> if (Wallpapers.isVideo()) SaverCarry.Video(homeVideo) else SaverCarry.Film(liveFilm)
                stillCarry != null -> stillCarry
                else -> null
            },
        )
    }
}
