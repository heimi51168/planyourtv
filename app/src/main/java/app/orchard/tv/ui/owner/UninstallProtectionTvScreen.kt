package app.orchard.tv.ui.owner

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.orchard.tv.R
import app.orchard.tv.owner.OwnerBridgeStatus
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.owner.ProtectionLevel
import app.orchard.tv.owner.UninstallProtectionUiState
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.ui.home.MenuRow
import app.orchard.tv.ui.components.DangerPill
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.components.dialogDpadFocus
import app.orchard.tv.ui.components.dialogInitialFocus
import app.orchard.tv.ui.components.liquidGlass
import app.orchard.tv.ui.components.smoothBackground
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type

/**
 * The TV face of the uninstall-protection page. It follows the quiz screen's dark, full-canvas
 * layout: a status line, one card with the three account types, and a small "More" card once
 * super control is already on. The page never writes an optimistic switch state: it re-reads
 * [OwnerStatus] after every action.
 */
@Composable
fun UninstallProtectionTvScreen(
    state: UninstallProtectionUiState,
    onBack: () -> Unit,
    onKeepAliveChange: (Boolean) -> Unit,
    onStartOwnerSetup: () -> Unit,
    onOpenSystemAccounts: () -> Unit,
    onOpenUserAccounts: () -> Unit,
    onApplyUninstall: () -> Unit,
    onRemoveBlockingApp: (String) -> Unit,
    onOpenApp: (String) -> Unit,
    onCloseDebugging: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dialog by remember { mutableStateOf<TvDialog>(TvDialog.None) }
    val keepAliveFocus = remember { FocusRequester() }
    val ownerAutoFocus = remember { FocusRequester() }
    val systemFocus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    // The protection page no longer exposes the manual keep-alive switch on TV: the account is
    // managed by the app/worker, and the phone page already hides it on Shizuku builds.
    val showKeepAliveRow = false
    val snapshot = state.snapshot
    val owner = snapshot != null && isOwner(snapshot.level)
    val bridge = state.ownerBridgeReady != null
    val workerRunning = isWorkerRunning(state.ownerBridgePhase)
    val canAcquire = bridge && !owner && !workerRunning && !state.busy
    LaunchedEffect(
        state.checking,
        snapshot?.accountsReadable,
        showKeepAliveRow,
        bridge,
        owner,
        canAcquire,
    ) {
        // Prefer the big "get permission" card when it can act. Otherwise start on the
        // keep-alive row once it is readable, and fall back to the always-enabled system row.
        val target = when {
            canAcquire -> ownerAutoFocus
            showKeepAliveRow && !state.checking && snapshot?.accountsReadable == true ->
                keepAliveFocus
            else -> systemFocus
        }
        withFrameNanos { }
        runCatching { target.requestFocus() }
    }
    BackHandler(enabled = dialog == TvDialog.None, onBack = onBack)

    val status = statusText(state)

    Box(
        modifier
            .fillMaxSize()
            .background(Palette.Background),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 52.dp)
                .padding(top = 22.dp, bottom = 16.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TopButton(
                    glyph = Glyph.ChevronLeft,
                    label = stringResource(R.string.uninstall_back),
                    onClick = onBack,
                )
                BasicText(
                    stringResource(R.string.super_control_title),
                    style = Type.LargeTitle,
                )
                Spacer(Modifier.weight(1f))
                if (owner) {
                    DangerPill(
                        label = stringResource(R.string.super_control_exit),
                        enabled = !state.busy,
                        onClick = {
                            dialog = when {
                                PolicyProduct.remoteBound() -> TvDialog.BoundExit
                                state.removalUnsupported -> TvDialog.ExitUnsupported
                                else -> TvDialog.Exit
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            StatusCard(state, status)
            Spacer(Modifier.height(12.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .smoothBackground(Palette.Fill, 16.dp)
                    .padding(4.dp),
            ) {
                if (showKeepAliveRow) {
                    val keepOn = snapshot != null && keepAliveIsOn(snapshot)
                    ProtectionRow(
                        glyph = Glyph.Shield,
                        title = stringResource(R.string.uninstall_keepalive),
                        subtitle = keepAliveHint(state),
                        enabled = snapshot != null && snapshot.accountsReadable && !state.busy,
                        focusRequester = keepAliveFocus,
                        onClick = {
                            val current = state.snapshot
                            if (current != null && current.accountsReadable && !state.busy) {
                                if (keepAliveIsOn(current)) {
                                    dialog = if (isOwner(current.level)) {
                                        TvDialog.Locked
                                    } else {
                                        TvDialog.DisableKeepAlive
                                    }
                                } else {
                                    onKeepAliveChange(true)
                                }
                            }
                        },
                        trailing = { focused -> TvSwitch(on = keepOn, focused = focused) },
                    )
                    RowDivider()
                }
                ProtectionRow(
                    glyph = Glyph.Gear,
                    title = stringResource(R.string.uninstall_system_account),
                    subtitle = stringResource(R.string.uninstall_system_account_tv_hint),
                    enabled = !state.busy,
                    focusRequester = systemFocus,
                    onClick = onOpenSystemAccounts,
                    trailing = { focused -> Chevron(focused) },
                )
                RowDivider()
                ProtectionRow(
                    glyph = Glyph.Check,
                    title = stringResource(R.string.uninstall_user_accounts),
                    subtitle = stringResource(R.string.uninstall_user_accounts_hint),
                    enabled = !state.busy,
                    onClick = onOpenUserAccounts,
                    trailing = { focused -> Chevron(focused) },
                )
            }

            if (bridge) {
                Spacer(Modifier.height(10.dp))
                OwnerAutoSection(
                    state = state,
                    owner = owner,
                    canAcquire = canAcquire,
                    focusRequester = ownerAutoFocus,
                    onClick = onStartOwnerSetup,
                )
                if (state.ownerBlockingApps.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    OwnerBlockingApps(
                        apps = state.ownerBlockingApps,
                        onRemove = { app, label, accounts ->
                            dialog = TvDialog.RemoveApp(
                                app.packageName,
                                label,
                                accounts,
                                app.restorable,
                            )
                        },
                        onOpenApp = onOpenApp,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            UsbDebuggingCard(
                state = state,
                onOpen = {
                    when (state.debuggingClosed) {
                        true -> dialog = TvDialog.DebugClosed
                        false -> dialog = if (state.otherRequiredReady) {
                            TvDialog.DebugConfirm
                        } else {
                            TvDialog.DebugFinishFirst
                        }
                        null -> Unit
                    }
                },
            )
            if (bridge) OwnerAutoLog(state)

            Spacer(Modifier.height(10.dp))
            if (state.removalUnsupported) {
                BasicText(
                    stringResource(R.string.super_control_removal_unsupported),
                    style = Type.Caption.copy(color = Palette.Orange),
                )
                Spacer(Modifier.height(6.dp))
            }
            BasicText(
                stringResource(
                    if (snapshot?.level == OwnerStatus.Level.DEVICE_OWNER) {
                        R.string.uninstall_owner_footnote
                    } else {
                        R.string.uninstall_pre_owner_footnote
                    },
                ),
                style = Type.Caption.copy(color = Palette.SecondaryLabel),
            )
            Spacer(Modifier.height(6.dp))
            BasicText(
                stringResource(R.string.super_control_accounts_android_hint),
                style = Type.Caption.copy(color = Palette.TertiaryLabel),
            )
            state.note?.let { note ->
                Spacer(Modifier.height(8.dp))
                BasicText(
                    note.text,
                    style = Type.Caption.copy(
                        color = if (note.warning) Palette.Orange else Palette.Green,
                    ),
                )
            }

            if (owner && snapshot?.uninstallBlocked == false) {
                Spacer(Modifier.height(16.dp))
                BasicText(
                    stringResource(R.string.uninstall_more),
                    style = Type.Caption.copy(color = Palette.SecondaryLabel),
                    modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .smoothBackground(Palette.Fill, 14.dp)
                        .padding(4.dp),
                ) {
                    MenuRow(
                        Glyph.Shield,
                        stringResource(R.string.super_control_apply_uninstall),
                        onClick = onApplyUninstall,
                    )
                }
            }
            }
        }

        if (dialog != TvDialog.None) {
            TvDialogCard(
                dialog = dialog,
                onDismiss = { dialog = TvDialog.None },
                onDisableKeepAlive = {
                    dialog = TvDialog.None
                    onKeepAliveChange(false)
                },
                onExit = {
                    dialog = TvDialog.None
                    onExit()
                },
                onRemoveApp = { packageName ->
                    dialog = TvDialog.None
                    onRemoveBlockingApp(packageName)
                },
                onCloseDebugging = {
                    dialog = TvDialog.None
                    onCloseDebugging()
                },
            )
        }
    }
}

private sealed interface TvDialog {
    data object None : TvDialog
    data object DisableKeepAlive : TvDialog
    data object Locked : TvDialog
    data object Exit : TvDialog
    data object ExitUnsupported : TvDialog
    data object BoundExit : TvDialog
    data object DebugConfirm : TvDialog
    data object DebugClosed : TvDialog
    data object DebugFinishFirst : TvDialog
    data class RemoveApp(
        val packageName: String,
        val label: String,
        val accounts: String,
        val restorable: Boolean,
    ) : TvDialog
}

private data class StatusCopy(
    val title: String,
    val hint: String,
    val tone: Color,
    val extra: String?,
    val extraTone: Color,
)

@Composable
private fun statusText(state: UninstallProtectionUiState): StatusCopy {
    val snapshot = state.snapshot
    if (snapshot == null) {
        return StatusCopy(
            title = stringResource(
                if (state.checking) R.string.super_control_checking
                else R.string.super_control_read_failed,
            ),
            hint = "",
            tone = Palette.SecondaryLabel,
            extra = null,
            extraTone = Palette.SecondaryLabel,
        )
    }
    val protection = ProtectionLevel.resolve(snapshot.level, state.debuggingClosed)
    val title = stringResource(protection.labelRes)
    val hint = stringResource(protection.hintRes)
    val tone = when (protection) {
        ProtectionLevel.FULL -> Palette.Green
        ProtectionLevel.ENHANCED -> Palette.Blue
        ProtectionLevel.BASIC -> Palette.Orange
        ProtectionLevel.NONE -> Palette.Red
        ProtectionLevel.UNKNOWN -> Palette.SecondaryLabel
    }
    val extra = when {
        protection == ProtectionLevel.UNKNOWN -> null
        snapshot.uninstallBlocked -> stringResource(R.string.super_control_uninstall_on)
        isOwner(snapshot.level) -> stringResource(R.string.uninstall_uninstall_pending)
        protection == ProtectionLevel.NONE -> stringResource(R.string.super_control_none_extra)
        else -> null
    }
    val extraTone = when {
        snapshot.uninstallBlocked -> tone
        isOwner(snapshot.level) -> Palette.Orange
        protection == ProtectionLevel.NONE -> Palette.Red
        else -> Palette.SecondaryLabel
    }
    return StatusCopy(
        title = title,
        hint = hint,
        tone = tone,
        extra = extra,
        extraTone = extraTone,
    )
}

private fun isWorkerRunning(phase: OwnerBridgeStatus.Phase?): Boolean = when (phase) {
    OwnerBridgeStatus.Phase.WAITING_SHIZUKU,
    OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT,
    OwnerBridgeStatus.Phase.USER_CONFLICT,
    OwnerBridgeStatus.Phase.OWNER_CONFLICT,
    OwnerBridgeStatus.Phase.ATTEMPTING,
    OwnerBridgeStatus.Phase.REMOVING_APP -> true
    else -> false
}

private data class OwnerAutoCopy(
    val status: String,
    val hint: String,
    val tone: Color,
)

@Composable
private fun ownerAutoCopy(state: UninstallProtectionUiState, owner: Boolean): OwnerAutoCopy {
    val snapshot = state.snapshot
    val phase = state.ownerBridgePhase
    val accounts = state.ownerBridgeAccounts
    val users = state.ownerBridgeUsers
    val protection = ProtectionLevel.resolve(
        snapshot?.level ?: OwnerStatus.Level.NONE,
        state.debuggingClosed,
    )
    val deviceOwnerCopy = when (protection) {
        ProtectionLevel.FULL -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_device_owner),
            hint = stringResource(R.string.super_control_uninstall_on),
            tone = Palette.Green,
        )
        ProtectionLevel.ENHANCED -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_device_owner_enhanced),
            hint = stringResource(R.string.uninstall_owner_auto_enhanced_hint),
            tone = Palette.Green,
        )
        else -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_device_owner_unknown),
            hint = stringResource(R.string.super_control_unknown_hint),
            tone = Palette.SecondaryLabel,
        )
    }
    return when {
        snapshot?.level == OwnerStatus.Level.DEVICE_OWNER -> deviceOwnerCopy
        owner -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_profile_owner),
            hint = stringResource(R.string.super_control_uninstall_on),
            tone = Palette.Green,
        )
        protection == ProtectionLevel.BASIC -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_basic),
            hint = stringResource(R.string.uninstall_owner_auto_basic_hint),
            tone = Palette.Orange,
        )
        state.ownerBridgeReady != true -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_waiting_helper),
            hint = stringResource(R.string.uninstall_owner_auto_waiting_helper_hint),
            tone = Palette.SecondaryLabel,
        )
        phase == OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT -> OwnerAutoCopy(
            status = accounts?.let {
                stringResource(R.string.uninstall_owner_auto_accounts, it)
            } ?: stringResource(R.string.uninstall_owner_auto_checking),
            hint = stringResource(R.string.uninstall_owner_auto_accounts_hint),
            tone = Palette.Orange,
        )
        phase == OwnerBridgeStatus.Phase.USER_CONFLICT -> OwnerAutoCopy(
            status = users?.let {
                stringResource(R.string.uninstall_owner_auto_users, it)
            } ?: stringResource(R.string.uninstall_owner_auto_checking),
            hint = "",
            tone = Palette.Orange,
        )
        phase == OwnerBridgeStatus.Phase.OWNER_CONFLICT -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_owner_conflict),
            hint = "",
            tone = Palette.Orange,
        )
        phase == OwnerBridgeStatus.Phase.ATTEMPTING -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_attempting),
            hint = stringResource(R.string.uninstall_owner_auto_attempting_hint),
            tone = Palette.Green,
        )
        phase == OwnerBridgeStatus.Phase.REMOVING_APP -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_removing),
            hint = stringResource(R.string.uninstall_owner_auto_removing_hint),
            tone = Palette.Orange,
        )
        phase == OwnerBridgeStatus.Phase.DEVICE_OWNER -> deviceOwnerCopy
        phase == OwnerBridgeStatus.Phase.PROFILE_OWNER -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_profile_owner),
            hint = stringResource(R.string.super_control_uninstall_on),
            tone = Palette.Green,
        )
        phase == OwnerBridgeStatus.Phase.FAILED -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_failed),
            hint = stringResource(R.string.uninstall_owner_auto_failed_hint),
            tone = Palette.Red,
        )
        phase == OwnerBridgeStatus.Phase.TIMEOUT -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_timeout),
            hint = stringResource(R.string.uninstall_owner_auto_timeout_hint),
            tone = Palette.Red,
        )
        phase == OwnerBridgeStatus.Phase.STOPPED -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_stopped),
            hint = stringResource(R.string.uninstall_owner_auto_stopped_hint),
            tone = Palette.SecondaryLabel,
        )
        phase == OwnerBridgeStatus.Phase.WAITING_SHIZUKU ||
            phase == OwnerBridgeStatus.Phase.IDLE ||
            phase == null -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_ready),
            hint = stringResource(R.string.uninstall_owner_auto_ready_hint),
            tone = Palette.SecondaryLabel,
        )
        else -> OwnerAutoCopy(
            status = stringResource(R.string.uninstall_owner_auto_checking),
            hint = stringResource(R.string.uninstall_owner_auto_ready_hint),
            tone = Palette.SecondaryLabel,
        )
    }
}

