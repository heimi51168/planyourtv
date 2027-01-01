package app.orchard.tv.ui.control

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.BuildConfig
import app.orchard.tv.HomeViewModel
import app.orchard.tv.R
import app.orchard.tv.guard.BackgroundStartSelfTest
import app.orchard.tv.guard.GuardForegroundService
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.guard.GuardStatusEvaluator
import app.orchard.tv.guard.GuardStatusKind
import app.orchard.tv.owner.OwnerBridgeProbe
import app.orchard.tv.owner.OwnerBridgeStatus
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.owner.OwnerUninstallFlow
import app.orchard.tv.owner.PhoneUninstallProtection
import app.orchard.tv.owner.UninstallProtectionActivity
import app.orchard.tv.phone.compat.BackgroundPopupRequirement
import app.orchard.tv.phone.compat.BackgroundPopupState
import app.orchard.tv.phone.compat.RouteKey
import app.orchard.tv.phone.compat.SettingsRoute
import app.orchard.tv.phone.compat.StatusJumpPolicy
import app.orchard.tv.phone.guard.PhoneDebuggingGuard
import app.orchard.tv.phone.guard.PhonePermissionChecks
import app.orchard.tv.phone.nav.NavigationMode
import app.orchard.tv.phone.nav.PhoneNavigation
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.ui.phone.PhoneLightColors
import app.orchard.tv.ui.phone.PhonePageHeader
import app.orchard.tv.ui.phone.PhonePressable
import app.orchard.tv.ui.phoneBottomSafeInset
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "PhoneGuardStatus"

private enum class PhoneUninstallPrompt { CONFIRM, UNSUPPORTED, BOUND }

private enum class PhoneDebugPrompt { CONFIRM_CLOSE, FINISH_FIRST, CLOSED }

/**
 * PHONE-SEAM: the phone's status check is a full page, not the Control Center's 300dp panel.
 * Every row opens the system page where the parent changes that switch by hand, so the layout
 * needs the room and the breathing space of the parent center; the panel is behind it and is
 * returned to with the header arrow or system back.
 *
 * State is read from the system, never cached: opening the page checks once, returning from any
 * settings page checks again, and the header and footer buttons force a fresh read.
 */
