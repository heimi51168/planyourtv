package app.orchard.tv.ui.policy.lockdesktop

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orchard.tv.ProductTraits
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.ui.PhoneLayout
import app.orchard.tv.ui.home.FolderView
import app.orchard.tv.ui.home.homeGridColumns
import app.orchard.tv.ui.phoneWindowSize
import app.orchard.tv.ui.home.PlatePadH
import app.orchard.tv.ui.home.PlatePadV
import app.orchard.tv.ui.home.gridGap
import app.orchard.tv.ui.home.restTileWidth

/**
 * The lock desktop's shared left edge: the clock, the estimate band, the dock row and its hint all
 * start on this margin, which is Aerial's own grid margin. PHONE-SEAM: the phone shell keeps the
 * same margin as its Home grid instead (32dp on phones, 40dp on tablets); TV stays at Aerial's
 * 56dp. Read it only inside composition: the phone margin follows the window width.
 */
internal val LockDesktopStart: Dp
    @Composable get() = lockDesktopStartAtWindow()

/** [LockDesktopStart] for the window in front, callable from non-composable geometry. */
@Composable
internal fun lockDesktopStartAtWindow(): Dp =
    if (ProductTraits.isPhone) PhoneLayout.gridMargin(phoneWindowSize().first) else 56.dp

/** Home's shelf constants (HomeScreen.GridMetrics), for the lock screen's dock row. */
private val LockDockScreenW = 960.dp
private val LockDockScreenH = 540.dp
private val LockDockRowNameRoom = 50.dp
private val LockDockPlateMarginBottom = 30.dp
private val LockDockPeekClearance = 12.dp
private val LockDockHintGap = 4.dp
private val LockDockRowAboveTop = 72.dp

/**
 * Aerial's one-row grid, reproduced for the lock desktop: the dock is the top row on the glass
 * plate, and the parent's study apps continue in the rows below, scrolling up as on Home. Real
 * app tiles name the focused app under it, as Home does; the fixed action cards already carry
 * their names in their artwork and draw no second label. The rows already reserve name room, so
 * Home's two-row shelf and the extra name room on its plate do not apply here.
 */
internal data class LockDockMetrics(
    val columns: Int,
    val tileCount: Int,
    val rows: Int,
    val tileW: Dp,
    val tileH: Dp,
    val gap: Dp,
    val left: Dp,
    val top: Dp,
    val rowWidth: Dp,
    val plateOn: Boolean,
    val peek: Boolean,
    val pitchX: Dp,
    val pitchY: Dp,
    val restY: Dp,
    val collapse: Dp,
    /** The screen height these numbers were laid out for; TV's 540dp unless on a phone. */
    val screenH: Dp = LockDockScreenH,
) {
    /** The plate's bottom, or the top row's bottom when Home draws no plate. */
    val shelfBottom: Dp
        get() = top + tileH + if (plateOn) PlatePadV else 0.dp

    /** Just under the shelf, in the little space Home leaves below its top row. */
    val hintTop: Dp get() = shelfBottom + LockDockHintGap

    val plateLeft: Dp get() = left - PlatePadH
    val plateTop: Dp get() = top - PlatePadV
    val plateRight: Dp get() = left + rowWidth + PlatePadH

    /** Rows below the shelf wait for the scroll unless the next one peeks under it. */
    val hiddenFrom: Int get() = if (peek) Int.MAX_VALUE else columns

    fun slot(index: Int): Pair<Dp, Dp> =
        (left + pitchX * (index % columns)) to (top + pitchY * (index / columns))

    /**
     * How far the grid scrolls for a row: Home's own limit, keeping the row above in view and the
     * bottom of the last row clear of the screen edge.
     */
    fun scrollFor(row: Int): Dp {
        if (row <= 0) return 0.dp
        val wanted = top + pitchY * row - restY
        val bottom = top + pitchY * rows + 36.dp - screenH
        return minOf(wanted, maxOf(bottom, top + pitchY - restY))
    }

    val maxScroll: Dp get() = scrollFor(rows - 1).coerceAtLeast(0.dp)
}

/**
 * Aerial's desktop geometry for the lock's dock row and the grid below it, on the 960×540 dp
 * canvas. The same `peekNextRow`, `homePlate` and `homeColumns` settings move both screens.
 *
 * PHONE-SEAM: the phone shell passes its real window size so the row is laid out on the screen
 * it actually has; the defaults keep every TV call exactly as it was.
 */
