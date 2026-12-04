package app.orchard.tv.ui.policy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import app.orchard.tv.R
import app.orchard.tv.ui.components.consumeTaps
import app.orchard.tv.ui.components.dismissOnTap
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Type
import app.orchard.tv.wallpaper.PhoneWebState
import app.orchard.tv.wallpaper.PhoneWebStatus
import com.planyourtv.policy.LocalRecovery
import com.planyourtv.policy.PolicyUiState
import com.planyourtv.policy.RemotePolicy
import com.planyourtv.policy.RemotePolicyMode
import com.planyourtv.policy.SessionState

/**
 * The phone parent center is a full light page, modeled on the uninstall-protection screen
 * (same header, cards, corner radius and tokens). It covers both phones and tablets: the pane
 * is picked from the window size, so rotating a phone into landscape gets the two-column
 * layout instead of a stretched single column. TV never reaches this file.
 */
private object PhoneParentColors {
    val Background = Color(0xFFF2F2F5)
    val Card = Color.White
    val Ink = Color(0xFF1A1A1A)
    val Secondary = Color(0xFF7A7A7A)
    val Accent = Color(0xFF0A84FF)
    val Danger = Color(0xFFD93A2B)
    val Success = Color(0xFF1E8E3E)
    val Warning = Color(0xFFB26A00)
    val Divider = Color(0xFFE5E5EA)
    val TrackOn = Color(0xFF30D158)
    val TrackOff = Color(0xFFD8D8DE)
    val Knob = Color.White
    val SelectedTint = Color(0x140A84FF)
    val Tile = Color(0xFFF2F2F5)
}

/** The two selectable rows; the selected one owns the pane. */
internal enum class PhoneParentPane { CHILD, REMOTE }

/** Single scroll column, compact two-column, full two-column. */
private enum class PhoneParentLayout { SINGLE, COMPACT, TWO_PANE }

@Composable
internal fun PolicyParentCenterPhoneScreen(
    childOn: Boolean,
    childStatus: String,
    remoteSubtitle: String,
    remoteEntryVisible: Boolean,
    bound: Boolean,
    remote: RemotePolicy?,
    state: PolicyUiState,
    consentAccepted: Boolean,
    deviceNo: String,
    notice: String?,
    noticeIsError: Boolean,
    selected: PhoneParentPane,
    onBack: () -> Unit,
    onSelect: (PhoneParentPane) -> Unit,
    onToggleChild: () -> Unit,
    onEnableChild: () -> Unit,
    onRequestBindConsent: () -> Unit,
    onRetryRemote: () -> Unit,
) {
    var childReloadKey by remember { mutableIntStateOf(0) }
    // The TV guide is scoped to its visible pane; phone has its own instance, active only while
    // the remote row is selected, child mode is on and the parent accepted the cloud notice.
    val guide = rememberCloudGuideState(
        deviceNo = deviceNo,
        active = childOn && consentAccepted && selected == PhoneParentPane.REMOTE && !bound,
        onBound = {},
    )
    val web = rememberParentWebQr(
        scale = 12,
        // Keep the server warm while the parent center is open, but poll only for the visible
        // pane so two QR services never race for the same screen.
        enabled = childOn && selected == PhoneParentPane.CHILD,
        fragment = "#parent",
        reloadKey = childReloadKey,
    )
    val refreshEnabled = when (selected) {
        PhoneParentPane.CHILD -> childOn
        PhoneParentPane.REMOTE -> childOn && (bound || consentAccepted)
    }
    val refresh = {
        when {
            selected == PhoneParentPane.CHILD -> childReloadKey += 1
            bound -> onRetryRemote()
            else -> guide.retry()
        }
        Unit
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneParentColors.Background),
    ) {
        val layout = when {
            maxWidth < 600.dp -> PhoneParentLayout.SINGLE
            maxHeight < 640.dp -> PhoneParentLayout.COMPACT
            else -> PhoneParentLayout.TWO_PANE
        }
        val railWidth = if (maxWidth >= 840.dp) 272.dp else 232.dp
        val qrSize = when (layout) {
            PhoneParentLayout.SINGLE -> (maxWidth - 72.dp).coerceIn(200.dp, 280.dp)
            PhoneParentLayout.COMPACT -> if (maxHeight >= 560.dp) 220.dp else 200.dp
            PhoneParentLayout.TWO_PANE ->
                (maxWidth - 40.dp - railWidth - 16.dp - 32.dp).coerceIn(200.dp, 280.dp)
        }

        Column(modifier = Modifier.fillMaxSize()) {
            PhoneParentHeader(
                onBack = onBack,
                refreshEnabled = refreshEnabled,
                onRefresh = refresh,
            )
            val body = @Composable {
                PhoneParentPaneBody(
                    selected = selected,
                    childOn = childOn,
                    childStatus = childStatus,
                    bound = bound,
                    remote = remote,
                    state = state,
                    consentAccepted = consentAccepted,
                    deviceNo = deviceNo,
                    notice = notice,
                    noticeIsError = noticeIsError,
                    qrSize = qrSize,
                    web = web,
                    guide = guide,
                    onEnableChild = onEnableChild,
                    onRequestBindConsent = onRequestBindConsent,
                    onRetryRemote = onRetryRemote,
                    onRetryChild = { childReloadKey += 1 },
                    onRetryGuide = guide.retry,
                )
            }
            when (layout) {
                PhoneParentLayout.SINGLE -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                ) {
                    PhoneEntryCard(
                        childOn = childOn,
                        childStatus = childStatus,
                        remoteSubtitle = remoteSubtitle,
                        remoteEntryVisible = remoteEntryVisible,
                        selected = selected,
                        onSelect = onSelect,
                        onToggleChild = onToggleChild,
                    )
                    Spacer(Modifier.height(14.dp))
                    PhonePaneCard { body() }
                }
                PhoneParentLayout.COMPACT,
                PhoneParentLayout.TWO_PANE,
                -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .width(railWidth)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        PhoneEntryCard(
                            childOn = childOn,
                            childStatus = childStatus,
                            remoteSubtitle = remoteSubtitle,
                            remoteEntryVisible = remoteEntryVisible,
                            selected = selected,
                            onSelect = onSelect,
                            onToggleChild = onToggleChild,
                        )
                        Spacer(Modifier.height(10.dp))
                        BasicText(
                            stringResource(R.string.policy_phone_rail_hint),
                            style = Type.Caption.copy(
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = PhoneParentColors.Secondary,
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        PhonePaneCard { body() }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneParentHeader(
    onBack: () -> Unit,
    refreshEnabled: Boolean,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PhoneIconButton(
            icon = R.drawable.ic_up_back,
            description = stringResource(R.string.policy_phone_back),
            onClick = onBack,
        )
        Spacer(Modifier.width(4.dp))
        BasicText(
            stringResource(R.string.policy_parent_brand_title),
            style = Type.Headline.copy(fontSize = 20.sp, color = PhoneParentColors.Ink),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        PhoneIconButton(
            icon = R.drawable.ic_up_refresh,
            description = stringResource(R.string.policy_phone_refresh),
            enabled = refreshEnabled,
            onClick = onRefresh,
        )
    }
}

@Composable
private fun PhoneIconButton(
    icon: Int,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(24.dp),
            colorFilter = ColorFilter.tint(
                if (enabled) PhoneParentColors.Ink else PhoneParentColors.Secondary.copy(alpha = 0.35f),
            ),
        )
    }
}

@Composable
private fun PhoneEntryCard(
    childOn: Boolean,
    childStatus: String,
    remoteSubtitle: String,
    remoteEntryVisible: Boolean,
    selected: PhoneParentPane,
    onSelect: (PhoneParentPane) -> Unit,
    onToggleChild: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PhoneParentColors.Card),
    ) {
        PhoneEntryRow(
            title = stringResource(R.string.policy_parent_child_mode),
            subtitle = childStatus,
            selected = selected == PhoneParentPane.CHILD,
            onClick = { onSelect(PhoneParentPane.CHILD) },
            trailing = {
                PhonePillSwitch(
                    on = childOn,
                    label = stringResource(R.string.policy_parent_child_mode),
                    onToggle = onToggleChild,
                )
            },
        )
        if (remoteEntryVisible) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp)
                    .height(1.dp)
                    .background(PhoneParentColors.Divider),
            )
            PhoneEntryRow(
                title = stringResource(R.string.policy_v6_remote_manage),
                subtitle = if (childOn) {
                    remoteSubtitle
                } else {
                    stringResource(R.string.policy_phone_remote_locked)
                },
                selected = selected == PhoneParentPane.REMOTE,
                onClick = { onSelect(PhoneParentPane.REMOTE) },
                trailing = {
                    Image(
                        painter = painterResource(R.drawable.ic_up_chevron),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        colorFilter = ColorFilter.tint(PhoneParentColors.Secondary),
                    )
                },
            )
        }
    }
}

