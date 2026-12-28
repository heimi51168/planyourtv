package app.orchard.tv.ui.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.ui.PhoneHomePageSpec
import app.orchard.tv.ui.PhonePadDockSpec
import app.orchard.tv.ui.phoneHomeGrid
import app.orchard.tv.ui.policy.PolicyHomeSubjectBadge
import app.orchard.tv.ui.policy.lockdesktop.AppSearchPill
import app.orchard.tv.ui.theme.LocalReducedMotion
import java.time.LocalDateTime

private val HomeSubjectAvatarGap = 16.dp

/**
 * PHONE-SEAM: the parent Home / temporary-exit / timed-session paged desktop (2026-12-25).
 *
 * Pages are `[负一屏] [首页 / 时钟页] [应用页 1..N]`; this wrapper builds the sparse tile model
 * from the view model's unified cells and hands it to the shared [PhonePagedDesktop], so the
 * parent Home, the child session desktop and the child lock desktop rearrange exactly alike.
 */
@Composable
internal fun PhonePagedHome(
    apps: List<AppEntry>,
    dockKeys: List<String>,
    cells: Map<String, Int>,
    folderApps: Map<String, List<AppEntry>>,
    spec: PhoneHomePageSpec,
    padDockSpec: PhonePadDockSpec?,
    usableHeight: Dp,
    margin: Dp,
    now: LocalDateTime,
    clockTop: Dp,
    clockScale: Float,
    clockRight: Boolean,
    searchTop: Dp,
    contentTop: Dp,
    searchStart: Dp,
    searchWidth: Dp,
    windowWidth: Dp,
    interactive: Boolean,
    searchEnabled: Boolean,
    toSaver: () -> Float,
    saving: Boolean,
    away: Boolean,
    stillCarried: Boolean,
    focusRequester: (String) -> FocusRequester,
    onFocused: (AppEntry) -> Unit,
    onSearchClick: () -> Unit,
    onLaunch: (AppEntry, Rect?) -> Unit,
    onAppInfo: (AppEntry) -> Unit,
    onUninstall: (AppEntry) -> Unit,
    openFolderId: String?,
    onOpenFolder: (String?) -> Unit,
    onOp: (PhoneDesktopOp) -> Unit,
    onPageChanged: (Int) -> Unit,
    /** Reports the clock-page slot count / app-page block so the store can compact empty pages. */
    onGridGeometry: (Int, Int) -> Unit = { _, _ -> },
    /** False while the parent Home is locked: the long-press card must not bypass the lock. */
    holdMenuEnabled: Boolean = true,
    /** Current wallpaper picture / poster, under the long-press blur snapshot's film hole. */
    blurBackdropBase: ImageBitmap? = null,
    /** True while the full-screen blurred snapshot covers the desktop (host hides live pill). */
    onBlurSnapshotShown: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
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
    val dockSet = remember(dockKeys) { dockKeys.toHashSet() }
    val tilesByKey = remember(apps, folderApps) {
        apps.associate { entry ->
            val folder = entry.folder
            val tile = if (folder != null) {
                val children = folderApps[folder.id].orEmpty()
                PhoneTile(
                    key = entry.key,
                    app = entry,
                    folderId = folder.id,
                    manageable = false,
                    removable = false,
                    children = children.map { child ->
                        PhoneTile(
                            key = child.key,
                            app = child,
                            manageable = child.manageable,
                            removable = child.removable,
                        )
                    },
                )
            } else {
                PhoneTile(
                    key = entry.key,
                    app = entry,
                    manageable = entry.manageable,
                    removable = entry.removable,
                )
            }
            entry.key to tile
        }
    }
    val dockTiles = remember(dockKeys, tilesByKey) { dockKeys.mapNotNull { tilesByKey[it] } }
    val gridCells = remember(cells, dockSet) { cells.filterKeys { it !in dockSet } }
    val model = remember(homeCount, spec.pageSize, gridCells, tilesByKey, dockTiles) {
        phoneDesktopModel(
            homeCount = homeCount,
            pageSize = spec.pageSize,
            cells = gridCells,
            tilesByKey = tilesByKey,
            dockTiles = dockTiles,
        )
    }
    // The child's own surfaces (lock desktop and the timed session's Home) never show the parent's
    // two-button card; in temporary exit / parent mode it is Uninstall + App details only.
    val holdMenu = if (LocalChildMenu.current || !holdMenuEnabled) {
        null
    } else {
        PhoneHoldMenu(
            onInfo = { tile -> onAppInfo(tile.app) },
            onUninstall = { tile -> onUninstall(tile.app) },
        )
    }
    PhonePagedDesktop(
        model = model,
        spec = spec,
        homeGrid = homeGrid,
        padDockSpec = padDockSpec,
        windowWidth = windowWidth,
        interactive = interactive,
        pagerEnabled = true,
        showNames = true,
        openFolderId = openFolderId,
        focusRequester = focusRequester,
        onTileClick = { tile, bounds -> onLaunch(tile.app, bounds) },
        onFolderChildClick = { _, child, bounds -> onLaunch(child.app, bounds) },
        onOpenFolder = onOpenFolder,
        onOp = onOp,
        holdMenu = holdMenu,
        onTileFocused = { tile -> onFocused(tile.app) },
        onPageChanged = onPageChanged,
        blurBackdropBase = blurBackdropBase,
        onBlurSnapshotShown = onBlurSnapshotShown,
        homeLayer = {
            HomePageClock(
                now = now,
                margin = margin,
                clockTop = clockTop,
                clockScale = clockScale,
                clockRight = clockRight,
                toSaver = toSaver,
                saving = saving,
                away = away,
                stillCarried = stillCarried,
                reduced = reduced,
            )
        },
        negativePage = {
            AppSearchPill(
                onClick = { if (searchEnabled) onSearchClick() },
                modifier = Modifier
                    .offset(y = searchTop)
                    .padding(start = searchStart)
                    .width(searchWidth)
                    .graphicsLayer { alpha = if (searchEnabled) 1f else 0.55f },
            )
        },
        modifier = modifier,
    )
}

