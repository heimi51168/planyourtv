package app.orchard.tv.ui.control

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import android.view.KeyEvent as NativeKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Image
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.orchard.tv.ui.components.smoothBackground
import app.orchard.tv.ui.phone.PhoneLightColors
import app.orchard.tv.ui.phone.PhonePressable
import app.orchard.tv.ui.phonePillSpec
import app.orchard.tv.ui.phoneTopChromeTop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import android.util.Log
import app.orchard.tv.CcPage
import app.orchard.tv.ControlCenterFocus
import app.orchard.tv.BuildConfig
import app.orchard.tv.HomeViewModel
import app.orchard.tv.Overlay
import app.orchard.tv.ProductTraits
import app.orchard.tv.ui.PhoneLayout
import app.orchard.tv.ui.phoneWindowSize
import app.orchard.tv.ui.wallpaper.PhoneWallpaperWebActivity
import app.orchard.tv.R
import app.orchard.tv.apps.SourceLooks
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.guard.GuardForegroundService
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.guard.GuardStatusEvaluator
import app.orchard.tv.guard.GuardStatusKind
import app.orchard.tv.guard.GuardStatusSummary
import app.orchard.tv.phone.compat.BackgroundPopupRequirement
import app.orchard.tv.phone.compat.BackgroundPopupState
import app.orchard.tv.phone.compat.PowerSaveGuard
import app.orchard.tv.phone.compat.PowerSaveState
import app.orchard.tv.phone.compat.RouteKey
import app.orchard.tv.phone.compat.SettingsRoute
import app.orchard.tv.phone.compat.VendorCatalog
import app.orchard.tv.phone.compat.VendorCompat
import app.orchard.tv.phone.compat.VendorDevice
import app.orchard.tv.phone.compat.VendorProbe
import app.orchard.tv.phone.compat.VendorProfile
import app.orchard.tv.phone.guard.PhoneDebuggingGuard
import app.orchard.tv.phone.guard.PhonePermissionChecks
import app.orchard.tv.phone.nav.NavigationMode
import app.orchard.tv.phone.nav.PhoneNavigation
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.policy.SourceEntrySettings
import app.orchard.tv.policy.SystemEntrySettings
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.owner.ProtectionLevel
import app.orchard.tv.owner.UninstallProtectionActivity
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.Restricted
import app.orchard.tv.settings.RestrictedKind
import app.orchard.tv.ui.home.kidsTimeLine
import app.orchard.tv.system.Brightness
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.HomeStatus
import app.orchard.tv.system.LaunchFallback
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.SourceKind
import app.orchard.tv.system.Sounds
import app.orchard.tv.system.OutputDevice
import app.orchard.tv.system.PhoneNetworkControls
import app.orchard.tv.system.PhoneScreenControls
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.components.consumeTaps
import app.orchard.tv.ui.components.dismissOnTap
import app.orchard.tv.ui.PhonePanelInnerPadding
import app.orchard.tv.ui.phoneBottomSafeInset
import app.orchard.tv.ui.phoneControlCenterContentMaxHeight
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.phonePanelHeight
import app.orchard.tv.ui.phonePanelWidth
import app.orchard.tv.ui.components.liquidGlass
import app.orchard.tv.ui.home.LocalMenuRowLarge
import app.orchard.tv.ui.home.MenuRow
import app.orchard.tv.ui.home.VpnBadge
import app.orchard.tv.ui.home.dateText
import app.orchard.tv.ui.home.timeText
import app.orchard.tv.ui.policy.KidsWallPanelContent
import app.orchard.tv.ui.policy.KidsWallWebPage
import app.orchard.tv.ui.policy.KidsWallQr
import app.orchard.tv.ui.policy.LockButton
import app.orchard.tv.ui.policy.ParentCenterQrHint
import app.orchard.tv.ui.policy.linearDpadFocus
import app.orchard.tv.ui.policy.parentQrVisible
import app.orchard.tv.ui.policy.rememberKidsWallQr
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import app.orchard.tv.update.ReleaseNotes
import app.orchard.tv.update.SelfCompile
import app.orchard.tv.update.Updates
import app.orchard.tv.wallpaper.PhoneServer
import com.planyourtv.policy.GuardStatus
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicyUiState
import com.planyourtv.policy.RemotePolicyMode
import com.planyourtv.policy.SessionState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalDateTime

/**
 * tvOS Control Center: a glass panel that drops in from the top-right corner over a blurred Home.
 * Inputs open as a second page inside the same panel, the way tvOS shows audio routes.
 */