@Composable
private fun PhoneEntryRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) PhoneParentColors.SelectedTint else Color.Transparent)
            .drawBehind {
                if (selected) {
                    drawRect(
                        color = PhoneParentColors.Accent,
                        size = Size(3.dp.toPx(), size.height),
                    )
                }
            }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                BasicText(
                    title,
                    style = Type.Body.copy(fontSize = 16.sp, color = PhoneParentColors.Ink),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                BasicText(
                    subtitle,
                    style = Type.Caption.copy(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = PhoneParentColors.Secondary,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** The same 42x24 pill the uninstall-protection page uses, drawn instead of the system Switch. */
@Composable
private fun PhonePillSwitch(on: Boolean, label: String, onToggle: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 48.dp, height = 44.dp)
            .semantics { contentDescription = label }
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() }),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 42.dp, height = 24.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (on) PhoneParentColors.TrackOn else PhoneParentColors.TrackOff),
        ) {
            Box(
                modifier = Modifier
                    .padding(start = if (on) 20.dp else 2.dp, top = 2.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(PhoneParentColors.Knob),
            )
        }
    }
}

@Composable
private fun PhonePaneCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PhoneParentColors.Card)
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun PhoneParentPaneBody(
    selected: PhoneParentPane,
    childOn: Boolean,
    childStatus: String,
    bound: Boolean,
    remote: RemotePolicy?,
    state: PolicyUiState,
    consentAccepted: Boolean,
    deviceNo: String,
    notice: String?,
    noticeIsError: Boolean,
    qrSize: Dp,
    web: ParentWebQrState,
    guide: CloudGuideState,
    onEnableChild: () -> Unit,
    onRequestBindConsent: () -> Unit,
    onRetryRemote: () -> Unit,
    onRetryChild: () -> Unit,
    onRetryGuide: () -> Unit,
) {
    if (notice != null) {
        BasicText(
            notice,
            style = Type.Caption.copy(
                fontSize = 12.sp,
                color = if (noticeIsError) PhoneParentColors.Danger else PhoneParentColors.Success,
            ),
        )
        Spacer(Modifier.height(12.dp))
    }
    when (selected) {
        PhoneParentPane.CHILD -> PhoneChildPane(
            childOn = childOn,
            childStatus = childStatus,
            web = web,
            qrSize = qrSize,
            onEnableChild = onEnableChild,
            onRetry = onRetryChild,
        )
        PhoneParentPane.REMOTE -> PhoneRemotePane(
            childOn = childOn,
            consentAccepted = consentAccepted,
            bound = bound,
            remote = remote,
            state = state,
            deviceNo = deviceNo,
            guide = guide,
            onEnableChild = onEnableChild,
            onRequestBindConsent = onRequestBindConsent,
            onRetryRemote = onRetryRemote,
            onRetryGuide = onRetryGuide,
        )
    }
}

