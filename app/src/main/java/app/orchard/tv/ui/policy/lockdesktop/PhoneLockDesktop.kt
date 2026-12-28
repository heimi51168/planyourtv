package app.orchard.tv.ui.policy.lockdesktop

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.orchard.tv.ProductTraits
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.system.PhoneMoveLog
import app.orchard.tv.system.Sounds
import app.orchard.tv.ui.PhoneLayout
import app.orchard.tv.ui.PhonePadDockSpec
import app.orchard.tv.ui.home.AppTile
import app.orchard.tv.ui.home.PhoneFolderPopup
import app.orchard.tv.ui.home.homeGridColumns
import app.orchard.tv.ui.phoneClockScale
import app.orchard.tv.ui.phoneFavoritesRegion
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.phonePillSpec
import app.orchard.tv.ui.phoneShelfClockTop
import app.orchard.tv.ui.phoneShortLandscape
import app.orchard.tv.ui.phoneTopChromeTop
import app.orchard.tv.ui.phoneWindowSize
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * PHONE-SEAM: the child desktop on the phone shell, arranged by the finger. The tiles, folders
 * and arrangement are the TV dock's ([LockDockTiles], [LockDockData]); only the input differs:
 * holding an icon picks it up, it follows the finger, a release on another tile folds the two
 * into a folder (or into the folder there) and any other release takes the nearest slot. A
 * folder opens as Home's card ([PhoneFolderPopup]); holding a child and carrying it out moves it
 * onto the desktop.
 *
 * This is Home's phone drag state machine ([HomeScreen]) applied to the same Home arrangement
 * the launcher and the session desktop draw, so a move made here is the move the owner sees
 * after a temporary unlock. The policy still decides which apps are drawn: the tiles come from
 * [LockDockData], already filtered to the member's configured lists.
 */