@Composable
fun ControlCenter(
    visible: Boolean,
    page: CcPage,
    vm: HomeViewModel,
    now: LocalDateTime,
    onOpen: (android.content.Intent) -> Unit,
    onClose: () -> Unit,
    /** Draw the closed panel once, nearly transparent, so that its first opening is not its first draw (HomeScreen). */
    warm: Boolean = false,
    /** Home is on its top row: no tiles under the panel, only the wallpaper (see liquidGlass). */
    onShelf: Boolean = false,
    focusInputSettings: Boolean = false,
    focus: ControlCenterFocus = ControlCenterFocus.Default,
) {
    val phone = ProductTraits.isPhone
    // PHONE-SEAM: phone panel spans the window with symmetric edges and grows its content; a
    // tablet keeps half of the portrait width and a fixed 4:3 height in both orientations,
    // anchored to the right edge (a large screen reads better there than centered). TV keeps
    // the 300dp panel at the top-right corner with its 16dp inner padding.
    val phoneTablet = phone && phoneIsTablet()
    val (windowWidth, windowHeight) = phoneWindowSize()
    val panelTop = phoneTopChromeTop(base = 24.dp, gap = 0.dp)
    val panelBottom = if (phone) phoneBottomSafeInset() else 0.dp
    val panelPad = if (phone) PhonePanelInnerPadding else 16.dp
    val panelSize: Modifier = when {
        !phone -> Modifier.width(300.dp)
        phoneTablet -> Modifier
            .width(phonePanelWidth(windowWidth, windowHeight, tablet = true))
            .height(phonePanelHeight(windowWidth, windowHeight, panelTop, panelBottom))
        else -> Modifier.fillMaxWidth()
    }
    // A tablet's panel stays anchored to the right edge in both orientations, where a large
    // screen reads naturally; only a small phone window centers its sheet.
    val panelOrigin = TransformOrigin(1f, 0f)
    BackHandler(enabled = visible) {
        when (page) {
            CcPage.Main -> onClose()
            CcPage.Inputs -> vm.overlay = Overlay.ControlCenter(CcPage.Main)
            CcPage.InputSettings -> vm.overlay = Overlay.ControlCenter(CcPage.Inputs, focusInputSettings = true)
            CcPage.Update, CcPage.Setup, CcPage.KidsWall -> vm.overlay = Overlay.ControlCenter(CcPage.Main)
        }
    }

    // PHONE-SEAM: on a phone the status check is its own full page, not the 300dp panel: every
    // permission has a system page to jump to, and the parent needs room to read them. The page
    // owns its light background, so neither the panel nor its dim backdrop is drawn under it.
    if (phone && page == CcPage.Setup) {
        PhoneGuardStatusPage(
            vm = vm,
            onBack = { vm.overlay = Overlay.ControlCenter(CcPage.Main) },
        )
        return
    }
    // PHONE-SEAM: the update page on a phone is its own light full page too, opened from the
    // parent states' Version & Upgrade card and returning to it.
    if (phone && page == CcPage.Update) {
        PhoneUpdatePage(
            onBack = { vm.overlay = Overlay.ControlCenter(CcPage.Main) },
        )
        return
    }

    LaunchedEffect(visible) { if (visible) Updates.checkIfStale(maxAgeMs = Updates.CONTROL_CENTER_MAX_AGE_MS) }
    // Whether Aerial is the default home, read again each time the panel opens. Recreated after a
    // standby kill, Aerial kept the "not the default home screen" it read while the firmware was
    // still waking, and the activity's polling (MainActivity) never ran: Xiaomi MiTV-AZFP0,
    // Android 9, whose log showed onCreate but no onStart for that instance (issue #892).
    LaunchedEffect(visible) { if (visible) vm.refreshPanel() }

    if (phone && page == CcPage.Main && !Restricted.active) {
        // PHONE-SEAM: the control panel is a full independent light page (same system as the
        // parent center, status check and personalization pages), never the old compact popup.
        // It follows who owns the session: parent mode and a temporary exit keep the parent
        // entries, while a guarded child session (timed rule session or study mode) gets the
        // child's rows only. The page owns its background; while hidden nothing is drawn.
        if (visible) {
            val context = LocalContext.current
            val compactRestriction = rememberChildRestriction()
            if (compactRestriction == ChildRestriction.NONE) {
                PhoneControlParentPage(
                    vm = vm,
                    onBack = onClose,
                    onPersonalize = {
                        // Keep this page underneath: closing the wallpaper page returns here.
                        context.startActivity(
                            Intent(context, PhoneWallpaperWebActivity::class.java),
                        )
                    },
                    onOpenParentCenter = { PolicyProduct.openParentSettings() },
                    onOpenStatusCheck = vm::openGuardStatusCheck,
                    onOpenUpdate = { vm.overlay = Overlay.ControlCenter(CcPage.Update) },
                    onOpenSettings = {
                        vm.whenUnlocked {
                            LaunchFallback.arm(SystemProbe.settingsFallbacks(context))
                            onOpen(SystemProbe.settingsIntent(context))
                        }
                    },
                    onEnterChildMode = {
                        vm.overlay = Overlay.None
                        PolicyModeCoordinator.resumeChildGuard()
                    },
                )
            } else {
                PhoneControlChildPanel(
                    vm = vm,
                    restriction = compactRestriction,
                    onDismiss = onClose,
                )
            }
        }
        return
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220, easing = Motion.EaseOut)),
        exit = fadeOut(tween(180, easing = Motion.EaseOut)),
        modifier = Modifier.fillMaxSize(),
    ) {
        // A tap outside the panel closes Control Center.
        Box(Modifier.fillMaxSize().dismissOnTap(onClose).background(Color.Black.copy(alpha = 0.28f)))
    }

    // PHONE-SEAM: the phone panel is symmetric left/right; the tablet panel sits at the right
    // edge like the TV; the TV keeps its top-right corner with a 32dp end gap. The top clears a
    // tall status bar / cutout.
    Box(
        Modifier.fillMaxSize().padding(
            top = panelTop,
            start = if (phone && !phoneTablet) PhoneLayout.sheetMargin else 0.dp,
            end = when {
                !phone -> 32.dp
                phoneTablet -> PhoneLayout.overlayMargin
                else -> PhoneLayout.sheetMargin
            },
        ),
        contentAlignment = if (phone && !phoneTablet) Alignment.TopCenter else Alignment.TopEnd,
    ) {
        // The first opening composed the panel and then, frame after frame, gave the GPU its
        // pictures, glyphs and shaders for the first time: 55-95 ms a frame for the whole drop-in,
        // against about 26 ms on the second opening (Xiaomi MiTV-MFTR0, release build). Drawn once
        // at 1% while Home is idle, without focus, the first opening is like the second.
        if (warm && !visible) {
            CompositionLocalProvider(LocalMenuRowLarge provides true) {
                Column(Modifier.graphicsLayer { alpha = 0.01f }.then(panelSize).liquidGlass(24.dp).padding(panelPad)) {
                    MainPage(vm, now, takeFocus = false, poll = false, onOpen = onOpen)
                }
            }
        }
        AnimatedVisibility(
            visible = visible,
            // Grows out of the corner where the status pill lives; leaves faster than it came.
            enter = fadeIn(tween(200, easing = Motion.EaseOut)) + scaleIn(tween(280, easing = Motion.Drawer), initialScale = 0.9f, transformOrigin = panelOrigin),
            exit = fadeOut(tween(160, easing = Motion.EaseOut)) + scaleOut(tween(160, easing = Motion.EaseOut), targetScale = 0.95f, transformOrigin = panelOrigin),
        ) {
            Box {
                Column(
                    panelSize
                        .consumeTaps()
                        .liquidGlass(24.dp, seeThroughFilm = onShelf),
                ) {
                    AnimatedContent(
                        targetState = page,
                        transitionSpec = {
                            // Fade only, and snap the panel size. Animating the panel's height re-measures
                            // both pages (and their scrollables) every frame, and sliding the new page on
                            // top of the cross-fade makes its first frame land late; on low-end TV SoCs
                            // that is felt as a stutter when opening and leaving pages.
                            (fadeIn(tween(130, easing = Motion.EaseOut)) togetherWith fadeOut(tween(110, easing = Motion.EaseOut)))
                                .using(SizeTransform { _, _ -> tween(0) })
                        },
                        label = "cc-page",
                    ) { p ->
                        // Keep room for focused rows inside the fade layer so their scaled edges are not clipped.
                        Box(Modifier.padding(panelPad)) {
                            CompositionLocalProvider(LocalMenuRowLarge provides true) {
                                // Closing sets the page back to Main while the panel fades out; that page must
                                // not take focus from the tile Home has just put it back on.
                                when (p) {
                                    CcPage.Main -> if (Restricted.active) {
                                        KidsPage(vm, now, visible)
                                    } else {
                                        MainPage(vm, now, takeFocus = visible, focus = focus, poll = visible, onOpen = onOpen)
                                    }
                                    CcPage.Inputs -> InputsPage(vm, visible && page == p, focusInputSettings, onOpen)
                                    CcPage.InputSettings -> InputSettingsPage(vm, visible && page == p)
                                    CcPage.Update -> UpdatePage(vm, visible)
                                    CcPage.Setup -> SetupPage(vm, visible, onOpen)
                                    CcPage.KidsWall -> KidsWallPage(vm, visible && page == p)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What the Control Center may show while the child owns the TV. */
private enum class ChildRestriction { NONE, GUARDED, STUDY }

private fun childRestrictionOf(state: com.planyourtv.policy.PolicyUiState): ChildRestriction = when {
    !state.loaded || state.mode == PolicyMode.NONE ||
        state.guardState == GuardStatus.PARENT_OVERRIDE -> ChildRestriction.NONE
    state.guardState == GuardStatus.STUDY_MODE -> ChildRestriction.STUDY
    else -> ChildRestriction.GUARDED
}

/**
 * Map to the one bit the panel needs: the policy state ticks every second during a session,
 * and collecting it directly would recompose the warm panel on every tick.
 */
@Composable
private fun rememberChildRestriction(): ChildRestriction {
    val flow = remember {
        PolicyModeCoordinator.state
            .map(::childRestrictionOf)
            .distinctUntilChanged()
    }
    val restriction by flow.collectAsState(
        initial = childRestrictionOf(PolicyModeCoordinator.state.value),
    )
    return restriction
}

/**
 * The parent-center source-entry switch, plus the session/study gate. Recompose only when the
 * answer changes, not on every policy tick.
 */
@Composable
private fun rememberSourceEntriesAllowed(): Boolean {
    val flow = remember {
        combine(SourceEntrySettings.visible, PolicyModeCoordinator.state) { _, _ ->
            PolicyModeCoordinator.sourceEntriesAllowed()
        }.distinctUntilChanged()
    }
    val allowed by flow.collectAsState(
        initial = PolicyModeCoordinator.sourceEntriesAllowed(),
    )
    return allowed
}

/**
 * The parent-center uninstall/system-entry switch in LOCAL child mode. Recompose only when the
 * answer changes, not on every policy tick. CLOUD has no such switch and stays false.
 */
@Composable
private fun rememberSystemEntriesReleased(): Boolean {
    val flow = remember {
        combine(SystemEntrySettings.visible, PolicyModeCoordinator.state) { _, _ ->
            PolicyModeCoordinator.systemEntriesReleased()
        }.distinctUntilChanged()
    }
    val released by flow.collectAsState(
        initial = PolicyModeCoordinator.systemEntriesReleased(),
    )
    return released
}

/**
 * True while a temporary parent unlock is active on a guarded TV. The panel then offers a
 * one-press return to the child guard instead of asking the parent to power-cycle.
 */
@Composable
internal fun rememberParentOverrideActive(): Boolean {
    fun isOverride(state: PolicyUiState): Boolean =
        state.loaded && state.mode != PolicyMode.NONE &&
            state.guardState == GuardStatus.PARENT_OVERRIDE

    val flow = remember {
        PolicyModeCoordinator.state
            .map { isOverride(it) }
            .distinctUntilChanged()
    }
    val active by flow.collectAsState(initial = isOverride(PolicyModeCoordinator.state.value))
    return active
}

/**
 * True only for a live rule session (AUTO or MANUAL). The old cloud redemption session has a
 * different settlement path and keeps its existing parent controls.
 */
@Composable
private fun rememberRuleSessionActive(): Boolean {
    fun isRuleSession(state: PolicyUiState): Boolean =
        state.sessionState == SessionState.ACTIVE &&
            !state.studyModeActive &&
            (state.mode == PolicyMode.LOCAL || state.remoteMode == RemotePolicyMode.RULE)

    val flow = remember {
        PolicyModeCoordinator.state
            .map { isRuleSession(it) }
            .distinctUntilChanged()
    }
    val active by flow.collectAsState(initial = isRuleSession(PolicyModeCoordinator.state.value))
    return active
}

@Composable
private fun ExitTimerDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        // Safer default: a stray OK on a fresh dialog must not end the child's session.
        runCatching { cancelFocus.requestFocus() }
    }
    // PHONE-SEAM: the same card-and-pill rule as the other touch dialogs. The two answers
    // share one width on a phone or pad; TV keeps its 160/240dp bars.
    val phone = ProductTraits.isPhone
    val (windowWidth, _) = phoneWindowSize()
    val cardWidth = if (phone) {
        minOf(PhoneLayout.dialogMaxWidth, windowWidth - PhoneLayout.overlayMargin * 2)
    } else {
        null
    }
    val actionWidth = if (cardWidth != null) ((cardWidth - 60.dp) - 12.dp) / 2 else 0.dp
    val actionFont = when {
        actionWidth >= 200.dp -> 17.sp
        actionWidth >= 110.dp -> 16.sp
        else -> 15.sp
    }
    Dialog(onDismissRequest = onDismiss) {
        Box {
            Column(
                modifier = Modifier
                    .then(
                        if (cardWidth != null) {
                            Modifier.width(cardWidth)
                        } else {
                            Modifier.widthIn(max = 620.dp)
                        },
                    )
                    .liquidGlass(24.dp)
                    .padding(horizontal = 30.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(stringResource(R.string.policy_exit_timer_title), style = Type.Title)
                Spacer(Modifier.height(10.dp))
                BasicText(
                    stringResource(R.string.policy_exit_timer_body),
                    style = Type.Body.copy(color = Palette.SecondaryLabel),
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // PHONE-SEAM: both answers share the card width on a touch screen;
                    // a short label like Cancel no longer floats in a tiny chip. TV keeps
                    // the fixed-width bar.
                    LockButton(
                        label = stringResource(R.string.policy_exit_timer_cancel),
                        onClick = onDismiss,
                        width = if (phone) actionWidth else 160.dp,
                        focusRequester = cancelFocus,
                        height = 48.dp,
                        labelStyle = if (phone) {
                            Type.Headline.copy(fontSize = actionFont)
                        } else {
                            Type.Headline
                        },
                        compactPill = false,
                        // Same two-button rule as the quiz dialogs: Up/Left and
                        // Down/Right walk between Cancel and Exit, and either end
                        // clamps instead of letting focus escape the dialog.
                        onKey = linearDpadFocus(next = confirmFocus),
                    )
                    LockButton(
                        label = stringResource(R.string.policy_exit_timer_confirm),
                        onClick = onConfirm,
                        width = if (phone) actionWidth else 240.dp,
                        focusRequester = confirmFocus,
                        primary = true,
                        height = 48.dp,
                        labelStyle = if (phone) {
                            Type.Headline.copy(fontSize = actionFont)
                        } else {
                            Type.Headline
                        },
                        compactPill = false,
                        onKey = linearDpadFocus(previous = cancelFocus),
                    )
                }
            }
        }
    }
}

/**
 * Control Center in Kids and Elders mode (Restricted): the time, the day's time left, and leaving
 * the mode with the PIN, plus volume, brightness and rotation on a phone or tablet (its quick
 * settings can be taken away while the guard owns the device). No inputs, network or settings.
 * Personalization stays for children only:
 * it opens the QR to their own wallpaper page, since a child may choose their own wallpaper.
 */
@Composable
private fun KidsPage(vm: HomeViewModel, now: LocalDateTime, takeFocus: Boolean) {
    val first = remember { FocusRequester() }
    val context = LocalContext.current
    val notches = remember { Brightness.notches(context) }
    // PHONE-SEAM: the phone's quick settings can be taken away while the child guard owns the
    // device, so the panel keeps the essential sliders and the rotation switch.
    val showsVolume = remember { OutputDevice.showsVolume(context) }
    val showsBrightness = remember {
        OutputDevice.showsBrightness() && !SystemProbe.hidesBrightness(context)
    }
    PollBrightness(vm, notches != null, enabled = takeFocus)
    LaunchedEffect(Unit) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    // PHONE-SEAM: a short landscape window scrolls this page instead of drawing past its edge.
    Column(
        Modifier.then(
            if (ProductTraits.isPhone) {
                Modifier.heightIn(max = phoneControlCenterContentMaxHeight()).verticalScroll(rememberScrollState())
            } else {
                Modifier
            },
        ),
    ) {
        if (!ProductTraits.isPhone) {
            BasicText(timeText(now), style = Type.SmallClock.copy(fontSize = Type.LargeTitle.fontSize * 1.05f))
            BasicText(dateText(now), style = Type.Callout)
        }
        kidsTimeLine()?.let {
            Spacer(Modifier.height(6.dp))
            BasicText(it, style = Type.Callout.copy(color = Palette.SecondaryLabel))
        }
        Spacer(Modifier.height(12.dp))
        if (ProductTraits.isPhone) PhoneQuickTiles(vm)
        // A box or stick has neither a panel nor, with its volume fixed, a sound level of its own (#1307).
        if (showsVolume) {
            VolumeRow(vm, first)
            Spacer(Modifier.height(6.dp))
        }
        if (showsBrightness) {
            if (ProductTraits.isPhone) PhoneBrightnessRow(vm) else BrightnessRow(vm, notches)
        }
        if (ProductTraits.isPhone) ScreenshotHint()
        // Personalization belongs to children mode only: the page behind it is the children
        // wallpaper, keyed by the child the TV shows. An elders-mode TV has no such page.
        if (Restricted.kind == RestrictedKind.Kids) {
            Spacer(Modifier.height(6.dp))
            MenuRow(
                Glyph.Photo,
                stringResource(R.string.cc_personalize),
                onClick = { vm.overlay = Overlay.ControlCenter(CcPage.KidsWall) },
                trailing = "›",
            )
        }
        Spacer(Modifier.height(6.dp))
        MenuRow(
            Glyph.Shield,
            stringResource(if (Restricted.kind == RestrictedKind.Kids) R.string.cc_kids_leave else R.string.cc_elders_leave),
            focusRequester = first,
            onClick = vm::leaveKidsMode,
        )
    }
}

/**
 * Children-mode Personalize: the shared [KidsWallPanelContent] page (also used by the lock
 * desktop's top-right guard panel) inside Control Center's 300dp panel.
 */
@Composable
private fun KidsWallPage(vm: HomeViewModel, takeFocus: Boolean) {
    KidsWallPanelContent(
        takeFocus = takeFocus,
        onBack = { vm.overlay = Overlay.ControlCenter(CcPage.Main) },
    )
}

/**
 * PHONE-SEAM: the child-owned states of the new full-page phone control center, wrapped with
 * the existing exit-timer confirmation and the full-screen Personalize WebView. The page itself
 * lives in PhoneControlCenterPage; the parent states are hosted directly from [ControlCenter].
 */
@Composable
private fun PhoneControlChildPanel(
    vm: HomeViewModel,
    restriction: ChildRestriction,
    onDismiss: () -> Unit,
) {
    val ruleSessionActive = rememberRuleSessionActive()
    var confirmExitTimer by remember { mutableStateOf(false) }
    var personalizeOpen by remember { mutableStateOf(false) }
    // A phone cannot scan its own screen: like the lock desktop's guard panel, Personalize opens
    // the children wallpaper page in its full-screen WebView activity, and closing it returns to
    // this page.
    if (personalizeOpen) {
        KidsWallWebPage(onClose = { personalizeOpen = false })
        return
    }
    val mode = when {
        restriction == ChildRestriction.STUDY -> PhoneChildPanelMode.STUDY
        ruleSessionActive -> PhoneChildPanelMode.TIMING
        else -> PhoneChildPanelMode.LOCKED
    }
    PhoneControlChildPage(
        mode = mode,
        onBack = onDismiss,
        onPersonalize = { personalizeOpen = true },
        onExit = {
            when (mode) {
                PhoneChildPanelMode.STUDY -> {
                    vm.overlay = Overlay.None
                    PolicyModeCoordinator.exitStudyMode()
                }
                PhoneChildPanelMode.TIMING -> confirmExitTimer = true
                // A locked child desktop is the lock screen's job; Home never owns its PIN flow.
                PhoneChildPanelMode.LOCKED -> Unit
            }
        },
        onOpenParentCenter = { PolicyProduct.openParentSettings() },
        canExit = mode != PhoneChildPanelMode.LOCKED,
    )
    if (confirmExitTimer) {
        ExitTimerDialog(
            onDismiss = { confirmExitTimer = false },
            onConfirm = {
                confirmExitTimer = false
                // Return to the lock screen immediately; the runtime settles active time.
                vm.overlay = Overlay.None
                PolicyModeCoordinator.endSessionByUser()
            },
        )
    }
}


@Composable
private fun MainPage(
    vm: HomeViewModel,
    now: LocalDateTime,
    takeFocus: Boolean,
    focus: ControlCenterFocus = ControlCenterFocus.Default,
    /** The row polls the picture service, so only the copy that is on screen may do it. */
    poll: Boolean,
    onOpen: (android.content.Intent) -> Unit,
) {
    val context = LocalContext.current
    val phone = ProductTraits.isPhone
    // A child must not reach the system Settings page: from there apps can be uninstalled,
    // which would remove the guarded player and its allow-list. The whole system row goes with
    // it: in study mode inputs and network would let the child leave the study apps or change the
    // network, and during a timed session they would let the child bypass its app scope. The
    // parent's uninstall/system-entry switch releases Settings alone (LOCAL only); inputs and
    // network keep their own gates. On a TV volume and brightness stay, so the panel still
    // controls sound and picture (a phone hides them: its quick settings have both). Every
    // parent-facing row hides as well: personalization, parent control, updates and setup are
    // not a child's to use. PARENT_OVERRIDE is parent use, so everything returns.
    val restriction = rememberChildRestriction()
    val childRestricted = restriction != ChildRestriction.NONE
    // The source-entry switch releases only the inputs button. Network stays hidden whenever the
    // child owns the TV. The uninstall/system-entry switch releases only Settings: the panel has
    // no other maker surface, and a child must still not change the network from here.
    val sourcesAllowed = rememberSourceEntriesAllowed()
    val systemEntriesReleased = rememberSystemEntriesReleased()
    // PHONE-SEAM: signal sources are a TV concept (HDMI inputs); a phone or tablet has none,
    // so the entry and its settings page stay TV-only.
    val showInputs = !ProductTraits.isPhone && (!childRestricted || sourcesAllowed)
    val showNetwork = !childRestricted
    val showSettings = !childRestricted || systemEntriesReleased
    // PHONE-SEAM: a phone's entries moved into PhoneQuickTiles, so its focus chain starts at the
    // sliders; TV keeps the three round buttons above them.
    val systemRowVisible = !phone && (showInputs || showNetwork || showSettings)
    val ruleSessionActive = rememberRuleSessionActive()
    val parentOverrideActive = rememberParentOverrideActive()
    val guardHealth = vm.guardHealth
    val statusKey = guardHealth to vm.guardHealthChecking to vm.guardHealthRepairing
    val statusOwnerLevel = remember(statusKey) {
        if (phone) OwnerStatus.level(context) else null
    }
    val statusInstallAllowed = remember(statusKey) {
        if (phone) PhonePermissionChecks.installAllowed(context) else null
    }
    val statusMicGranted = remember(statusKey) {
        if (phone) PhonePermissionChecks.micGranted(context) else null
    }
    val statusDebuggingClosed = remember(statusKey) {
        PhoneDebuggingGuard.read(context).closed
    }
    val guardStatus = GuardStatusEvaluator.evaluate(
        phone = phone,
        health = guardHealth,
        ownerLevel = statusOwnerLevel,
        installAllowed = statusInstallAllowed,
        micGranted = statusMicGranted,
        debuggingClosed = statusDebuggingClosed,
        checking = vm.guardHealthChecking,
        repairing = vm.guardHealthRepairing,
    )
    val guardSummary = when (guardStatus.kind) {
        GuardStatusKind.OK -> stringResource(R.string.cc_status_summary_ok)
        GuardStatusKind.WARN ->
            stringResource(R.string.cc_status_summary_issue, guardStatus.issueCount)
        GuardStatusKind.CHECKING -> stringResource(R.string.cc_status_checking)
        GuardStatusKind.UNKNOWN -> stringResource(R.string.cc_status_summary_unknown)
        GuardStatusKind.REPAIRING -> stringResource(R.string.cc_status_repairing)
    }
    val guardStatusGlyph = when (guardStatus.kind) {
        GuardStatusKind.OK -> Glyph.Check
        GuardStatusKind.WARN -> Glyph.Shield
        GuardStatusKind.REPAIRING -> Glyph.Power
        GuardStatusKind.CHECKING, GuardStatusKind.UNKNOWN -> Glyph.Info
    }
    val guardStatusTone = when (guardStatus.kind) {
        GuardStatusKind.OK -> Palette.Green
        GuardStatusKind.WARN, GuardStatusKind.REPAIRING -> Palette.Orange
        GuardStatusKind.CHECKING, GuardStatusKind.UNKNOWN -> Palette.TertiaryLabel
    }
    var confirmExitTimer by remember { mutableStateOf(false) }
    // A Hisense laser set's level and a VIDAA panel's backlight are the TV's own notches;
    // the brightness row it had.
    val notches = remember { Brightness.notches(context) }
    // PHONE-SEAM: the phone's quick settings can be taken away while the child guard owns the
    // device, so the panel keeps the two essential sliders the shade would otherwise provide.
    val showsVolume = remember { OutputDevice.showsVolume(context) }
    val showsBrightness = remember {
        OutputDevice.showsBrightness() && !SystemProbe.hidesBrightness(context)
    }
    PollBrightness(vm, notches != null, poll)
    val first = remember { FocusRequester() }
    val personalizeFocus = remember { FocusRequester() }
    val networkFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    // With no system row, the first control left is the volume slider, then brightness, then the
    // first menu row for a box with neither.
    val volumeFocus = remember { FocusRequester() }
    val brightnessFocus = remember { FocusRequester() }
    val menuFocus = remember { FocusRequester() }
    val noControls = !systemRowVisible && !showsVolume && !showsBrightness
    val menuFallback = if (noControls) menuFocus else null
    val initialFocus = when {
        phone -> when {
            showsVolume -> volumeFocus
            showsBrightness -> brightnessFocus
            else -> menuFocus
        }
        showInputs -> first
        showNetwork -> networkFocus
        showSettings -> settingsFocus
        showsVolume -> volumeFocus
        showsBrightness -> brightnessFocus
        else -> menuFocus
    }
    // The buttons share one row above a panel-wide slider, so focus searching up from it has three
    // equally near choices and takes the middle one, Network, whichever button Down came from
    // (75A7D). Remember that button and send Up back to it.
    var cameFrom by remember { mutableStateOf(initialFocus) }
    // Firmwares that list their inputs late (see HomeViewModel.refreshSources): look again while
    // the page is open and still empty. One provider or TvInputManager query every 3 s.
    LaunchedEffect(Unit) {
        // Once as it opens: what is plugged in may have changed since the list was read.
        vm.refreshSources(again = true)
        while (vm.sources.isEmpty()) {
            delay(3000)
            vm.refreshSources()
        }
    }
    // The three button flags are in the key for the case where the row loses or keeps only some
    // buttons, so focus must leave a vanished one for the first still there. Volume and brightness
    // can be absent on a box or a panel-less TV, hence their keys too.
    LaunchedEffect(takeFocus, focus, showInputs, showNetwork, showSettings, showsVolume, showsBrightness) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        val target = when {
            phone -> when {
                showsVolume -> volumeFocus
                showsBrightness -> brightnessFocus
                else -> menuFocus
            }
            focus == ControlCenterFocus.Personalize -> personalizeFocus
            showInputs -> first
            showNetwork -> networkFocus
            showSettings -> settingsFocus
            showsVolume -> volumeFocus
            showsBrightness -> brightnessFocus
            else -> menuFocus
        }
        cameFrom = target
        runCatching { target.requestFocus() }
    }

    // PHONE-SEAM: a short landscape window scrolls this page instead of drawing past its edge.
    Column(
        Modifier.then(
            if (ProductTraits.isPhone) {
                Modifier.heightIn(max = phoneControlCenterContentMaxHeight()).verticalScroll(rememberScrollState())
            } else {
                Modifier
            },
        ),
    ) {
        if (phone) {
            // PHONE-SEAM: the desktop already shows the clock and date, so the phone panel's top
            // line keeps only the network status on the left and the round settings gear on the
            // right (the quick tiles below carry the connectivity entries).
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val net = vm.network
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlyphIcon(
                        when (net.kind) { NetKind.Wifi -> Glyph.Wifi; NetKind.Ethernet -> Glyph.Ethernet; NetKind.Offline -> Glyph.Offline },
                        Palette.SecondaryLabel, 16.dp, level = net.level,
                    )
                    BasicText(
                        when (net.kind) {
                            NetKind.Wifi -> net.name ?: stringResource(R.string.net_wifi)
                            NetKind.Ethernet -> stringResource(R.string.net_ethernet)
                            NetKind.Offline -> stringResource(R.string.net_offline)
                        },
                        style = Type.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 140.dp),
                    )
                    if (net.vpn) VpnBadge(Palette.SecondaryLabel, fontSize = 9.sp)
                }
                if (showSettings) {
                    PhoneHeaderGear(onClick = {
                        vm.whenUnlocked {
                            LaunchFallback.arm(SystemProbe.settingsFallbacks(context))
                            onOpen(SystemProbe.settingsIntent(context))
                        }
                    })
                }
            }
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    BasicText(timeText(now), style = Type.SmallClock.copy(fontSize = Type.LargeTitle.fontSize * 1.05f))
                    BasicText(dateText(now), style = Type.Callout)
                }
                val net = vm.network
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlyphIcon(
                        when (net.kind) { NetKind.Wifi -> Glyph.Wifi; NetKind.Ethernet -> Glyph.Ethernet; NetKind.Offline -> Glyph.Offline },
                        Palette.SecondaryLabel, 14.dp, level = net.level,
                    )
                    BasicText(
                        when (net.kind) {
                            NetKind.Wifi -> net.name ?: stringResource(R.string.net_wifi)
                            NetKind.Ethernet -> stringResource(R.string.net_ethernet)
                            NetKind.Offline -> stringResource(R.string.net_offline)
                        },
                        style = Type.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 110.dp),
                    )
                    if (net.vpn) VpnBadge(Palette.SecondaryLabel, fontSize = 9.sp)
                }
            }
        }

        if (systemRowVisible) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (showInputs) {
                    RoundButton(
                        Glyph.Input, stringResource(R.string.cc_inputs),
                        focusRequester = first,
                        modifier = Modifier.onFocusChanged { if (it.isFocused) cameFrom = first },
                    ) {
                        // TCL lists no inputs to Android; its own input panel is the next best thing.
                        vm.overlay = if (vm.sources.isEmpty() && SystemProbe.openInputPicker(context)) Overlay.None
                        else Overlay.ControlCenter(CcPage.Inputs)
                    }
                }
                if (showNetwork) {
                    RoundButton(
                        when (vm.network.kind) { NetKind.Ethernet -> Glyph.Ethernet; NetKind.Offline -> Glyph.Offline; else -> Glyph.Wifi },
                        stringResource(R.string.cc_network),
                        focusRequester = networkFocus,
                        modifier = Modifier.onFocusChanged { if (it.isFocused) cameFrom = networkFocus },
                    ) {
                        vm.whenUnlocked {
                            val pages = SystemProbe.networkSettingsIntents(context, ethernet = vm.network.kind == NetKind.Ethernet)
                            LaunchFallback.arm(pages.drop(1))
                            onOpen(pages.first())
                        }
                    }
                }
                if (showSettings) {
                    RoundButton(
                        Glyph.Gear, stringResource(R.string.cc_settings),
                        focusRequester = settingsFocus,
                        modifier = Modifier.onFocusChanged { if (it.isFocused) cameFrom = settingsFocus },
                    ) {
                        vm.whenUnlocked {
                            LaunchFallback.arm(SystemProbe.settingsFallbacks(context))
                            onOpen(SystemProbe.settingsIntent(context))
                        }
                    }
                }
            }
        }

        // PHONE-SEAM: one row of round quick tiles carries the connectivity entries, rotation lock
        // and the torch; the parent panel and the child's panel share the same row.
        if (phone) {
            Spacer(Modifier.height(10.dp))
            PhoneQuickTiles(vm)
        }

        Spacer(Modifier.height(12.dp))
        // A box or stick has neither a panel nor, with its volume fixed, a sound level of its own (#1307).
        if (showsVolume) {
            VolumeRow(
                vm,
                returnTo = if (systemRowVisible) cameFrom else volumeFocus,
                focusRequester = if (systemRowVisible) null else volumeFocus,
            )
            Spacer(Modifier.height(6.dp))
        }
        if (showsBrightness) {
            if (ProductTraits.isPhone) {
                PhoneBrightnessRow(
                    vm,
                    focusRequester = if (!systemRowVisible && !showsVolume) brightnessFocus else null,
                )
            } else {
                BrightnessRow(
                    vm, notches,
                    focusRequester = if (!systemRowVisible && !showsVolume) brightnessFocus else null,
                )
            }
        }
        if (ProductTraits.isPhone) ScreenshotHint()

        Spacer(Modifier.height(6.dp))
        if (childRestricted) {
            // Study mode keeps the study apps on the ordinary desktop. Its exit lives here
            // because Home itself offers no other door; leaving it lands on the lock screen.
            if (restriction == ChildRestriction.STUDY) {
                MenuRow(
                    Glyph.Kids,
                    stringResource(R.string.policy_study_exit),
                    focusRequester = menuFallback,
                    onClick = {
                        vm.overlay = Overlay.None
                        PolicyModeCoordinator.exitStudyMode()
                    },
                )
            } else if (ruleSessionActive) {
                // Only a live AUTO/MANUAL rule session can be exited here. The confirmation
                // prevents a stray OK press from ending the child's remaining time.
                MenuRow(
                    Glyph.Power,
                    stringResource(R.string.policy_exit_timer),
                    focusRequester = menuFallback,
                    onClick = { confirmExitTimer = true },
                )
            }
            // A parent passing the timer panel can scan into the parent center without first
            // opening the quiz gate. Study mode keeps its own panel: this is the timer surface.
            // The static code takes no focus; the warm copy renders its fixed placeholder only.
            if (restriction == ChildRestriction.GUARDED) {
                Spacer(Modifier.height(12.dp))
                // PHONE-SEAM: the phone keeps the TV's block, only the code plate is smaller;
                // tapping it opens the in-app parent center. With no phone surface to
                // advertise the block is hidden, and the row keeps that door reachable.
                if (ProductTraits.isPhone) {
                    if (parentQrVisible()) {
                        ParentCenterQrHint(
                            load = takeFocus,
                            compact = true,
                            onClick = { PolicyProduct.openParentSettings() },
                        )
                    } else {
                        MenuRow(
                            Glyph.Shield,
                            stringResource(R.string.cc_parent_control),
                            onClick = { PolicyProduct.openParentSettings() },
                            trailing = "›",
                        )
                    }
                } else {
                    ParentCenterQrHint(load = takeFocus)
                }
            }
        } else {
            // A parent left Kids and Elders mode: one press back into it, no PIN.
            if (Restricted.enabled && Restricted.suspended) {
                MenuRow(
                    Glyph.Kids,
                    stringResource(if (Restricted.kind == RestrictedKind.Kids) R.string.cc_kids_back else R.string.cc_elders_back),
                    focusRequester = menuFallback,
                    onClick = { Restricted.start(); vm.overlay = Overlay.None },
                )
            }
            // How Home looks (wallpaper, screensaver, focus style, hidden apps, weather) lives in one place.
            // PHONE-SEAM: the phone shell's Personalize only changes the wallpaper. The TV sheet is a
            // landscape, remote-first layout with TV-only settings (layout, clock, screensaver,
            // weather, focus style, hidden apps), so the phone opens the Aerial phone page's
            // wallpaper section in its own activity-hosted WebView instead.
            if (ProductTraits.isPhone) {
                MenuRow(
                    Glyph.Photo,
                    stringResource(R.string.cc_personalize),
                    focusRequester = if (Restricted.enabled && Restricted.suspended) null else menuFallback,
                    onClick = {
                        vm.overlay = Overlay.None
                        context.startActivity(Intent(context, PhoneWallpaperWebActivity::class.java))
                    },
                )
            } else {
                MenuRow(
                    Glyph.Photo,
                    stringResource(R.string.cc_personalize),
                    focusRequester = if (Restricted.enabled && Restricted.suspended) null else (menuFallback ?: personalizeFocus),
                    onClick = { vm.overlay = Overlay.Wallpaper() },
                )
            }
            MenuRow(
                Glyph.Shield,
                stringResource(R.string.cc_parent_control),
                onClick = { PolicyProduct.openParentSettings() },
                trailing = "›",
            )
            // The notice appears only once, on a fresh install; this row is where the state stays
            // visible to a parent afterwards. It is hidden in child and study modes with the rest
            // of the parent-facing rows above.
            MenuRow(
                guardStatusGlyph,
                stringResource(R.string.cc_status_title),
                onClick = vm::openGuardStatusCheck,
                trailing = guardSummary,
                trailingColor = guardStatusTone,
            )
            // During a parent temporary unlock, power-cycling was the only way back to the
            // child guard. Offer the same transition here when child mode is on.
            if (parentOverrideActive) {
                MenuRow(
                    Glyph.Kids,
                    stringResource(R.string.cc_enter_child_mode),
                    onClick = {
                        vm.overlay = Overlay.None
                        PolicyModeCoordinator.resumeChildGuard()
                    },
                )
            }
            // What the TV opens when switched on: easy to forget, and puzzling when it happens.
            // PHONE-SEAM: a phone has no boot-target choice; the row stays TV-only.
            if (!ProductTraits.isPhone) {
                vm.bootTargetLabel()?.let { name ->
                    MenuRow(
                        Glyph.Power,
                        stringResource(R.string.cc_boot),
                        onClick = { vm.overlay = Overlay.ControlCenter(CcPage.InputSettings) },
                        trailing = "$name ›",
                    )
                }
            }
            Updates.available?.let { latest ->
                MenuRow(
                    Glyph.Info,
                    stringResource(R.string.cc_update_available, latest),
                    onClick = { vm.overlay = Overlay.ControlCenter(CcPage.Update) },
                )
            }

            // Android 9 to 11, Aerial running uncompiled: reinstalling itself has the system compile it,
            // which needs the owner's confirmation there (SelfCompile; 12+ does it by itself).
            if (!ProductTraits.isPhone) {
                LaunchedEffect(Unit) { SelfCompile.recheck(context) }
                if (SelfCompile.offered) {
                    MenuRow(Glyph.Download, stringResource(R.string.cc_self_compile), onClick = { SelfCompile.run(context, auto = false) })
                }
            }

            Spacer(Modifier.height(8.dp))
            // The home status alone showed green while the guard was dead: Aerial can still be the
            // default home with nothing watching Home. Say so when the health read knows better.
            val (dot, text) = when {
                vm.homeStatus == HomeStatus.Default && guardHealth?.guardRunning == false ->
                    Palette.Orange to stringResource(R.string.cc_home_guard_off)
                vm.homeStatus == HomeStatus.Default -> Palette.Green to stringResource(R.string.cc_home_default)
                vm.homeStatus == HomeStatus.Guarded -> Palette.Green to stringResource(R.string.cc_home_guarded)
                else -> Palette.Orange to stringResource(R.string.cc_home_not_default)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = if (phone) 18.dp else 14.dp)) {
                Box(Modifier.size(if (phone) 8.dp else 7.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(if (phone) 9.dp else 8.dp))
                BasicText(text, style = Type.Caption, modifier = Modifier.weight(1f))
                BasicText("PlanYourTV ${Updates.current}", style = Type.Caption.copy(color = Palette.TertiaryLabel), modifier = Modifier.padding(end = if (phone) 18.dp else 14.dp))
            }
        }
    }

    if (confirmExitTimer) {
        ExitTimerDialog(
            onDismiss = { confirmExitTimer = false },
            onConfirm = {
                confirmExitTimer = false
                // Return to the lock screen immediately; the runtime settles active time.
                vm.overlay = Overlay.None
                PolicyModeCoordinator.endSessionByUser()
            },
        )
    }
}