@Composable
private fun PhoneChildPane(
    childOn: Boolean,
    childStatus: String,
    web: ParentWebQrState,
    qrSize: Dp,
    onEnableChild: () -> Unit,
    onRetry: () -> Unit,
) {
    if (!childOn) {
        PhoneEmptyState(
            title = stringResource(R.string.policy_v6_off_title),
            body = stringResource(R.string.policy_phone_child_off_body),
            action = stringResource(R.string.policy_phone_enable_child),
            onAction = onEnableChild,
        )
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            stringResource(R.string.policy_parent_child_mode),
            style = Type.Headline.copy(fontSize = 17.sp, color = PhoneParentColors.Ink),
            modifier = Modifier.weight(1f),
        )
        PhoneStatusChip(childStatus, PhoneParentColors.Success)
    }
    Spacer(Modifier.height(16.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        PhoneQrPlate(size = qrSize) {
            if (web.qr.bitmap != null) {
                Image(
                    bitmap = web.qr.bitmap,
                    contentDescription = stringResource(R.string.policy_phone_parent_qr_desc),
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (web.status.state == PhoneWebState.OK) {
                BasicText(
                    "…",
                    style = Type.Title.copy(fontSize = 22.sp, color = PhoneParentColors.Secondary),
                )
            } else {
                OfflineQrHint(web.status)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    BasicText(
        stringResource(R.string.policy_phone_child_qr_caption),
        style = Type.Caption.copy(
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = PhoneParentColors.Secondary,
            textAlign = TextAlign.Center,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(14.dp))
    PhoneWebStatusDetail(status = web.status, onRetry = onRetry)
}

@Composable
private fun OfflineQrHint(status: PhoneWebStatus) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        GlyphIcon(Glyph.Offline, PhoneParentColors.Secondary, 32.dp)
        Spacer(Modifier.height(8.dp))
        BasicText(
            stringResource(statusShortTitle(status.state)),
            style = Type.Caption.copy(
                fontSize = 12.sp,
                color = PhoneParentColors.Secondary,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

@Composable
private fun PhoneWebStatusDetail(status: PhoneWebStatus, onRetry: () -> Unit) {
    val color = when (status.state) {
        PhoneWebState.OK -> PhoneParentColors.Success
        PhoneWebState.OFFLINE, PhoneWebState.NO_ADDRESS -> PhoneParentColors.Warning
        PhoneWebState.NOT_STARTED, PhoneWebState.UNRESPONSIVE -> PhoneParentColors.Danger
        PhoneWebState.CHECKING -> PhoneParentColors.Secondary
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            BasicText(
                stringResource(statusTitle(status.state)),
                style = Type.Headline.copy(
                    fontSize = 14.sp,
                    color = color,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        phoneWebAction(status)?.let { action ->
            Spacer(Modifier.height(4.dp))
            BasicText(
                action,
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = PhoneParentColors.Secondary,
                    textAlign = TextAlign.Center,
                ),
            )
        }
        if (status.state == PhoneWebState.OK) {
            Spacer(Modifier.height(8.dp))
            BasicText(
                stringResource(R.string.policy_phone_web_hint),
                style = Type.Caption.copy(
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = PhoneParentColors.Secondary,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
        if (status.state != PhoneWebState.OK && status.state != PhoneWebState.CHECKING) {
            Spacer(Modifier.height(10.dp))
            PhoneSecondaryButton(stringResource(R.string.policy_v6_retry), onRetry)
        }
    }
}

@Composable
private fun phoneWebAction(status: PhoneWebStatus): String? = when (status.state) {
    PhoneWebState.OK -> {
        val access = lastAccessLabel(status.lastAccessAtMs)
        status.address?.let {
            stringResource(R.string.policy_parent_web_address_access, it, access)
        } ?: access
    }
    PhoneWebState.OFFLINE -> stringResource(R.string.policy_phone_web_action_network)
    PhoneWebState.NO_ADDRESS -> stringResource(R.string.policy_phone_web_action_proxy)
    PhoneWebState.NOT_STARTED,
    PhoneWebState.UNRESPONSIVE,
    -> stringResource(R.string.policy_phone_web_action_restart)
    PhoneWebState.CHECKING -> null
}

@Composable
private fun PhoneRemotePane(
    childOn: Boolean,
    consentAccepted: Boolean,
    bound: Boolean,
    remote: RemotePolicy?,
    state: PolicyUiState,
    deviceNo: String,
    guide: CloudGuideState,
    onEnableChild: () -> Unit,
    onRequestBindConsent: () -> Unit,
    onRetryRemote: () -> Unit,
    onRetryGuide: () -> Unit,
) {
    when {
        !childOn -> PhoneEmptyState(
            title = stringResource(R.string.policy_phone_remote_prereq_title),
            body = stringResource(R.string.policy_phone_remote_prereq_body),
            action = stringResource(R.string.policy_phone_enable_child),
            onAction = onEnableChild,
        )
        bound -> PhoneBoundPane(
            remote = remote,
            state = state,
            deviceNo = deviceNo,
            onRetry = onRetryRemote,
        )
        !consentAccepted -> PhoneBindIntro(onStart = onRequestBindConsent)
        else -> PhoneBindPane(
            deviceNo = deviceNo,
            guide = guide,
            onRetry = onRetryGuide,
        )
    }
}

@Composable
private fun PhoneBindIntro(onStart: () -> Unit) {
    BasicText(
        stringResource(R.string.policy_v6_remote_manage),
        style = Type.Headline.copy(fontSize = 17.sp, color = PhoneParentColors.Ink),
    )
    Spacer(Modifier.height(10.dp))
    BasicText(
        stringResource(R.string.policy_phone_bind_intro),
        style = Type.Body.copy(
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = PhoneParentColors.Secondary,
        ),
    )
    Spacer(Modifier.height(12.dp))
    BasicText(
        stringResource(R.string.policy_v6_bind_provider),
        style = Type.Caption.copy(
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = PhoneParentColors.Warning,
        ),
    )
    Spacer(Modifier.height(18.dp))
    PhonePrimaryButton(
        label = stringResource(R.string.policy_phone_bind_start),
        onClick = onStart,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PhoneBindPane(
    deviceNo: String,
    guide: CloudGuideState,
    onRetry: () -> Unit,
) {
    BasicText(
        stringResource(R.string.policy_v6_bind_provider),
        style = Type.Caption.copy(
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = PhoneParentColors.Warning,
        ),
    )
    Spacer(Modifier.height(14.dp))
    PhoneBindStep(
        index = "1",
        title = stringResource(R.string.policy_parent_bind_mini),
        description = stringResource(R.string.policy_parent_bind_mini_caption),
        hint = stringResource(R.string.policy_parent_bind_tv_caption),
    ) {
        PhoneStaticQr(
            size = 112.dp,
            drawable = R.drawable.policy_mini_program_qr,
            description = stringResource(R.string.policy_phone_mini_qr_desc),
        )
    }
    Spacer(Modifier.height(22.dp))
    BindStepSeparator()
    Spacer(Modifier.height(14.dp))
    PhoneBindStep(
        index = "2",
        title = stringResource(R.string.policy_phone_bind_device),
        description = stringResource(R.string.policy_parent_bind_step2),
    ) {
        PhoneQrPlate(size = 136.dp) {
            if (guide.qr != null) {
                Image(
                    bitmap = guide.qr,
                    contentDescription = stringResource(R.string.policy_phone_device_qr_desc),
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                BasicText(
                    stringResource(
                        if (guide.status == CloudGuideStatus.RETRYING) {
                            R.string.policy_bind_retrying
                        } else {
                            R.string.policy_bind_qr_loading
                        },
                    ),
                    style = Type.Caption.copy(
                        fontSize = 11.sp,
                        color = PhoneParentColors.Secondary,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    // Device ID and pair code sit directly under the QR plate as one inline block; a fixed
    // label column (as the bound summary uses) leaves a large gap here and misaligns the
    // two values.
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                stringResource(R.string.policy_bind_device_id),
                style = Type.Caption.copy(fontSize = 12.sp, color = PhoneParentColors.Secondary),
            )
            Spacer(Modifier.width(8.dp))
            BasicText(
                displayDeviceNo(deviceNo),
                style = Type.Body.copy(fontSize = 13.sp, color = PhoneParentColors.Ink),
            )
        }
        guide.pairCode?.let { code ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    stringResource(R.string.policy_bind_pair_code),
                    style = Type.Caption.copy(fontSize = 12.sp, color = PhoneParentColors.Secondary),
                )
                Spacer(Modifier.width(8.dp))
                BasicText(
                    code.chunked(3).joinToString(" "),
                    style = Type.Title.copy(fontSize = 18.sp, color = PhoneParentColors.Ink),
                )
            }
            BasicText(
                stringResource(R.string.policy_bind_pair_code_hint),
                style = Type.Caption.copy(fontSize = 11.sp, color = PhoneParentColors.Secondary),
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    PhoneGuideStatus(guide.status)
    if (guide.status == CloudGuideStatus.RETRYING) {
        Spacer(Modifier.height(8.dp))
        PhoneSecondaryButton(stringResource(R.string.policy_v6_retry), onRetry)
    }
    Spacer(Modifier.height(12.dp))
    BasicText(
        stringResource(R.string.policy_phone_bind_note),
        style = Type.Caption.copy(
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = PhoneParentColors.Secondary,
        ),
    )
}

@Composable
private fun PhoneBindStep(
    index: String,
    title: String,
    description: String,
    hint: String? = null,
    qr: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.Top) {
        qr()
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(PhoneParentColors.Tile),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        index,
                        style = Type.Caption.copy(fontSize = 12.sp, color = PhoneParentColors.Ink),
                    )
                }
                Spacer(Modifier.width(8.dp))
                BasicText(
                    title,
                    style = Type.Headline.copy(fontSize = 15.sp, color = PhoneParentColors.Ink),
                )
            }
            Spacer(Modifier.height(6.dp))
            BasicText(
                description,
                style = Type.Body.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = PhoneParentColors.Ink,
                ),
            )
            if (hint != null) {
                Spacer(Modifier.height(3.dp))
                BasicText(
                    hint,
                    style = Type.Caption.copy(
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = PhoneParentColors.Secondary,
                    ),
                )
            }
        }
    }
}

@Composable
private fun BindStepSeparator() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(PhoneParentColors.Divider),
        )
        BasicText(
            "↓",
            modifier = Modifier.padding(horizontal = 14.dp),
            style = Type.Caption.copy(fontSize = 13.sp, color = PhoneParentColors.Secondary),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(PhoneParentColors.Divider),
        )
    }
}

@Composable
private fun PhoneGuideStatus(status: CloudGuideStatus) {
    val color = when (status) {
        CloudGuideStatus.WAITING, CloudGuideStatus.SUCCESS -> PhoneParentColors.Success
        CloudGuideStatus.RETRYING -> PhoneParentColors.Warning
        CloudGuideStatus.CONNECTING -> PhoneParentColors.Secondary
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(7.dp))
        BasicText(
            stringResource(
                when (status) {
                    CloudGuideStatus.CONNECTING -> R.string.policy_bind_connecting
                    CloudGuideStatus.WAITING -> R.string.policy_bind_waiting
                    CloudGuideStatus.RETRYING -> R.string.policy_bind_retrying
                    CloudGuideStatus.SUCCESS -> R.string.policy_bind_success
                },
            ),
            style = Type.Caption.copy(fontSize = 12.sp, color = PhoneParentColors.Secondary),
        )
    }
}

@Composable
private fun PhoneBoundPane(
    remote: RemotePolicy?,
    state: PolicyUiState,
    deviceNo: String,
    onRetry: () -> Unit,
) {
    if (remote == null) {
        BasicText(
            stringResource(R.string.policy_v6_wait_config),
            style = Type.Headline.copy(fontSize = 17.sp, color = PhoneParentColors.Ink),
        )
        Spacer(Modifier.height(10.dp))
        BasicText(
            stringResource(R.string.policy_phone_wait_config_body),
            style = Type.Body.copy(
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = PhoneParentColors.Secondary,
            ),
        )
        Spacer(Modifier.height(18.dp))
        PhoneSecondaryButton(stringResource(R.string.policy_v6_retry), onRetry)
        return
    }

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            stringResource(R.string.policy_v6_summary_title),
            style = Type.Headline.copy(fontSize = 17.sp, color = PhoneParentColors.Ink),
            modifier = Modifier.weight(1f),
        )
        PhoneStatusChip(
            stringResource(R.string.policy_v6_summary_managed),
            PhoneParentColors.Success,
        )
    }
    Spacer(Modifier.height(14.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        PhoneStaticQr(
            size = 128.dp,
            drawable = R.drawable.policy_mini_program_qr,
            description = stringResource(R.string.policy_phone_mini_qr_desc),
        )
    }
    Spacer(Modifier.height(10.dp))
    BasicText(
        stringResource(R.string.policy_phone_bound_qr_caption),
        style = Type.Caption.copy(
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = PhoneParentColors.Secondary,
            textAlign = TextAlign.Center,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    if (remote.pendingApply) {
        Spacer(Modifier.height(14.dp))
        PhoneNotice(
            title = stringResource(R.string.policy_v6_wait_apply),
            body = stringResource(R.string.policy_phone_wait_apply_body),
        )
    }
    Spacer(Modifier.height(14.dp))
    BasicText(
        stringResource(R.string.policy_phone_managed_hint),
        style = Type.Caption.copy(
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = PhoneParentColors.Secondary,
        ),
    )
    Spacer(Modifier.height(12.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(PhoneParentColors.Divider),
    )
    Spacer(Modifier.height(8.dp))
    PhoneBoundSummary(remote = remote, state = state, deviceNo = deviceNo)
}

@Composable
private fun PhoneBoundSummary(
    remote: RemotePolicy,
    state: PolicyUiState,
    deviceNo: String,
) {
    PhoneSummaryRow(
        label = stringResource(R.string.policy_bind_device_id),
        value = displayDeviceNo(deviceNo),
    )
    PhoneSummaryRow(
        label = stringResource(R.string.policy_v6_service),
        value = stringResource(R.string.policy_v6_service_value),
    )
    if (remote.mode == RemotePolicyMode.REDEEM) {
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_mode),
            value = stringResource(R.string.policy_v6_mode_redeem),
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_today_usage),
            value = when {
                state.sessionState == SessionState.ACTIVE ->
                    stringResource(
                        R.string.policy_v6_redeem_active,
                        (state.effectiveRemainingSeconds.coerceAtLeast(60L) / 60L).toInt(),
                    )
                state.sessionState == SessionState.PENDING ->
                    stringResource(R.string.policy_parent_status_pending)
                else -> stringResource(R.string.policy_v6_redeem_none)
            },
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_rule_time),
            value = stringResource(R.string.policy_v6_rule_template_saved),
        )
    } else {
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_mode),
            value = stringResource(R.string.policy_v6_mode_rule),
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_apps),
            value = if (remote.rules.usesAppSelection) {
                stringResource(
                    R.string.policy_v6_apps_count,
                    remote.rules.effectiveAllowedPackages.size,
                )
            } else {
                stringResource(R.string.policy_v6_apps_all)
            },
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_study_apps),
            value = if (remote.rules.hasStudyMode) {
                stringResource(
                    R.string.policy_v6_apps_count,
                    remote.rules.effectiveStudyPackages.size,
                )
            } else {
                stringResource(R.string.policy_v6_study_none)
            },
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_activation),
            value = stringResource(R.string.policy_v6_activation_manual),
        )
        val usedMinutes = (state.dailyUsedSeconds / 60L).toInt().coerceAtLeast(0)
        PhoneSummaryRow(
            label = stringResource(R.string.policy_v6_today_usage),
            value = stringResource(R.string.policy_manual_used_today, usedMinutes),
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_parent_weekday),
            value = windowsLabel(remote.rules.weekdayWindows),
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_parent_weekend),
            value = windowsLabel(remote.rules.weekendWindows),
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_parent_rest),
            value = stringResource(R.string.policy_parent_minutes, remote.rules.restMinutes),
        )
        PhoneSummaryRow(
            label = stringResource(R.string.policy_phone_pause_limit),
            value = stringResource(
                R.string.policy_parent_minutes,
                remote.rules.sessionScreenOffBufferMinutes,
            ),
        )
    }
}

