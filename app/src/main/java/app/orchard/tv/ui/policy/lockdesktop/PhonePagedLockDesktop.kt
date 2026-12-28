package app.orchard.tv.ui.policy.lockdesktop

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.ui.PhoneHomePageSpec
import app.orchard.tv.ui.PhoneLayout
import app.orchard.tv.ui.home.PhoneBoundarySwipeController
import app.orchard.tv.ui.home.PhoneDesktopModel
import app.orchard.tv.ui.home.PhoneDesktopOp
import app.orchard.tv.ui.home.PhonePagedDesktop
import app.orchard.tv.ui.home.PhoneTile
import app.orchard.tv.ui.home.phoneDesktopModel
import app.orchard.tv.ui.phoneClockScale
import app.orchard.tv.ui.phoneHomeGrid
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.phonePillSpec
import app.orchard.tv.ui.phoneShelfClockTop
import app.orchard.tv.ui.phoneTopChromeTop
import app.orchard.tv.ui.phoneWindowSize
import app.orchard.tv.ui.policy.lockdesktop.AppSearchPill
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.graphicsLayer

/**
 * PHONE-SEAM: the child lock desktop's horizontally paged shell. It builds the sparse tile
 * model from the active scope's arrangement (`data.layout`, which delegates to the launcher's
 * own [app.orchard.tv.HomeViewModel]) and draws the shared [PhonePagedDesktop], so dragging,
 * folder folding and dragging out of a folder behave exactly as on the parent Home / temporary
 * exit desktop. Fixed action cards stay first in the dock; the child's surfaces never show the
 * long-press card. Waiting states are handled by the host (pure text notice, this composable not
 * composed).
 */