/**
 * How to move to the new version: "Download and Install" fetches the APK and opens the system
 * installer (Updates.install). For TVs whose firmware lets no app install another (see
 * Updates.Failure), and for copies older than the button, a QR code opens the website's update
 * page on a phone, with the install command for this TV to copy: typing it off the screen was
 * too much. The TV's address rides in the fragment, which the browser does not send.
 */
@Composable
private fun UpdatePage(vm: HomeViewModel, takeFocus: Boolean) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    DisposableEffect(Unit) { onDispose { Updates.resetInstall() } }
    val canInstall = remember { Updates.canInstall(context) }
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        // PHONE-SEAM: scanning with a phone from a phone makes no sense; the page itself is the
        // update entry. Generate the QR only where there is a TV to hand it to.
        if (ProductTraits.isPhone) return@LaunchedEffect
        val ip = PhoneServer.lanAddress(context)
        // site/update/index.html reads these from the fragment, which the browser never sends.
        val url = buildString {
            append("https://planyourtv.me/update/#f=").append(BuildConfig.FLAVOR)
            append("&v=").append(BuildConfig.VERSION_NAME.substringBefore('-'))
            ip?.let { append("&tv=").append(it) }
        }
        qr = withContext(Dispatchers.Default) { PhoneServer.qr(url).asImageBitmap() }
    }
    // PHONE-SEAM: a phone / tablet page scrolls inside its panel when the panel is shorter.
    Column(
        Modifier.then(
            if (ProductTraits.isPhone) {
                Modifier.heightIn(max = phoneControlCenterContentMaxHeight()).verticalScroll(rememberScrollState())
            } else {
                Modifier
            },
        ),
    ) {
        MenuRow(
            Glyph.ChevronLeft, stringResource(R.string.cc_update_title, Updates.available ?: Updates.current),
            focusRequester = if (canInstall) null else first,
            onClick = { vm.overlay = Overlay.ControlCenter(CcPage.Main) },
        )
        if (canInstall) {
            val state = Updates.install
            MenuRow(
                Glyph.Download,
                when (state) {
                    is Updates.Install.Downloading -> stringResource(R.string.cc_update_downloading, (state.fraction * 100).toInt())
                    Updates.Install.Waiting -> stringResource(R.string.cc_update_waiting)
                    else -> stringResource(R.string.cc_update_install)
                },
                focusRequester = first,
                onClick = { Updates.install(context) },
            )
        }
        Column(Modifier.padding(horizontal = if (ProductTraits.isPhone) 18.dp else 14.dp)) {
            Spacer(Modifier.height(10.dp))
            val status = when (val state = Updates.install) {
                Updates.Install.Waiting -> stringResource(R.string.cc_update_waiting)
                Updates.Install.Opened -> stringResource(R.string.cc_update_opened)
                Updates.Install.NeedsPermission -> stringResource(R.string.cc_update_permission)
                Updates.Install.NeedsStoragePermission -> stringResource(R.string.cc_update_storage_permission)
                is Updates.Install.Failed -> stringResource(
                    when (state.reason) {
                        Updates.Failure.Download -> R.string.cc_update_failed_download
                        Updates.Failure.Blocked -> R.string.cc_update_failed_blocked
                        Updates.Failure.NotOfficial -> R.string.cc_update_failed_signature
                        Updates.Failure.NotNewer -> R.string.cc_update_failed_older
                    },
                )
                else -> stringResource(R.string.cc_update_current, Updates.current)
            }
            BasicText(status, style = Type.Caption)
        }
        // Read when the page opens too: the check that found the version may have missed them.
        LaunchedEffect(Unit) { if (Updates.notes.isEmpty()) Updates.loadNotes() }
        Updates.notes.takeIf { it.isNotEmpty() }?.let { notes ->
            Spacer(Modifier.height(10.dp))
            UpdateNotes(notes)
        }
        if (!ProductTraits.isPhone) {
            Column(Modifier.padding(horizontal = 14.dp)) {
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(104.dp).smoothBackground(Color.White, 12.dp).padding(8.dp)) {
                        qr?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        BasicText(stringResource(if (canInstall) R.string.cc_update_scan_else else R.string.cc_update_scan), style = Type.Body)
                        Spacer(Modifier.height(6.dp))
                        BasicText(stringResource(R.string.cc_update_keeps), style = Type.Caption)
                    }
                }
            }
        }
    }
}