@Composable
private fun PhoneSummaryRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        BasicText(
            label,
            style = Type.Body.copy(fontSize = 13.sp, color = PhoneParentColors.Secondary),
            modifier = Modifier.width(96.dp),
        )
        BasicText(
            value,
            style = Type.Body.copy(fontSize = 13.sp, lineHeight = 18.sp, color = PhoneParentColors.Ink),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PhoneEmptyState(
    title: String,
    body: String,
    action: String?,
    onAction: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(PhoneParentColors.SelectedTint),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.Shield, PhoneParentColors.Accent, 30.dp)
        }
        Spacer(Modifier.height(16.dp))
        BasicText(
            title,
            style = Type.Headline.copy(
                fontSize = 17.sp,
                color = PhoneParentColors.Ink,
                textAlign = TextAlign.Center,
            ),
        )
        Spacer(Modifier.height(8.dp))
        BasicText(
            body,
            style = Type.Body.copy(
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = PhoneParentColors.Secondary,
                textAlign = TextAlign.Center,
            ),
            modifier = Modifier.widthIn(max = 360.dp),
        )
        if (action != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            PhonePrimaryButton(label = action, onClick = onAction)
        }
    }
}

@Composable
private fun PhoneNotice(title: String, body: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(PhoneParentColors.Warning.copy(alpha = 0.10f))
            .padding(12.dp),
    ) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(PhoneParentColors.Warning),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            BasicText(
                title,
                style = Type.Body.copy(fontSize = 13.sp, color = PhoneParentColors.Warning),
            )
            Spacer(Modifier.height(2.dp))
            BasicText(
                body,
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = PhoneParentColors.Secondary,
                ),
            )
        }
    }
}