internal fun lockDockMetrics(
    columns: Int,
    tiles: Int,
    screenW: Dp = LockDockScreenW,
    screenH: Dp = LockDockScreenH,
    start: Dp = 56.dp,
): LockDockMetrics {
    val cols = columns.coerceAtLeast(1)
    val count = tiles.coerceAtLeast(0)
    val rows = ((count + cols - 1) / cols).coerceAtLeast(1)
    // PHONE-SEAM: square icons and Home's row pitch on the phone; TV's 16:9 tiles otherwise.
    val phone = ProductTraits.isPhone
    val tileW = restTileWidth(screenW, cols)
    val tileH = if (phone) tileW else tileW * 9f / 16f
    val gap = gridGap(cols, screenW)
    val pitchX = tileW + gap
    val pitchY = if (phone) PhoneLayout.rowPitch(tileH, screenW) else tileH + LockDockRowNameRoom
    val plateOn = AerialSettings.homePlate
    // PHONE-SEAM: the phone lock dock does not peek the next row, matching the parent home.
    val peek = AerialSettings.peekNextRow && !ProductTraits.isPhone
    val top = when {
        peek -> screenH - pitchY - LockDockPeekClearance
        plateOn -> screenH - tileH - (LockDockPlateMarginBottom + PlatePadV)
        else -> screenH - tileH - 70.dp
    }
    val restY = maxOf(screenH * 0.37f, LockDockRowAboveTop + pitchY)
    val collapse = (top - restY).coerceAtLeast(pitchY / 2)
    val rowWidth = tileW * cols + gap * (cols - 1).coerceAtLeast(0)
    return LockDockMetrics(
        columns = cols,
        tileCount = count,
        rows = rows,
        tileW = tileW,
        tileH = tileH,
        gap = gap,
        left = start,
        top = top,
        rowWidth = rowWidth,
        plateOn = plateOn,
        peek = peek,
        pitchX = pitchX,
        pitchY = pitchY,
        restY = restY,
        collapse = collapse,
        screenH = screenH,
    )
}

/**
 * [lockDockMetrics] for the window actually in front: the TV canvas on a TV build, the real
 * window on the phone shell. Both the dock and the plate behind it ask here, so they always agree.
 */
@Composable
internal fun lockDockMetricsAtWindow(columns: Int, tiles: Int): LockDockMetrics =
    if (ProductTraits.isPhone) {
        val (width, height) = phoneWindowSize()
        // PHONE-SEAM: the dock and the rows under it stop above the system navigation bar (the
        // 3-button keys are always visible there; gesture navigation only takes a thin strip),
        // while the wallpaper keeps the whole window. TV hides its bars and keeps its canvas.
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        lockDockMetrics(columns, tiles, width, height - navBottom, lockDesktopStartAtWindow())
    } else {
        lockDockMetrics(columns, tiles)
    }

/**
 * Shared by the dock, the backdrop's plate and the identity above it: the grid's scroll and the
 * index of the dock tile holding focus. The scroll is read in draw or layout only, so entering
 * the grid does not recompose the lock screen frame by frame.
 */
@Stable
internal class LockDockState {
    val scroll = Animatable(0f)
    var focusedIndex by mutableStateOf<Int?>(null)

    /** Bumped after a move or merge so the tiles re-read the child desktop's store. */
    var layoutRevision by mutableIntStateOf(0)

    /** The folder whose overlay is open, by store key (`folder:<id>`); null when none is. */
    var openFolderId by mutableStateOf<String?>(null)

    /** The store key of the icon the TV's move mode has picked up; null when not moving. */
    var movingKey by mutableStateOf<String?>(null)

    /** The folder the moving icon came out of, by store key; null when it came from the desktop. */
    var movingFromFolderId by mutableStateOf<String?>(null)

    /** A tile to take focus once the next arrangement is composed, by store key. */
    var pendingFocusKey by mutableStateOf<String?>(null)

    // PHONE-SEAM: the finger drag, ported from Home's phone grid. [dragKey] is the AppTile key
    // of the icon under the finger (a LockDockItem key from the desktop, a child's package name
    // from inside a folder), [dragPos] its content offset as it follows the finger, and
    // [mergeHover] the index of the tile a release would fold it into.
    var dragKey by mutableStateOf<String?>(null)
    var dragFrom by mutableIntStateOf(-1)
    var dragBounds by mutableStateOf<Rect?>(null)
    var dragLive by mutableStateOf(false)
    var dragPos by mutableStateOf(Offset.Zero)
    var dragGrab by mutableStateOf(Offset.Zero)
    var mergeHover by mutableIntStateOf(-1)
    var dragFolderId by mutableStateOf<String?>(null)
    var dragGhost by mutableStateOf<AppEntry?>(null)
    var folderCardBounds by mutableStateOf(Rect.Zero)

    val moving: Boolean get() = movingKey != null
    val folderOpen: Boolean get() = openFolderId != null
    val dragging: Boolean get() = dragKey != null
}