@Composable
private fun OwnerAutoSection(
    state: UninstallProtectionUiState,
    owner: Boolean,
    canAcquire: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    val copy = ownerAutoCopy(state, owner)
    Pressable(
        onClick = onClick,
        enabled = canAcquire,
        focusRequester = focusRequester,
        focusedScale = 1.02f,
        modifier = Modifier.fillMaxWidth(),
    ) { press ->
        // One large coloured button in both states: warning orange until the owner role is
        // acquired, success green once protection is in place. Focus brightens the same hue
        // instead of turning it into the white plate used by other rows.
        val background by animateColorAsState(
            if (press.focused) {
                if (owner) Color(0xFF4CD964) else Color(0xFFFFB340)
            } else {
                if (owner) Palette.Green else Palette.Orange
            },
            tween(130),
            label = "owner-auto",
        )
        val foreground = Palette.OnFocus
        val statusColor = Palette.OnFocus
        val hintColor = Palette.OnFocus.copy(alpha = 0.72f)
        Column(
            Modifier
                .fillMaxWidth()
                .smoothBackground(background, 16.dp)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlyphIcon(Glyph.Shield, foreground, 22.dp)
                BasicText(
                    stringResource(
                        if (owner) {
                            R.string.uninstall_owner_auto_title_owner
                        } else {
                            R.string.uninstall_owner_auto_title
                        },
                    ),
                    style = Type.Title.copy(color = foreground),
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                if (canAcquire) {
                    GlyphIcon(Glyph.ChevronRight, foreground, 20.dp)
                }
            }
            BasicText(
                copy.status,
                style = Type.Headline.copy(color = statusColor),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (copy.hint.isNotEmpty()) {
                BasicText(
                    copy.hint,
                    style = Type.Caption.copy(color = hintColor),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OwnerAutoLog(state: UninstallProtectionUiState) {
    Spacer(Modifier.height(8.dp))
    BasicText(
        stringResource(R.string.uninstall_owner_auto_log_title),
        style = Type.Caption.copy(color = Palette.SecondaryLabel),
        modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
    )
    BasicText(
        if (state.ownerBridgeEvents.isEmpty()) {
            stringResource(R.string.uninstall_owner_auto_log_empty)
        } else {
            state.ownerBridgeEvents.takeLast(8).joinToString("\n")
        },
        style = Type.Caption.copy(color = Palette.TertiaryLabel),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun OwnerBlockingApps(
    apps: List<OwnerBridgeStatus.BlockingApp>,
    onRemove: (OwnerBridgeStatus.BlockingApp, String, String) -> Unit,
    onOpenApp: (String) -> Unit,
) {
    BasicText(
        stringResource(R.string.uninstall_owner_auto_apps_title),
        style = Type.Headline,
        modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
    )
    BasicText(
        stringResource(R.string.uninstall_owner_auto_apps_hint),
        style = Type.Caption.copy(color = Palette.SecondaryLabel),
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .smoothBackground(Palette.Fill, 14.dp)
            .padding(4.dp),
    ) {
        val groups = apps.groupBy { it.packageName.ifBlank { "type:${it.accountType}" } }
        val groupList = groups.values.toList()
        groupList.forEachIndexed { index, group ->
            val first = group.first()
            val label = first.label.ifBlank {
                first.packageName.ifBlank { first.accountType }
            }
            val accounts = group.joinToString("\n") {
                "${it.accountName} (${it.accountType})"
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    BasicText(
                        label,
                        style = Type.Headline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        buildString {
                            if (first.packageName.isNotBlank()) append(first.packageName)
                            if (accounts.isNotBlank()) {
                                if (isNotEmpty()) append('\n')
                                append(accounts)
                            }
                        },
                        style = Type.Caption.copy(color = Palette.SecondaryLabel),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (first.packageName.isNotBlank() && first.removable) {
                        TvActionButton(
                            label = stringResource(R.string.uninstall_owner_auto_uninstall),
                            destructive = true,
                        ) { onRemove(first, label, accounts) }
                    }
                    if (first.packageName.isNotBlank()) {
                        TvActionButton(
                            label = stringResource(R.string.uninstall_owner_auto_open_app),
                            destructive = false,
                        ) { onOpenApp(first.packageName) }
                    } else {
                        BasicText(
                            stringResource(R.string.uninstall_owner_auto_unknown_app),
                            style = Type.Caption.copy(color = Palette.Orange),
                            maxLines = 3,
                        )
                    }
                }
            }
            if (index != groupList.lastIndex) {
                RowDivider()
            }
        }
    }
}

@Composable
private fun TvActionButton(
    label: String,
    destructive: Boolean,
    onClick: () -> Unit,
) {
    Pressable(
        onClick = onClick,
        focusedScale = 1.03f,
        label = label,
    ) { press ->
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else Palette.FillStrong,
            tween(120),
            label = "tv-action",
        )
        val foreground = when {
            press.focused -> Palette.OnFocus
            destructive -> Palette.Red
            else -> Palette.Label
        }
        Box(
            Modifier
                .height(36.dp)
                .widthIn(min = 88.dp)
                .smoothBackground(background, 9.dp)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                label,
                style = Type.Callout.copy(color = foreground),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun StatusCard(state: UninstallProtectionUiState, copy: StatusCopy) {
    Row(
        Modifier
            .fillMaxWidth()
            .smoothBackground(Palette.Fill, 14.dp)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GlyphIcon(Glyph.Shield, copy.tone, 22.dp)
        Column(Modifier.weight(1f)) {
            BasicText(copy.title, style = Type.Title.copy(color = copy.tone), maxLines = 1)
            if (copy.hint.isNotEmpty()) {
                BasicText(
                    copy.hint,
                    style = Type.Caption.copy(color = Palette.SecondaryLabel),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            copy.extra?.let { extra ->
                BasicText(
                    extra,
                    style = Type.Caption.copy(color = copy.extraTone),
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (state.checking) {
            BasicText(
                stringResource(R.string.super_control_checking),
                style = Type.Caption.copy(color = Palette.TertiaryLabel),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ProtectionRow(
    glyph: Glyph,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
    trailing: @Composable (focused: Boolean) -> Unit,
    focusRequester: FocusRequester? = null,
) {
    Pressable(
        onClick = onClick,
        enabled = enabled,
        focusRequester = focusRequester,
        focusedScale = 1.02f,
        modifier = Modifier.fillMaxWidth(),
    ) { press ->
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else Color.Transparent,
            tween(130),
            label = "protection-row",
        )
        val foreground = when {
            press.focused -> Palette.OnFocus
            enabled -> Palette.Label
            else -> Palette.TertiaryLabel
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .smoothBackground(background, 12.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlyphIcon(glyph, foreground, 19.dp)
            Column(Modifier.weight(1f)) {
                BasicText(
                    title,
                    style = Type.Headline.copy(color = foreground),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    subtitle,
                    style = Type.Caption.copy(
                        color = if (press.focused) {
                            Palette.OnFocus.copy(alpha = 0.62f)
                        } else {
                            Palette.SecondaryLabel
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            trailing(press.focused)
        }
    }
}

@Composable
private fun TvSwitch(on: Boolean, focused: Boolean) {
    val track = when {
        on -> Palette.Green
        focused -> Palette.OnFocus.copy(alpha = 0.22f)
        else -> Palette.FillStrong
    }
    Box(
        Modifier
            .size(width = 42.dp, height = 24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(track)
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .size(20.dp)
                .align(if (on) Alignment.CenterEnd else Alignment.CenterStart)
                .clip(CircleShape)
                .background(if (on) Palette.Focus else Palette.SecondaryLabel),
        )
    }
}

@Composable
private fun Chevron(focused: Boolean) {
    GlyphIcon(
        Glyph.ChevronRight,
        if (focused) Palette.OnFocus.copy(alpha = 0.7f) else Palette.SecondaryLabel,
        18.dp,
    )
}

@Composable
private fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp)
            .height(1.dp)
            .background(Palette.Hairline),
    )
}

@Composable
private fun TopButton(glyph: Glyph, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Pressable(
        onClick = onClick,
        enabled = enabled,
        focusedScale = 1.04f,
        label = label,
    ) { press ->
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else Palette.Fill,
            tween(120),
            label = "top-button",
        )
        val foreground = when {
            press.focused -> Palette.OnFocus
            enabled -> Palette.Label
            else -> Palette.TertiaryLabel
        }
        Row(
            Modifier
                .height(40.dp)
                .smoothBackground(background, 10.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlyphIcon(glyph, foreground, 18.dp)
            BasicText(label, style = Type.Callout.copy(color = foreground), maxLines = 1)
        }
    }
}

@Composable
private fun UsbDebuggingCard(
    state: UninstallProtectionUiState,
    onOpen: () -> Unit,
) {
    val closed = state.debuggingClosed
    val warning = closed == false
    val interactive = !state.busy && closed != null
    Pressable(
        onClick = onOpen,
        enabled = interactive,
        focusedScale = 1.01f,
        modifier = Modifier.fillMaxWidth(),
    ) { press ->
        val restBackground = if (warning) Palette.Orange.copy(alpha = 0.12f) else Palette.Fill
        val background by animateColorAsState(
            if (press.focused) Palette.Focus else restBackground,
            tween(130),
            label = "usb-debugging",
        )
        val iconTone = when {
            press.focused -> Palette.OnFocus
            warning -> Palette.Orange
            closed == true -> Palette.Green
            else -> Palette.SecondaryLabel
        }
        val iconBackground = when {
            press.focused -> Palette.OnFocus.copy(alpha = 0.14f)
            warning -> Palette.Orange.copy(alpha = 0.22f)
            closed == true -> Palette.Green.copy(alpha = 0.18f)
            else -> Palette.FillStrong
        }
        val titleColor = if (press.focused) Palette.OnFocus else iconTone
        val hintColor = if (press.focused) {
            Palette.OnFocus.copy(alpha = 0.62f)
        } else {
            Palette.SecondaryLabel
        }
        val pillBackground = when {
            warning -> Palette.Orange
            closed == true -> Palette.Green.copy(alpha = 0.18f)
            else -> Palette.FillStrong
        }
        val pillTone = when {
            warning -> Palette.OnFocus
            closed == true -> Palette.Green
            else -> Palette.SecondaryLabel
        }
        val pillText = stringResource(
            when (closed) {
                true -> R.string.uninstall_debug_state_closed
                false -> R.string.uninstall_debug_action_close
                null -> R.string.uninstall_debug_state_unknown
            },
        )
        val hintText = stringResource(
            when {
                closed == true -> R.string.uninstall_debug_hint_on
                closed == null -> R.string.uninstall_debug_hint_unknown
                state.otherRequiredReady -> R.string.uninstall_debug_hint_off
                else -> R.string.cc_status_debugging_last_hint
            },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .smoothBackground(background, 16.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(iconBackground),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(
                        if (closed == true) Glyph.Check else Glyph.Usb,
                        iconTone,
                        17.dp,
                    )
                }
                Column(Modifier.weight(1f)) {
                    BasicText(
                        stringResource(R.string.uninstall_debug_title),
                        style = Type.Headline.copy(color = titleColor),
                        maxLines = 1,
                    )
                    BasicText(
                        hintText,
                        style = Type.Caption.copy(color = hintColor),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                BasicText(
                    pillText,
                    style = Type.Callout.copy(color = pillTone),
                    maxLines = 1,
                    modifier = Modifier
                        .smoothBackground(pillBackground, 15.dp)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            if (closed == true) {
                BasicText(
                    stringResource(R.string.uninstall_debug_guide_tv),
                    style = Type.Caption.copy(color = hintColor),
                    modifier = Modifier.padding(start = 42.dp),
                )
            }
        }
    }
}

@Composable
private fun TvDialogCard(
    dialog: TvDialog,
    onDismiss: () -> Unit,
    onDisableKeepAlive: () -> Unit,
    onExit: () -> Unit,
    onRemoveApp: (String) -> Unit,
    onCloseDebugging: () -> Unit,
) {
    val title: String
    val message: String
    val confirm: String?
    val destructive: Boolean
    val onConfirm: (() -> Unit)?
    when (dialog) {
        TvDialog.None -> return
        TvDialog.DisableKeepAlive -> {
            title = stringResource(R.string.uninstall_disable_keepalive_title)
            message = stringResource(R.string.uninstall_disable_keepalive_message)
            confirm = stringResource(R.string.uninstall_disable_keepalive_confirm)
            destructive = true
            onConfirm = onDisableKeepAlive
        }
        TvDialog.Locked -> {
            title = stringResource(R.string.uninstall_locked_title)
            message = stringResource(R.string.uninstall_locked_message)
            confirm = null
            destructive = false
            onConfirm = null
        }
        TvDialog.Exit -> {
            title = stringResource(R.string.uninstall_exit_title)
            message = stringResource(R.string.uninstall_exit_message)
            confirm = stringResource(R.string.uninstall_exit_confirm)
            destructive = true
            onConfirm = onExit
        }
        TvDialog.ExitUnsupported -> {
            title = stringResource(R.string.super_control_exit)
            message = stringResource(R.string.super_control_exit_unsupported)
            confirm = null
            destructive = false
            onConfirm = null
        }
        TvDialog.BoundExit -> {
            title = stringResource(R.string.uninstall_exit_bound_title)
            message = stringResource(R.string.uninstall_exit_bound_message)
            confirm = null
            destructive = false
            onConfirm = null
        }
        TvDialog.DebugConfirm -> {
            title = stringResource(R.string.uninstall_debug_confirm_title)
            message = stringResource(R.string.uninstall_debug_confirm_message_tv)
            confirm = stringResource(R.string.uninstall_debug_confirm_action)
            destructive = true
            onConfirm = onCloseDebugging
        }
        TvDialog.DebugClosed -> {
            title = stringResource(R.string.uninstall_debug_reenable_title)
            message = stringResource(R.string.uninstall_debug_reenable_message_tv)
            confirm = null
            destructive = false
            onConfirm = null
        }
        TvDialog.DebugFinishFirst -> {
            title = stringResource(R.string.cc_status_debugging_last_step_title)
            message = stringResource(R.string.cc_status_debugging_last_step_message)
            confirm = null
            destructive = false
            onConfirm = null
        }
        is TvDialog.RemoveApp -> {
            title = stringResource(
                R.string.uninstall_owner_auto_uninstall_title,
                dialog.label,
            )
            message = stringResource(
                if (dialog.restorable) {
                    R.string.uninstall_owner_auto_uninstall_system_message
                } else {
                    R.string.uninstall_owner_auto_uninstall_message
                },
                dialog.label,
                dialog.packageName,
                dialog.accounts.replace("\n", "，"),
            )
            confirm = stringResource(R.string.uninstall_owner_auto_uninstall)
            destructive = true
            onConfirm = { onRemoveApp(dialog.packageName) }
        }
    }
    val cancelFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }
    val initialFocus = if (dialog == TvDialog.DebugConfirm && confirm != null) {
        confirmFocus
    } else {
        cancelFocus
    }
    val rightFocus = if (confirm != null) confirmFocus else cancelFocus
    var selected by remember(dialog, confirm != null) {
        mutableStateOf(if (dialog == TvDialog.DebugConfirm && confirm != null) 1 else 0)
    }
    var userMovedFocus by remember { mutableStateOf(false) }
    val dpadFocus: (KeyEvent) -> Boolean = remember(confirm != null) {
        val move = dialogDpadFocus(cancelFocus, rightFocus)
        val handler: (KeyEvent) -> Boolean = { event ->
            userMovedFocus = true
            move(event)
        }
        handler
    }
    Dialog(onDismissRequest = onDismiss) {
        dialogInitialFocus(
            requester = initialFocus,
            dialogKey = dialog,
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
            BasicText(
                message,
                style = Type.Body.copy(color = Palette.SecondaryLabel),
            )
            Spacer(Modifier.height(20.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DialogButton(
                    label = stringResource(
                        if (confirm == null) R.string.uninstall_ok else R.string.uninstall_cancel,
                    ),
                    onClick = onDismiss,
                    focusRequester = cancelFocus,
                    destructive = false,
                    onKey = dpadFocus,
                    highlighted = selected == 0,
                    onFocused = { if (it) selected = 0 },
                )
                if (confirm != null) {
                    DialogButton(
                        label = confirm,
                        onClick = { onConfirm?.invoke() },
                        focusRequester = confirmFocus,
                        destructive = destructive,
                        onKey = dpadFocus,
                        highlighted = selected == 1,
                        onFocused = { if (it) selected = 1 },
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DialogButton(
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
            label = "dialog-button",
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

private fun isOwner(level: OwnerStatus.Level): Boolean =
    level == OwnerStatus.Level.DEVICE_OWNER || level == OwnerStatus.Level.PROFILE_OWNER

private fun keepAliveIsOn(snapshot: OwnerStatus.Snapshot): Boolean =
    !snapshot.revivalSuspended && snapshot.ownAccountCount > 0

@Composable
private fun keepAliveHint(state: UninstallProtectionUiState): String {
    val snapshot = state.snapshot
    if (snapshot == null) {
        return stringResource(
            if (state.checking) R.string.super_control_checking
            else R.string.uninstall_keepalive_unreadable,
        )
    }
    if (!snapshot.accountsReadable) {
        return stringResource(R.string.uninstall_keepalive_unreadable)
    }
    if (snapshot.revivalSuspended && snapshot.ownAccountCount > 0) {
        return stringResource(R.string.uninstall_keepalive_abnormal)
    }
    val on = keepAliveIsOn(snapshot)
    return when {
        on && isOwner(snapshot.level) -> stringResource(R.string.uninstall_keepalive_locked_hint)
        on -> stringResource(R.string.uninstall_keepalive_on_hint)
        else -> stringResource(R.string.uninstall_keepalive_off_hint)
    }
}