@Composable
internal fun PhoneGuardStatusPage(vm: HomeViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var micGranted by remember { mutableStateOf(PhonePermissionChecks.micGranted(context)) }
    // Same single entry point as the read-aloud page: the first taps ask the system, and only a
    // "don't ask again" grant goes to app settings (the dialog no longer appears by then).
    var micDenied by remember { mutableStateOf(false) }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGranted = granted
        if (!granted) micDenied = true
    }
    var installAllowed by remember { mutableStateOf(PhonePermissionChecks.installAllowed(context)) }
    var usbDebuggingEnabled by remember {
        mutableStateOf(PhonePermissionChecks.usbDebuggingEnabled(context))
    }
    var usbDebuggingClosed by remember {
        mutableStateOf(PhoneDebuggingGuard.read(context).closed)
    }
    var refreshing by remember { mutableStateOf(false) }
    var permissionsExpanded by remember { mutableStateOf(false) }
    var grantedTapCount by remember { mutableStateOf(0) }
    var grantedLastTapAtNanos by remember { mutableStateOf(0L) }
    var bridgeState by remember { mutableStateOf<OwnerBridgeProbe.State?>(null) }
    var autoRefreshDone by remember { mutableStateOf(false) }
    // GuardHealth can be structurally equal after a manual settings change (for example only the
    // quick-settings tile list moved), so the page-local reads below also key on this tick.
    var refreshTick by remember { mutableIntStateOf(0) }
    val recheck = {
        refreshTick += 1
        micGranted = PhonePermissionChecks.micGranted(context)
        installAllowed = PhonePermissionChecks.installAllowed(context)
        usbDebuggingEnabled = PhonePermissionChecks.usbDebuggingEnabled(context)
        usbDebuggingClosed = PhoneDebuggingGuard.read(context).closed
        vm.refreshGuardHealth()
    }
    val reauthorizeAndRefresh: () -> Unit = refresh@{
        if (refreshing) return@refresh
        val state = bridgeState
        if (state != OwnerBridgeProbe.State.READY &&
            state != OwnerBridgeProbe.State.PERMISSION_PENDING
        ) {
            return@refresh
        }
        refreshing = true
        val bridgeStarted = OwnerBridgeProbe.reauthorizeCommonPermissions(context) {
            scope.launch {
                recheck()
                refreshing = false
            }
        }
        if (!bridgeStarted) {
            refreshing = false
            recheck()
        }
    }

    LaunchedEffect(Unit) { vm.refreshGuardHealth() }
    LaunchedEffect(Unit) {
        while (isActive) {
            val state = withContext(Dispatchers.IO) { OwnerBridgeProbe.shizukuStateOrNull() }
            bridgeState = state
            if (state == OwnerBridgeProbe.State.READY) {
                if (!autoRefreshDone && !refreshing) {
                    autoRefreshDone = true
                    reauthorizeAndRefresh()
                }
            } else {
                autoRefreshDone = false
            }
            delay(1_000L)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) recheck()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    var launchFailedManual by remember { mutableStateOf<List<String>?>(null) }
    val openWithSteps: (Intent, List<String>) -> Unit = { intent, steps ->
        vm.whenUnlocked {
            if (!openSettings(context, intent) && steps.isNotEmpty()) {
                launchFailedManual = steps
            }
        }
    }
    val health = vm.guardHealth
    val ownerLevel = remember(refreshTick) { OwnerStatus.level(context) }
    val ownerEnabled = PhoneUninstallProtection.isEnabled(ownerLevel)
    val ownerTone = if (ownerEnabled) PhoneLightColors.Success else PhoneLightColors.Danger
    val allowGrantedJump = BuildConfig.ALLOW_GRANTED_PERMISSION_JUMP
    // Re-read the vendor table and every permission route on resume: the parent may have changed
    // the switch on the page they were just sent to. Every manual jump comes from the vendor
    // catalog (generic defaults, brand/version overrides); no brand or AOSP intent is hardcoded
    // for the status rows here.
    val vendor = rememberPhoneVendorState(refreshTick)
    var uninstallPrompt by remember { mutableStateOf<PhoneUninstallPrompt?>(null) }
    var uninstallRestoreApps by remember {
        mutableStateOf<List<OwnerBridgeStatus.RemovedBlockingApp>>(emptyList())
    }
    var uninstallRestoreFailure by remember { mutableStateOf<String?>(null) }
    var uninstallBusy by remember { mutableStateOf(false) }
    var debugPrompt by remember { mutableStateOf<PhoneDebugPrompt?>(null) }
    var debugBusy by remember { mutableStateOf(false) }
    var autoDebugPromptShown by remember { mutableStateOf(false) }
    val vendorLoaded = vendor as? PhoneVendorState.Loaded
    val routes = vendorLoaded?.routes.orEmpty()
    val routeManuals = vendorLoaded?.routeManuals.orEmpty()
    fun routeIntent(key: RouteKey): Intent? =
        (routes[key] as? SettingsRoute.Available)?.intent
    fun routeManual(key: RouteKey): List<String> = routeManuals[key].orEmpty()
    fun routeUnavailable(key: RouteKey): Boolean =
        vendorLoaded != null && routes[key] !is SettingsRoute.Available
    fun canJump(key: RouteKey, granted: Boolean): Boolean =
        StatusJumpPolicy.canJump(routes[key], granted, allowGrantedJump)
    val navigationPage = remember { PhoneNavigation.settingsIntent(context) }
    val requiresDeveloperOptions = vendorLoaded?.requiresDeveloperOptions == true
    val developerOptionsEnabled = vendorLoaded?.developerOptionsEnabled
    val requiresPermissionMonitoring = vendorLoaded?.requiresPermissionMonitoring == true
    val otherRequiredReady = GuardStatusEvaluator.otherRequiredReady(
        phone = true,
        health = health,
        ownerLevel = ownerLevel,
        installAllowed = installAllowed,
        micGranted = micGranted,
    )
    val shouldAutoPromptDebugClose = GuardStatusEvaluator.shouldAutoPromptDebugClose(
        otherRequiredReady = otherRequiredReady,
        debuggingClosed = usbDebuggingClosed,
        checking = vm.guardHealthChecking,
        repairing = vm.guardHealthRepairing,
        busy = debugBusy || refreshing,
    )
    LaunchedEffect(shouldAutoPromptDebugClose) {
        if (shouldAutoPromptDebugClose && !autoDebugPromptShown) {
            autoDebugPromptShown = true
            if (debugPrompt == null) debugPrompt = PhoneDebugPrompt.CONFIRM_CLOSE
        }
    }

    val requestUninstall: () -> Unit = request@{
        if (uninstallBusy) return@request
        if (PolicyProduct.remoteBound()) {
            uninstallPrompt = PhoneUninstallPrompt.BOUND
            return@request
        }
        uninstallBusy = true
        scope.launch {
            val result = try {
                Result.success(
                    withContext(Dispatchers.IO) {
                        val level = OwnerStatus.level(context)
                        val unsupported = level == OwnerStatus.Level.DEVICE_OWNER &&
                            OwnerStatus.removalUnsupported(context)
                        val removed = OwnerBridgeStatus.readRemovedBlockingApps(context)
                        Triple(level, unsupported, removed)
                    },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Result.failure(error)
            }
            uninstallBusy = false
            result.onSuccess { (level, unsupported, removed) ->
                uninstallRestoreApps = removed
                when {
                    level == OwnerStatus.Level.DEVICE_OWNER && unsupported ->
                        uninstallPrompt = PhoneUninstallPrompt.UNSUPPORTED
                    // Residual profile-owner / device-admin roles still have to be cleared
                    // before the system uninstall page can succeed, even though they no
                    // longer count as uninstall protection in the UI.
                    level != OwnerStatus.Level.NONE || removed.isNotEmpty() ->
                        uninstallPrompt = PhoneUninstallPrompt.CONFIRM
                    else -> openSystemUninstall(context)
                }
            }.onFailure { error ->
                Log.e(TAG, "could not read the uninstall-protection level", error)
                Toast.makeText(context, R.string.super_control_read_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val confirmUninstall: () -> Unit = confirm@{
        if (uninstallBusy) return@confirm
        if (PolicyProduct.remoteBound()) {
            uninstallPrompt = PhoneUninstallPrompt.BOUND
            return@confirm
        }
        uninstallPrompt = null
        uninstallBusy = true
        scope.launch {
            val result = try {
                Result.success(
                    withContext(Dispatchers.IO) {
                        OwnerUninstallFlow.exitForUninstall(context)
                    },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Result.failure(error)
            }
            uninstallBusy = false
            result.onSuccess { restore ->
                val failure = OwnerUninstallFlow.restoreFailureMessage(context, restore)
                if (failure != null) {
                    uninstallRestoreFailure = failure
                } else {
                    val restored = OwnerUninstallFlow.restoredNames(restore)
                    if (restored.isNotEmpty()) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.uninstall_restore_done, restored),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    openSystemUninstall(context)
                }
            }.onFailure { error ->
                Log.e(TAG, "could not exit uninstall protection before uninstall", error)
                Toast.makeText(context, R.string.super_control_exit_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    val closeDebugging: () -> Unit = close@{
        if (debugBusy) return@close
        debugPrompt = null
        debugBusy = true
        scope.launch {
            val result = try {
                Result.success(
                    withContext(Dispatchers.IO) {
                        PhoneDebuggingGuard.close(context)
                    },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Result.failure(error)
            }
            debugBusy = false
            result.onSuccess {
                Toast.makeText(context, R.string.uninstall_debug_disabled, Toast.LENGTH_SHORT).show()
                recheck()
            }.onFailure { error ->
                Log.e(TAG, "could not turn off debugging", error)
                Toast.makeText(
                    context,
                    R.string.uninstall_debug_disable_failed,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneLightColors.Background)
            .padding(bottom = phoneBottomSafeInset()),
    ) {
        // The bar spans the window while the cards below keep their readable width: a tablet
        // leaves the same band of title bar as the parent center, not a band clipped to the
        // centered card column.
        PhonePageHeader(
            title = stringResource(R.string.cc_status_title),
            onBack = onBack,
            trailing = {
                val tablet = phoneIsTablet()
                PhonePressable(
                    onClick = requestUninstall,
                    enabled = !uninstallBusy,
                    role = Role.Button,
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(PhoneLightColors.Danger.copy(alpha = 0.08f)),
                ) {
                    BasicText(
                        stringResource(R.string.uninstall_self_action),
                        style = Type.Caption.copy(
                            fontSize = if (tablet) 14.sp else 13.sp,
                            color = if (!uninstallBusy) {
                                PhoneLightColors.Danger
                            } else {
                                PhoneLightColors.Danger.copy(alpha = 0.4f)
                            },
                        ),
                        modifier = Modifier.padding(
                            horizontal = if (tablet) 12.dp else 10.dp,
                            vertical = if (tablet) 8.dp else 7.dp,
                        ),
                    )
                }
            },
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            ) {
                PhoneSummaryCard(
                    vm = vm,
                    ownerLevel = ownerLevel,
                    installAllowed = installAllowed,
                    micGranted = micGranted,
                    usbDebuggingClosed = usbDebuggingClosed,
                    bridgeState = bridgeState,
                    refreshing = refreshing,
                    requiresDeveloperOptions = requiresDeveloperOptions,
                    developerOptionsEnabled = developerOptionsEnabled,
                    requiresPermissionMonitoring = requiresPermissionMonitoring,
                    usbDebuggingEnabled = usbDebuggingEnabled,
                    onRefresh = reauthorizeAndRefresh,
                )
                Spacer(Modifier.height(14.dp))
                PhoneStatusCard(stringResource(R.string.cc_status_group_home)) {
                    val homeGood = health?.homeReady
                    val homeValue = when {
                        health == null -> stringResource(R.string.cc_status_unknown)
                        health.homeDefault == true -> stringResource(R.string.cc_status_home_default)
                        health.guardRunning -> stringResource(R.string.cc_status_home_guarded)
                        else -> stringResource(R.string.cc_status_home_missing)
                    }
                    val homeGranted = health?.homeDefault == true
                    PhoneStatusRow(
                        glyph = Glyph.Home,
                        title = stringResource(R.string.cc_status_default_home),
                        value = homeValue,
                        tone = toneOf(homeGood),
                        onClick = routeIntent(RouteKey.HOME)
                            ?.takeIf { canJump(RouteKey.HOME, homeGranted) }
                            ?.let { intent ->
                                { openWithSteps(intent, routeManual(RouteKey.HOME)) }
                            },
                    )
                    if (routeUnavailable(RouteKey.HOME)) {
                        PhoneManualSteps(routeManual(RouteKey.HOME))
                    }

                    val guardValue = when {
                        health == null -> stringResource(R.string.cc_status_unknown)
                        health.guardRunning -> stringResource(R.string.cc_status_running)
                        !health.accessibilityOn || !health.guardListed ->
                            stringResource(R.string.cc_status_off)
                        else -> stringResource(R.string.cc_status_not_running)
                    }
                    val guardGranted = health?.guardRunning == true
                    PhoneStatusRow(
                        glyph = Glyph.Shield,
                        title = stringResource(R.string.cc_status_guard),
                        value = guardValue,
                        tone = toneOf(health?.guardRunning),
                        onClick = routeIntent(RouteKey.ACCESSIBILITY)
                            ?.takeIf { canJump(RouteKey.ACCESSIBILITY, guardGranted) }
                            ?.let { intent ->
                                { openWithSteps(intent, routeManual(RouteKey.ACCESSIBILITY)) }
                            },
                    )
                    if (routeUnavailable(RouteKey.ACCESSIBILITY)) {
                        PhoneManualSteps(routeManual(RouteKey.ACCESSIBILITY))
                    }

                    val navigation = health?.navigation
                    val navigationGranted = navigation?.threeButton == true
                    PhoneStatusRow(
                        glyph = Glyph.Switches,
                        title = stringResource(R.string.cc_status_navigation),
                        value = when (navigation?.mode) {
                            NavigationMode.THREE_BUTTON -> stringResource(R.string.cc_status_on)
                            NavigationMode.TWO_BUTTON ->
                                stringResource(R.string.cc_status_navigation_two_button)
                            NavigationMode.GESTURE ->
                                stringResource(R.string.cc_status_navigation_gesture)
                            NavigationMode.UNKNOWN, null ->
                                stringResource(R.string.cc_status_unknown)
                        },
                        tone = toneOf(navigation?.threeButton),
                        onClick = navigationPage
                            ?.takeIf { allowGrantedJump || !navigationGranted }
                            ?.let { intent ->
                                {
                                    openWithSteps(
                                        intent,
                                        vendorLoaded?.navigationSteps.orEmpty(),
                                    )
                                }
                            },
                        hint = stringResource(R.string.cc_status_navigation_hint)
                            .takeIf { health != null && navigation?.threeButton != true },
                    )
                    if (navigationPage == null && vendorLoaded?.navigationSteps.orEmpty().isNotEmpty()) {
                        PhoneManualSteps(vendorLoaded?.navigationSteps.orEmpty())
                    }

                    val revivalValue = when (health?.revival) {
                        true -> stringResource(R.string.cc_status_on)
                        false -> stringResource(R.string.cc_status_off)
                        null -> stringResource(R.string.cc_status_unknown)
                    }
                    val revivalGranted = health?.revival == true
                    PhoneStatusRow(
                        glyph = Glyph.Moon,
                        title = stringResource(R.string.cc_setup_revival),
                        value = revivalValue,
                        tone = toneOf(health?.revival),
                        onClick = routeIntent(RouteKey.NOTIFICATION_LISTENER)
                            ?.takeIf {
                                canJump(RouteKey.NOTIFICATION_LISTENER, revivalGranted)
                            }
                            ?.let { intent ->
                                {
                                    openWithSteps(
                                        intent,
                                        routeManual(RouteKey.NOTIFICATION_LISTENER),
                                    )
                                }
                            },
                        showDivider = true,
                    )
                    if (routeUnavailable(RouteKey.NOTIFICATION_LISTENER)) {
                        PhoneManualSteps(routeManual(RouteKey.NOTIFICATION_LISTENER))
                    }
                    // Uninstall protection sits permanently in 桌面与重启 (below 启动后自动回来)
                    // for every phone build; it is the entry to the protection page, while the
                    // uninstall/exit pill stays in the page header.
                    PhoneStatusRow(
                        glyph = Glyph.Shield,
                        title = stringResource(R.string.super_control_row_title),
                        value = stringResource(
                            if (ownerEnabled) R.string.cc_status_on else R.string.cc_status_off,
                        ),
                        tone = ownerTone,
                        onClick = {
                            vm.whenUnlocked {
                                openSettings(
                                    context,
                                    Intent(context, UninstallProtectionActivity::class.java),
                                )
                            }
                        },
                        showDivider = false,
                    )
                }
                Spacer(Modifier.height(14.dp))
                PhoneStatusCard(stringResource(R.string.cc_status_group_permissions)) {
                    val notifications = health?.notifications
                    val foreground = health?.foregroundService
                    val battery = health?.batteryExempt
                    val usageAccess = health?.usageAccess
                    val overlayGranted = health?.overlay
                    val permissionItems = listOf(
                        StatusPermissionItem(granted = notifications == true) { showDivider ->
                            PhoneStatusRow(
                                glyph = Glyph.Info,
                                title = stringResource(R.string.cc_status_notifications),
                                value = onOffValue(notifications),
                                tone = toneOf(notifications),
                                onClick = routeIntent(RouteKey.NOTIFICATIONS)
                                    ?.takeIf {
                                        canJump(RouteKey.NOTIFICATIONS, notifications == true)
                                    }
                                    ?.let { intent ->
                                        {
                                            openWithSteps(
                                                intent,
                                                routeManual(RouteKey.NOTIFICATIONS),
                                            )
                                        }
                                    },
                                hint = stringResource(R.string.cc_status_notifications_hint)
                                    .takeIf { notifications == false },
                                showDivider = showDivider,
                            )
                            if (routeUnavailable(RouteKey.NOTIFICATIONS)) {
                                PhoneManualSteps(routeManual(RouteKey.NOTIFICATIONS))
                            }
                        },
                        StatusPermissionItem(granted = foreground == true) { showDivider ->
                            PhoneStatusRow(
                                glyph = Glyph.Power,
                                title = stringResource(R.string.cc_status_foreground),
                                value = when (foreground) {
                                    true -> stringResource(R.string.cc_status_running)
                                    false -> stringResource(R.string.cc_status_not_running)
                                    null -> stringResource(R.string.cc_status_unknown)
                                },
                                tone = toneOf(foreground),
                                onClick = if (foreground == false) {
                                    {
                                        GuardForegroundService.ensureStarted(context)
                                        recheck()
                                    }
                                } else {
                                    null
                                },
                                hint = stringResource(R.string.cc_status_foreground_hint)
                                    .takeIf { foreground == false },
                                showDivider = showDivider,
                            )
                        },
                        StatusPermissionItem(granted = battery == true) { showDivider ->
                            PhoneStatusRow(
                                glyph = Glyph.Gear,
                                title = stringResource(R.string.cc_status_battery),
                                value = when (battery) {
                                    true -> stringResource(R.string.cc_status_battery_exempt)
                                    false -> stringResource(R.string.cc_status_battery_restricted)
                                    null -> stringResource(R.string.cc_status_unknown)
                                },
                                tone = toneOf(battery),
                                onClick = routeIntent(RouteKey.BATTERY)
                                    ?.takeIf { canJump(RouteKey.BATTERY, battery == true) }
                                    ?.let { intent ->
                                        { openWithSteps(intent, routeManual(RouteKey.BATTERY)) }
                                    },
                                hint = stringResource(R.string.cc_status_battery_hint)
                                    .takeIf { battery == false },
                                showDivider = showDivider,
                            )
                            if (routeUnavailable(RouteKey.BATTERY)) {
                                PhoneManualSteps(routeManual(RouteKey.BATTERY))
                            }
                        },
                        StatusPermissionItem(granted = usageAccess == true) { showDivider ->
                            PhoneStatusRow(
                                glyph = Glyph.Check,
                                title = stringResource(R.string.cc_status_usage),
                                value = onOffValue(usageAccess),
                                tone = toneOf(usageAccess),
                                onClick = routeIntent(RouteKey.USAGE_ACCESS)
                                    ?.takeIf {
                                        canJump(RouteKey.USAGE_ACCESS, usageAccess == true)
                                    }
                                    ?.let { intent ->
                                        {
                                            openWithSteps(
                                                intent,
                                                routeManual(RouteKey.USAGE_ACCESS),
                                            )
                                        }
                                    },
                                showDivider = showDivider,
                            )
                            if (routeUnavailable(RouteKey.USAGE_ACCESS)) {
                                PhoneManualSteps(routeManual(RouteKey.USAGE_ACCESS))
                            }
                        },
                        StatusPermissionItem(granted = overlayGranted == true) { showDivider ->
                            PhoneStatusRow(
                                glyph = Glyph.Sun,
                                title = stringResource(R.string.cc_status_overlay),
                                value = onOffValue(overlayGranted),
                                tone = toneOf(overlayGranted),
                                onClick = routeIntent(RouteKey.OVERLAY)
                                    ?.takeIf {
                                        canJump(RouteKey.OVERLAY, overlayGranted == true)
                                    }
                                    ?.let { intent ->
                                        { openWithSteps(intent, routeManual(RouteKey.OVERLAY)) }
                                    },
                                showDivider = showDivider,
                            )
                            if (routeUnavailable(RouteKey.OVERLAY)) {
                                PhoneManualSteps(routeManual(RouteKey.OVERLAY))
                            }
                        },
                        StatusPermissionItem(granted = installAllowed) { showDivider ->
                            PhoneStatusRow(
                                glyph = Glyph.Download,
                                title = stringResource(R.string.cc_status_install_apps),
                                value = onOffValue(installAllowed),
                                tone = toneOf(installAllowed),
                                onClick = routeIntent(RouteKey.INSTALL_APPS)
                                    ?.takeIf {
                                        canJump(RouteKey.INSTALL_APPS, installAllowed)
                                    }
                                    ?.let { intent ->
                                        {
                                            openWithSteps(
                                                intent,
                                                routeManual(RouteKey.INSTALL_APPS),
                                            )
                                        }
                                    },
                                hint = stringResource(R.string.cc_status_install_apps_hint)
                                    .takeIf { !installAllowed },
                                showDivider = showDivider,
                            )
                            if (routeUnavailable(RouteKey.INSTALL_APPS)) {
                                PhoneManualSteps(routeManual(RouteKey.INSTALL_APPS))
                            }
                        },
                        StatusPermissionItem(granted = micGranted) { showDivider ->
                            PhoneStatusRow(
                                glyph = Glyph.Mic,
                                title = stringResource(R.string.cc_status_microphone),
                                value = onOffValue(micGranted),
                                tone = toneOf(micGranted),
                                onClick = if (!micGranted) {
                                    {
                                        val activity = context.findActivity()
                                        val canAsk = activity != null &&
                                            ActivityCompat.shouldShowRequestPermissionRationale(
                                                activity,
                                                Manifest.permission.RECORD_AUDIO,
                                            )
                                        if (micDenied && !canAsk) {
                                            val details = routeIntent(RouteKey.APP_DETAILS)
                                                ?: appDetailsIntent(context)
                                            openWithSteps(
                                                details,
                                                routeManual(RouteKey.APP_DETAILS),
                                            )
                                        } else {
                                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                } else if (allowGrantedJump) {
                                    routeIntent(RouteKey.APP_DETAILS)?.let { intent ->
                                        {
                                            openWithSteps(
                                                intent,
                                                routeManual(RouteKey.APP_DETAILS),
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                                hint = stringResource(R.string.cc_status_microphone_hint)
                                    .takeIf { !micGranted },
                                showDivider = showDivider,
                            )
                            if (routeUnavailable(RouteKey.APP_DETAILS)) {
                                PhoneManualSteps(routeManual(RouteKey.APP_DETAILS))
                            }
                        },
                    )
                    val pendingItems = permissionItems.filterNot { it.granted }
                    val grantedItems = permissionItems.filter { it.granted }
                    if (health != null && pendingItems.isNotEmpty()) {
                        CardCaption(
                            stringResource(
                                R.string.cc_status_missing_permissions_hint,
                                pendingItems.size,
                            ),
                            tone = PhoneLightColors.Warning,
                            top = 2,
                        )
                    }
                    pendingItems.forEach { item -> item.content(true) }
                    val debugRowTone = when (usbDebuggingClosed) {
                        true -> PhoneLightColors.Success
                        false -> PhoneLightColors.Warning
                        null -> PhoneLightColors.Secondary
                    }
                    val debugRowOnClick: (() -> Unit)? = when {
                        debugBusy -> null
                        usbDebuggingClosed == true -> { { debugPrompt = PhoneDebugPrompt.CLOSED } }
                        usbDebuggingClosed == false -> {
                            {
                                debugPrompt = if (otherRequiredReady) {
                                    PhoneDebugPrompt.CONFIRM_CLOSE
                                } else {
                                    PhoneDebugPrompt.FINISH_FIRST
                                }
                            }
                        }
                        else -> null
                    }
                    PhoneStatusRow(
                        glyph = when (usbDebuggingClosed) {
                            true -> Glyph.Check
                            false -> Glyph.Usb
                            null -> Glyph.Info
                        },
                        title = stringResource(R.string.uninstall_debug_title),
                        value = when (usbDebuggingClosed) {
                            true -> stringResource(R.string.uninstall_debug_state_closed)
                            false -> stringResource(R.string.cc_status_debugging_on)
                            null -> stringResource(R.string.uninstall_debug_state_unknown)
                        },
                        tone = debugRowTone,
                        onClick = debugRowOnClick,
                        hint = stringResource(R.string.cc_status_debugging_last_hint)
                            .takeIf { usbDebuggingClosed == false },
                        hintTone = if (usbDebuggingClosed == false) {
                            PhoneLightColors.Warning
                        } else {
                            null
                        },
                        showDivider = grantedItems.isNotEmpty(),
                    )
                    if (grantedItems.isNotEmpty()) {
                        PhoneStatusRow(
                            glyph = Glyph.Check,
                            title = stringResource(
                                R.string.cc_status_granted_permissions,
                                grantedItems.size,
                            ),
                            value = stringResource(
                                if (permissionsExpanded) {
                                    R.string.cc_status_fold_collapse
                                } else {
                                    R.string.cc_status_fold_expand
                                },
                            ),
                            tone = PhoneLightColors.Secondary,
                            glyphTone = PhoneLightColors.Secondary,
                            onClick = {
                                if (permissionsExpanded) {
                                    permissionsExpanded = false
                                    grantedTapCount = 0
                                    grantedLastTapAtNanos = 0L
                                } else {
                                    val now = System.nanoTime()
                                    grantedTapCount = if (
                                        now - grantedLastTapAtNanos <= 2_000_000_000L
                                    ) {
                                        grantedTapCount + 1
                                    } else {
                                        1
                                    }
                                    grantedLastTapAtNanos = now
                                    if (grantedTapCount >= 2) {
                                        permissionsExpanded = true
                                        grantedTapCount = 0
                                        grantedLastTapAtNanos = 0L
                                    }
                                }
                            },
                            showDivider = permissionsExpanded,
                        )
                        if (permissionsExpanded) {
                            grantedItems.forEachIndexed { index, item ->
                                item.content(index < grantedItems.lastIndex)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                BasicText(
                    stringResource(R.string.cc_status_page_footer),
                    style = Type.Caption.copy(
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = PhoneLightColors.Secondary,
                    ),
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }

    uninstallPrompt?.let { prompt ->
        when (prompt) {
            PhoneUninstallPrompt.CONFIRM -> PhoneUninstallDialog(
                title = stringResource(R.string.uninstall_self_title),
                message = if (uninstallRestoreApps.isNotEmpty()) {
                    stringResource(
                        R.string.uninstall_self_restore_message,
                        uninstallRestoreApps.joinToString(", ") {
                            it.label.ifBlank { it.packageName }
                        },
                    )
                } else {
                    stringResource(R.string.uninstall_self_message)
                },
                confirm = stringResource(R.string.uninstall_self_continue),
                cancel = stringResource(R.string.uninstall_cancel),
                onConfirm = confirmUninstall,
                onDismiss = { uninstallPrompt = null },
            )
            PhoneUninstallPrompt.UNSUPPORTED -> PhoneUninstallDialog(
                title = stringResource(R.string.super_control_exit),
                message = stringResource(R.string.super_control_exit_unsupported),
                confirm = stringResource(R.string.uninstall_ok),
                onConfirm = { uninstallPrompt = null },
                onDismiss = { uninstallPrompt = null },
            )
            PhoneUninstallPrompt.BOUND -> PhoneUninstallDialog(
                title = stringResource(R.string.uninstall_self_bound_title),
                message = stringResource(R.string.uninstall_self_bound_message),
                confirm = stringResource(R.string.uninstall_ok),
                onConfirm = { uninstallPrompt = null },
                onDismiss = { uninstallPrompt = null },
            )
        }
    }
    uninstallRestoreFailure?.let { message ->
        PhoneUninstallDialog(
            title = stringResource(R.string.uninstall_restore_failed_title),
            message = message,
            confirm = stringResource(R.string.uninstall_ok),
            onConfirm = { uninstallRestoreFailure = null },
            onDismiss = { uninstallRestoreFailure = null },
        )
    }
    debugPrompt?.let { prompt ->
        when (prompt) {
            PhoneDebugPrompt.CONFIRM_CLOSE -> PhoneUninstallDialog(
                title = stringResource(R.string.uninstall_debug_confirm_title),
                message = stringResource(R.string.uninstall_debug_confirm_message),
                confirm = stringResource(R.string.uninstall_debug_confirm_action),
                cancel = stringResource(R.string.uninstall_cancel),
                onConfirm = closeDebugging,
                onDismiss = { debugPrompt = null },
            )
            PhoneDebugPrompt.FINISH_FIRST -> PhoneUninstallDialog(
                title = stringResource(R.string.cc_status_debugging_last_step_title),
                message = stringResource(R.string.cc_status_debugging_last_step_message),
                confirm = stringResource(R.string.uninstall_ok),
                onConfirm = { debugPrompt = null },
                onDismiss = { debugPrompt = null },
                destructive = false,
            )
            PhoneDebugPrompt.CLOSED -> PhoneUninstallDialog(
                title = stringResource(R.string.uninstall_debug_reenable_title),
                message = stringResource(R.string.uninstall_debug_reenable_message),
                confirm = stringResource(R.string.uninstall_debug_reenable_ok),
                onConfirm = { debugPrompt = null },
                onDismiss = { debugPrompt = null },
                destructive = false,
            )
        }
    }
    launchFailedManual?.let { steps ->
        PhoneUninstallDialog(
            title = stringResource(R.string.cc_status_page_manual_steps),
            message = steps.joinToString("\n"),
            confirm = stringResource(R.string.uninstall_ok),
            onConfirm = { launchFailedManual = null },
            onDismiss = { launchFailedManual = null },
        )
    }
}

@Composable
private fun PhoneUninstallDialog(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancel: String? = null,
    destructive: Boolean = true,
) {
    val confirmTone = if (destructive) PhoneLightColors.Danger else PhoneLightColors.Accent
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(PhoneLightColors.Card)
                .padding(20.dp),
        ) {
            BasicText(
                title,
                style = Type.Headline.copy(fontSize = 18.sp, color = PhoneLightColors.Ink),
            )
            Spacer(Modifier.height(8.dp))
            BasicText(
                message,
                style = Type.Body.copy(
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = PhoneLightColors.Secondary,
                ),
            )
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (cancel != null) {
                    PhonePressable(
                        onClick = onDismiss,
                        role = Role.Button,
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)),
                    ) {
                        BasicText(
                            cancel,
                            style = Type.Body.copy(fontSize = 14.sp, color = PhoneLightColors.Secondary),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                PhonePressable(
                    onClick = onConfirm,
                    role = Role.Button,
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(confirmTone.copy(alpha = 0.10f)),
                ) {
                    BasicText(
                        confirm,
                        style = Type.Body.copy(fontSize = 14.sp, color = confirmTone),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

private fun openSystemUninstall(context: Context) {
    val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (error: Throwable) {
        Log.e(TAG, "could not open the system uninstall page", error)
        Toast.makeText(
            context,
            R.string.uninstall_open_system_failed,
            Toast.LENGTH_LONG,
        ).show()
    }
}


private enum class SummaryTone { Ok, Warn, Neutral }

/** The headline: how far Home is from coming back after standby, plus the page's one-line rule. */
@Composable
private fun PhoneSummaryCard(
    vm: HomeViewModel,
    ownerLevel: OwnerStatus.Level,
    installAllowed: Boolean,
    micGranted: Boolean,
    usbDebuggingClosed: Boolean?,
    bridgeState: OwnerBridgeProbe.State?,
    refreshing: Boolean,
    requiresDeveloperOptions: Boolean,
    developerOptionsEnabled: Boolean?,
    requiresPermissionMonitoring: Boolean,
    usbDebuggingEnabled: Boolean,
    onRefresh: () -> Unit,
) {
    val health = vm.guardHealth
    val summary = GuardStatusEvaluator.evaluate(
        phone = true,
        health = health,
        ownerLevel = ownerLevel,
        installAllowed = installAllowed,
        micGranted = micGranted,
        debuggingClosed = usbDebuggingClosed,
        checking = vm.guardHealthChecking,
        repairing = vm.guardHealthRepairing,
    )
    val issues = summary.issueCount
    val allRequiredOn = summary.kind == GuardStatusKind.OK
    val bridgeStarted = bridgeState == OwnerBridgeProbe.State.READY ||
        bridgeState == OwnerBridgeProbe.State.PERMISSION_PENDING
    val developerPrereqBlocked = requiresDeveloperOptions &&
        (developerOptionsEnabled != true || !usbDebuggingEnabled)
    val permissionMonitorReminder = requiresPermissionMonitoring
    val usbDebuggingBlocked = !usbDebuggingEnabled
    val canRefresh = bridgeStarted && !refreshing
    val summaryTone = when (summary.kind) {
        GuardStatusKind.REPAIRING, GuardStatusKind.WARN -> SummaryTone.Warn
        GuardStatusKind.OK -> SummaryTone.Ok
        GuardStatusKind.CHECKING, GuardStatusKind.UNKNOWN -> SummaryTone.Neutral
    }
    val (glyph, title) = when {
        summary.kind == GuardStatusKind.REPAIRING ->
            Glyph.Power to stringResource(R.string.cc_status_repairing)
        health == null && refreshing ->
            Glyph.Info to stringResource(R.string.cc_status_refreshing_permissions)
        summary.kind == GuardStatusKind.CHECKING ->
            Glyph.Info to stringResource(R.string.cc_status_checking)
        summary.kind == GuardStatusKind.OK ->
            Glyph.Check to stringResource(R.string.cc_status_summary_ok)
        summary.kind == GuardStatusKind.WARN ->
            Glyph.Shield to stringResource(R.string.cc_status_summary_issue, issues)
        else ->
            Glyph.Info to stringResource(R.string.cc_status_summary_unknown)
    }
    val cardBackground = when (summaryTone) {
        SummaryTone.Ok -> PhoneLightColors.SuccessCard
        SummaryTone.Warn -> PhoneLightColors.WarningCard
        SummaryTone.Neutral -> PhoneLightColors.Card
    }
    val cardStroke = when (summaryTone) {
        SummaryTone.Ok -> PhoneLightColors.SuccessCardStroke
        SummaryTone.Warn -> PhoneLightColors.WarningCardStroke
        SummaryTone.Neutral -> PhoneLightColors.Divider
    }
    val titleTone = when (summaryTone) {
        SummaryTone.Ok -> PhoneLightColors.SuccessCardTitle
        SummaryTone.Warn -> PhoneLightColors.Warning
        SummaryTone.Neutral -> PhoneLightColors.Secondary
    }
    val bodyTone = when (summaryTone) {
        SummaryTone.Ok -> PhoneLightColors.SuccessCardBody
        SummaryTone.Warn -> PhoneLightColors.WarningCardBody
        SummaryTone.Neutral -> PhoneLightColors.Secondary
    }
    val iconCircle = when (summaryTone) {
        SummaryTone.Ok -> PhoneLightColors.Success
        SummaryTone.Warn -> PhoneLightColors.Warning
        SummaryTone.Neutral -> PhoneLightColors.Secondary.copy(alpha = 0.12f)
    }
    val iconTone = if (summaryTone == SummaryTone.Neutral) {
        PhoneLightColors.Secondary
    } else {
        Color.White
    }
    val hintRes = when {
        allRequiredOn -> R.string.cc_status_refresh_again_hint
        refreshing -> R.string.cc_status_refreshing_permissions_hint
        developerPrereqBlocked -> R.string.cc_status_adb_vivo_dev_options_hint
        permissionMonitorReminder -> R.string.cc_status_adb_oppo_permission_monitor_hint
        usbDebuggingBlocked -> R.string.cc_status_adb_usb_debugging_off_hint
        !bridgeStarted -> R.string.cc_status_adb_not_started_hint
        else -> R.string.cc_status_refresh_action_hint
    }
    val hintTone = when {
        allRequiredOn -> PhoneLightColors.Success
        refreshing -> PhoneLightColors.Accent
        developerPrereqBlocked || permissionMonitorReminder ||
            usbDebuggingBlocked || !bridgeStarted -> PhoneLightColors.Warning
        summaryTone == SummaryTone.Warn -> PhoneLightColors.Warning
        else -> PhoneLightColors.Accent
    }
    val refreshTone = when {
        refreshing -> PhoneLightColors.Accent
        !canRefresh -> PhoneLightColors.Secondary.copy(alpha = 0.35f)
        summaryTone == SummaryTone.Ok -> PhoneLightColors.Success
        summaryTone == SummaryTone.Warn -> PhoneLightColors.Warning
        else -> PhoneLightColors.Accent
    }
    val refreshBackground = when {
        refreshing -> PhoneLightColors.Accent.copy(alpha = 0.12f)
        canRefresh -> refreshTone.copy(alpha = 0.12f)
        else -> PhoneLightColors.Secondary.copy(alpha = 0.10f)
    }
    val refreshRotation = if (refreshing) {
        val transition = rememberInfiniteTransition(label = "status-refresh")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
            ),
            label = "status-refresh-angle",
        )
        angle
    } else {
        0f
    }
    val shape = RoundedCornerShape(18.dp)
    val cardContent: @Composable RowScope.() -> Unit = {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(iconCircle),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(glyph, iconTone, 22.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(
                title,
                style = Type.Headline.copy(fontSize = 17.sp, color = titleTone),
            )
            Spacer(Modifier.height(4.dp))
            BasicText(
                stringResource(R.string.cc_status_hint),
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = bodyTone,
                ),
            )
            Spacer(Modifier.height(4.dp))
            BasicText(
                stringResource(hintRes),
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = hintTone,
                ),
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(refreshBackground),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_up_refresh),
                contentDescription = stringResource(R.string.cc_status_refresh_permissions),
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = refreshRotation },
                colorFilter = ColorFilter.tint(refreshTone),
            )
        }
    }
    val cardModifier = Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(cardBackground)
        .border(1.dp, cardStroke, shape)
    if (canRefresh) {
        PhonePressable(
            onClick = onRefresh,
            role = Role.Button,
            modifier = cardModifier,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = cardContent,
            )
        }
    } else {
        Row(
            modifier = cardModifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = cardContent,
        )
    }
}

private class StatusPermissionItem(
    val granted: Boolean,
    val content: @Composable (Boolean) -> Unit,
)

@Composable
private fun PhoneStatusCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PhoneLightColors.Card),
    ) {
        BasicText(
            title,
            style = Type.Headline.copy(fontSize = 15.sp, color = PhoneLightColors.Ink),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
        )
        CardDivider(start = 16.dp)
        content()
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun PhoneStatusRow(
    glyph: Glyph,
    title: String,
    value: String,
    tone: Color,
    glyphTone: Color = tone,
    badge: String? = null,
    actionLabel: String? = null,
    highlight: Boolean = false,
    /** Emphasis colour for a highlighted row (bar, tint, badge, action, chevron, hint). */
    accent: Color = PhoneLightColors.Accent,
    onClick: (() -> Unit)? = null,
    hint: String? = null,
    hintTone: Color? = null,
    showDivider: Boolean = true,
) {
    val startPadding = if (highlight) 12.dp else 16.dp
    val contentStart = if (highlight) 54.dp else 58.dp
    val rowBase = Modifier
        .fillMaxWidth()
        .then(
            if (highlight) {
                Modifier
                    .background(accent.copy(alpha = 0.08f))
                    .drawBehind {
                        drawRect(
                            color = accent,
                            size = Size(4.dp.toPx(), size.height),
                        )
                    }
            } else {
                Modifier
            },
        )
    val rowContent: @Composable RowScope.() -> Unit = {
        PhoneRowGlyph(glyph, glyphTone)
        Spacer(Modifier.width(12.dp))
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                title,
                style = Type.Body.copy(fontSize = 16.sp, color = PhoneLightColors.Ink),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (badge != null) {
                Spacer(Modifier.width(6.dp))
                PhoneStatusPill(badge, accent)
            }
        }
        Spacer(Modifier.width(8.dp))
        PhoneStatusPill(value, tone)
        if (actionLabel != null) {
            Spacer(Modifier.width(6.dp))
            BasicText(
                actionLabel,
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    color = accent,
                ),
                maxLines = 1,
            )
        }
        if (onClick != null) {
            Spacer(Modifier.width(4.dp))
            Image(
                painter = painterResource(R.drawable.ic_up_chevron),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                colorFilter = ColorFilter.tint(
                    if (highlight || actionLabel != null) {
                        accent
                    } else {
                        PhoneLightColors.Secondary
                    },
                ),
            )
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if (onClick != null) {
            PhonePressable(
                onClick = onClick,
                role = Role.Button,
                modifier = rowBase,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = startPadding, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = rowContent,
                )
            }
        } else {
            Row(
                modifier = rowBase.padding(horizontal = startPadding, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = rowContent,
            )
        }
        if (hint != null) {
            BasicText(
                hint,
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = hintTone ?: if (highlight) {
                        accent
                    } else {
                        PhoneLightColors.Secondary
                    },
                ),
                modifier = Modifier.padding(start = contentStart, end = 16.dp, bottom = 10.dp),
            )
        }
        if (showDivider) CardDivider(start = contentStart)
    }
}

@Composable
private fun PhoneRowGlyph(glyph: Glyph, tone: Color) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(tone.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, tone, 17.dp)
    }
}

@Composable
private fun PhoneStatusPill(value: String, tone: Color) {
    BasicText(
        value,
        style = Type.Caption.copy(fontSize = 11.sp, color = tone),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(tone.copy(alpha = 0.12f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun CardDivider(start: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = start)
            .height(1.dp)
            .background(PhoneLightColors.Divider),
    )
}

/**
 * PHONE-SEAM: the two vendor switches that decide whether the guard survives a restart and can
 * come back from the background. Neither has a readable state on most ROMs, so the card offers the
 * measured settings page plus the vendor's own manual steps. A permission probe is used only
 * where its grant matches the real switch; Huawei's vendor permission does not, so it stays
 * unknown. Unknown is never painted green.
 *
 * Huawei is measured to hide the app from App launch management once Shizuku layer 1 and Device
 * Owner are active (2026-12-23, BTK-W00 / EMUI 14.2). When every keep-alive grant is actually
 * present, the autostart row reports that it is configured automatically and the manual steps
 * that would send the parent searching for PlanYourTV are not shown. Other vendors keep the
 * manual path until their profile opts in.
 */
@Composable
private fun PhoneKeepAliveCard(
    vendor: PhoneVendorState,
    health: GuardHealth?,
    ownerLevel: OwnerStatus.Level,
    onOpen: (Intent) -> Unit,
    refreshTick: Int,
) {
    val autostartAutoConfigured = rememberPhoneAutostartAutoConfigured(
        vendor = vendor,
        health = health,
        ownerLevel = ownerLevel,
        refreshKey = refreshTick,
    )
    PhoneStatusCard(stringResource(R.string.cc_status_group_keepalive)) {
        CardCaption(
            stringResource(
                if (autostartAutoConfigured) {
                    R.string.cc_status_keepalive_hint_auto
                } else {
                    R.string.cc_status_keepalive_hint
                },
            ),
            top = 4,
        )
        when (vendor) {
            PhoneVendorState.Loading -> Unit
            PhoneVendorState.Failed -> CardCaption(
                stringResource(R.string.cc_status_autostart_failed),
                PhoneLightColors.Warning,
                top = 4,
            )
            is PhoneVendorState.Loaded -> {
                // No vendor ROM reports its auto-start grant back to apps: the row never claims a
                // state, the parent checks the vendor page and compares it with the sample below.
                val autostart = vendor.autostart as? SettingsRoute.Available
                if (autostartAutoConfigured) {
                    PhoneStatusRow(
                        glyph = Glyph.Power,
                        title = stringResource(R.string.cc_status_autostart),
                        value = stringResource(R.string.cc_status_autoconfigured),
                        tone = PhoneLightColors.Success,
                        onClick = autostart?.let { route -> { onOpen(route.intent) } },
                        hint = stringResource(R.string.cc_status_autoconfig_hint),
                    )
                } else {
                    PhoneStatusRow(
                        glyph = Glyph.Power,
                        title = stringResource(R.string.cc_status_autostart),
                        value = stringResource(R.string.cc_status_needs_confirm),
                        tone = PhoneLightColors.Warning,
                        onClick = autostart?.let { route -> { onOpen(route.intent) } },
                    )
                    PhoneManualSteps(vendor.autostartSteps)
                    PhoneAutostartGuide(vendor.profile.vendor.id)
                }

                val popup = vendor.backgroundPopup as? SettingsRoute.Available
                val (popupValue, popupTone) = backgroundPopupValue(
                    state = vendor.backgroundPopupState,
                    required = vendor.profile.backgroundPopup.required,
                )
                PhoneStatusRow(
                    glyph = Glyph.Switches,
                    title = stringResource(R.string.cc_status_background_popup),
                    value = popupValue,
                    tone = popupTone,
                    onClick = popup?.let { route -> { onOpen(route.intent) } },
                    showDivider = false,
                )
                if (vendor.backgroundPopupState != BackgroundPopupState.GRANTED &&
                    vendor.profile.backgroundPopup.required != BackgroundPopupRequirement.NO
                ) {
                    CardCaption(
                        stringResource(R.string.cc_status_keepalive_steps),
                        PhoneLightColors.Ink,
                        top = 6,
                    )
                    PhoneManualSteps(vendor.backgroundPopupSteps)
                    PhonePopupGuide(vendor.profile.vendor.id)
                }
                if (health?.bringBackBlocked == true) {
                    CardCaption(
                        stringResource(R.string.cc_status_bringback_blocked),
                        PhoneLightColors.Warning,
                        top = 6,
                    )
                }
                PhoneSelfTestSection(refreshTick)
            }
        }
    }
}

/** One pill per state; only a readable grant is green, and an unknown requirement is not. */
@Composable
private fun backgroundPopupValue(
    state: BackgroundPopupState,
    required: BackgroundPopupRequirement,
): Pair<String, Color> = when (state) {
    BackgroundPopupState.GRANTED ->
        stringResource(R.string.cc_status_background_popup_on) to PhoneLightColors.Success
    BackgroundPopupState.DENIED ->
        stringResource(R.string.cc_status_background_popup_off) to PhoneLightColors.Warning
    BackgroundPopupState.NOT_REQUIRED ->
        stringResource(R.string.cc_status_background_popup_not_needed) to PhoneLightColors.Secondary
    BackgroundPopupState.UNKNOWN ->
        if (required == BackgroundPopupRequirement.YES) {
            stringResource(R.string.cc_status_needs_confirm) to PhoneLightColors.Warning
        } else {
            stringResource(R.string.cc_status_background_popup_unreadable) to
                PhoneLightColors.Secondary
        }
}

@Composable
private fun PhoneManualSteps(steps: List<String>) {
    steps.forEach { step ->
        BasicText(
            "• $step",
            style = Type.Caption.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = PhoneLightColors.Secondary,
            ),
            modifier = Modifier.padding(start = 58.dp, end = 16.dp, bottom = 4.dp),
        )
    }
}

/**
 * No vendor ROM reports its auto-start or background-popup grant back to apps (Honor/Huawei/OPPO/…),
 * so the rows stay on "需确认" and each vendor ships screenshots of the measured path; the parent
 * compares the phone against them. Autostart art is `autostart_<vendor>[_<step>]`, popup art is
 * `background_popup_<vendor>_<step>` (Xiaomi: 权限管理 → 其他权限 → 始终允许). Missing art is
 * logged, never guessed.
 */
private data class VendorGuideStep(val drawable: String, val caption: Int)

private fun autostartGuideSteps(vendorId: String): List<VendorGuideStep> = when (vendorId) {
    "huawei" -> listOf(
        VendorGuideStep("autostart_huawei", R.string.cc_status_autostart_guide_open),
        VendorGuideStep("autostart_honor", R.string.cc_status_autostart_guide_manual),
    )
    "oppo" -> listOf(
        VendorGuideStep("autostart_oppo", R.string.cc_status_autostart_guide_power),
        VendorGuideStep(
            "autostart_oppo_power",
            R.string.cc_status_autostart_guide_allow_background,
        ),
    )
    "vivo" -> listOf(
        VendorGuideStep("autostart_vivo", R.string.cc_status_autostart_guide_switch),
    )
    // HyperOS opens the app-info page (com.miui.securitycenter ApplicationsDetailsActivity)
    // whose 权限相关 card carries the 自启动 switch itself (measured on 23046RP50C / OS3.0).
    "xiaomi" -> listOf(
        VendorGuideStep(
            "autostart_xiaomi",
            R.string.cc_status_autostart_guide_autostart_switch,
        ),
    )
    else -> listOf(
        VendorGuideStep("autostart_$vendorId", R.string.cc_status_autostart_guide),
    )
}

/**
 * Measured on 23046RP50C / HyperOS 3.0.7 (device 10): the row's direct route lands on the
 * permission editor (miui.intent.action.APP_PERM_EDITOR); 其他权限 → 后台弹出界面 → 始终允许
 * finishes the grant. The final page (PermissionAppsModifyActivity) takes a Parcelable extra,
 * so three screenshots walk the path instead of one deep link.
 */
private fun popupGuideSteps(vendorId: String): List<VendorGuideStep> = when (vendorId) {
    "xiaomi" -> listOf(
        VendorGuideStep("background_popup_xiaomi_other", R.string.cc_status_popup_guide_other),
        VendorGuideStep("background_popup_xiaomi_item", R.string.cc_status_popup_guide_item),
        VendorGuideStep("background_popup_xiaomi_allow", R.string.cc_status_popup_guide_allow),
    )
    else -> emptyList()
}

@Composable
private fun PhoneAutostartGuide(vendorId: String) {
    PhoneGuideSteps(vendorId, "autostart", autostartGuideSteps(vendorId))
}

@Composable
private fun PhonePopupGuide(vendorId: String) {
    PhoneGuideSteps(vendorId, "popup", popupGuideSteps(vendorId))
}

@Composable
private fun PhoneGuideSteps(vendorId: String, kind: String, steps: List<VendorGuideStep>) {
    if (steps.isEmpty()) return
    val context = LocalContext.current
    val resolved = remember(vendorId, kind) {
        steps.mapNotNull { step ->
            val drawableId = context.resources
                .getIdentifier(step.drawable, "drawable", context.packageName)
            if (drawableId == 0) {
                Log.i(TAG, "no $kind guide ${step.drawable} for vendor=$vendorId")
                null
            } else {
                step to drawableId
            }
        }
    }
    if (resolved.isEmpty()) return
    var enlarged by remember { mutableStateOf<Pair<VendorGuideStep, Int>?>(null) }
    resolved.forEach { entry ->
        val (step, drawableId) = entry
        CardCaption(stringResource(step.caption), top = 6)
        PhonePressable(
            onClick = { enlarged = entry },
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .clip(RoundedCornerShape(10.dp)),
        ) {
            Image(
                painter = painterResource(drawableId),
                contentDescription = stringResource(step.caption),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    enlarged?.let { (step, drawableId) ->
        Dialog(
            onDismissRequest = { enlarged = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            PhonePressable(
                onClick = { enlarged = null },
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f)),
            ) {
                Image(
                    painter = painterResource(drawableId),
                    contentDescription = stringResource(step.caption),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                )
            }
        }
    }
}

/**
 * The self-test is the only proof this page can offer: it moves the shell to the background and
 * back, exactly the start the guard uses. The result is stored by [BackgroundStartSelfTest]; a
 * failure also posts a notification because the parent is looking at the other app by then.
 */
@Composable
private fun PhoneSelfTestSection(refreshTick: Int) {
    val context = LocalContext.current
    val result = remember(refreshTick) { BackgroundStartSelfTest.lastResult(context) }
    Spacer(Modifier.height(6.dp))
    PhonePressable(
        onClick = {
            val activity = context.findActivity() ?: return@PhonePressable
            BackgroundStartSelfTest.start(activity)
        },
        role = Role.Button,
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PhoneLightColors.Accent.copy(alpha = 0.12f)),
    ) {
        BasicText(
            stringResource(R.string.cc_status_selftest),
            style = Type.Body.copy(fontSize = 14.sp, color = PhoneLightColors.Accent),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
    CardCaption(stringResource(R.string.cc_status_selftest_note), top = 6)
    if (result != null) {
        val time = remember(result.at) {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(result.at))
        }
        CardCaption(
            stringResource(
                if (result.ok) {
                    R.string.cc_status_selftest_ok
                } else {
                    R.string.cc_status_selftest_failed
                },
                time,
            ),
            if (result.ok) PhoneLightColors.Success else PhoneLightColors.Warning,
            top = 4,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun CardCaption(text: String, tone: Color = PhoneLightColors.Secondary, top: Int = 0) {
    BasicText(
        text,
        style = Type.Caption.copy(fontSize = 12.sp, lineHeight = 16.sp, color = tone),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = top.dp, bottom = 8.dp),
    )
}

/** A row's pill and glyph: green only when the state is read and good, grey when unknown. */
private fun toneOf(good: Boolean?): Color = when (good) {
    true -> PhoneLightColors.Success
    false -> PhoneLightColors.Warning
    null -> PhoneLightColors.Secondary
}

@Composable
private fun onOffValue(value: Boolean?): String = when (value) {
    true -> stringResource(R.string.cc_status_on)
    false -> stringResource(R.string.cc_status_off)
    null -> stringResource(R.string.cc_status_unknown)
}

private fun openSettings(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: Exception) {
    Log.e(TAG, "could not open the system settings page", e)
    Toast.makeText(context, R.string.cc_status_page_open_failed, Toast.LENGTH_SHORT).show()
    false
}