@Composable
internal fun rememberLockDockState(): LockDockState = remember { LockDockState() }

/**
 * The lock screen's action row and the grid under it, in Aerial's own desktop grammar. The fixed
 * actions come first; then the policy apps, arranged by the child desktop's own store
 * ([LockDockLayoutStore]) in folders and order the parent or child set by moving icons. The first
 * row sits where the dock always sat, on its glass plate; what does not fit continues in the rows
 * below. With [AerialSettings.peekNextRow] the second row shows its top edge under the plate, and
 * moving down scrolls the grid up exactly as Home does. [LockDockTiles] draws the tiles for both
 * this dock and the phone shell.
 *
 * Holding OK on an app or folder picks it up, as Home's move mode does; the D-pad then walks the
 * tiles that can take it (the fixed actions leave focus search), a short OK drops it there and a
 * held OK folds it into the tile it is on. Back puts it back. A folder opens its overlay with OK;
 * holding one of its children picks that child up for moving out.
 */
@Composable
internal fun LockDesktopDock(
    data: LockDockData,
    onFocused: (LockDockId) -> Unit,
    onSelect: (LockDockId) -> Unit,
    onGatewayAppFocused: (AppEntry) -> Unit,
    onGatewayAppSelected: (AppEntry) -> Unit,
    onStudyAppFocused: (AppEntry) -> Unit,
    onStudyAppSelected: (AppEntry, Rect?) -> Unit,
    onUnlimitedAppFocused: (AppEntry) -> Unit,
    onUnlimitedAppSelected: (AppEntry, Rect?) -> Unit,
    firstFocus: FocusRequester,
    startFocus: FocusRequester,
    state: LockDockState,
    resetFocus: Boolean = false,
    /** False while a modal sheet owns the screen; keeps every tile out of focus search. */
    interactive: Boolean = true,
    /** False while an action message uses the line under the dock, so a name cannot overlap it. */
    showNames: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = data.store
    val items = data.items
    if (items.isEmpty()) return

    // The open folder, while it is still one of the desktop's tiles.
    val openFolder = state.openFolderId?.let { key -> items.firstOrNull { it.key == key } as? LockDockItem.FolderItem }
    // A folder can lose its last visible child (or the policy its last app) while it is open.
    LaunchedEffect(state.openFolderId, openFolder) {
        if (state.openFolderId != null && openFolder == null) state.openFolderId = null
    }

    val metrics = lockDockMetricsAtWindow(homeGridColumns(), items.size)
    // Actions and apps share one grid; keying by tile keeps its focus and press state when an
    // action card appears, disappears, or the app lists are edited.
    val requesters = remember(items.map { it.key }) {
        items.associate { it.key to FocusRequester() }
    }
    val movingItemKey = state.movingKey?.let { key -> items.firstOrNull { it.storeKey == key }?.key }

    // The first enabled tile and START are wired to the host's own requesters, as they always
    // were; everything else uses its own from the map. Focus must be asked of the one attached.
    val firstEnabledKey = items.firstOrNull { it.enabled }?.key
    fun requesterFor(item: LockDockItem): FocusRequester = when {
        item.key == firstEnabledKey -> firstFocus
        item is LockDockItem.Action && item.slot.id == LockDockId.START -> startFocus
        else -> requesters.getValue(item.key)
    }

    // After a move or a merge, the tile it touched takes focus once the new order is composed.
    LaunchedEffect(items, state.pendingFocusKey) {
        val key = state.pendingFocusKey ?: return@LaunchedEffect
        val tile = items.firstOrNull { it.storeKey == key }
        withFrameNanos { }
        if (tile != null) runCatching { requesterFor(tile).requestFocus() }
        state.pendingFocusKey = null
    }

    /** Ends a move without arranging anything: the icon goes back where it was. */
    fun cancelMove() {
        val source = state.movingKey
        val from = state.movingFromFolderId
        state.movingKey = null
        state.movingFromFolderId = null
        if (from != null) {
            // Back into the folder it came out of; FolderView reopens on the icon it remembers.
            state.openFolderId = from
        } else {
            state.pendingFocusKey = source
        }
    }

    /** Picks up [item] for the move mode, unless it is a fixed action or cannot be touched. */
    fun startMove(item: LockDockItem) {
        val key = item.storeKey ?: return
        if (!item.enabled || !interactive) return
        state.movingKey = key
        state.movingFromFolderId = null
        state.openFolderId = null
    }

    /** Picks up a folder's child: the tile behind is where the move sets out from. */
    fun startMoveOut(child: LockDockApp, folderKey: String) {
        state.openFolderId = null
        state.movingKey = child.app.packageName
        state.movingFromFolderId = folderKey
        state.pendingFocusKey = folderKey
    }

    fun folderName(target: AppEntry): String = lockDockFolderName(context, store, target)

    /**
     * Drops the moving icon on [item]: a short OK moves it to the target's slot, a held OK folds
     * the two into a folder (or into the target folder). Folders never nest; the fixed actions
     * never reach here. Every path is the same store call the phone's finger drag makes.
     */
    fun drop(item: LockDockItem, merge: Boolean) {
        val source = state.movingKey ?: return
        if (!interactive) return
        val result = store.applyDrop(source, state.movingFromFolderId, item, merge, ::folderName)
        // Dropped on the icon itself, or back on the folder it came out of: nothing to arrange.
        if (result == null) {
            cancelMove()
            return
        }
        if (result.changed) {
            state.movingKey = null
            state.movingFromFolderId = null
            state.pendingFocusKey =
                result.madeFolderId?.let { FOLDER_KEY_PREFIX + it } ?: result.targetKey
            state.layoutRevision++
        } else {
            cancelMove()
        }
    }

    fun launchChild(child: LockDockApp, bounds: Rect?) {
        when (child.category) {
            LockDockCategory.GATEWAY -> onGatewayAppSelected(child.app)
            LockDockCategory.STUDY -> onStudyAppSelected(child.app, bounds)
            LockDockCategory.UNLIMITED -> onUnlimitedAppSelected(child.app, bounds)
        }
    }

    if (state.moving) BackHandler { cancelMove() }

    // The desktop leaving composition (a PIN, the timer sheet or the quiz replaces it) must not
    // come back mid-move or with a folder open.
    DisposableEffect(Unit) {
        onDispose {
            state.movingKey = null
            state.movingFromFolderId = null
            state.openFolderId = null
            state.pendingFocusKey = null
        }
    }

    LockDockTiles(
        items = items,
        metrics = metrics,
        state = state,
        requesters = requesters,
        firstFocus = firstFocus,
        startFocus = startFocus,
        resetFocus = resetFocus,
        // The folder's overlay owns the keys while it is open, as Home's does.
        interactive = interactive && openFolder == null,
        showNames = showNames,
        moving = state.moving,
        movingKey = movingItemKey,
        onFocused = { item ->
            // Walking the grid while moving must not move the policy's own focus markers.
            if (!state.moving) {
                when (item) {
                    is LockDockItem.Action -> onFocused(item.slot.id)
                    is LockDockItem.App -> when (item.category) {
                        LockDockCategory.GATEWAY -> onGatewayAppFocused(item.app)
                        LockDockCategory.STUDY -> onStudyAppFocused(item.app)
                        LockDockCategory.UNLIMITED -> onUnlimitedAppFocused(item.app)
                    }
                    is LockDockItem.FolderItem -> Unit
                }
            }
        },
        onClick = { item, bounds ->
            if (state.moving) {
                drop(item, merge = false)
            } else {
                when (item) {
                    is LockDockItem.Action -> onSelect(item.slot.id)
                    is LockDockItem.App -> when (item.category) {
                        LockDockCategory.GATEWAY -> onGatewayAppSelected(item.app)
                        LockDockCategory.STUDY -> onStudyAppSelected(item.app, bounds)
                        LockDockCategory.UNLIMITED -> onUnlimitedAppSelected(item.app, bounds)
                    }
                    is LockDockItem.FolderItem -> state.openFolderId = item.folder.key
                }
            }
        },
        onLongPress = { item, _ ->
            if (state.moving) drop(item, merge = true) else startMove(item)
        },
        modifier = modifier,
    )

    // Kept composed through its exit animation, as Home keeps it; before any folder is opened it
    // draws nothing.
    FolderView(
        name = openFolder?.folder?.name,
        apps = openFolder?.children?.map { it.app }.orEmpty(),
        visible = openFolder != null,
        enabled = openFolder != null && interactive && !state.moving,
        tileW = metrics.tileW,
        tileH = metrics.tileH,
        gap = metrics.gap,
        columns = metrics.columns,
        margin = metrics.left,
        onLaunch = { app, bounds ->
            val folder = openFolder
            val child = folder?.children?.firstOrNull { it.app.packageName == app.packageName }
            if (child != null && child.enabled) {
                state.openFolderId = null
                launchChild(child, bounds)
            }
        },
        onLongPress = { app, _ ->
            val folder = openFolder
            val child = folder?.children?.firstOrNull { it.app.packageName == app.packageName }
            if (folder != null && child != null && child.enabled && interactive) {
                startMoveOut(child, folder.folder.key)
            }
        },
        onDismiss = {
            val key = state.openFolderId
            state.openFolderId = null
            state.pendingFocusKey = key
        },
    )
}