/**
 * What the update brings, release by release. The lines are not controls: focused (Down from the
 * install button), Up and Down scroll it a few lines at a time, and past either end focus moves on
 * as from any row. The panel has room for about ten lines under the install button and above the
 * QR code; a bar on the right shows how much more there is.
 */
@Composable
private fun UpdateNotes(notes: List<ReleaseNotes>) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val step = with(LocalDensity.current) { 64.dp.toPx() }
    val glow by animateFloatAsState(if (focused) 1f else 0f, tween(140, easing = Motion.EaseOut), label = "notes-focus")
    val scrollable = scroll.maxValue > 0
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = glow }.smoothBackground(Palette.Fill, 12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 164.dp)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { e ->
                    val down = when (e.nativeKeyEvent.keyCode) {
                        NativeKeyEvent.KEYCODE_DPAD_DOWN -> true
                        NativeKeyEvent.KEYCODE_DPAD_UP -> false
                        else -> return@onKeyEvent false
                    }
                    if (if (down) scroll.value >= scroll.maxValue else scroll.value <= 0) return@onKeyEvent false
                    if (e.type == KeyEventType.KeyDown) {
                        Sounds.step()
                        scope.launch { scroll.animateScrollBy(if (down) step else -step, spring(dampingRatio = 1f, stiffness = 500f)) }
                    }
                    true
                }
                .focusProperties { canFocus = scrollable }
                .focusable()
                .drawWithContent {
                    drawContent()
                    if (scroll.maxValue <= 0) return@drawWithContent
                    // The scroll bar, inside the right padding.
                    val track = size.height - 16.dp.toPx()
                    val thumb = (track * size.height / (size.height + scroll.maxValue)).coerceAtLeast(12.dp.toPx())
                    val top = 8.dp.toPx() + (track - thumb) * scroll.value / scroll.maxValue
                    drawRoundRect(
                        if (focused) Palette.SecondaryLabel else Palette.TertiaryLabel,
                        topLeft = Offset(size.width - 6.dp.toPx(), top),
                        size = Size(2.5.dp.toPx(), thumb),
                        cornerRadius = CornerRadius(1.25.dp.toPx()),
                    )
                }
                .verticalScroll(scroll)
                .padding(start = 14.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        ) {
            notes.forEachIndexed { i, release ->
                if (i > 0) Spacer(Modifier.height(10.dp))
                BasicText(stringResource(R.string.cc_update_notes, release.version), style = Type.Callout.copy(color = Palette.Label))
                release.changes.forEach { line ->
                    Row(Modifier.padding(top = 4.dp)) {
                        BasicText("•", style = Type.Caption, modifier = Modifier.width(10.dp))
                        BasicText(line, style = Type.Caption, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * The guard's state, kept under Parental controls after the one-time first-install notice. It
 * lists what Home needs to come back after standby or a restart, and opens the system page for
 * each item the TV has. Rows with a value that cannot be read stay grey, never green.
 */
@Composable
private fun SetupPage(vm: HomeViewModel, takeFocus: Boolean, onOpen: (android.content.Intent) -> Unit) {
    val context = LocalContext.current
    // PHONE-SEAM: the QR fix card and the self-heal row are TV procedures (a second device
    // scanning the TV's page; an ADB-granted WRITE_SECURE_SETTINGS). A phone lists the same
    // permissions without them and adds its own recovery step below.
    val phone = ProductTraits.isPhone
    // English read-aloud records on the phone. This is not part of GuardHealth:
    // the launcher survives without it, so it must not inflate the "not ready"
    // count, but a family that answers read-aloud questions needs to see it.
    var micGranted by remember { mutableStateOf(recordAudioGranted(context)) }
    var usbDebuggingClosed by remember { mutableStateOf(PhoneDebuggingGuard.read(context).closed) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    LaunchedEffect(Unit) { vm.refreshGuardHealth() }
    // The navigation row opens the system settings page; coming back through onResume must
    // re-read the state so the row reflects a manual switch without pressing "check again".
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshGuardHealth()
                micGranted = recordAudioGranted(context)
                usbDebuggingClosed = PhoneDebuggingGuard.read(context).closed
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val guard = remember { SystemProbe.guardSettingsIntent(context) }
    val home = remember { SystemProbe.homeSettingsIntent(context) }
    val revival = remember { SystemProbe.revivalSettingsIntent(context) }
    val usage = remember { GuardHealth.usageAccessSettingsIntent(context) }
    val overlay = remember { GuardHealth.overlaySettingsIntent(context) }
    val notificationsPage = remember { if (phone) GuardHealth.notificationSettingsIntent(context) else null }
    val batteryPage = remember { if (phone) GuardHealth.batterySettingsIntent(context) else null }
    val navigationPage = remember { if (phone) PhoneNavigation.settingsIntent(context) else null }
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        if (phone) return@LaunchedEffect
        val url = withContext(Dispatchers.IO) { PhoneServer.start(context) }?.let { "${it}setup" }
        qr = url?.let { withContext(Dispatchers.Default) { PhoneServer.qr(it).asImageBitmap() } }
    }
    val health = vm.guardHealth
    val ownerLevel = OwnerStatus.level(context)
    val protectionLevel = ProtectionLevel.resolve(ownerLevel, usbDebuggingClosed)
    val setupStatusSummary = GuardStatusEvaluator.evaluate(
        phone = phone,
        health = health,
        ownerLevel = ownerLevel,
        installAllowed = if (phone) PhonePermissionChecks.installAllowed(context) else null,
        micGranted = if (phone) micGranted else null,
        debuggingClosed = usbDebuggingClosed,
        checking = vm.guardHealthChecking,
        repairing = vm.guardHealthRepairing,
    )
    val protectionTone = when (protectionLevel) {
        ProtectionLevel.FULL -> Palette.Green
        ProtectionLevel.ENHANCED -> Palette.Blue
        ProtectionLevel.BASIC -> Palette.Orange
        ProtectionLevel.NONE -> Palette.Red
        ProtectionLevel.UNKNOWN -> Palette.SecondaryLabel
    }
    // PHONE-SEAM: the 540dp TV canvas caps pages at 470dp; a phone caps at its own window.
    Column(
        Modifier
            .heightIn(max = if (ProductTraits.isPhone) phoneControlCenterContentMaxHeight() else 470.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        MenuRow(
            Glyph.ChevronLeft,
            stringResource(R.string.cc_status_title),
            focusRequester = first,
            onClick = { vm.overlay = Overlay.ControlCenter(CcPage.Main) },
        )
        HealthSummary(setupStatusSummary)
        BasicText(
            stringResource(R.string.cc_status_hint),
            style = Type.Caption,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
        MenuRow(
            Glyph.Shield,
            stringResource(R.string.super_control_title),
            trailing = stringResource(protectionLevel.labelRes),
            trailingColor = protectionTone,
            onClick = {
                context.startActivity(
                    Intent(context, UninstallProtectionActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
        )
        BasicText(
            stringResource(R.string.super_control_summary),
            style = Type.Caption,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
        if (!phone && (health == null || !health.healthy)) GuardFixCard(qr)

        StatusGroupTitle(R.string.cc_status_group_home)
        val homeGood = health?.let { it.homeReady }
        val homeValue = when {
            health == null -> stringResource(R.string.cc_status_unknown)
            health.homeDefault == true -> stringResource(R.string.cc_status_home_default)
            health.guardRunning -> stringResource(R.string.cc_status_home_guarded)
            else -> stringResource(R.string.cc_status_home_missing)
        }
        HealthRow(
            glyph = Glyph.Home,
            text = stringResource(R.string.cc_status_default_home),
            value = homeValue,
            good = homeGood,
            onClick = home?.takeIf { health?.homeDefault != true }?.let { intent ->
                { vm.whenUnlocked { onOpen(intent) } }
            },
        )

        val guardGood = health?.guardRunning
        val guardValue = when {
            health == null -> stringResource(R.string.cc_status_unknown)
            health.guardRunning -> stringResource(R.string.cc_status_running)
            !health.accessibilityOn || !health.guardListed -> stringResource(R.string.cc_status_off)
            else -> stringResource(R.string.cc_status_not_running)
        }
        HealthRow(
            glyph = Glyph.Shield,
            text = stringResource(R.string.cc_status_guard),
            value = guardValue,
            good = guardGood,
            onClick = guard?.let { intent -> { vm.whenUnlocked { onOpen(intent) } } },
        )

        // PHONE-SEAM: virtual buttons keep gesture hot zones (split screen / small window) away
        // from the launcher. The install script switches this over ADB; on a ROM that ignores the
        // write this row is the manual route instead of a false "on".
        if (phone) PhoneNavigationRow(vm, health, navigationPage, onOpen)

        // PHONE-SEAM: self-heal is WRITE_SECURE_SETTINGS, which only the TV install script
        // grants (and GuardHealth does not count it on the phone). The row is TV-only.
        if (!phone) {
            HealthRow(
                glyph = Glyph.Power,
                text = stringResource(R.string.cc_status_self_heal),
                value = when {
                    health == null -> stringResource(R.string.cc_status_unknown)
                    health.selfHeal -> stringResource(R.string.cc_status_on)
                    else -> stringResource(R.string.cc_status_off)
                },
                good = health?.selfHeal,
            )
            if (health?.selfHeal == false) {
                BasicText(
                    stringResource(R.string.cc_status_self_heal_hint),
                    style = Type.Caption,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
                )
            }
        }

        val revivalGood = health?.revival
        val revivalValue = when (health?.revival) {
            true -> stringResource(R.string.cc_status_on)
            false -> stringResource(R.string.cc_status_off)
            null -> stringResource(R.string.cc_status_unknown)
        }
        HealthRow(
            glyph = Glyph.Moon,
            text = stringResource(R.string.cc_setup_revival),
            value = revivalValue,
            good = revivalGood,
            onClick = revival?.let { intent -> { vm.whenUnlocked { onOpen(intent) } } },
        )

        // PHONE-SEAM: the phone's last recovery step is the system autostart switch, which
        // has no readable state — only a measured route or explicit manual steps.
        if (phone) PhoneKeepAliveBlock(vm, health, ownerLevel, onOpen)

        StatusGroupTitle(R.string.cc_status_group_permissions)
        if (phone) PhoneKeepAlivePermissionRows(vm, health, notificationsPage, batteryPage, onOpen)
        if (phone) PhonePowerSaveRow(health)

        val usageGood = health?.usageAccess
        val usageValue = when (health?.usageAccess) {
            true -> stringResource(R.string.cc_status_on)
            false -> stringResource(R.string.cc_status_off)
            null -> stringResource(R.string.cc_status_unknown)
        }
        HealthRow(
            glyph = Glyph.Check,
            text = stringResource(R.string.cc_status_usage),
            value = usageValue,
            good = usageGood,
            onClick = usage?.let { intent -> { vm.whenUnlocked { onOpen(intent) } } },
        )

        val overlayGood = health?.overlay
        val overlayValue = when (health?.overlay) {
            true -> stringResource(R.string.cc_status_on)
            false -> stringResource(R.string.cc_status_off)
            null -> stringResource(R.string.cc_status_unknown)
        }
        HealthRow(
            glyph = Glyph.Sun,
            text = stringResource(R.string.cc_status_overlay),
            value = overlayValue,
            good = overlayGood,
            onClick = overlay?.takeIf { health?.overlay != true }?.let { intent ->
                { vm.whenUnlocked { onOpen(intent) } }
            },
        )

        HealthRow(
            glyph = when (usbDebuggingClosed) {
                true -> Glyph.Check
                false -> Glyph.Usb
                null -> Glyph.Info
            },
            text = stringResource(R.string.uninstall_debug_title),
            value = when (usbDebuggingClosed) {
                true -> stringResource(R.string.uninstall_debug_state_closed)
                false -> stringResource(R.string.cc_status_debugging_on)
                null -> stringResource(R.string.uninstall_debug_state_unknown)
            },
            good = usbDebuggingClosed,
            onClick = {
                vm.whenUnlocked {
                    context.startActivity(
                        Intent(context, UninstallProtectionActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
        )
        if (usbDebuggingClosed == false) {
            BasicText(
                stringResource(R.string.cc_status_debugging_last_hint),
                style = Type.Caption,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
            )
        }

        if (phone) {
            HealthRow(
                glyph = Glyph.Mic,
                text = stringResource(R.string.cc_status_microphone),
                value = stringResource(
                    if (micGranted) R.string.cc_status_on else R.string.cc_status_off,
                ),
                good = micGranted,
                onClick = if (micGranted) {
                    null
                } else {
                    { vm.whenUnlocked { onOpen(appDetailsIntent(context)) } }
                },
            )
            if (!micGranted) {
                BasicText(
                    stringResource(R.string.cc_status_microphone_hint),
                    style = Type.Caption,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
                )
            }
        }

        if (health?.guardRunning == false && health.selfHeal && !vm.guardHealthRepairing) {
            MenuRow(
                Glyph.Power,
                stringResource(R.string.cc_status_repair),
                onClick = vm::repairGuard,
                trailing = "›",
            )
        }
        MenuRow(
            Glyph.Check,
            stringResource(R.string.cc_status_recheck),
            onClick = vm::refreshGuardHealth,
            trailing = if (vm.guardHealthChecking) stringResource(R.string.cc_status_checking) else "›",
        )
    }
}

internal fun recordAudioGranted(context: android.content.Context): Boolean =
    PhonePermissionChecks.micGranted(context)

/**
 * App details is the route that can also recover a "don't ask again" grant on
 * every OEM. The status page asks the system in place first (the same
 * rationale/request flow as the read-aloud page) and only falls back here when
 * the system will no longer show its dialog.
 */
internal fun appDetailsIntent(context: android.content.Context): Intent =
    Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** Loading state of the phone vendor block: the shipped table either parsed or it did not. */
internal sealed interface PhoneVendorState {
    data object Loading : PhoneVendorState

    /** The table failed to load or parse; the cause is logged, the page shows that it failed. */
    data object Failed : PhoneVendorState

    data class Loaded(
        val profile: VendorProfile,
        val autostart: SettingsRoute,
        val backgroundPopup: SettingsRoute,
        val backgroundPopupState: BackgroundPopupState,
        val autostartSteps: List<String>,
        val backgroundPopupSteps: List<String>,
        val routes: Map<RouteKey, SettingsRoute> = emptyMap(),
        val routeManuals: Map<RouteKey, List<String>> = emptyMap(),
        val navigationSteps: List<String> = emptyList(),
        val requiresDeveloperOptions: Boolean = false,
        val developerOptionsEnabled: Boolean? = null,
        val requiresPermissionMonitoring: Boolean = false,
    ) : PhoneVendorState
}

private const val AUTOSTART_TAG = "PhoneAutostart"

/**
 * PHONE-SEAM: a phone keeps the guard across restarts through the system's autostart switch,
 * which has no readable state. The vendor table may carry a route measured on the real device;
 * an unmeasured vendor gets its measured manual steps instead, and a table that cannot be read
 * is reported rather than shown as "no route".
 *
 * Background pop-ups are the second vendor switch that decides whether the guard can come back
 * on its own. A vendor permission (Huawei) is read when the table names one; everything else
 * stays confirm/unreadable instead of being guessed.
 */
@Composable
internal fun rememberPhoneVendorState(refreshKey: Int = 0): PhoneVendorState {
    val context = LocalContext.current
    var state by remember { mutableStateOf<PhoneVendorState>(PhoneVendorState.Loading) }
    LaunchedEffect(refreshKey) {
        state = withContext(Dispatchers.IO) {
            try {
                val catalog = VendorCatalog.load(context.assets)
                val probe = VendorProbe(context, catalog)
                val device = VendorDevice.current()
                val profile = probe.profileFor(device)
                val requiresDeveloperOptions = profile.flags.requiresDeveloperOptions == true
                val developerOptionsEnabled = if (requiresDeveloperOptions) {
                    VendorCompat.hooks(context).developerOptionsEnabled(context)
                } else {
                    null
                }
                val requiresPermissionMonitoring =
                    profile.flags.requiresDisablePermissionMonitoring == true
                val statusKeys = listOf(
                    RouteKey.HOME,
                    RouteKey.ACCESSIBILITY,
                    RouteKey.NOTIFICATION_LISTENER,
                    RouteKey.NOTIFICATIONS,
                    RouteKey.BATTERY,
                    RouteKey.USAGE_ACCESS,
                    RouteKey.OVERLAY,
                    RouteKey.INSTALL_APPS,
                    RouteKey.APP_DETAILS,
                    RouteKey.AUTOSTART,
                    RouteKey.BACKGROUND_POPUP,
                )
                val routes = statusKeys.associateWith { probe.resolve(profile, it, device) }
                val routeManuals = statusKeys.associateWith {
                    probe.manualSteps(profile, it, device)
                }
                val navigationSteps = probe.navigationManualSteps(profile, device)
                PhoneVendorState.Loaded(
                    profile = profile,
                    autostart = routes.getValue(RouteKey.AUTOSTART),
                    backgroundPopup = routes.getValue(RouteKey.BACKGROUND_POPUP),
                    backgroundPopupState = probe.backgroundPopupState(profile),
                    autostartSteps = routeManuals.getValue(RouteKey.AUTOSTART),
                    backgroundPopupSteps = routeManuals.getValue(RouteKey.BACKGROUND_POPUP),
                    routes = routes,
                    routeManuals = routeManuals,
                    navigationSteps = navigationSteps,
                    requiresDeveloperOptions = requiresDeveloperOptions,
                    developerOptionsEnabled = developerOptionsEnabled,
                    requiresPermissionMonitoring = requiresPermissionMonitoring,
                )
            } catch (e: Exception) {
                Log.e(AUTOSTART_TAG, "phone vendor catalog could not be read", e)
                PhoneVendorState.Failed
            }
        }
    }
    return state
}

@Composable
private fun PhoneKeepAliveBlock(
    vm: HomeViewModel,
    health: GuardHealth?,
    ownerLevel: OwnerStatus.Level,
    onOpen: (android.content.Intent) -> Unit,
) {
    val state = rememberPhoneVendorState()
    val autostartAutoConfigured = rememberPhoneAutostartAutoConfigured(state, health, ownerLevel)
    BasicText(
        stringResource(
            if (autostartAutoConfigured) {
                R.string.cc_status_keepalive_hint_auto
            } else {
                R.string.cc_status_autostart_hint
            },
        ),
        style = Type.Caption,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
    )
    when (val current = state) {
        PhoneVendorState.Loading -> Unit
        PhoneVendorState.Failed -> BasicText(
            stringResource(R.string.cc_status_autostart_failed),
            style = Type.Caption.copy(color = Palette.Orange),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
        is PhoneVendorState.Loaded -> {
            if (autostartAutoConfigured) {
                BasicText(
                    "${stringResource(R.string.cc_status_autostart)} · " +
                        stringResource(R.string.cc_status_autoconfigured),
                    style = Type.Caption,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
                BasicText(
                    stringResource(R.string.cc_status_autoconfig_hint),
                    style = Type.Caption,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
            } else {
                VendorRouteRow(
                    vm,
                    onOpen,
                    current.autostart,
                    Glyph.Power,
                    R.string.cc_status_autostart_open,
                )
            }
            val popupShown =
                current.profile.backgroundPopup.required != BackgroundPopupRequirement.NO
            if (popupShown) {
                BasicText(
                    stringResource(R.string.cc_status_background_popup_hint),
                    style = Type.Caption,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
                VendorRouteRow(
                    vm,
                    onOpen,
                    current.backgroundPopup,
                    Glyph.Switches,
                    R.string.cc_status_background_popup_open,
                )
                val popupState = when (current.backgroundPopupState) {
                    BackgroundPopupState.GRANTED ->
                        stringResource(R.string.cc_status_background_popup_on)
                    BackgroundPopupState.DENIED ->
                        stringResource(R.string.cc_status_background_popup_off)
                    BackgroundPopupState.NOT_REQUIRED ->
                        stringResource(R.string.cc_status_background_popup_not_needed)
                    BackgroundPopupState.UNKNOWN ->
                        stringResource(
                            if (current.profile.backgroundPopup.required ==
                                BackgroundPopupRequirement.YES
                            ) {
                                R.string.cc_status_needs_confirm
                            } else {
                                R.string.cc_status_background_popup_unreadable
                            },
                        )
                }
                BasicText(
                    popupState,
                    style = Type.Caption,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
            }
            val autostartManual =
                !autostartAutoConfigured && current.autostart is SettingsRoute.Unavailable
            val popupManual = popupShown &&
                (current.backgroundPopup is SettingsRoute.Unavailable ||
                    current.backgroundPopupState == BackgroundPopupState.DENIED ||
                    current.backgroundPopupState == BackgroundPopupState.UNKNOWN)
            val steps = buildList {
                if (autostartManual) addAll(current.autostartSteps)
                if (popupManual) addAll(current.backgroundPopupSteps)
            }.distinct()
            steps.forEach { step ->
                BasicText(
                    step,
                    style = Type.Caption,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** A vendor settings row, or nothing when the route is not reachable (the hint above explains). */
@Composable
private fun VendorRouteRow(
    vm: HomeViewModel,
    onOpen: (android.content.Intent) -> Unit,
    route: SettingsRoute,
    glyph: Glyph,
    openLabel: Int,
) {
    if (route !is SettingsRoute.Available) return
    MenuRow(
        glyph,
        stringResource(openLabel),
        onClick = { vm.whenUnlocked { onOpen(route.intent) } },
        trailing = "›",
    )
}

/**
 * PHONE-SEAM: virtual button navigation is switched by the install script over ADB. This row is
 * read-only and reports what the system actually says; when it is not three-button, pressing it
 * opens the system page where a parent can change it by hand. Gesture is never shown as on.
 */
@Composable
private fun PhoneNavigationRow(
    vm: HomeViewModel,
    health: GuardHealth?,
    settingsPage: android.content.Intent?,
    onOpen: (android.content.Intent) -> Unit,
) {
    val navigation = health?.navigation
    HealthRow(
        glyph = Glyph.Switches,
        text = stringResource(R.string.cc_status_navigation),
        value = when (navigation?.mode) {
            NavigationMode.THREE_BUTTON -> stringResource(R.string.cc_status_on)
            NavigationMode.TWO_BUTTON -> stringResource(R.string.cc_status_navigation_two_button)
            NavigationMode.GESTURE -> stringResource(R.string.cc_status_navigation_gesture)
            NavigationMode.UNKNOWN, null -> stringResource(R.string.cc_status_unknown)
        },
        good = navigation?.threeButton,
        onClick = settingsPage
            ?.takeIf { health != null && navigation?.threeButton != true }
            ?.let { intent -> { vm.whenUnlocked { onOpen(intent) } } },
    )
    if (health != null && navigation?.threeButton != true) {
        BasicText(
            stringResource(R.string.cc_status_navigation_hint),
            style = Type.Caption,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }
}

/**
 * PHONE-SEAM: the keep-alive permissions that do have a readable state. Notification and battery
 * rows open their system pages; the foreground row restarts the anchor if the system stopped it.
 */
@Composable
private fun PhoneKeepAlivePermissionRows(
    vm: HomeViewModel,
    health: GuardHealth?,
    notificationsPage: android.content.Intent?,
    batteryPage: android.content.Intent?,
    onOpen: (android.content.Intent) -> Unit,
) {
    val context = LocalContext.current
    val notifications = health?.notifications
    HealthRow(
        glyph = Glyph.Info,
        text = stringResource(R.string.cc_status_notifications),
        value = when (notifications) {
            true -> stringResource(R.string.cc_status_on)
            false -> stringResource(R.string.cc_status_off)
            null -> stringResource(R.string.cc_status_unknown)
        },
        good = notifications,
        onClick = notificationsPage?.takeIf { notifications != true }?.let { intent ->
            { vm.whenUnlocked { onOpen(intent) } }
        },
    )
    if (notifications == false) {
        BasicText(
            stringResource(R.string.cc_status_notifications_hint),
            style = Type.Caption,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }

    val foreground = health?.foregroundService
    HealthRow(
        glyph = Glyph.Power,
        text = stringResource(R.string.cc_status_foreground),
        value = when (foreground) {
            true -> stringResource(R.string.cc_status_running)
            false -> stringResource(R.string.cc_status_not_running)
            null -> stringResource(R.string.cc_status_unknown)
        },
        good = foreground,
        onClick = if (foreground == false) {
            {
                GuardForegroundService.ensureStarted(context)
                vm.refreshGuardHealth()
            }
        } else {
            null
        },
    )
    if (foreground == false) {
        BasicText(
            stringResource(R.string.cc_status_foreground_hint),
            style = Type.Caption,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }

    val battery = health?.batteryExempt
    HealthRow(
        glyph = Glyph.Gear,
        text = stringResource(R.string.cc_status_battery),
        value = when (battery) {
            true -> stringResource(R.string.cc_status_battery_exempt)
            false -> stringResource(R.string.cc_status_battery_restricted)
            null -> stringResource(R.string.cc_status_unknown)
        },
        good = battery,
        onClick = batteryPage?.takeIf { battery != true }?.let { intent ->
            { vm.whenUnlocked { onOpen(intent) } }
        },
    )
    if (battery == false) {
        BasicText(
            stringResource(R.string.cc_status_battery_hint),
            style = Type.Caption,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }
}

/**
 * PHONE-SEAM: vendor super-power-save is the one guard killer with a readable state. The tile
 * guard removes the quick-settings tile and keeps it out; this row turns green only when the tile
 * is absent, the ADB permission is held, the keep-alive service is running, and a tile was
 * actually removed before. It never claims a system-level disable.
 */
@Composable
private fun PhonePowerSaveRow(health: GuardHealth?) {
    val context = LocalContext.current
    // Re-read with the rest of the status page: an operator may have run the ADB helper and
    // pressed "Check again" while this page stayed composed.
    val report = remember(health) { PowerSaveGuard(context).read() }
    val value = when (report.state) {
        PowerSaveState.BLOCKED -> R.string.cc_status_power_save_tile_blocked
        PowerSaveState.TILE_PRESENT -> R.string.cc_status_power_save_tile_present
        PowerSaveState.NEEDS_PERMISSION -> R.string.cc_status_power_save_needs_permission
        PowerSaveState.GUARD_OFF -> R.string.cc_status_power_save_guard_off
        PowerSaveState.NO_TILE -> R.string.cc_status_power_save_no_tile
        PowerSaveState.UNKNOWN -> R.string.cc_status_unknown
    }
    HealthRow(
        glyph = Glyph.Power,
        text = stringResource(R.string.cc_status_power_save),
        value = stringResource(value),
        good = when (report.state) {
            PowerSaveState.BLOCKED -> true
            PowerSaveState.TILE_PRESENT, PowerSaveState.NEEDS_PERMISSION -> false
            else -> null
        },
    )
    val hint: String? = when (report.state) {
        PowerSaveState.BLOCKED -> null
        PowerSaveState.TILE_PRESENT ->
            stringResource(R.string.cc_status_power_save_hint_tile_present)
        PowerSaveState.NEEDS_PERMISSION ->
            stringResource(R.string.cc_status_power_save_hint_needs_permission, context.packageName)
        PowerSaveState.GUARD_OFF -> stringResource(R.string.cc_status_power_save_hint_guard_off)
        PowerSaveState.NO_TILE -> stringResource(R.string.cc_status_power_save_hint_no_tile)
        PowerSaveState.UNKNOWN -> stringResource(R.string.cc_status_power_save_hint_unknown)
    }
    if (hint != null) {
        BasicText(
            hint,
            style = Type.Caption,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun StatusGroupTitle(text: Int) {
    BasicText(
        stringResource(text),
        style = Type.Caption.copy(color = Palette.TertiaryLabel),
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp),
    )
}

/** The standard-script route: a phone page that serves the command and an AI-agent prompt. */
@Composable
private fun GuardFixCard(qr: ImageBitmap?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp),
    ) {
        Box(Modifier.size(104.dp).smoothBackground(Color.White, 12.dp).padding(8.dp)) {
            qr?.let {
                Image(
                    it,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.cc_status_fix_title), style = Type.Body)
            Spacer(Modifier.height(6.dp))
            BasicText(stringResource(R.string.cc_status_fix_hint), style = Type.Caption)
            if (qr == null) {
                Spacer(Modifier.height(4.dp))
                BasicText(
                    stringResource(R.string.cc_status_fix_offline),
                    style = Type.Caption.copy(color = Palette.Orange),
                )
            }
        }
    }
}

@Composable
private fun HealthSummary(summary: GuardStatusSummary) {
    val (dot, text) = when (summary.kind) {
        GuardStatusKind.REPAIRING ->
            Palette.Orange to stringResource(R.string.cc_status_repairing)
        GuardStatusKind.CHECKING ->
            Palette.TertiaryLabel to stringResource(R.string.cc_status_checking)
        GuardStatusKind.UNKNOWN ->
            Palette.TertiaryLabel to stringResource(R.string.cc_status_summary_unknown)
        GuardStatusKind.OK ->
            Palette.Green to stringResource(R.string.cc_status_summary_ok)
        GuardStatusKind.WARN ->
            Palette.Orange to stringResource(R.string.cc_status_summary_issue, summary.issueCount)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 2.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(8.dp))
        BasicText(text, style = Type.Caption)
    }
}

/** A status row: pressable and opening a settings page, or a plain line when there is nowhere to go. */
@Composable
private fun HealthRow(
    glyph: Glyph,
    text: String,
    value: String,
    good: Boolean?,
    onClick: (() -> Unit)? = null,
) {
    val tone = when (good) {
        true -> Palette.Green
        false -> Palette.Orange
        null -> Palette.TertiaryLabel
    }
    if (onClick == null) {
        Row(
            Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlyphIcon(glyph, tone, 17.dp)
            BasicText(
                text,
                style = Type.Body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            BasicText(value, style = Type.Caption.copy(color = tone), maxLines = 1)
        }
        return
    }
    Pressable(onClick = onClick, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth()) { state ->
        val fg = if (state.focused) Palette.OnFocus else Palette.Label
        val side = if (state.focused) Palette.OnFocus else tone
        Row(
            Modifier
                .fillMaxWidth()
                .smoothBackground(if (state.focused) Palette.Focus else Color.Transparent, 12.dp)
                .height(44.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlyphIcon(glyph, side, 17.dp)
            BasicText(
                text,
                style = Type.Body.copy(color = fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            BasicText(value, style = Type.Caption.copy(color = side), maxLines = 1)
            GlyphIcon(Glyph.ChevronRight, side, 12.dp)
        }
    }
}

/**
 * A round Control Center button: frosted at rest, white when focused. Also used by the lock
 * screen's parent panel so its input button keeps Control Center's top-left position and look.
 */
@Composable
internal fun RoundButton(
    glyph: Glyph,
    label: String,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Pressable(onClick = onClick, modifier = modifier, focusRequester = focusRequester, focusedScale = 1.1f) { state ->
        val bg by animateColorAsState(if (state.focused) Palette.Focus else Palette.Fill, tween(140, easing = Motion.EaseOut), label = "round-bg")
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp)) {
            Box(Modifier.size(48.dp).clip(CircleShape).drawBehind { drawRect(bg) }, contentAlignment = Alignment.Center) {
                GlyphIcon(glyph, if (state.focused) Palette.OnFocus else Palette.Label, 20.dp)
            }
            Spacer(Modifier.height(6.dp))
            BasicText(
                label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = Type.Caption.copy(color = if (state.focused) Palette.Label else Palette.SecondaryLabel, textAlign = TextAlign.Center),
            )
        }
    }
}

/**
 * A Control Center slider: focus it, then Left and Right change the level, OK does [onClick].
 * Shared by volume and brightness so both feel identical. On a touch screen a tap does [onClick]
 * and a sideways drag steps the level, [steps] steps across the width of the row.
 */
@Composable
private fun SliderRow(
    glyph: Glyph,
    /** For a screen reader, which shows no glyph: "Volume", "Brightness". */
    label: String,
    level: Float,
    value: String,
    steps: Int,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    showTrack: Boolean = true,
    onClick: () -> Unit,
) {
    // Each step ticks, as focus does; a step past either end bumps instead. Read through state:
    // the drag handler below is made once and outlives this composition's values.
    val atLevel by rememberUpdatedState(level)
    val trackVisible by rememberUpdatedState(showTrack)
    val doStep by rememberUpdatedState(onStep)
    val step = { by: Int ->
        if (trackVisible && ((by > 0 && atLevel >= 0.999f) || (by < 0 && atLevel <= 0.001f))) Sounds.limit() else Sounds.step()
        doStep(by)
    }
    val stepCount by rememberUpdatedState(steps.coerceAtLeast(1))
    // PHONE-SEAM: a phone has no remote focus, so its sliders keep the white highlight on all the
    // time instead of turning white only while focused; the TV rows still follow focus.
    val phone = ProductTraits.isPhone
    Pressable(
        onClick = onClick,
        focusRequester = focusRequester,
        focusedScale = if (phone) 1f else 1.03f,
        modifier = modifier.fillMaxWidth(),
        label = label,
        onKey = { e ->
            val code = e.nativeKeyEvent.keyCode
            if (code != NativeKeyEvent.KEYCODE_DPAD_LEFT && code != NativeKeyEvent.KEYCODE_DPAD_RIGHT) return@Pressable false
            if (e.type == KeyEventType.KeyDown) step(if (code == NativeKeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
            true
        },
    ) { state ->
        val highlighted = phone || state.focused
        val bg by animateColorAsState(if (highlighted) Palette.Focus else Palette.Fill, tween(140, easing = Motion.EaseOut), label = "slider-bg")
        val fg = if (highlighted) Palette.OnFocus else Palette.Label
        val fraction by animateFloatAsState(level, spring(dampingRatio = 1f, stiffness = 700f), label = "slider-level")
        // PHONE-SEAM: the touch sliders grow a step; TV keeps its 40 dp row and 6 dp track.
        val rowHeight = if (phone) 48.dp else 40.dp
        val rowPadding = if (phone) 16.dp else 14.dp
        val rowSpacing = if (phone) 14.dp else 12.dp
        val corner = if (phone) 16.dp else 14.dp
        val glyphSize = if (phone) 21.dp else 18.dp
        val trackHeight = if (phone) 8.dp else 6.dp
        Row(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    // The level only moves in the steps the system takes, so the drag is counted
                    // out in steps rather than set to an exact point.
                    var travelled = 0f
                    detectHorizontalDragGestures(onDragStart = { travelled = 0f }) { change, dx ->
                        change.consume()
                        travelled += dx
                        val pitch = size.width.toFloat() / stepCount
                        while (travelled >= pitch) { step(1); travelled -= pitch }
                        while (travelled <= -pitch) { step(-1); travelled += pitch }
                    }
                }
                .smoothBackground({ bg }, corner).height(rowHeight).padding(horizontal = rowPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            GlyphIcon(glyph, fg, glyphSize, level = level)
            if (showTrack) {
                Canvas(Modifier.weight(1f).height(trackHeight)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(fg.copy(alpha = 0.2f), cornerRadius = r)
                    drawRoundRect(fg, size = Size(size.width * fraction, size.height), cornerRadius = r)
                }
            }
            BasicText(
                value,
                style = Type.Headline.copy(color = fg, textAlign = TextAlign.End),
                modifier = if (showTrack) Modifier.widthIn(min = 28.dp) else Modifier.weight(1f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun VolumeRow(
    vm: HomeViewModel,
    returnTo: FocusRequester,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    val volume = vm.volume
    // A sound system over HDMI-CEC holds the volume; the TV's own level stands still, so neither
    // it nor its mute is shown, and the steps still go to the sound system (issue #1562).
    SliderRow(
        label = stringResource(R.string.cc_volume),
        glyph = if (volume.muted && !volume.external) Glyph.SpeakerMuted else Glyph.Speaker,
        level = if (volume.muted || volume.external) 0f else volume.fraction,
        value = when {
            volume.external && volume.hdmiArc -> stringResource(R.string.cc_volume_external_arc)
            volume.external -> stringResource(R.string.cc_volume_external)
            volume.muted -> stringResource(R.string.cc_muted)
            else -> volume.level.toString()
        },
        steps = volume.max,
        showTrack = !volume.external,
        onStep = vm::adjustVolume,
        modifier = modifier.focusProperties { up = returnTo },
        focusRequester = focusRequester,
        onClick = vm::toggleMute,
    )
}

/** Reads the level every 700 ms while the brightness row is on screen. Neither the DLP light
 * engine nor the picture service announces a change, and the TV's own slider can be moved with the
 * panel still up, so nothing else would refresh either.
 *
 * Only the on-screen copy polls: the closed panel draws this page once at 1 %, so that its first
 * opening is not its first draw (ControlCenter's warm path), and a LaunchedEffect runs from there
 * too — that copy would read the picture service for a panel nobody can see.
 */
@Composable
internal fun PollBrightness(vm: HomeViewModel, native: Boolean, enabled: Boolean) {
    val context = LocalContext.current
    val xgimi = remember { SystemProbe.xgimiBrightnessLevel() != null }
    LaunchedEffect(xgimi, native, enabled) {
        if (!enabled || (!xgimi && !native && !ProductTraits.isPhone)) return@LaunchedEffect
        // XGIMI's Boost is discovered once, before the first poll; it has no saying on a laser set.
        if (xgimi) vm.discoverBrightnessBoost()
        while (isActive) {
            delay(700)
            vm.refreshBrightness()
        }
    }
}

/**
 * Brightness where Aerial may change it; otherwise a row that opens the TV's picture settings, and
 * says so: a bare "Brightness" with no slider read as broken (Vidda 85V1F-S, FFalcon, issue #130).
 */
@Composable
internal fun BrightnessRow(
    vm: HomeViewModel,
    notches: Int?,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    showTrack: Boolean = true,
) {
    val context = LocalContext.current
    // XGIMI (GMUI): the real brightness is the DLP light-engine level. It reads through the HAL
    // class (SystemProbe.xgimiBrightnessLevel) and, on this firmware, writes through it too, so the
    // row is a slider of the light engine's own levels (1..10) rather than a percentage of the
    // system setting that moves nothing. [notches] comes from the page: a Hisense laser set's 0..10
    // or a VIDAA panel's 0..30 level, which the system setting does not move either.
    val xgimi = remember { SystemProbe.xgimiBrightnessLevel() != null }
    val level = vm.brightness
    if (level == null) {
        MenuRow(Glyph.Sun, stringResource(R.string.cc_brightness), onClick = {
            vm.overlay = Overlay.None
            SystemProbe.openPictureSettings(context)
        }, modifier = modifier, focusRequester = focusRequester, trailing = stringResource(R.string.cc_brightness_in_settings) + " ›")
    } else {
        SliderRow(
            label = stringResource(R.string.cc_brightness),
            glyph = Glyph.Sun,
            level = level,
            // A Hisense level is notches of its own, not a percentage of anything: show the notch,
            // the number the TV's own slider shows (4, not 40).
            value = when {
                vm.brightnessBoost == true -> "10+"
                notches != null -> Math.round(level * notches).toString()
                else -> Math.round(level * 100).toString()
            },
            // Brightness.adjust moves 5% a step, and stops at 1%; XGIMI steps its own levels and a
            // Hisense set its own notches. Only the drag pitch follows this; a key is one step
            // either way.
            steps = when {
                notches != null -> notches
                xgimi -> SystemProbe.xgimiBrightnessMax
                else -> 20
            },
            onStep = vm::adjustBrightness,
            modifier = modifier,
            focusRequester = focusRequester,
            onClick = {},
        )
    }
}

/**
 * Brightness where the phone flavor can write Settings.System (the TV row's picture-service and
 * light-engine paths do not apply). The first step turns auto-brightness off, as the system
 * slider does; a missing WRITE_SETTINGS grant shows a dead row instead of a fake one.
 */
@Composable
internal fun PhoneBrightnessRow(vm: HomeViewModel, focusRequester: FocusRequester? = null) {
    val context = LocalContext.current
    // The grant can arrive after the row was first composed (Shizuku layer 1 runs off the
    // foreground); re-read it while the row is on screen instead of caching it for the panel.
    var canWrite by remember { mutableStateOf(PhoneScreenControls.canWrite(context)) }
    LaunchedEffect(Unit) {
        while (isActive) {
            canWrite = PhoneScreenControls.canWrite(context)
            delay(1_000)
        }
    }
    val level = vm.brightness
    when {
        !canWrite -> MenuRow(
            Glyph.Sun,
            stringResource(R.string.cc_brightness),
            focusRequester = focusRequester,
            trailing = stringResource(R.string.cc_unavailable),
            onClick = {},
        )
        level == null -> {
            LaunchedEffect(Unit) { vm.refreshBrightness() }
            MenuRow(
                Glyph.Sun,
                stringResource(R.string.cc_brightness),
                focusRequester = focusRequester,
                trailing = "…",
                onClick = { vm.refreshBrightness() },
            )
        }
        else -> SliderRow(
            glyph = Glyph.Sun,
            label = stringResource(R.string.cc_brightness),
            level = level,
            value = Math.round(level * 100).toString(),
            steps = 20,
            onStep = vm::adjustBrightness,
            focusRequester = focusRequester,
            onClick = {},
        )
    }
}

/** The system screenshot chord keeps working with the shade disabled; the panel says how. */
@Composable
internal fun ScreenshotHint() {
    val phone = ProductTraits.isPhone
    BasicText(
        stringResource(R.string.cc_screenshot_hint),
        style = Type.Caption.copy(color = Palette.TertiaryLabel),
        modifier = Modifier.padding(start = if (phone) 18.dp else 14.dp, end = if (phone) 18.dp else 14.dp, top = 8.dp),
    )
}

@Composable
private fun InputsPage(
    vm: HomeViewModel,
    takeFocus: Boolean,
    focusInputSettings: Boolean,
    onOpen: (android.content.Intent) -> Unit,
) {
    val first = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    val sourceEntriesAllowed = rememberSourceEntriesAllowed()
    // Closing the switch while this page is open sends the panel back to its main page.
    LaunchedEffect(sourceEntriesAllowed) {
        if (!sourceEntriesAllowed) vm.overlay = Overlay.ControlCenter(CcPage.Main)
    }
    if (!sourceEntriesAllowed) return
    // Pinning inputs and choosing the boot target are setup, not something a child should change.
    val childRestricted = rememberChildRestriction() != ChildRestriction.NONE
    val shown = vm.shownSources.filter { PolicyModeCoordinator.allowsSourceEntry(it.id) }
    LaunchedEffect(takeFocus, focusInputSettings) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        val target = if ((focusInputSettings || shown.isEmpty()) && vm.sources.isNotEmpty()) settings else first
        runCatching { target.requestFocus() }
    }
    // PHONE-SEAM: the 540dp TV canvas caps pages at 470dp; a phone caps at its own window.
    Column(
        Modifier
            .heightIn(max = if (ProductTraits.isPhone) phoneControlCenterContentMaxHeight() else 470.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        MenuRow(Glyph.ChevronLeft, stringResource(R.string.cc_inputs), onClick = { vm.overlay = Overlay.ControlCenter(CcPage.Main) })
        Spacer(Modifier.height(8.dp))
        if (shown.isEmpty()) {
            BasicText(stringResource(R.string.cc_no_inputs), style = Type.Callout, modifier = Modifier.padding(14.dp))
        }
        val connected = stringResource(R.string.input_connected)
        shown.forEachIndexed { i, source ->
            MenuRow(
                glyph = when (source.kind) {
                    SourceKind.Hdmi, SourceKind.DisplayPort -> Glyph.Hdmi
                    SourceKind.Tuner -> Glyph.Antenna
                    SourceKind.Av -> Glyph.Av
                    SourceKind.Usb -> Glyph.Usb
                    SourceKind.Other -> Glyph.Input
                },
                text = source.label,
                // What the owner named the input on its tile, else what HDMI-CEC reports.
                trailing = SourceLooks.of(source.id)?.let { it.name ?: it.device?.let { d -> stringResource(d.label) } }
                    ?: source.deviceName ?: if (source.connected) connected else null,
                focusRequester = if (i == 0) first else null,
                onClick = { onOpen(source.intent) },
            )
        }
        // Switching is this page's one job; what Aerial does with the inputs is a page further in.
        if (!childRestricted && vm.sources.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            MenuRow(
                Glyph.Gear, stringResource(R.string.cc_inputs_settings),
                onClick = { vm.overlay = Overlay.ControlCenter(CcPage.InputSettings) },
                focusRequester = settings,
            )
        }
    }
}

/**
 * What Aerial does with the inputs: which ones are tiles on Home (any number) and which one the
 * TV starts on (one, or none). Kept apart from the list that switches inputs.
 */
@Composable
private fun InputSettingsPage(vm: HomeViewModel, takeFocus: Boolean) {
    val first = remember { FocusRequester() }
    LaunchedEffect(takeFocus) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    fun name(source: app.orchard.tv.system.TvSource) = source.deviceName?.let { "${source.label} · $it" } ?: source.label
    // PHONE-SEAM: the 540dp TV canvas caps pages at 470dp; a phone caps at its own window.
    Column(
        Modifier
            .heightIn(max = if (ProductTraits.isPhone) phoneControlCenterContentMaxHeight() else 470.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        MenuRow(Glyph.ChevronLeft, stringResource(R.string.cc_inputs_settings), onClick = {
            vm.overlay = Overlay.ControlCenter(CcPage.Inputs, focusInputSettings = true)
        })

        val shown = vm.shownSources
        // Which inputs the list has: firmwares list ports the TV does not have (issue #279).
        Spacer(Modifier.height(10.dp))
        BasicText(stringResource(R.string.cc_inputs_list), style = Type.Callout, modifier = Modifier.padding(start = 14.dp, bottom = 6.dp))
        vm.sources.forEachIndexed { i, source ->
            val listed = source.id !in AerialSettings.hiddenSources
            ChoiceRow(
                text = name(source),
                selected = listed,
                focusRequester = if (i == 0) first else null,
                onClick = { vm.setSourceHidden(source, listed) },
            )
        }
        BasicText(
            stringResource(R.string.cc_inputs_list_hint),
            style = Type.Caption,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp),
        )

        Spacer(Modifier.height(18.dp))
        BasicText(stringResource(R.string.cc_inputs_pin), style = Type.Callout, modifier = Modifier.padding(start = 14.dp, bottom = 6.dp))
        shown.forEach { source ->
            val pinned = source.id in AerialSettings.pinnedSources
            ChoiceRow(
                text = name(source),
                selected = pinned,
                focusRequester = null,
                onClick = { vm.setSourcePinned(source, !pinned) },
            )
        }
        BasicText(
            stringResource(R.string.cc_inputs_pin_hint),
            style = Type.Caption,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp),
        )

        Spacer(Modifier.height(18.dp))
        BasicText(stringResource(R.string.cc_inputs_boot), style = Type.Callout, modifier = Modifier.padding(start = 14.dp, bottom = 6.dp))
        ChoiceRow(
            text = stringResource(R.string.cc_inputs_boot_none),
            selected = !AerialSettings.hasBootTarget,
            focusRequester = null,
            onClick = { vm.chooseBootTarget() },
        )
        // An app is chosen from its tile's menu; here it only shows, and "nothing" clears it.
        AerialSettings.bootApp?.let { pkg ->
            ChoiceRow(
                text = vm.entry(pkg)?.label ?: pkg,
                selected = true,
                focusRequester = null,
                onClick = {},
            )
        }
        shown.forEach { source ->
            ChoiceRow(
                text = name(source),
                selected = source.id == AerialSettings.bootSource,
                focusRequester = null,
                onClick = { vm.chooseBootTarget(sourceId = source.id) },
            )
        }
        BasicText(
            stringResource(R.string.cc_inputs_boot_hint),
            style = Type.Caption,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp),
        )

        // A device switching itself on over HDMI-CEC takes the TV (issue #1020); off unless chosen.
        Spacer(Modifier.height(18.dp))
        BasicText(stringResource(R.string.cc_inputs_cec), style = Type.Callout, modifier = Modifier.padding(start = 14.dp, bottom = 6.dp))
        ChoiceRow(stringResource(R.string.st_on), AerialSettings.cecSwitch, null) { AerialSettings.chooseCecSwitch(true) }
        ChoiceRow(stringResource(R.string.st_off), !AerialSettings.cecSwitch, null) { AerialSettings.chooseCecSwitch(false) }
        BasicText(
            stringResource(R.string.cc_inputs_cec_hint),
            style = Type.Caption,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp),
        )
    }
}

/** A row in a list of choices: the chosen one carries a check, as in tvOS settings. */
@Composable
private fun ChoiceRow(text: String, selected: Boolean, focusRequester: FocusRequester?, onClick: () -> Unit) {
    Pressable(onClick = onClick, focusRequester = focusRequester, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth()) { state ->
        val bg by animateColorAsState(if (state.focused) Palette.Focus else Color.Transparent, tween(140, easing = Motion.EaseOut), label = "choice-bg")
        val fg = if (state.focused) Palette.OnFocus else Palette.Label
        Row(
            Modifier.fillMaxWidth().smoothBackground({ bg }, 12.dp).height(44.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(text, style = Type.Body.copy(color = fg), modifier = Modifier.weight(1f))
            if (selected) GlyphIcon(Glyph.Check, fg, 16.dp)
        }
    }
}