@Composable
internal fun PhoneLockDesktop(
    data: LockDockData,
    state: LockDockState,
    onFocused: (LockDockId) -> Unit,
    onSelect: (LockDockId) -> Unit,
    onGatewayAppFocused: (AppEntry) -> Unit,
    onGatewayAppSelected: (AppEntry) -> Unit,
    onStudyAppFocused: (AppEntry) -> Unit,
    onStudyAppSelected: (AppEntry, Rect?) -> Unit,
    onUnlimitedAppFocused: (AppEntry) -> Unit,
    onUnlimitedAppSelected: (AppEntry, Rect?) -> Unit,
    /** A folder tile owns the dock's focus now, by its store key (a keyboard or remote on a pad). */
    onFolderFocused: (String) -> Unit = {},
    /** False while a modal sheet owns the screen; keeps every tile out of touch and focus. */
    interactive: Boolean = true,
    /** False while an action message uses the line under the dock, so a name cannot overlap it. */
    showNames: Boolean = true,
    /** True while the bottom search box is out: the tiles end at the box's top edge. */
    searchBarVisible: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val items = data.items
    if (items.isEmpty()) return
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // PHONE-SEAM: the child lock desktop's favorites block under the clock, the same geometry
    // and handoff as the parent Home. The lock identity above uses the same pill / clock top.
    val windowWidth = phoneWindowSize().first
    val fullWindowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    // PHONE-SEAM: the pad splits the desktop's tiles into a fixed compact dock (pinned actions
    // first, then the dock apps) plus a six-column centered drawer grid. Phone keeps the old
    // all-in-one grid and dock row.
    val padDockSpec = padDockSpecAtWindow()
    val padMode = padDockSpec != null
    val actionCount = if (padMode) items.takeWhile { it is LockDockItem.Action }.size else 0
    val dockKeySet = if (padMode) data.layout.dockKeys.toHashSet() else emptySet()
    val dockAppItems = if (padMode) {
        items.drop(actionCount).takeWhile { it.storeKey in dockKeySet }
    } else emptyList()
    val dockTotal = if (padMode) actionCount + dockAppItems.size else 0
    val drawerCount = if (padMode) (items.size - dockTotal).coerceAtLeast(0) else items.size
    val metrics = lockDockMetricsAtWindow(homeGridColumns(), drawerCount)
    val pillTablet = phoneIsTablet()
    val pillTop = phoneTopChromeTop(
        base = if (PhoneLayout.isPhone || pillTablet) 34.dp else 28.dp,
        gap = if (pillTablet) 10.dp else if (PhoneLayout.isPhone) 8.dp else 4.dp,
    )
    val clockTop = phoneShelfClockTop(80.dp, pillTop, phonePillSpec(pillTablet).height)
    val favoritesColumns = if (padMode) PhoneLayout.favoritesColumns(windowWidth, fullWindowHeight) else metrics.columns
    val favoritesRegion = phoneFavoritesRegion(
        isPhone = true,
        windowWidth = windowWidth,
        usableHeight = metrics.screenH,
        columns = favoritesColumns,
        tablet = pillTablet,
        landscape = windowWidth > fullWindowHeight,
        shortLandscape = phoneShortLandscape(),
        clockTop = clockTop,
        clockScale = phoneClockScale(),
    )
    val collapsePx = with(density) { metrics.collapse.toPx() }
    // The favorites overlay is composed while the shelf is home or one of its icons is being
    // carried; its drop mapping follows the scroll fence, exactly as on Home.
    val favoriteShelfShown = remember(favoritesRegion, collapsePx) {
        derivedStateOf { favoritesRegion != null && state.scroll.value <= collapsePx / 2f }
    }
    val favoriteDragActive = remember(favoritesRegion) {
        derivedStateOf {
            favoritesRegion != null && state.dragKey != null && state.dragFromFavorites
        }
    }
    LaunchedEffect(state.dragKey) { if (state.dragKey == null) state.dragFromFavorites = false }
    val favoriteStart = if (padMode) maxOf(favoritesColumns, dockTotal) else metrics.columns
    val favoriteCount = if (padMode && favoritesRegion != null) {
        minOf(favoritesRegion.count, (items.size - favoriteStart).coerceAtLeast(0))
    } else 0
    val favoriteEnd = if (padMode) favoriteStart + favoriteCount else
        if (favoritesRegion != null) metrics.columns + favoritesRegion.count else metrics.columns
    val padClipHidden = if (padDockSpec != null) fullWindowHeight - (padDockSpec.boxTop - 16.dp) else 0.dp
    val padClipShown = if (padDockSpec != null) {
        fullWindowHeight - (padDockSpec.boxTop - 12.dp - LockDockSearchPillHeight - 8.dp)
    } else 0.dp
    val favoriteRequesters = remember { HashMap<String, FocusRequester>() }
    fun favoriteRequester(key: String) = favoriteRequesters.getOrPut(key) { FocusRequester() }

    // The open folder, while it is still one of the desktop's tiles.
    val openFolder = state.openFolderId?.let { key -> items.firstOrNull { it.key == key } as? LockDockItem.FolderItem }
    // A folder can lose its last visible child (or the policy its last app) while it is open.
    LaunchedEffect(state.openFolderId, openFolder) {
        if (state.openFolderId != null && openFolder == null) state.openFolderId = null
    }

    // The phone has no D-pad focus ring, but AppTile still wants requesters. They are never
    // asked to take focus beyond what a tap already does.
    val requesters = remember(items.map { it.key }) {
        items.associate { it.key to FocusRequester() }
    }
    val spareFocus = remember { FocusRequester() }

    val tileWpx = with(density) { metrics.tileW.toPx() }
    val tileHpx = with(density) { metrics.tileH.toPx() }
    // The drop area of a tile is its icon plus the name under it, as on Home.
    val cellHpx = with(density) { (metrics.tileH + PhoneLayout.nameRoom).toPx() }
    val slopPx = with(density) { PhoneLayout.mergeSlop.toPx() }

    fun favoriteSlotAt(index: Int): Offset? {
        val region = favoritesRegion ?: return null
        val start = if (padMode) favoriteStart else metrics.columns
        val end = if (padMode) favoriteEnd else items.size
        if (index < start || index >= end) return null
        val (x, y) = region.slot(index - start) ?: return null
        return with(density) { Offset(x.toPx(), y.toPx()) }
    }
    fun slotAt(index: Int): Offset {
        val at = index.coerceIn(0, (items.lastIndex).coerceAtLeast(0))
        if (padMode && padDockSpec != null) {
            if (at < dockTotal) {
                val (dx, dy) = padDockSpec.slotTopLeft(at, dockTotal.coerceAtLeast(1))
                return with(density) { Offset(dx.toPx(), dy.toPx() + state.scroll.value) }
            }
            if (favoritesRegion != null && favoriteShelfShown.value) {
                favoriteSlotAt(at)?.let { return it }
            }
            val local = (at - dockTotal).coerceAtLeast(0)
            val (x, y) = metrics.slot(local)
            return with(density) { Offset(x.toPx(), y.toPx()) }
        }
        if (favoritesRegion != null && favoriteShelfShown.value) {
            favoriteSlotAt(at)?.let { return it }
        }
        val (x, y) = metrics.slot(at)
        return with(density) { Offset(x.toPx(), y.toPx()) }
    }

    /** The finger in the tiles' content coordinates: the lifted icon's top-left plus its grab. */
    fun fingerNow(): Offset = state.dragPos + state.dragGrab

    /** PHONE-SEAM: whether the pad finger sits in the fixed dock band (window coordinates). */
    fun padFingerInDockBand(): Boolean {
        val spec = padDockSpec ?: return false
        val finger = fingerNow()
        val screenY = with(density) { (finger.y - state.scroll.value).toDp() }
        return spec.isOnBand(screenY)
    }

    /** Whether a drag that started in the open folder has left its card, in window coordinates. */
    val folderExit = derivedStateOf {
        val card = state.folderCardBounds
        if (state.dragFolderId == null || card.width <= 0f) {
            false
        } else {
            !card.inflate(slopPx).contains(fingerNow() - Offset(0f, state.scroll.value))
        }
    }

    /** [folderExit], but one-way for the gesture: once the card is left it stays left. */
    val folderAway = derivedStateOf { folderExit.value || state.folderLeft }

    /** PHONE-SEAM: the pad's nearest drop target among its fixed dock and visible tiles. */
    fun padNearestIndex(point: Offset, shelfOnly: Boolean): Int {
        val spec = padDockSpec ?: return -1
        val region = favoritesRegion
        var best = -1
        var bestDist = Float.MAX_VALUE
        val tile = metrics.tileW
        val half = with(density) { tile.toPx() } / 2f
        val scroll = state.scroll.value
        fun consider(index: Int, cx: Float, cy: Float) {
            val dx = cx - point.x
            val dy = cy - point.y
            val d = dx * dx + dy * dy
            if (d < bestDist) {
                bestDist = d
                best = index
            }
        }
        val pointScreenY = with(density) { (point.y - scroll).toDp() }
        val inDockBand = spec.isOnBand(pointScreenY)
        if (inDockBand && dockTotal > 0) {
            val x0 = with(density) { spec.groupX0(dockTotal).toPx() }
            val pitch = with(density) { spec.pitchX.toPx() }
            val cy = with(density) { spec.top.toPx() } + scroll + half
            for (i in 0 until dockTotal) {
                if (items.getOrNull(i) is LockDockItem.Action) continue
                consider(i, x0 + pitch * i + half, cy)
            }
        }
        val onShelf = region != null && (shelfOnly || favoriteShelfShown.value)
        if (onShelf && region != null) {
            val favHalf = with(density) { region.tile.toPx() } / 2f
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
        for (local in 0 until drawerCount) {
            val index = dockTotal + local
            val (x, y) = metrics.slot(local)
            consider(index, with(density) { x.toPx() } + half, with(density) { y.toPx() } + half)
        }
        return best
    }

    /** The nearest tile under [center], skipping the fixed actions, which never move. */
    fun nearestTileIndex(center: Offset): Int {
        if (padMode) return padNearestIndex(center, shelfOnly = false)
        var best = -1
        var bestDist = Float.MAX_VALUE
        items.forEachIndexed { index, item ->
            if (item is LockDockItem.Action) return@forEachIndexed
            val (x, y) = metrics.slot(index)
            val dx = with(density) { (x + metrics.tileW / 2).toPx() } - center.x
            val dy = with(density) { (y + metrics.tileH / 2).toPx() } - center.y
            val distance = dx * dx + dy * dy
            if (distance < bestDist) {
                bestDist = distance
                best = index
            }
        }
        return best
    }

    /** The nearest drop slot while the favorites block is home, else the plain tile grid. */
    fun nearestDropIndex(point: Offset): Int {
        if (padMode) return padNearestIndex(point, shelfOnly = false)
        val region = favoritesRegion
        if (region != null && favoriteShelfShown.value) {
            val index = with(density) {
                region.nearestIndex(point.x.toDp().value, point.y.toDp().value, items.size) { i ->
                    items.getOrNull(i) !is LockDockItem.Action
                }
            }
            if (index >= 0) return index
        }
        return nearestTileIndex(point)
    }

    /**
     * The tile a release would fold into, or -1. A fold needs the lifted icon to sit on the
     * target icon ([PhoneLayout.mergeOverlapFraction]): releasing anywhere on a tile's cell
     * (icon and name) used to group the two, which made an app dragged out of a folder fold into
     * a neighbour by accident (owner report, 2026-12-05). Anything short of that is a plain move
     * to the nearest tile. Fixed actions never take a tile; a folder tile only ever moves.
     */
    fun folderTargetAt(): Int {
        val fromFolder = state.dragFolderId
        if (fromFolder == null) {
            val dragged = items.firstOrNull { it.key == state.dragKey }
            if (dragged is LockDockItem.FolderItem) return -1
        } else if (!folderAway.value) {
            // The icon has not left the card yet: the tiles under it are not the drop's target.
            return -1
        }
        // PHONE-SEAM: the favorites shelf folds exactly like the drawer grid (2026-12-25):
        // a drop on another app or an existing folder forms/joins a folder.
        val centre = Offset(state.dragPos.x + tileWpx / 2f, state.dragPos.y + tileHpx / 2f)
        val to = nearestDropIndex(centre)
        if (to !in items.indices) return -1
        val item = items[to]
        if (!item.enabled) return -1
        // A drag within the desktop never folds a tile into its own slot; an icon out of a
        // folder may land on any tile except the folder it came from, which is a return.
        if (fromFolder == null && to == state.dragFrom) return -1
        if (fromFolder != null && item.storeKey == fromFolder) return -1
        val overlap = PhoneLayout.iconOverlapFraction(state.dragPos, slotAt(to), tileWpx, tileHpx)
        return if (overlap >= PhoneLayout.mergeOverlapFraction) to else -1
    }

    /** Whether the finger lines up with a row of tiles; edge scrolling leaves such a row alone. */
    fun fingerOnARow(finger: Offset): Boolean {
        if (padMode) {
            val rows = (drawerCount + metrics.columns - 1) / metrics.columns
            for (row in 0 until rows) {
                val local = row * metrics.columns
                if (local >= drawerCount) break
                val (x, yDp) = metrics.slot(local)
                val y = with(density) { yDp.toPx() }
                if (finger.y >= y - slopPx && finger.y <= y + cellHpx + slopPx) return true
            }
            return false
        }
        val rows = (items.size + metrics.columns - 1) / metrics.columns
        for (row in 0 until rows) {
            val y = slotAt(row * metrics.columns).y
            if (finger.y >= y - slopPx && finger.y <= y + cellHpx + slopPx) return true
        }
        return false
    }

    fun clearDrag() {
        state.dragKey = null
        state.dragFrom = -1
        state.dragFromFavorites = false
        state.dragLive = false
        state.dragGhost = null
        state.dragFolderId = null
        state.mergeHover = -1
        state.folderLeft = false
    }

    /** Puts the picked-up icon back where it came from, without dropping it anywhere. */
    fun cancelDrag() {
        val from = state.dragFrom
        PhoneMoveLog.i(
            "child cancel key=${state.dragKey} from=$from pos=${state.dragPos} " +
                "finger=${fingerNow()} scroll=${state.scroll.value}",
        )
        clearDrag()
        if (from >= 0) state.dragPos = slotAt(from)
    }

    /** The tile a release would fold into right now; the release decides, this only previews. */
    val mergeTarget = folderTargetAt()
    // The tile under a held icon pops at once; leaving it calls the pop off. Staying 180ms adds
    // the haptic and sound that confirm the two will fold rather than swap.
    LaunchedEffect(state.dragLive, state.dragKey, mergeTarget) {
        if (!state.dragLive) {
            if (state.dragKey == null) state.mergeHover = -1
            return@LaunchedEffect
        }
        state.mergeHover = mergeTarget
        if (mergeTarget !in items.indices) return@LaunchedEffect
        delay(180)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (!ProductTraits.isPhone) Sounds.select()
    }

    /** Flies the icon from the finger to a computed content [end], then runs [done]. */
    fun settleAtOffset(end: Offset, done: () -> Unit) {
        val start = state.dragPos
        scope.launch {
            animate(
                0f,
                1f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            ) { fraction, _ ->
                state.dragPos = Offset(
                    start.x + (end.x - start.x) * fraction,
                    start.y + (end.y - start.y) * fraction,
                )
            }
            done()
        }
    }

    /** Flies the icon from the finger to [to]'s slot, then lets [done] arrange the store. */
    fun settle(to: Int, done: () -> Unit) {
        val end = if (to >= 0) slotAt(to) else state.dragPos
        settleAtOffset(end, done)
    }

    fun startDrag(
        item: LockDockItem,
        bounds: Rect?,
        grab: Offset,
        fromFavorites: Boolean = false,
    ) {
        if (state.dragKey != null || !interactive) {
            PhoneMoveLog.i(
                "child pick ignored key=${item.key} dragKey=${state.dragKey} " +
                    "interactive=$interactive",
            )
            return
        }
        val index = items.indexOfFirst { it.key == item.key }
        if (index < 0) {
            PhoneMoveLog.i("child pick ignored key=${item.key} (not among the dock's items)")
            return
        }
        state.dragBounds = bounds
        state.dragKey = item.key
        state.dragFrom = index
        state.dragFromFavorites = fromFavorites
        state.dragGrab = grab
        state.dragLive = true
        // PHONE-SEAM: a favorites-shelf drag has no grid focus change of its own; keep the
        // shelf's scroll on release instead of snapping to a previously focused grid row
        // (which jumped to the bottom search box).
        state.fingerScrolled = fromFavorites || (padMode && index < dockTotal)
        state.mergeHover = -1
        state.dragGhost = null
        state.dragFolderId = null
        state.dragPos = slotAt(index)
        PhoneMoveLog.i(
            "child pick key=${item.key} index=$index slot=${state.dragPos} grab=$grab " +
                "tile=${metrics.tileW}x${metrics.tileH} " +
                "cellH=${metrics.tileH + PhoneLayout.nameRoom} cols=${metrics.columns} " +
                "rows=${(items.size + metrics.columns - 1) / metrics.columns} " +
                "screenH=${metrics.screenH} top=${metrics.top} restY=${metrics.restY} " +
                "pitchY=${metrics.pitchY} scroll=${state.scroll.value} " +
                "maxScroll=${metrics.maxScroll} fav=$fromFavorites",
        )
    }

    fun endDrag(item: LockDockItem, moved: Boolean) {
        if (state.dragKey != item.key) {
            PhoneMoveLog.i("child end ignored key=${item.key} dragKey=${state.dragKey}")
            return
        }
        val from = state.dragFrom
        PhoneMoveLog.i(
            "child end key=${item.key} moved=$moved from=$from pos=${state.dragPos} " +
                "finger=${fingerNow()} scroll=${state.scroll.value} " +
                "nearest=${nearestDropIndex(fingerNow())} merge=${folderTargetAt()} fav=${state.dragFromFavorites}",
        )
        val source = item.storeKey ?: run { cancelDrag(); return }
        state.dragLive = false
        state.mergeHover = -1
        if (!moved) {
            cancelDrag()
            return
        }
        val merge = folderTargetAt()
        if (merge in items.indices) {
            // Let go with the lifted icon nearly on top of another tile: the two fold into a
            // folder (or into the folder there), and the icon settles onto that tile first so
            // the folder forms where it visibly landed.
            val target = items[merge]
            PhoneMoveLog.i("child end merge key=${item.key} onto=${target.key} slot=$merge")
            settle(merge) {
                data.layout.applyDrop(source, null, target, merge = true)
                state.dragKey = null
                state.dragFrom = -1
                state.dragFromFavorites = false
            }
            return
        }
        if (padMode && padDockSpec != null) {
            val spec = padDockSpec
            val fromDock = from in 0 until dockTotal
            val inBand = padFingerInDockBand()
            val to = nearestDropIndex(fingerNow())
            PhoneMoveLog.i(
                "child end pad key=${item.key} to=$to from=$from dock=$dockTotal " +
                    "inBand=$inBand targetKey=${items.getOrNull(to)?.key}",
            )
            fun finish(after: () -> Unit) {
                state.dragKey = null
                state.dragFrom = -1
                state.dragFromFavorites = false
                after()
            }
            if (fromDock) {
                if (inBand) {
                    val targetItem = items.getOrNull(to)
                    if (to in 0 until dockTotal && to != from && targetItem != null &&
                        targetItem !is LockDockItem.Action && targetItem.storeKey != null
                    ) {
                        val targetKey = targetItem.storeKey!!
                        settleAtOffset(slotAt(to)) {
                            data.layout.moveInDock(source, targetKey)
                            finish {}
                        }
                    } else {
                        cancelDrag()
                    }
                } else if (to >= dockTotal && to in items.indices) {
                    val targetItem = items[to]
                    val targetKey = targetItem.storeKey
                    if (targetItem !is LockDockItem.Action && targetKey != null) {
                        settleAtOffset(slotAt(to)) {
                            data.layout.moveOutOfDockTo(source, targetKey)
                            finish {}
                        }
                    } else {
                        cancelDrag()
                    }
                } else if (to < 0) {
                    val local = drawerCount
                    val (ex, ey) = metrics.slot(local)
                    val end = with(density) { Offset(ex.toPx(), ey.toPx()) }
                    settleAtOffset(end) {
                        data.layout.moveOutOfDockToEnd(source)
                        finish {}
                    }
                } else {
                    cancelDrag()
                }
                return
            }
            val dockFull = dockTotal >= spec.maxSlots
            if (inBand) {
                if (!dockFull) {
                    val newTotal = dockTotal + 1
                    val (sx, sy) = spec.slotTopLeft(newTotal - 1, newTotal)
                    val end = with(density) {
                        Offset(sx.toPx(), sy.toPx() + state.scroll.value)
                    }
                    settleAtOffset(end) {
                        data.layout.dockAppend(source)
                        finish {}
                    }
                } else {
                    val targetItem = items.getOrNull(to)
                    if (to in 0 until dockTotal && targetItem != null &&
                        targetItem !is LockDockItem.Action && targetItem.storeKey != null
                    ) {
                        val targetKey = targetItem.storeKey!!
                        settleAtOffset(slotAt(to)) {
                            data.layout.swapIntoDock(source, targetKey)
                            finish {}
                        }
                    } else {
                        cancelDrag()
                    }
                }
                return
            }
            if (to >= dockTotal && to in items.indices && to != from) {
                val target = items[to]
                settle(to) {
                    data.layout.applyDrop(source, null, target, merge = false)
                    finish {}
                }
            } else {
                cancelDrag()
            }
            return
        }
        val shelfDrop = favoritesRegion != null && favoriteShelfShown.value
        val to = nearestDropIndex(fingerNow()).let { if (it >= 0) it else from }
        PhoneMoveLog.i(
            "child end move key=${item.key} to=$to from=$from " +
                "targetKey=${items.getOrNull(to)?.key}",
        )
        if (to < 0 || to == from) {
            cancelDrag()
            return
        }
        val target = items.getOrNull(to) ?: run { cancelDrag(); return }
        // A favorite that stayed in the favorites block keeps settling through its overlay
        // tile; one dropped on the dock or in the grid row hands the settle to its real tile.
        if (state.dragFromFavorites && !(shelfDrop && to in metrics.columns until favoriteEnd)) {
            state.dragFromFavorites = false
        }
        // The grid takes its new order once the icon has settled into the slot under the finger.
        settle(to) {
            data.layout.applyDrop(source, null, target, merge = false)
            state.dragKey = null
            state.dragFrom = -1
            state.dragFromFavorites = false
        }
    }

    /** Picks up a child of the open folder; the ghost crosses the card's edge, the card fades. */
    fun startFolderDrag(app: AppEntry, bounds: Rect, grab: Offset) {
        val folderKey = state.openFolderId ?: return
        if (state.dragKey != null || !interactive) return
        state.dragBounds = bounds
        state.dragKey = app.packageName
        state.dragFrom = -1
        state.dragFromFavorites = false
        state.dragFolderId = folderKey
        state.dragGhost = app
        state.dragGrab = grab
        state.dragLive = true
        // PHONE-SEAM: a folder carried out while the favorites shelf is home stays on the shelf.
        state.fingerScrolled = favoritesRegion != null && favoriteShelfShown.value
        state.mergeHover = -1
        state.folderLeft = false
        // The popup reports window bounds; the drag lives in the tiles' content coordinates.
        state.dragPos = Offset(bounds.left, bounds.top + state.scroll.value)
        PhoneMoveLog.i(
            "child folder pick pkg=${app.packageName} folder=$folderKey grab=$grab " +
                "bounds=$bounds pos=${state.dragPos} scroll=${state.scroll.value}",
        )
    }

    /** Puts an app dragged out of the folder back on its tile inside it. */
    fun returnFolderDrag(app: AppEntry) {
        if (state.dragKey != app.packageName) return
        PhoneMoveLog.i(
            "child folder return pkg=${app.packageName} pos=${state.dragPos} " +
                "finger=${fingerNow()} scroll=${state.scroll.value} exit=${folderExit.value}",
        )
        val start = state.dragPos
        val home = state.dragBounds?.let { Offset(it.left, it.top + state.scroll.value) }
        // The drop means "stay": the card is back at once, the app flies home.
        state.dragFolderId = null
        state.mergeHover = -1
        if (home == null) {
            clearDrag()
            return
        }
        scope.launch {
            animate(
                0f,
                1f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            ) { fraction, _ ->
                state.dragPos = Offset(
                    start.x + (home.x - start.x) * fraction,
                    start.y + (home.y - start.y) * fraction,
                )
            }
            clearDrag()
        }
    }

    /** The icon has left the folder on the desktop: the card closes behind it. */
    fun finishFolderDrop() {
        state.dragKey = null
        state.dragFrom = -1
        state.dragLive = false
        state.dragGhost = null
        state.dragFolderId = null
        state.mergeHover = -1
        state.openFolderId = null
    }

    fun endFolderDrag(app: AppEntry, moved: Boolean) {
        val folderKey = state.dragFolderId ?: return
        if (state.dragKey != app.packageName) return
        state.dragLive = false
        state.mergeHover = -1
        PhoneMoveLog.i(
            "child folder end pkg=${app.packageName} moved=$moved folder=$folderKey " +
                "pos=${state.dragPos} finger=${fingerNow()} scroll=${state.scroll.value} " +
                "exit=${folderExit.value} merge=${folderTargetAt()}",
        )
        if (!moved) {
            clearDrag()
            return
        }
        if (!folderAway.value) {
            // The drag never left the card: the drop means "stay". Once it has left, folderAway
            // stays true, so a release back over the card's old place is an ordinary drop.
            returnFolderDrag(app)
            return
        }
        val finger = fingerNow()
        // Back on the folder's own tile, under finger or lifted icon, the app only returns.
        val sourceAt = items.indexOfFirst { it.storeKey == folderKey }
        val onSource = sourceAt >= 0 && (
            PhoneLayout.fingerOnTile(finger, slotAt(sourceAt), tileWpx, cellHpx, slopPx) ||
                PhoneLayout.fingerOnTile(
                    Offset(state.dragPos.x + tileWpx / 2f, state.dragPos.y + tileHpx / 2f),
                    slotAt(sourceAt), tileWpx, cellHpx, slopPx,
                )
            )
        if (onSource) {
            returnFolderDrag(app)
            return
        }
        val merge = folderTargetAt()
        if (merge in items.indices) {
            // Onto another tile: the folder it makes (or joins) takes the target's slot.
            val target = items[merge]
            settle(merge) {
                data.layout.applyDrop(app.packageName, folderKey, target, merge = true)
                finishFolderDrop()
            }
            return
        }
        if (padMode && padDockSpec != null) {
            val spec = padDockSpec
            val inBand = padFingerInDockBand()
            val to = nearestDropIndex(finger)
            if (inBand) {
                if (dockTotal < spec.maxSlots) {
                    val newTotal = dockTotal + 1
                    val (sx, sy) = spec.slotTopLeft(newTotal - 1, newTotal)
                    val end = with(density) {
                        Offset(sx.toPx(), sy.toPx() + state.scroll.value)
                    }
                    settleAtOffset(end) {
                        data.layout.moveOutOfFolderToDock(app.packageName)
                        finishFolderDrop()
                    }
                    return
                }
                val targetItem = items.getOrNull(to)
                if (to in 0 until dockTotal && targetItem != null &&
                    targetItem !is LockDockItem.Action && targetItem.storeKey != null &&
                    targetItem.storeKey != folderKey
                ) {
                    val dockKey = targetItem.storeKey!!
                    settleAtOffset(slotAt(to)) {
                        data.layout.swapOutOfFolderIntoDock(app.packageName, dockKey)
                        finishFolderDrop()
                    }
                    return
                }
                returnFolderDrag(app)
                return
            }
            if (to >= dockTotal && to in items.indices && items[to].storeKey != null &&
                items[to].storeKey != folderKey
            ) {
                val target = items[to]
                settle(to) {
                    data.layout.applyDrop(app.packageName, folderKey, target, merge = false)
                    finishFolderDrop()
                }
                return
            }
            returnFolderDrag(app)
            return
        }
        // Open desktop: the app takes the slot under it.
        val to = nearestDropIndex(finger)
        if (to < 0 || items[to].storeKey == folderKey) {
            returnFolderDrag(app)
            return
        }
        val target = items[to]
        settle(to) {
            data.layout.applyDrop(app.packageName, folderKey, target, merge = false)
            finishFolderDrop()
        }
    }

    // A finger held near the top or bottom edge scrolls the grid while an icon is picked up; the
    // icon stays under the finger because its content offset grows with the scroll. The scroll
    // follows the drag position alone (as Launcher3's scroll zones): it used to stop while the
    // finger lined up with a row, so a fold was never turned into a reorder, but on the phone a
    // row fills almost the whole pitch, so that stalled the drag at the edge and row 0 — the
    // dock row — could never be reached (`PhoneMove` report, 2026-12-04). The 400 ms dwell still
    // separates a passing touch from an aimed hold, and a fold pops and ticks at 180 ms first.
    val maxScrollPx = with(density) { metrics.maxScroll.toPx() }
    LaunchedEffect(state.dragLive, maxScrollPx) {
        if (!state.dragLive) return@LaunchedEffect
        val edge = with(density) { 110.dp.toPx() }
        val speed = with(density) { 1000.dp.toPx() }
        val viewport = with(density) { metrics.screenH.toPx() }
        val dwell = 400_000_000L
        var inZoneSince = -1L
        var lastState = ""
        var lastLog = 0L
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = now
            // A drag from the folder may scroll only once it has left the card; one-way, so the
            // card's old place no longer blocks after an exit.
            val folderBlocked = state.dragFolderId != null && !folderAway.value
            // The finger, not the lifted icon: both move together with the scroll.
            val centre = state.dragPos.y + state.dragGrab.y - state.scroll.value
            val inPadDockBand = padMode && padDockSpec?.isOnBand(
                with(density) { centre.toDp() },
            ) == true
            val direction = when {
                inPadDockBand -> 0f
                centre < edge -> -((edge - centre) / edge)
                centre > viewport - edge -> (centre - (viewport - edge)) / edge
                else -> 0f
            }.coerceIn(-1f, 1f)
            val onRow = fingerOnARow(fingerNow())
            // TEMPORARY (vivo top-edge report): as on the phone home, repeat the decision on a
            // change and once a second at an edge, so a stalled edge scroll shows its reason.
            // `onRow` is logged but no longer gates the scroll.
            val stateName = when {
                folderBlocked -> "folder"
                direction == 0f -> "idle"
                inZoneSince < 0L -> "enter"
                now - inZoneSince < dwell -> "dwell"
                else -> "scroll"
            }
            if (stateName != lastState || (direction != 0f && now - lastLog > 1_000_000_000L)) {
                PhoneMoveLog.i(
                    "child edge state=$stateName centre=${with(density) { centre.toDp() }}dp " +
                        "dir=$direction onRow=$onRow finger=${fingerNow()} " +
                        "scroll=${state.scroll.value} maxScroll=$maxScrollPx " +
                        "inZoneMs=${if (inZoneSince < 0L) -1 else (now - inZoneSince) / 1_000_000} " +
                        "viewport=${with(density) { viewport.toDp() }}dp",
                )
                lastState = stateName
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
            val next = (state.scroll.value + direction * speed * dt).coerceIn(0f, maxScrollPx)
            val applied = next - state.scroll.value
            if (applied == 0f) {
                PhoneMoveLog.throttled("child-edge-clamp", 500) {
                    "child edge clamp scroll=${state.scroll.value} maxScroll=$maxScrollPx " +
                        "dir=$direction centre=${with(density) { centre.toDp() }}dp"
                }
                continue
            }
            PhoneMoveLog.throttled("child-edge-scroll", 150) {
                "child edge scroll applied=${with(density) { applied.toDp() }}dp " +
                    "scroll=${state.scroll.value} dir=$direction " +
                    "centre=${with(density) { centre.toDp() }}dp"
            }
            state.scroll.snapTo(next)
            state.dragPos += Offset(0f, applied)
            // The finger owns the scroll position from here on: releasing must not let the
            // dock's focus-follow spring snap the grid back to the focused row.
            state.fingerScrolled = true
        }
    }

    // Nothing survives the desktop leaving composition: a PIN or timer sheet must not return to
    // a half-finished drag or an open folder.
    DisposableEffect(Unit) {
        onDispose {
            clearDrag()
            state.openFolderId = null
        }
    }

    if (state.dragging) BackHandler { cancelDrag() }

    val drag = if (interactive) {
        LockDockDrag(
            onStart = { item, bounds, grab -> startDrag(item, bounds, grab) },
            onDrag = { item, delta ->
                if (state.dragKey == item.key) {
                    state.dragPos += delta
                    PhoneMoveLog.throttled("child-move-${item.key}", 200) {
                        "child move key=${item.key} delta=$delta pos=${state.dragPos} " +
                            "finger=${fingerNow()} scroll=${state.scroll.value} " +
                            "nearest=${nearestTileIndex(fingerNow())} " +
                            "merge=${folderTargetAt()}"
                    }
                } else {
                    PhoneMoveLog.throttled("child-miss-${item.key}", 500) {
                        "child move ignored key=${item.key} dragKey=${state.dragKey}"
                    }
                }
            },
            onEnd = { item, moved -> endDrag(item, moved) },
            onCancel = { item -> if (state.dragKey == item.key) cancelDrag() },
        )
    } else {
        null
    }

    Box(modifier.fillMaxSize()) {
        // PHONE-SEAM: the bottom search box's seat owns the last strip of the screen while the
        // box is out; the tiles are cut at its top edge (following its slide) instead of being
        // drawn under the glass, as the phone's own launcher keeps its grid above the box.
        // Only the tiles are cut: an open folder's card and a carried icon draw whole above.
        Box(
            Modifier.fillMaxSize().then(
                if (padMode) Modifier else Modifier.searchBarContentClip(searchBarVisible),
            ),
        ) {
            LockDockTiles(
                items = items,
                metrics = metrics,
                state = state,
                requesters = requesters,
                firstFocus = spareFocus,
                startFocus = spareFocus,
                resetFocus = false,
                // The folder's card owns the finger while it is open.
                interactive = interactive && openFolder == null,
                // PHONE-SEAM: names stay visible while a tile is carried (owner report 2026-12-25).
                showNames = showNames,
                nameAlways = true,
                dragKey = state.dragKey,
                mergeTargetKey = items.getOrNull(state.mergeHover)?.key,
                dragPosition = { state.dragPos },
                favoritesEnd = if (favoritesRegion != null) favoriteEnd else 0,
                dragFromFavorites = state.dragFromFavorites,
                padMode = padMode,
                padDockTotal = dockTotal,
                padDockSpec = padDockSpec,
                padFavoriteStart = if (favoritesRegion != null) favoriteStart else items.size,
                padFavoriteEnd = if (favoritesRegion != null) favoriteEnd else items.size,
                padClipHidden = padClipHidden,
                padClipShown = padClipShown,
                padSearchVisible = searchBarVisible,
                onFocused = { item ->
                    if (!state.dragging) {
                        when (item) {
                            is LockDockItem.Action -> onFocused(item.slot.id)
                            is LockDockItem.App -> when (item.category) {
                                LockDockCategory.GATEWAY -> onGatewayAppFocused(item.app)
                                LockDockCategory.STUDY -> onStudyAppFocused(item.app)
                                LockDockCategory.UNLIMITED -> onUnlimitedAppFocused(item.app)
                            }
                            is LockDockItem.FolderItem -> onFolderFocused(item.folder.key)
                        }
                    }
                },
                onClick = { item, bounds ->
                    when (item) {
                        is LockDockItem.Action -> onSelect(item.slot.id)
                        is LockDockItem.App -> when (item.category) {
                            LockDockCategory.GATEWAY -> onGatewayAppSelected(item.app)
                            LockDockCategory.STUDY -> onStudyAppSelected(item.app, bounds)
                            LockDockCategory.UNLIMITED -> onUnlimitedAppSelected(item.app, bounds)
                        }
                        is LockDockItem.FolderItem -> {
                            state.folderCardBounds = Rect.Zero
                            state.openFolderId = item.folder.key
                        }
                    }
                },
                // Holding a tile is the finger drag's pickup; AppTile takes the hold on the phone.
                onLongPress = { _, _ -> },
                drag = drag,
            )
            // PHONE-SEAM: the child desktop's favorites block over the shelf identity, drawn
            // from the items after the dock row (fixed actions stay in the dock row, so the slice
            // holds policy apps and folders only). Same geometry, drag state and fade handoff as
            // the parent Home's block; the scrolled grid rows take over past half the collapse.
            val region = favoritesRegion
            val overlayShown = favoriteShelfShown.value || favoriteDragActive.value
            if (region != null && overlayShown) {
                val overlayFavCount = if (padMode) favoriteCount
                else minOf(region.count, (items.size - metrics.columns).coerceAtLeast(0))
                val overlayFavStart = if (padMode) favoriteStart else metrics.columns
                Box(Modifier.fillMaxSize().offset { IntOffset(0, -state.scroll.value.roundToInt()) }) {
                    for (slot in 0 until overlayFavCount) {
                        val item = items.getOrNull(overlayFavStart + slot) ?: continue
                        if (item is LockDockItem.Action) continue
                        key("fav:" + item.key) {
                            val index = overlayFavStart + slot
                            val draggingFromShelf = favoriteDragActive.value && state.dragKey == item.key
                            val gridDragCarries = !state.dragFromFavorites && state.dragKey == item.key
                            val (fx, fy) = region.slot(slot)!!
                            val favPx = with(density) { IntOffset(fx.roundToPx(), fy.roundToPx()) }
                            val overlayDrag = drag
                            AppTile(
                                app = item.app,
                                width = metrics.tileW,
                                height = metrics.tileH,
                                focusRequester = favoriteRequester(item.key),
                                enabled = item.enabled && interactive && openFolder == null &&
                                    !state.moving,
                                moving = state.movingKey == item.key,
                                opacity = {
                                    when {
                                        gridDragCarries -> 0f
                                        !item.enabled -> 0.35f
                                        else -> 1f
                                    }
                                },
                                // Touch only: taking focus here would move the grid's focused
                                // row into the hidden rows and scroll the shelf away.
                                onFocused = {},
                                onClick = { bounds ->
                                    when (item) {
                                        is LockDockItem.Action -> {}
                                        is LockDockItem.App -> when (item.category) {
                                            LockDockCategory.GATEWAY -> onGatewayAppSelected(item.app)
                                            LockDockCategory.STUDY -> onStudyAppSelected(item.app, bounds)
                                            LockDockCategory.UNLIMITED -> onUnlimitedAppSelected(item.app, bounds)
                                        }
                                        is LockDockItem.FolderItem -> {
                                            state.folderCardBounds = Rect.Zero
                                            state.openFolderId = item.folder.key
                                        }
                                    }
                                },
                                onLongPress = { _ -> },
                                modifier = Modifier
                                    .zIndex(if (draggingFromShelf) 1f else 0f)
                                    .offset {
                                        if (draggingFromShelf) {
                                            IntOffset(
                                                state.dragPos.x.roundToInt(),
                                                state.dragPos.y.roundToInt(),
                                            )
                                        } else {
                                            favPx
                                        }
                                    }
                                    .graphicsLayer {
                                        alpha = when {
                                            gridDragCarries -> 0f
                                            draggingFromShelf -> 1f
                                            else -> (1f - state.scroll.value / collapsePx * 2f)
                                                .coerceIn(0f, 1f)
                                        }
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                    },
                                rowEnd = region.rowEnd(slot, index == items.lastIndex),
                                // PHONE-SEAM: names stay visible while a favorite is carried or
                                // hovered for a folder fold (same as the drawer grid).
                                showName = showNames,
                                nameOnPlate = false,
                                nameAlways = true,
                                lifted = draggingFromShelf,
                                mergeTarget = state.mergeHover == index,
                                onDragStart = if (overlayDrag != null) {
                                    { b, g -> startDrag(item, b, g, fromFavorites = true) }
                                } else null,
                                onDrag = if (overlayDrag != null) {
                                    { delta -> overlayDrag.onDrag(item, delta) }
                                } else null,
                                onDragEnd = if (overlayDrag != null) {
                                    { moved -> overlayDrag.onEnd(item, moved) }
                                } else null,
                                onDragCancel = if (overlayDrag != null) {
                                    { overlayDrag.onCancel(item) }
                                } else null,
                            )
                        }
                    }
                }
            }
        }

        // Kept composed through its exit animation, as Home keeps its popup.
        PhoneFolderPopup(
            name = openFolder?.folder?.name,
            apps = openFolder?.children?.map { it.app }.orEmpty(),
            visible = openFolder != null,
            enabled = openFolder != null && interactive,
            tileW = metrics.tileW,
            tileH = metrics.tileH,
            columns = metrics.columns,
            dragKey = state.dragKey,
            canDrag = openFolder != null && interactive,
            // The card hides as the drag leaves it and stays hidden until the drop is over —
            // crossing its old place again must not bring it back. Its content remains
            // composed for the whole gesture.
            dragHidden = state.dragFolderId != null && (folderAway.value || state.dragKey == null),
            onDragStart = { app, bounds, grab -> startFolderDrag(app, bounds, grab) },
            onDrag = { app, delta ->
                if (state.dragKey == app.packageName) {
                    state.dragPos += delta
                    if (folderExit.value) state.folderLeft = true
                }
            },
            onDragEnd = { app, moved -> endFolderDrag(app, moved) },
            onDragCancel = { app -> if (state.dragKey == app.packageName) cancelDrag() },
            onCardBounds = { state.folderCardBounds = it },
            onLaunch = { app, bounds ->
                val folder = openFolder
                val child = folder?.children?.firstOrNull { it.app.packageName == app.packageName }
                if (child != null && child.enabled) {
                    state.openFolderId = null
                    when (child.category) {
                        LockDockCategory.GATEWAY -> onGatewayAppSelected(child.app)
                        LockDockCategory.STUDY -> onStudyAppSelected(child.app, bounds)
                        LockDockCategory.UNLIMITED -> onUnlimitedAppSelected(child.app, bounds)
                    }
                }
            },
            // Child mode exposes no app menu; a hold inside the folder is the drag out.
            onLongPress = { _, _ -> },
            // Back, the close button and a tap outside all come here. While a child is being
            // carried out, BACK means "put it back": the card stays open and the drag ends. The
            // popup's own handler is the innermost one, so the desktop's BACK cannot see the
            // press first and leave the icon floating.
            onDismiss = { if (state.dragging) cancelDrag() else state.openFolderId = null },
        )

        // The app carried out of the folder follows the finger above everything, drawn at the
        // root so it can cross the card's edge.
        val ghost = state.dragGhost
        if (ghost != null) {
            AppTile(
                app = ghost,
                width = metrics.tileW,
                height = metrics.tileH,
                focusRequester = spareFocus,
                enabled = false,
                moving = false,
                onFocused = {},
                onClick = {},
                onLongPress = {},
                modifier = Modifier.offset {
                    IntOffset(
                        state.dragPos.x.roundToInt(),
                        (state.dragPos.y - state.scroll.value).roundToInt(),
                    )
                },
                showName = false,
                lifted = true,
            )
        }
    }
}