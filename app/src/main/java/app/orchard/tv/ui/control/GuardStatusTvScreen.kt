package app.orchard.tv.ui.control

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.HomeViewModel
import app.orchard.tv.R
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.guard.GuardSetup
import app.orchard.tv.guard.GuardStatusEvaluator
import app.orchard.tv.guard.GuardStatusKind
import app.orchard.tv.guard.GuardStatusSummary
import app.orchard.tv.owner.OwnerBridgeProbe
import app.orchard.tv.owner.OwnerBridgeStatus
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.owner.OwnerUninstallFlow
import app.orchard.tv.owner.ProtectionLevel
import app.orchard.tv.owner.UninstallProtectionActivity
import app.orchard.tv.phone.guard.PhoneDebuggingGuard
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.ui.components.DangerPill
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.components.dialogDpadFocus
import app.orchard.tv.ui.components.dialogInitialFocus
import app.orchard.tv.ui.components.isSelect
import app.orchard.tv.ui.components.liquidGlass
import app.orchard.tv.ui.components.smoothBackground
import app.orchard.tv.ui.policy.ParentSheetCorner
import app.orchard.tv.ui.policy.ParentSheetHeight
import app.orchard.tv.ui.policy.ParentSheetPaddingH
import app.orchard.tv.ui.policy.ParentSheetPaddingV
import app.orchard.tv.ui.policy.ParentSheetWidth
import app.orchard.tv.ui.policy.PolicyParentBackdrop
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import app.orchard.tv.wallpaper.PhoneServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STATUS_TAG = "GuardStatusTv"

private enum class StatusUninstallPrompt { CONFIRM, UNSUPPORTED, BOUND }

private enum class StatusDebugPrompt { CONFIRM_CLOSE, FINISH_FIRST, CLOSED }

/**
 * The TV status check as its own full page, in the parent center's glass-sheet style.
 *
 * The phone page's layout on the 960x540 canvas: header with back, title, health chip, recheck
 * and the red 卸载 pill; a summary strip; two card columns (防卸载 first, then the desktop and
 * restart rows on the left and the permission rows / QR fix card / actions on the right).
 * Every row opens the system settings page it reports, and the page re-reads on resume.
 */