@Composable
private fun HomePageClock(
    now: LocalDateTime,
    margin: Dp,
    clockTop: Dp,
    clockScale: Float,
    clockRight: Boolean,
    toSaver: () -> Float,
    saving: Boolean,
    away: Boolean,
    stillCarried: Boolean,
    reduced: Boolean,
) {
    if (!AerialSettings.largeClock) return
    val clockTime = timeText(now)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val avatarGeometry = remember(clockScale, density.fontScale) {
        phoneClockAvatarGeometry(clockScale, density.fontScale)
    }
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
        animationSpec = if (reduced) snap() else tween(320),
        label = "home-subject-anchor",
    )
    Box(Modifier.fillMaxSize()) {
        ShelfClock(
            now = now,
            alignEnd = clockRight,
            scale = clockScale,
            phoneTimeStyle = true,
            modifier = Modifier
                .align(if (clockRight) Alignment.TopEnd else Alignment.TopStart)
                .padding(horizontal = margin)
                .padding(top = clockTop)
                .graphicsLayer {
                    alpha = if (stillCarried) 0f else 1f
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            toSaver = toSaver,
            saving = saving,
            away = away,
        )
        PolicyHomeSubjectBadge(
            diameter = avatarGeometry.diameter,
            modifier = Modifier
                .align(if (clockRight) Alignment.TopEnd else Alignment.TopStart)
                .padding(
                    start = if (clockRight) 0.dp else margin + faceAnchor,
                    end = if (clockRight) margin + faceAnchor else 0.dp,
                    top = clockTop + avatarGeometry.topInset,
                )
                .graphicsLayer { alpha = if (stillCarried) 0f else 1f },
        )
    }
}