@Composable
internal fun PhonePagedLockDesktop(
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
    onFolderFocused: (String) -> Unit = {},
    interactive: Boolean = true,
    pagerEnabled: Boolean = true,
    showNames: Boolean = true,
    searchTop: Dp,
    searchStart: Dp,
    searchWidth: Dp,
    windowWidth: Dp,
    searchEnabled: Boolean = true,
    onSearchClick: () -> Unit,
    onPageChanged: (Int) -> Unit = {},
    /** Shared boundary-swipe draw state so the lock screen's identity mirrors the home page. */
    boundary: PhoneBoundarySwipeController? = null,
    onLongPressActive: (Boolean) -> Unit = {},
    /** Current wallpaper picture / film poster, under the blurred snapshot's film hole. */
    blurBackdropBase: ImageBitmap? = null,
    /** Reports when the long-press blur snapshot covers the desktop (host hides live identity). */
    onBlurSnapshotShown: (Boolean) -> Unit = {},
    /** Reports the clock-page slot count / app-page block so the store can compact empty pages. */
    onGridGeometry: (Int, Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val items = data.items
    if (items.isEmpty()) return
    val density = LocalDensity.current
    val fullHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val usableHeight = (fullHeight - navBottom).coerceAtLeast(1.dp)
    val pillTablet = phoneIsTablet()
    val pillTop = phoneTopChromeTop(
        base = if (PhoneLayout.isPhone || pillTablet) 34.dp else 28.dp,
        gap = if (pillTablet) 10.dp else if (PhoneLayout.isPhone) 8.dp else 4.dp,
    )
    val contentTop = pillTop + phonePillSpec(pillTablet).height + 12.dp
    val spec: PhoneHomePageSpec = PhoneLayout.homePageSpec(windowWidth, usableHeight, contentTop) ?: return
    val clockTop = phoneShelfClockTop(80.dp, pillTop, phonePillSpec(pillTablet).height)
    val clockScale = phoneClockScale()
    val clockRight = AerialSettings.clockRight
    val homeGrid = remember(windowWidth, usableHeight, clockTop, clockScale, clockRight, contentTop) {
        phoneHomeGrid(
            windowWidth = windowWidth,
            usableHeight = usableHeight,
            clockTop = clockTop,
            clockScale = clockScale,
            clockRight = clockRight,
            contentTop = contentTop,
        )
    }
    val homeCount = homeGrid?.count ?: 0
    LaunchedEffect(homeCount, spec.pageSize) {
        if (homeCount > 0) onGridGeometry(homeCount, spec.pageSize)
    }
    val padDockSpec = padDockSpecAtWindow()

    val actions = items.takeWhile { it is LockDockItem.Action }
    val restItems = items.drop(actions.size)
    val layout = data.layout

    fun tileKeyOf(item: LockDockItem): String = when (item) {
        is LockDockItem.Action -> item.key
        else -> item.storeKey ?: item.app.packageName
    }

    fun tileOf(item: LockDockItem): PhoneTile = when (item) {
        is LockDockItem.Action -> PhoneTile(
            key = item.key,
            app = item.app,
            enabled = item.enabled,
            fixed = true,
        )
        is LockDockItem.App -> PhoneTile(
            key = tileKeyOf(item),
            app = item.app,
            enabled = item.enabled,
            manageable = false,
            removable = false,
        )
        is LockDockItem.FolderItem -> PhoneTile(
            key = item.folder.key,
            app = item.app,
            enabled = item.enabled,
            folderId = item.folder.id,
            manageable = false,
            removable = false,
            children = item.children.map { child ->
                PhoneTile(
                    key = child.app.packageName,
                    app = child.app,
                    enabled = child.enabled,
                    manageable = false,
                    removable = false,
                )
            },
        )
    }

    val tileKeys = remember(items) { items.map(::tileKeyOf) }
    val requesters = remember(tileKeys) { tileKeys.associateWith { FocusRequester() } }
    val spareFocus = remember { FocusRequester() }

    val tilesByKey = remember(restItems) {
        restItems.mapNotNull { item ->
            item.storeKey?.let { it to tileOf(item) }
        }.toMap()
    }
    val actionTiles = remember(actions) { actions.map(::tileOf) }
    val dockCapacity = if (padDockSpec != null) padDockSpec.maxSlots else spec.columns
    val dockAppSlots = (dockCapacity - actionTiles.size).coerceAtLeast(0)
    val dockApps = remember(layout.dockKeys, tilesByKey) {
        layout.dockKeys.mapNotNull { tilesByKey[it] }
    }
    val dockShownApps = dockApps.take(dockAppSlots)
    val overflowDock = dockApps.drop(dockAppSlots)
    val dockTiles = actionTiles + dockShownApps

    val cells = layout.cells
    val baseModel = remember(homeCount, spec.pageSize, cells, tilesByKey, dockTiles) {
        phoneDesktopModel(
            homeCount = homeCount,
            pageSize = spec.pageSize,
            cells = cells,
            tilesByKey = tilesByKey,
            dockTiles = dockTiles,
        )
    }
    val model: PhoneDesktopModel = remember(baseModel, overflowDock, homeGrid) {
        if (homeGrid == null || overflowDock.isEmpty()) {
            baseModel
        } else {
            // A dock app the row has no room for is shown in the first free clock-page slots.
            val homeSlots = HashMap(baseModel.homeSlots)
            var slot = 0
            for (tile in overflowDock) {
                while (slot < homeGrid.count && homeSlots.containsKey(slot)) slot++
                if (slot >= homeGrid.count) break
                homeSlots[slot] = tile
                slot++
            }
            baseModel.copy(homeSlots = homeSlots)
        }
    }

    fun applyOp(op: PhoneDesktopOp) {
        when (op) {
            is PhoneDesktopOp.ToCell -> layout.dropOnCell(op.key, op.cell, op.moves)
            is PhoneDesktopOp.ToDock -> layout.dropOnDock(op.key, op.targetKey)
            is PhoneDesktopOp.ToDockAt -> layout.dropOnDockAt(op.key, op.index)
            is PhoneDesktopOp.Merge -> layout.mergeAt(op.key, op.targetKey)
            is PhoneDesktopOp.ReorderDock -> layout.moveInDock(op.key, op.targetKey)
            is PhoneDesktopOp.ReorderDockAt -> layout.moveInDockTo(op.key, op.index)
            is PhoneDesktopOp.ReorderFolder -> layout.moveInFolder(op.key, op.targetKey)
            is PhoneDesktopOp.FolderOutToCell -> layout.dropOutOfFolderOnCell(op.key, op.cell, op.moves)
            is PhoneDesktopOp.FolderOutToDock -> layout.dropOutOfFolderToDock(op.key, op.targetKey)
            is PhoneDesktopOp.FolderOutToDockAt -> layout.dropOutOfFolderToDockAt(op.key, op.index)
            is PhoneDesktopOp.FolderOutMerge -> layout.mergeOutOfFolderAt(op.key, op.targetKey)
        }
    }

    fun itemForTile(tile: PhoneTile): LockDockItem? =
        items.firstOrNull { item ->
            when (item) {
                is LockDockItem.Action -> item.key == tile.key
                else -> item.storeKey == tile.key
            }
        }

    val openFolderId = state.openFolderId
        ?.takeIf { it.startsWith(FOLDER_KEY_PREFIX) }
        ?.removePrefix(FOLDER_KEY_PREFIX)

    PhonePagedDesktop(
        model = model,
        spec = spec,
        homeGrid = homeGrid,
        padDockSpec = padDockSpec,
        windowWidth = windowWidth,
        interactive = interactive,
        pagerEnabled = pagerEnabled,
        showNames = showNames,
        openFolderId = openFolderId,
        focusRequester = { key -> requesters[key] ?: spareFocus },
        onTileClick = { tile, bounds ->
            when (val item = itemForTile(tile)) {
                is LockDockItem.Action -> onSelect(item.slot.id)
                is LockDockItem.App -> when (item.category) {
                    LockDockCategory.GATEWAY -> onGatewayAppSelected(item.app)
                    LockDockCategory.STUDY -> onStudyAppSelected(item.app, bounds)
                    LockDockCategory.UNLIMITED -> onUnlimitedAppSelected(item.app, bounds)
                }
                is LockDockItem.FolderItem -> {}
                null -> {}
            }
        },
        onFolderChildClick = { folderKey, child, bounds ->
            val folderItem = items.firstOrNull {
                it is LockDockItem.FolderItem && it.folder.key == folderKey
            } as? LockDockItem.FolderItem
            val lockChild = folderItem?.children?.firstOrNull { it.app.packageName == child.key }
            if (lockChild != null && lockChild.enabled) {
                state.openFolderId = null
                when (lockChild.category) {
                    LockDockCategory.GATEWAY -> onGatewayAppSelected(lockChild.app)
                    LockDockCategory.STUDY -> onStudyAppSelected(lockChild.app, bounds)
                    LockDockCategory.UNLIMITED -> onUnlimitedAppSelected(lockChild.app, bounds)
                }
            }
        },
        onOpenFolder = { id ->
            state.folderCardBounds = Rect.Zero
            state.openFolderId = id?.let { FOLDER_KEY_PREFIX + it }
        },
        onOp = ::applyOp,
        holdMenu = null,
        onTileFocused = { tile ->
            when (val item = itemForTile(tile)) {
                is LockDockItem.Action -> onFocused(item.slot.id)
                is LockDockItem.App -> when (item.category) {
                    LockDockCategory.GATEWAY -> onGatewayAppFocused(item.app)
                    LockDockCategory.STUDY -> onStudyAppFocused(item.app)
                    LockDockCategory.UNLIMITED -> onUnlimitedAppFocused(item.app)
                }
                is LockDockItem.FolderItem -> onFolderFocused(item.folder.key)
                null -> {}
            }
        },
        onPageChanged = onPageChanged,
        boundary = boundary,
        onLongPressActive = onLongPressActive,
        blurBackdropBase = blurBackdropBase,
        onBlurSnapshotShown = onBlurSnapshotShown,
        onDragKey = { key ->
            state.dragKey = key
            if (key == null) {
                state.dragLive = false
                state.dragFrom = -1
                state.mergeHover = -1
            } else {
                state.dragLive = true
            }
        },
        negativePage = {
            Box(Modifier.fillMaxSize()) {
                AppSearchPill(
                    onClick = { if (searchEnabled) onSearchClick() },
                    modifier = Modifier
                        .offset(y = searchTop)
                        .padding(start = searchStart)
                        .width(searchWidth)
                        .graphicsLayer { alpha = if (searchEnabled) 1f else 0.55f },
                )
            }
        },
        modifier = modifier,
    )
}