@Composable
internal fun GuardStatusTvScreen(vm: HomeViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val health = vm.guardHealth
    val checking = vm.guardHealthChecking
    var refreshTick by remember { mutableIntStateOf(0) }
    var debuggingClosed by remember {
        mutableStateOf(PhoneDebuggingGuard.read(context).closed)
    }
    val ownerLevel = remember(refreshTick) { OwnerStatus.level(context) }
    val protectionLevel = remember(refreshTick, debuggingClosed) {
        ProtectionLevel.resolve(ownerLevel, debuggingClosed)
    }
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    var prompt by remember { mutableStateOf<StatusUninstallPrompt?>(null) }
    var uninstallRestoreApps by remember {
        mutableStateOf<List<OwnerBridgeStatus.RemovedBlockingApp>>(emptyList())
    }
    var uninstallRestoreFailure by remember { mutableStateOf<String?>(null) }
    var uninstallBusy by remember { mutableStateOf(false) }
    var debugPrompt by remember { mutableStateOf<StatusDebugPrompt?>(null) }
    var debugBusy by remember { mutableStateOf(false) }
    var autoDebugPromptShown by remember { mutableStateOf(false) }
    val statusSummary = GuardStatusEvaluator.evaluate(
        phone = false,
        health = health,
        debuggingClosed = debuggingClosed,
        checking = checking,
        repairing = vm.guardHealthRepairing,
    )
    val otherRequiredReady = GuardStatusEvaluator.otherRequiredReady(
        phone = false,
        health = health,
    )
    val shouldAutoPromptDebugClose = GuardStatusEvaluator.shouldAutoPromptDebugClose(
        otherRequiredReady = otherRequiredReady,
        debuggingClosed = debuggingClosed,
        checking = checking,
        repairing = vm.guardHealthRepairing,
        busy = debugBusy,
    )

    val recheck = {
        refreshTick += 1
        debuggingClosed = PhoneDebuggingGuard.read(context).closed
        vm.refreshGuardHealth()
    }

    LaunchedEffect(Unit) { vm.refreshGuardHealth() }
    LaunchedEffect(shouldAutoPromptDebugClose) {
        if (shouldAutoPromptDebugClose && !autoDebugPromptShown) {
            autoDebugPromptShown = true
            if (debugPrompt == null) debugPrompt = StatusDebugPrompt.CONFIRM_CLOSE
        }
    }
    LaunchedEffect(Unit) {
        val url = withContext(Dispatchers.IO) { PhoneServer.start(context) }?.let { "${it}setup" }
        qr = url?.let { withContext(Dispatchers.Default) { PhoneServer.qr(it).asImageBitmap() } }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick += 1
                debuggingClosed = PhoneDebuggingGuard.read(context).closed
                vm.refreshGuardHealth()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val guard = remember { SystemProbe.guardSettingsIntent(context) }
    val home = remember { SystemProbe.homeSettingsIntent(context) }
    val revival = remember { SystemProbe.revivalSettingsIntent(context) }
    val usage = remember { GuardHealth.usageAccessSettingsIntent(context) }
    val overlayPage = remember { GuardHealth.overlaySettingsIntent(context) }
    val open: (Intent?) -> Unit = { intent ->
        if (intent != null) vm.whenUnlocked { openStatusSettings(context, intent) }
    }

    val requestUninstall: () -> Unit = request@{
        if (uninstallBusy) return@request
        if (PolicyProduct.remoteBound()) {
            prompt = StatusUninstallPrompt.BOUND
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
                        prompt = StatusUninstallPrompt.UNSUPPORTED
                    level == OwnerStatus.Level.DEVICE_OWNER ||
                        level == OwnerStatus.Level.PROFILE_OWNER ||
                        removed.isNotEmpty() ->
                        prompt = StatusUninstallPrompt.CONFIRM
                    else -> openSystemUninstall(context)
                }
            }.onFailure { error ->
                Log.e(STATUS_TAG, "could not read the uninstall-protection level", error)
                Toast.makeText(context, R.string.super_control_read_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val confirmUninstall: () -> Unit = confirm@{
        if (uninstallBusy) return@confirm
        if (PolicyProduct.remoteBound()) {
            prompt = StatusUninstallPrompt.BOUND
            return@confirm
        }
        prompt = null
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
                Log.e(STATUS_TAG, "could not exit uninstall protection before uninstall", error)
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
                        GuardSetup.setKeepAdb(context, false)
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
                debuggingClosed = PhoneDebuggingGuard.read(context).closed
                refreshTick += 1
                Toast.makeText(context, R.string.uninstall_debug_disabled, Toast.LENGTH_SHORT).show()
                vm.refreshGuardHealth()
            }.onFailure { error ->
                Log.e(STATUS_TAG, "could not turn off debugging", error)
                Toast.makeText(
                    context,
                    R.string.uninstall_debug_disable_failed,
                    Toast.LENGTH_LONG,
                ).show()
                debuggingClosed = PhoneDebuggingGuard.read(context).closed
            }
        }
    }

    val protectionFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { protectionFocus.requestFocus() }
    }

    BackHandler(enabled = prompt == null && debugPrompt == null, onBack = onBack)

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        PolicyParentBackdrop()
        Column(
            modifier = Modifier
                .width(ParentSheetWidth)
                .height(ParentSheetHeight)
                .liquidGlass(ParentSheetCorner)
                .padding(horizontal = ParentSheetPaddingH, vertical = ParentSheetPaddingV),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassCircleButton(
                    glyph = Glyph.ChevronLeft,
                    label = stringResource(R.string.uninstall_back),
                    onClick = onBack,
                )
                BasicText(
                    stringResource(R.string.cc_status_title),
                    style = Type.LargeTitle,
                    maxLines = 1,
                )
                HealthChip(statusSummary)
                Spacer(Modifier.weight(1f))
                GhostButton(
                    label = stringResource(R.string.cc_status_recheck),
                    enabled = !checking,
                    onClick = recheck,
                )
                DangerPill(
                    label = stringResource(R.string.uninstall_self_action),
                    enabled = !uninstallBusy,
                    onClick = requestUninstall,
                )
            }

            Spacer(Modifier.height(10.dp))
            SummaryStrip(statusSummary)
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    SectionLabel(stringResource(R.string.cc_status_group_extra))
                    ProtectionCard(
                        protectionLevel = protectionLevel,
                        onClick = {
                            vm.whenUnlocked {
                                context.startActivity(
                                    Intent(context, UninstallProtectionActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        focusRequester = protectionFocus,
                    )
                    Spacer(Modifier.height(4.dp))
                    SectionLabel(stringResource(R.string.cc_status_group_home))
                    StatusCard {
                        val homeGood = health?.let { it.homeReady }
                        val homeValue = when {
                            health == null -> stringResource(R.string.cc_status_unknown)
                            health.homeDefault == true -> stringResource(R.string.cc_status_home_default)
                            health.guardRunning -> stringResource(R.string.cc_status_home_guarded)
                            else -> stringResource(R.string.cc_status_home_missing)
                        }
                        StatusRow(
                            glyph = Glyph.Home,
                            title = stringResource(R.string.cc_status_default_home),
                            value = homeValue,
                            good = homeGood,
                            onClick = home?.takeIf { health?.homeDefault != true }?.let { intent ->
                                { open(intent) }
                            },
                        )
                        RowDivider()
                        val guardGood = health?.guardRunning
                        val guardValue = when {
                            health == null -> stringResource(R.string.cc_status_unknown)
                            health.guardRunning -> stringResource(R.string.cc_status_running)
                            !health.accessibilityOn || !health.guardListed ->
                                stringResource(R.string.cc_status_off)
                            else -> stringResource(R.string.cc_status_not_running)
                        }
                        StatusRow(
                            glyph = Glyph.Shield,
                            title = stringResource(R.string.cc_status_guard),
                            value = guardValue,
                            good = guardGood,
                            onClick = guard?.let { intent -> { open(intent) } },
                        )
                        RowDivider()
                        StatusRow(
                            glyph = Glyph.Power,
                            title = stringResource(R.string.cc_status_self_heal),
                            value = when {
                                health == null -> stringResource(R.string.cc_status_unknown)
                                health.selfHeal -> stringResource(R.string.cc_status_on)
                                else -> stringResource(R.string.cc_status_off)
                            },
                            good = health?.selfHeal,
                        )
                        RowDivider()
                        StatusRow(
                            glyph = Glyph.Moon,
                            title = stringResource(R.string.cc_setup_revival),
                            value = when (health?.revival) {
                                true -> stringResource(R.string.cc_status_on)
                                false -> stringResource(R.string.cc_status_off)
                                null -> stringResource(R.string.cc_status_unknown)
                            },
                            good = health?.revival,
                            onClick = revival?.let { intent -> { open(intent) } },
                        )
                    }
                }

                Column(Modifier.weight(1f).fillMaxHeight()) {
                    SectionLabel(stringResource(R.string.cc_status_group_permissions))
                    StatusCard {
                        StatusRow(
                            glyph = Glyph.Check,
                            title = stringResource(R.string.cc_status_usage),
                            value = when (health?.usageAccess) {
                                true -> stringResource(R.string.cc_status_on)
                                false -> stringResource(R.string.cc_status_off)
                                null -> stringResource(R.string.cc_status_unknown)
                            },
                            good = health?.usageAccess,
                            onClick = usage?.let { intent -> { open(intent) } },
                        )
                        RowDivider()
                        StatusRow(
                            glyph = Glyph.Sun,
                            title = stringResource(R.string.cc_status_overlay),
                            value = when (health?.overlay) {
                                true -> stringResource(R.string.cc_status_on)
                                false -> stringResource(R.string.cc_status_off)
                                null -> stringResource(R.string.cc_status_unknown)
                            },
                            good = health?.overlay,
                            onClick = overlayPage?.takeIf { health?.overlay != true }?.let { intent ->
                                { open(intent) }
                            },
                        )
                        RowDivider()
                        StatusRow(
                            glyph = when (debuggingClosed) {
                                true -> Glyph.Check
                                false -> Glyph.Usb
                                null -> Glyph.Info
                            },
                            title = stringResource(R.string.uninstall_debug_title),
                            value = when (debuggingClosed) {
                                true -> stringResource(R.string.uninstall_debug_state_closed)
                                false -> stringResource(R.string.cc_status_debugging_on)
                                null -> stringResource(R.string.uninstall_debug_state_unknown)
                            },
                            good = debuggingClosed,
                            onClick = when {
                                debugBusy -> null
                                debuggingClosed == true -> {
                                    { debugPrompt = StatusDebugPrompt.CLOSED }
                                }
                                debuggingClosed == false -> {
                                    {
                                        debugPrompt = if (otherRequiredReady) {
                                            StatusDebugPrompt.CONFIRM_CLOSE
                                        } else {
                                            StatusDebugPrompt.FINISH_FIRST
                                        }
                                    }
                                }
                                else -> null
                            },
                        )
                    }
                    if (debuggingClosed == false) {
                        BasicText(
                            stringResource(R.string.cc_status_debugging_last_hint),
                            style = Type.Caption.copy(color = Palette.Orange, lineHeight = 14.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                    if (health == null || !health.healthy) {
                        Spacer(Modifier.height(8.dp))
                        QrFixCard(qr)
                    }
                    Spacer(Modifier.weight(1f))
                    BasicText(
                        stringResource(R.string.cc_status_page_footer),
                        style = Type.Caption.copy(lineHeight = 14.sp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (health?.guardRunning == false && health.selfHeal) {
                            GhostButton(
                                label = stringResource(
                                    if (vm.guardHealthRepairing) {
                                        R.string.cc_status_repairing
                                    } else {
                                        R.string.cc_status_repair
                                    },
                                ),
                                enabled = !vm.guardHealthRepairing,
                                onClick = vm::repairGuard,
                            )
                        }
                        RecheckButton(checking = checking, onClick = recheck)
                    }
                }
            }
        }
    }

    prompt?.let { current ->
        when (current) {
            StatusUninstallPrompt.CONFIRM -> StatusUninstallDialog(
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
                onDismiss = { prompt = null },
            )
            StatusUninstallPrompt.UNSUPPORTED -> StatusUninstallDialog(
                title = stringResource(R.string.super_control_exit),
                message = stringResource(R.string.super_control_exit_unsupported),
                confirm = stringResource(R.string.uninstall_ok),
                cancel = null,
                onConfirm = { prompt = null },
                onDismiss = { prompt = null },
            )
            StatusUninstallPrompt.BOUND -> StatusUninstallDialog(
                title = stringResource(R.string.uninstall_self_bound_title),
                message = stringResource(R.string.uninstall_self_bound_message),
                confirm = stringResource(R.string.uninstall_ok),
                cancel = null,
                onConfirm = { prompt = null },
                onDismiss = { prompt = null },
            )
        }
    }
    uninstallRestoreFailure?.let { message ->
        StatusUninstallDialog(
            title = stringResource(R.string.uninstall_restore_failed_title),
            message = message,
            confirm = stringResource(R.string.uninstall_ok),
            cancel = null,
            onConfirm = { uninstallRestoreFailure = null },
            onDismiss = { uninstallRestoreFailure = null },
        )
    }
    debugPrompt?.let { current ->
        when (current) {
            StatusDebugPrompt.CONFIRM_CLOSE -> StatusUninstallDialog(
                title = stringResource(R.string.uninstall_debug_confirm_title),
                message = stringResource(R.string.uninstall_debug_confirm_message_tv),
                confirm = stringResource(R.string.uninstall_debug_confirm_action),
                cancel = stringResource(R.string.uninstall_cancel),
                onConfirm = closeDebugging,
                onDismiss = { debugPrompt = null },
                initialFocusOnConfirm = true,
            )
            StatusDebugPrompt.FINISH_FIRST -> StatusUninstallDialog(
                title = stringResource(R.string.cc_status_debugging_last_step_title),
                message = stringResource(R.string.cc_status_debugging_last_step_message),
                confirm = stringResource(R.string.uninstall_ok),
                cancel = null,
                onConfirm = { debugPrompt = null },
                onDismiss = { debugPrompt = null },
            )
            StatusDebugPrompt.CLOSED -> StatusUninstallDialog(
                title = stringResource(R.string.uninstall_debug_reenable_title),
                message = stringResource(R.string.uninstall_debug_reenable_message_tv),
                confirm = stringResource(R.string.uninstall_debug_reenable_ok),
                cancel = null,
                onConfirm = { debugPrompt = null },
                onDismiss = { debugPrompt = null },
            )
        }
    }
}

@Composable
private fun GlassCircleButton(glyph: Glyph, label: String, onClick: () -> Unit) {
    Pressable(
        onClick = onClick,
        focusedScale = 1.04f,
        label = label,
    ) { press ->
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else Palette.Fill,
            tween(120),
            label = "status-circle",
        )
        val foreground = if (press.focused) Palette.OnFocus else Palette.Label
        Box(
            Modifier.size(36.dp).smoothBackground(background, 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(glyph, foreground, 18.dp)
        }
    }
}

@Composable
private fun GhostButton(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Pressable(
        onClick = onClick,
        enabled = enabled,
        focusedScale = 1.04f,
        label = label,
    ) { press ->
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else Palette.Fill,
            tween(120),
            label = "status-ghost",
        )
        val foreground = when {
            press.focused -> Palette.OnFocus
            enabled -> Palette.Label
            else -> Palette.TertiaryLabel
        }
        Box(
            Modifier
                .height(34.dp)
                .smoothBackground(background, 10.dp)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(label, style = Type.Callout.copy(color = foreground), maxLines = 1)
        }
    }
}

@Composable
private fun RecheckButton(checking: Boolean, onClick: () -> Unit) {
    Pressable(
        onClick = onClick,
        enabled = !checking,
        focusedScale = 1.03f,
    ) { press ->
        val background by animateColorAsState(
            when {
                checking -> Palette.Blue.copy(alpha = 0.45f)
                press.focused -> Color(0xFF3D9BFF)
                else -> Palette.Blue
            },
            tween(120),
            label = "status-recheck",
        )
        Row(
            Modifier
                .height(38.dp)
                .smoothBackground(background, 10.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlyphIcon(Glyph.Check, Color.White, 16.dp)
            BasicText(
                stringResource(if (checking) R.string.cc_status_checking else R.string.cc_status_recheck),
                style = Type.Callout.copy(color = Color.White),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun HealthChip(summary: GuardStatusSummary) {
    val (tone, text) = when (summary.kind) {
        GuardStatusKind.REPAIRING ->
            Palette.Orange to stringResource(R.string.cc_status_repairing)
        GuardStatusKind.CHECKING ->
            Palette.SecondaryLabel to stringResource(R.string.cc_status_checking)
        GuardStatusKind.UNKNOWN ->
            Palette.SecondaryLabel to stringResource(R.string.cc_status_summary_unknown)
        GuardStatusKind.OK ->
            Palette.Green to stringResource(R.string.cc_status_summary_ok)
        GuardStatusKind.WARN ->
            Palette.Orange to stringResource(R.string.cc_status_summary_issue, summary.issueCount)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(Palette.Fill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(tone))
        BasicText(text, style = Type.Caption.copy(color = tone), maxLines = 1)
    }
}

@Composable
private fun SummaryStrip(summary: GuardStatusSummary) {
    val (tone, glyph, title) = when (summary.kind) {
        GuardStatusKind.REPAIRING ->
            Triple(Palette.Orange, Glyph.Power, stringResource(R.string.cc_status_repairing))
        GuardStatusKind.CHECKING ->
            Triple(Palette.SecondaryLabel, Glyph.Info, stringResource(R.string.cc_status_checking))
        GuardStatusKind.UNKNOWN -> Triple(
            Palette.SecondaryLabel,
            Glyph.Info,
            stringResource(R.string.cc_status_summary_unknown),
        )
        GuardStatusKind.OK ->
            Triple(Palette.Green, Glyph.Check, stringResource(R.string.cc_status_summary_ok))
        GuardStatusKind.WARN -> Triple(
            Palette.Orange,
            Glyph.Shield,
            stringResource(R.string.cc_status_summary_issue, summary.issueCount),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .smoothBackground(Palette.Fill, 16.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(tone.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(glyph, tone, 17.dp)
        }
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Type.Headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(
                stringResource(R.string.cc_status_hint),
                style = Type.Caption.copy(lineHeight = 15.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    BasicText(
        text,
        style = Type.Caption.copy(color = Palette.TertiaryLabel),
        modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 4.dp),
    )
}

@Composable
private fun StatusCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .smoothBackground(Palette.Fill, 16.dp)
            .padding(4.dp),
        content = content,
    )
}

@Composable
private fun ProtectionCard(
    protectionLevel: ProtectionLevel,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
) {
    val owned = protectionLevel == ProtectionLevel.FULL ||
        protectionLevel == ProtectionLevel.ENHANCED
    val recommended = !owned
    val tone = when (protectionLevel) {
        ProtectionLevel.FULL -> Palette.Green
        ProtectionLevel.ENHANCED -> Palette.Blue
        ProtectionLevel.BASIC -> Palette.Orange
        ProtectionLevel.NONE -> Palette.Red
        ProtectionLevel.UNKNOWN -> Palette.SecondaryLabel
    }
    val value = stringResource(protectionLevel.labelRes)
    Pressable(
        onClick = onClick,
        focusRequester = focusRequester,
        focusedScale = 1.02f,
        modifier = Modifier.fillMaxWidth(),
    ) { press ->
        val restBackground = when (protectionLevel) {
            ProtectionLevel.FULL, ProtectionLevel.ENHANCED -> Palette.Fill
            ProtectionLevel.BASIC -> Palette.Orange.copy(alpha = 0.14f)
            ProtectionLevel.NONE -> Palette.Red.copy(alpha = 0.14f)
            ProtectionLevel.UNKNOWN -> Palette.Fill
        }
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else restBackground,
            tween(120),
            label = "status-protection",
        )
        val foreground = if (press.focused) Palette.OnFocus else Palette.Label
        val subColor = if (press.focused) Palette.OnFocus.copy(alpha = 0.62f) else Palette.SecondaryLabel
        val valueColor = if (press.focused) Palette.OnFocus.copy(alpha = 0.72f) else tone
        Column(
            Modifier
                .fillMaxWidth()
                .smoothBackground(background, 16.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlyphIcon(
                    Glyph.Shield,
                    if (press.focused) Palette.OnFocus else tone,
                    18.dp,
                )
                BasicText(
                    stringResource(R.string.super_control_row_title),
                    style = Type.Body.copy(color = foreground),
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (recommended) {
                    BasicText(
                        stringResource(R.string.super_control_optional),
                        style = Type.Caption.copy(
                            color = if (press.focused) Palette.OnFocus else Palette.Orange,
                        ),
                        maxLines = 1,
                    )
                }
                BasicText(value, style = Type.Callout.copy(color = valueColor), maxLines = 1)
                GlyphIcon(
                    Glyph.ChevronRight,
                    if (press.focused) Palette.OnFocus.copy(alpha = 0.7f) else Palette.SecondaryLabel,
                    16.dp,
                )
            }
            BasicText(
                stringResource(R.string.super_control_summary),
                style = Type.Caption.copy(color = subColor),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 28.dp, top = 2.dp),
            )
        }
    }
}

@Composable
private fun StatusRow(
    glyph: Glyph,
    title: String,
    value: String,
    good: Boolean?,
    onClick: (() -> Unit)? = null,
) {
    val tone = when (good) {
        true -> Palette.Green
        false -> Palette.Orange
        null -> Palette.TertiaryLabel
    }
    // Every row takes focus so D-pad navigation never skips a status line; only rows that open
    // settings react to OK, the rest swallow the key without the select sound.
    val actionable = onClick != null
    Pressable(
        onClick = onClick ?: {},
        focusedScale = 1.02f,
        onKey = if (actionable) null else { e -> e.isSelect() },
        modifier = Modifier.fillMaxWidth(),
    ) { press ->
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else Color.Transparent,
            tween(120),
            label = "status-row",
        )
        val foreground = if (press.focused) Palette.OnFocus else Palette.Label
        val valueColor = if (press.focused) Palette.OnFocus.copy(alpha = 0.72f) else tone
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .smoothBackground(background, 12.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlyphIcon(glyph, foreground, 18.dp)
            BasicText(
                title,
                style = Type.Body.copy(color = foreground),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            BasicText(value, style = Type.Callout.copy(color = valueColor), maxLines = 1)
            if (actionable) {
                GlyphIcon(
                    Glyph.ChevronRight,
                    if (press.focused) Palette.OnFocus.copy(alpha = 0.6f) else Palette.SecondaryLabel,
                    16.dp,
                )
            }
        }
    }
}

@Composable
private fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp)
            .height(1.dp)
            .background(Palette.Hairline),
    )
}

@Composable
private fun QrFixCard(qr: ImageBitmap?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .smoothBackground(Palette.Fill, 16.dp)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(72.dp)
                .smoothBackground(Color.White, 10.dp)
                .padding(7.dp),
        ) {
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
        Column(Modifier.weight(1f)) {
            BasicText(
                stringResource(R.string.cc_status_fix_title),
                style = Type.Callout.copy(color = Palette.Label),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                stringResource(R.string.cc_status_fix_hint),
                style = Type.Caption.copy(lineHeight = 14.sp),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (qr == null) {
                BasicText(
                    stringResource(R.string.cc_status_fix_offline),
                    style = Type.Caption.copy(color = Palette.Orange),
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusUninstallDialog(
    title: String,
    message: String,
    confirm: String,
    cancel: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    initialFocusOnConfirm: Boolean = false,
) {
    val firstFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }
    val initialFocus = if (cancel != null && initialFocusOnConfirm) confirmFocus else firstFocus
    val rightFocus = if (cancel != null) confirmFocus else firstFocus
    var selected by remember(title, cancel, initialFocusOnConfirm) {
        mutableStateOf(if (cancel == null || initialFocusOnConfirm) 1 else 0)
    }
    var userMovedFocus by remember { mutableStateOf(false) }
    val dpadFocus: (KeyEvent) -> Boolean = remember(cancel != null) {
        val move = dialogDpadFocus(firstFocus, rightFocus)
        val handler: (KeyEvent) -> Boolean = { event ->
            userMovedFocus = true
            move(event)
        }
        handler
    }
    Dialog(onDismissRequest = onDismiss) {
        dialogInitialFocus(
            requester = initialFocus,
            dialogKey = title,
            shouldStop = { userMovedFocus },
        )
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .liquidGlass(24.dp)
                .padding(horizontal = 30.dp, vertical = 24.dp),
        ) {
            BasicText(title, style = Type.Title)
            Spacer(Modifier.height(10.dp))
            BasicText(message, style = Type.Body.copy(color = Palette.SecondaryLabel))
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (cancel != null) {
                    StatusDialogButton(
                        label = cancel,
                        onClick = onDismiss,
                        focusRequester = firstFocus,
                        destructive = false,
                        onKey = dpadFocus,
                        highlighted = selected == 0,
                        onFocused = { if (it) selected = 0 },
                    )
                    StatusDialogButton(
                        label = confirm,
                        onClick = onConfirm,
                        focusRequester = confirmFocus,
                        destructive = true,
                        onKey = dpadFocus,
                        highlighted = selected == 1,
                        onFocused = { if (it) selected = 1 },
                    )
                } else {
                    StatusDialogButton(
                        label = confirm,
                        onClick = onConfirm,
                        focusRequester = firstFocus,
                        destructive = false,
                        onKey = dpadFocus,
                        highlighted = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusDialogButton(
    label: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    destructive: Boolean,
    onKey: ((KeyEvent) -> Boolean)? = null,
    highlighted: Boolean = false,
    onFocused: ((Boolean) -> Unit)? = null,
) {
    Pressable(
        onClick = onClick,
        focusRequester = focusRequester,
        focusedScale = 1.04f,
        onKey = onKey,
        onFocused = onFocused,
        label = label,
    ) { press ->
        val lit = highlighted || press.focused
        val background by animateColorAsState(
            if (lit) Palette.Focus else Palette.Fill,
            tween(120),
            label = "status-dialog-button",
        )
        val foreground = when {
            lit -> if (destructive) Color(0xFFD70015) else Palette.OnFocus
            destructive -> Palette.Red
            else -> Palette.Label
        }
        Box(
            Modifier
                .height(42.dp)
                .widthIn(min = 148.dp)
                .smoothBackground(background, 10.dp)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(label, style = Type.Headline.copy(color = foreground), maxLines = 1)
        }
    }
}

private fun openStatusSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Log.e(STATUS_TAG, "could not open the system settings page", e)
        Toast.makeText(context, R.string.cc_status_page_open_failed, Toast.LENGTH_SHORT).show()
    }
}

private fun openSystemUninstall(context: Context) {
    val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (error: Throwable) {
        Log.e(STATUS_TAG, "could not open the system uninstall page", error)
        Toast.makeText(
            context,
            R.string.uninstall_open_system_failed,
            Toast.LENGTH_LONG,
        ).show()
    }
}