@Composable
private fun PhoneStatusChip(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        BasicText(
            text,
            style = Type.Caption.copy(fontSize = 11.sp, color = color),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhoneQrPlate(size: Dp, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .border(1.dp, PhoneParentColors.Divider, RoundedCornerShape(14.dp))
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PhoneStaticQr(size: Dp, drawable: Int, description: String) {
    PhoneQrPlate(size) {
        Image(
            painter = painterResource(drawable),
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun PhonePrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    !enabled -> PhoneParentColors.TrackOff
                    destructive -> PhoneParentColors.Danger
                    else -> PhoneParentColors.Accent
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = Type.Headline.copy(fontSize = 15.sp, color = Color.White),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhoneSecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PhoneParentColors.Tile)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = Type.Headline.copy(
                fontSize = 14.sp,
                color = if (enabled) PhoneParentColors.Ink else PhoneParentColors.Secondary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Light PIN gate: the same six-digit proof as the TV, laid out for touch. */
@Composable
internal fun PhoneParentPinGate(
    entered: String,
    error: Int?,
    verifying: Boolean,
    onDigit: (Char) -> Unit,
    onErase: () -> Unit,
    onClose: () -> Unit,
    onRecovery: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneParentColors.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneIconButton(
                icon = R.drawable.ic_up_back,
                description = stringResource(R.string.policy_phone_back),
                onClick = onClose,
            )
            Spacer(Modifier.width(4.dp))
            BasicText(
                stringResource(R.string.policy_parent_brand_title),
                style = Type.Headline.copy(fontSize = 20.sp, color = PhoneParentColors.Ink),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(36.dp))
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(PhoneParentColors.SelectedTint),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.Shield, PhoneParentColors.Accent, 30.dp)
            }
            Spacer(Modifier.height(18.dp))
            BasicText(
                stringResource(R.string.policy_parent_pin_prompt),
                style = Type.Headline.copy(
                    fontSize = 18.sp,
                    color = PhoneParentColors.Ink,
                    textAlign = TextAlign.Center,
                ),
            )
            Spacer(Modifier.height(20.dp))
            PhonePinDots(entered.length)
            Spacer(Modifier.height(10.dp))
            BasicText(
                error?.let { stringResource(it) } ?: " ",
                style = Type.Caption.copy(fontSize = 13.sp, color = PhoneParentColors.Danger),
            )
            Spacer(Modifier.height(16.dp))
            PhoneDigitPad(
                onDigit = onDigit,
                onErase = onErase,
                onClose = onClose,
                enabled = !verifying,
            )
            Spacer(Modifier.height(12.dp))
            PhoneTextButton(
                label = stringResource(R.string.policy_recovery_key),
                onClick = onRecovery,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun PhonePinDots(enteredLength: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        repeat(6) { index ->
            val filled = index < enteredLength
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(if (filled) PhoneParentColors.Ink else Color.Transparent)
                    .border(
                        1.5.dp,
                        if (filled) PhoneParentColors.Ink else PhoneParentColors.Secondary,
                        CircleShape,
                    ),
            )
        }
    }
}

@Composable
private fun PhoneDigitPad(
    onDigit: (Char) -> Unit,
    onErase: () -> Unit,
    onClose: () -> Unit,
    enabled: Boolean,
    // The gate sits on the light page (white keys); a dialog card is already white, so it
    // passes the gray tile color instead.
    keyBackground: Color = PhoneParentColors.Card,
) {
    val rows = listOf("123", "456", "789")
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { digit ->
                    PhoneKeyTile(
                        label = digit.toString(),
                        compact = false,
                        enabled = enabled,
                        background = keyBackground,
                        onClick = { onDigit(digit) },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PhoneKeyTile(
                label = stringResource(R.string.policy_parent_close),
                compact = true,
                enabled = enabled,
                background = keyBackground,
                onClick = onClose,
            )
            PhoneKeyTile(
                label = "0",
                compact = false,
                enabled = enabled,
                background = keyBackground,
                onClick = { onDigit('0') },
            )
            PhoneKeyTile(
                label = stringResource(R.string.policy_delete),
                compact = true,
                enabled = enabled,
                background = keyBackground,
                onClick = onErase,
            )
        }
    }
}

@Composable
private fun PhoneKeyTile(
    label: String,
    compact: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    background: Color = PhoneParentColors.Card,
) {
    Box(
        modifier = Modifier
            .size(width = 72.dp, height = 48.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = Type.Headline.copy(
                fontSize = if (compact) 12.sp else 20.sp,
                color = if (enabled) PhoneParentColors.Ink else PhoneParentColors.Secondary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhoneTextButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        BasicText(
            label,
            style = Type.Body.copy(fontSize = 13.sp, color = PhoneParentColors.Accent),
        )
    }
}

/** The light confirm used before turning child mode off; the PIN prompt follows if needed. */
@Composable
internal fun PhoneParentDisableDialog(
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(enabled = !busy) { onDismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .dismissOnTap { if (!busy) onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(PhoneParentColors.Card)
                .consumeTaps()
                .padding(20.dp),
        ) {
            BasicText(
                stringResource(R.string.policy_phone_disable_title),
                style = Type.Headline.copy(fontSize = 17.sp, color = PhoneParentColors.Ink),
            )
            Spacer(Modifier.height(10.dp))
            BasicText(
                stringResource(R.string.policy_phone_disable_body),
                style = Type.Body.copy(
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = PhoneParentColors.Secondary,
                ),
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhoneSecondaryButton(
                    label = stringResource(R.string.policy_phone_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                )
                PhonePrimaryButton(
                    label = stringResource(R.string.policy_phone_disable_confirm),
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    destructive = true,
                    enabled = !busy,
                )
            }
        }
    }
}

/** Length of the device admin PIN; mirrors DIALOG_PIN_LENGTH in PolicyPasswordDialogs.kt. */
private const val PHONE_INITIAL_PIN_LENGTH = 6

/**
 * PHONE-SEAM: the speech disclosure shown before the first child-mode enable, restyled as a
 * light card. Same strings, same default-on checkbox and the same continue/dismiss actions as
 * [PolicySpeechConsentDialog]; the decision still records the notice version upstream.
 */
@Composable
internal fun PhoneSpeechConsentDialog(
    onContinue: (useBing: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var useBing by remember { mutableStateOf(true) }

    BackHandler { onDismiss() }

    // Same pinned-action structure as the remote-management notice: long copy scrolls, the
    // cancel/continue pair stays visible without scrolling.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .dismissOnTap { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight - 48.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(PhoneParentColors.Card)
                .consumeTaps(),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(
                    stringResource(R.string.policy_v6_speech_consent_title),
                    style = Type.Headline.copy(
                        fontSize = 19.sp,
                        color = PhoneParentColors.Ink,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                BasicText(
                    stringResource(R.string.policy_v6_speech_consent_positioning),
                    style = Type.Caption.copy(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = PhoneParentColors.Warning,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                PhoneConsentPoint(stringResource(R.string.policy_v6_speech_consent_data))
                Spacer(Modifier.height(6.dp))
                PhoneConsentPoint(stringResource(R.string.policy_v6_speech_consent_stability))
                Spacer(Modifier.height(6.dp))
                PhoneConsentPoint(stringResource(R.string.policy_v6_speech_consent_personal))
                Spacer(Modifier.height(8.dp))
                BasicText(
                    stringResource(R.string.policy_v6_speech_consent_hint),
                    style = Type.Caption.copy(
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = PhoneParentColors.Secondary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(PhoneParentColors.Tile)
                        .border(
                            width = 1.dp,
                            color = PhoneParentColors.Divider,
                            shape = RoundedCornerShape(10.dp),
                        )
                        .clickable(role = Role.Checkbox) { useBing = !useBing }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                if (useBing) PhoneParentColors.Accent else Color.Transparent,
                            )
                            .border(
                                width = 1.5.dp,
                                color = if (useBing) {
                                    PhoneParentColors.Accent
                                } else {
                                    PhoneParentColors.Secondary.copy(alpha = 0.6f)
                                },
                                shape = RoundedCornerShape(5.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (useBing) {
                            BasicText(
                                "✓",
                                style = Type.Headline.copy(fontSize = 13.sp, color = Color.White),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    BasicText(
                        stringResource(R.string.policy_v6_speech_consent_toggle),
                        style = Type.Caption.copy(
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = PhoneParentColors.Ink,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Column(
                modifier = Modifier.padding(
                    start = 20.dp,
                    end = 20.dp,
                    top = 10.dp,
                    bottom = 20.dp,
                ),
            ) {
                PhoneConsentActionButton(
                    label = stringResource(R.string.policy_v6_speech_consent_cancel),
                    primary = false,
                    onClick = onDismiss,
                )
                Spacer(Modifier.height(10.dp))
                PhoneConsentActionButton(
                    label = stringResource(R.string.policy_v6_speech_consent_continue),
                    primary = true,
                    onClick = { onContinue(useBing) },
                )
            }
        }
    }
}

/**
 * PHONE-SEAM: the first-run device admin PIN setup, restyled as a light card. Same three steps
 * (enter, confirm, one-time recovery code), same strings and the same save callback as
 * [PolicyInitialPinDialog]; only the surface differs.
 */
@Composable
internal fun PhoneInitialPinDialog(
    onDismiss: () -> Unit,
    onSave: (pin: String, recoveryCode: String, onResult: (Boolean) -> Unit) -> Unit,
) {
    var step by remember { mutableStateOf(0) } // 0 PIN, 1 confirm, 2 recovery
    var entered by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf("") }
    var recoveryCode by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun advance(candidate: String) {
        when (step) {
            0 -> {
                firstPin = candidate
                entered = ""
                error = null
                step = 1
            }
            1 -> {
                if (candidate != firstPin) {
                    entered = ""
                    error = R.string.policy_setup_pin_mismatch
                } else {
                    entered = ""
                    error = null
                    recoveryCode = LocalRecovery.newCode()
                    step = 2
                }
            }
        }
    }

    fun type(digit: Char) {
        if (busy || step >= 2 || entered.length >= PHONE_INITIAL_PIN_LENGTH) return
        entered += digit
        error = null
        if (entered.length == PHONE_INITIAL_PIN_LENGTH) advance(entered)
    }

    fun erase() {
        if (!busy && step < 2 && entered.isNotEmpty()) {
            entered = entered.dropLast(1)
            error = null
        }
    }

    fun save() {
        if (busy) return
        busy = true
        error = null
        onSave(firstPin, recoveryCode) { ok ->
            busy = false
            if (!ok) error = R.string.policy_v6_save_failed
        }
    }

    BackHandler(enabled = !busy) { onDismiss() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .dismissOnTap { if (!busy) onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(PhoneParentColors.Card)
                .consumeTaps()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(
                stringResource(
                    when (step) {
                        0 -> R.string.policy_setup_pin_title
                        1 -> R.string.policy_setup_pin_again
                        else -> R.string.policy_setup_recovery_title
                    },
                ),
                style = Type.Headline.copy(
                    fontSize = 19.sp,
                    color = PhoneParentColors.Ink,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            BasicText(
                stringResource(
                    when (step) {
                        0 -> R.string.policy_setup_body
                        1 -> R.string.policy_setup_pin_again_hint
                        else -> R.string.policy_setup_recovery_body
                    },
                ),
                style = Type.Caption.copy(
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = PhoneParentColors.Secondary,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            if (step < 2) {
                PhonePinDots(entered.length)
                Spacer(Modifier.height(10.dp))
                BasicText(
                    error?.let { stringResource(it) } ?: " ",
                    style = Type.Caption.copy(
                        fontSize = 12.sp,
                        color = PhoneParentColors.Danger,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                PhoneDigitPad(
                    onDigit = ::type,
                    onErase = ::erase,
                    onClose = { if (!busy) onDismiss() },
                    enabled = !busy,
                    keyBackground = PhoneParentColors.Tile,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(PhoneParentColors.Tile)
                        .padding(vertical = 16.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        recoveryCode,
                        style = Type.Headline.copy(
                            fontSize = 26.sp,
                            color = PhoneParentColors.Accent,
                            textAlign = TextAlign.Center,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(10.dp))
                BasicText(
                    error?.let { stringResource(it) } ?: " ",
                    style = Type.Caption.copy(
                        fontSize = 12.sp,
                        color = PhoneParentColors.Danger,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                PhonePrimaryButton(
                    label = stringResource(R.string.policy_setup_recovery_saved),
                    onClick = ::save,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
            }
        }
    }
}

/**
 * PHONE-SEAM: the light remote-management notice. Same strings, same checkbox gate and the
 * same accept/dismiss actions as the TV glass dialog; only the surface is restyled to match
 * the phone parent center. The legal document opens as a light full-page reader underneath.
 */
@Composable
internal fun PhoneCloudConsentDialog(
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    var accepted by remember { mutableStateOf(false) }
    var showCheckError by remember { mutableStateOf(false) }
    var legalOpen by remember { mutableStateOf(false) }

    if (legalOpen) {
        PhoneLegalDocumentPage(onBack = { legalOpen = false })
        return
    }

    BackHandler { onDismiss() }

    fun toggleCheck() {
        accepted = !accepted
        if (accepted) showCheckError = false
    }

    // BoxWithConstraints caps the card at the window height: the notice is long, so the body
    // scrolls while the cancel/agree pair stays pinned and visible at a glance.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .dismissOnTap { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight - 48.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(PhoneParentColors.Card)
                .consumeTaps(),
        ) {
            val scrollState = rememberScrollState()
            Box(
                modifier = Modifier.weight(1f, fill = false),
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(
                    stringResource(R.string.policy_v6_consent_title),
                    style = Type.Headline.copy(
                        fontSize = 19.sp,
                        color = PhoneParentColors.Ink,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(5.dp))
                BasicText(
                    stringResource(R.string.policy_v6_consent_subtitle),
                    style = Type.Caption.copy(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = PhoneParentColors.Secondary,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                PhoneConsentMode(
                    title = stringResource(R.string.policy_v6_consent_local_title),
                    badge = stringResource(R.string.policy_v6_consent_local_badge),
                    body = stringResource(R.string.policy_v6_consent_local_body),
                    accent = PhoneParentColors.Success,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .height(1.dp)
                        .background(PhoneParentColors.Divider),
                )
                PhoneConsentMode(
                    title = stringResource(R.string.policy_v6_consent_remote_title),
                    badge = stringResource(R.string.policy_v6_consent_remote_badge),
                    body = stringResource(R.string.policy_v6_consent_remote_body),
                    accent = PhoneParentColors.Warning,
                )
                Spacer(Modifier.height(12.dp))
                BasicText(
                    stringResource(R.string.policy_v6_consent_body),
                    style = Type.Body.copy(
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = PhoneParentColors.Ink,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                PhoneConsentPoint(stringResource(R.string.policy_v6_consent_point_bind))
                Spacer(Modifier.height(4.dp))
                PhoneConsentPoint(stringResource(R.string.policy_v6_consent_point_unbind))
                Spacer(Modifier.height(10.dp))
                BasicText(
                    stringResource(R.string.policy_v6_consent_privacy),
                    style = Type.Caption.copy(
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = PhoneParentColors.Secondary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                BasicText(
                    stringResource(R.string.policy_v6_consent_provider),
                    style = Type.Caption.copy(
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = PhoneParentColors.Secondary,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(PhoneParentColors.Tile)
                        .border(
                            width = 1.dp,
                            color = if (showCheckError && !accepted) {
                                PhoneParentColors.Danger
                            } else {
                                PhoneParentColors.Divider
                            },
                            shape = RoundedCornerShape(10.dp),
                        )
                        .clickable(role = Role.Checkbox) { toggleCheck() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                if (accepted) PhoneParentColors.Accent else Color.Transparent,
                            )
                            .border(
                                width = 1.5.dp,
                                color = if (accepted) {
                                    PhoneParentColors.Accent
                                } else {
                                    PhoneParentColors.Secondary.copy(alpha = 0.6f)
                                },
                                shape = RoundedCornerShape(5.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (accepted) {
                            BasicText(
                                "✓",
                                style = Type.Headline.copy(fontSize = 13.sp, color = Color.White),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    BasicText(
                        stringResource(R.string.policy_v6_consent_checkbox),
                        style = Type.Caption.copy(
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = PhoneParentColors.Ink,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
                BasicText(
                    if (showCheckError) {
                        stringResource(R.string.policy_v6_consent_need_check)
                    } else {
                        " "
                    },
                    style = Type.Caption.copy(fontSize = 11.sp, color = PhoneParentColors.Danger),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 5.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { legalOpen = true }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        "›",
                        style = Type.Body.copy(fontSize = 14.sp, color = PhoneParentColors.Warning),
                    )
                    Spacer(Modifier.width(8.dp))
                    BasicText(
                        stringResource(R.string.policy_v6_consent_legal_open),
                        style = Type.Caption.copy(
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = PhoneParentColors.Accent,
                            textDecoration = TextDecoration.Underline,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            // Fade the body's bottom edge while more content is below, so rows are not
            // sliced mid-glyph at the scroll viewport.
            if (scrollState.maxValue > scrollState.value) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(16.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, PhoneParentColors.Card),
                            ),
                        ),
                )
            }
            }
            Column(
                modifier = Modifier.padding(
                    start = 20.dp,
                    end = 20.dp,
                    top = 10.dp,
                    bottom = 20.dp,
                ),
            ) {
                PhoneConsentActionButton(
                    label = stringResource(R.string.policy_v6_consent_cancel),
                    primary = false,
                    onClick = onDismiss,
                )
                Spacer(Modifier.height(10.dp))
                PhoneConsentActionButton(
                    label = stringResource(R.string.policy_v6_consent_agree),
                    primary = true,
                    onClick = {
                        if (!accepted) {
                            showCheckError = true
                        } else {
                            onAccept()
                        }
                    },
                )
            }
        }
    }
}

/** One side of the local/remote comparison, in the phone page's light tokens. */
@Composable
private fun PhoneConsentMode(
    title: String,
    badge: String,
    body: String,
    accent: Color,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                title,
                style = Type.Headline.copy(fontSize = 14.sp, color = PhoneParentColors.Ink),
            )
            Spacer(Modifier.width(8.dp))
            BasicText(
                badge,
                style = Type.Caption.copy(fontSize = 10.sp, color = accent),
            )
        }
        Spacer(Modifier.height(3.dp))
        BasicText(
            body,
            style = Type.Caption.copy(
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = PhoneParentColors.Secondary,
            ),
        )
    }
}

/** One boundary rule, matching the TV copy but in the light palette. */
@Composable
private fun PhoneConsentPoint(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        BasicText(
            "•",
            style = Type.Body.copy(fontSize = 12.sp, color = PhoneParentColors.Warning),
        )
        Spacer(Modifier.width(7.dp))
        BasicText(
            text,
            style = Type.Body.copy(
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = PhoneParentColors.Ink,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

/** Full-width light action button; two lines allowed so no locale label is cut off. */
@Composable
private fun PhoneConsentActionButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (primary) PhoneParentColors.Accent else PhoneParentColors.Tile,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = Type.Headline.copy(
                fontSize = if (primary) 15.sp else 14.sp,
                color = if (primary) Color.White else PhoneParentColors.Ink,
                textAlign = TextAlign.Center,
            ),
            maxLines = 2,
        )
    }
}

/**
 * PHONE-SEAM: light full-page reader for the same offline legal asset the TV dialog renders.
 * Touch scrolling is the WebView's own; there is no remote-key plumbing on this surface.
 */
@Composable
private fun PhoneLegalDocumentPage(onBack: () -> Unit) {
    BackHandler { onBack() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneParentColors.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneIconButton(
                icon = R.drawable.ic_up_back,
                description = stringResource(R.string.policy_phone_back),
                onClick = onBack,
            )
            Spacer(Modifier.width(4.dp))
            BasicText(
                stringResource(R.string.policy_v6_legal_title),
                style = Type.Headline.copy(
                    fontSize = 18.sp,
                    lineHeight = 22.sp,
                    color = PhoneParentColors.Ink,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                BasicText(
                    stringResource(R.string.policy_v6_legal_note),
                    style = Type.Caption.copy(
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = PhoneParentColors.Secondary,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                BasicText(
                    stringResource(R.string.policy_v6_legal_version),
                    style = Type.Caption.copy(
                        fontSize = 11.sp,
                        color = PhoneParentColors.Secondary,
                    ),
                )
            }
            Spacer(Modifier.height(10.dp))
            AndroidView(
                factory = { context -> buildLegalDocumentView(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White),
                onRelease = { view ->
                    if (view is WebView) {
                        view.stopLoading()
                        view.loadUrl("about:blank")
                        view.destroy()
                    }
                },
            )
        }
    }
}