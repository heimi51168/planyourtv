package app.orchard.tv.ui.control

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.BuildConfig
import app.orchard.tv.HomeViewModel
import app.orchard.tv.R
import app.orchard.tv.guard.GuardStatusEvaluator
import app.orchard.tv.guard.GuardStatusKind
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.guard.PhoneDebuggingGuard
import app.orchard.tv.phone.guard.PhonePermissionChecks
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.ui.phone.PhoneLightColors
import app.orchard.tv.ui.phone.PhonePageHeader
import app.orchard.tv.ui.phone.PhonePressable
import app.orchard.tv.ui.phoneBottomSafeInset
import app.orchard.tv.ui.policy.PHONE_MENU_EXIT_PATH
import app.orchard.tv.ui.policy.PHONE_MENU_QR_PATH
import app.orchard.tv.ui.policy.ParentCenterQrHint
import app.orchard.tv.ui.policy.PhoneMenuPathIcon
import app.orchard.tv.ui.policy.PhonePrimaryButton
import app.orchard.tv.ui.policy.parentQrVisible
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Type
import app.orchard.tv.update.Updates
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * PHONE-SEAM: the phone control center is a full light page, matching the parent center, status
 * check and personalization pages, instead of the old half-width popup. One scaffold and one set
 * of cards serve all session states; the top-left back arrow returns to the desktop.
 */
internal enum class PhoneChildPanelMode { LOCKED, TIMING, STUDY }

private val PhoneRowBlue = PhoneLightColors.Accent
private val PhoneRowGreen = PhoneLightColors.Success
private val PhoneRowOrange = Color(0xFFE07B00)
private val PhoneRowPurple = Color(0xFF5856D6)
private val PhoneGearBackground = Color(0xFFECECEF)
private val PhoneGearInk = Color(0xFF4A4D55)
private val PhoneInfoCard = Color(0xFFEEF6FF)
private val PhoneInfoCardStroke = Color(0xFFB8D8FF)
private val PhoneInfoCardTitle = Color(0xFF145A9E)
private val PhoneInfoCardBody = Color(0xFF3A678F)

private const val PHONE_LOCK_ICON_PATH =
    "M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12" +
        "c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6" +
        "c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z"
private const val PHONE_CLOCK_ICON_PATH =
    "M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zM12 20" +
        "c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8zm.5-13H11v6l5.25 3.15.75-1.23-4.5-2.67z"
private const val PHONE_REFRESH_ICON_PATH =
    "M17.65 6.35A7.958 7.958 0 0 0 12 4a8 8 0 1 0 7.73 10h-2.08A6 6 0 1 1 12 6c1.66 0 3.14.69 4.22 1.78" +
        "L13 11h7V4l-2.35 2.35z"

private enum class PhoneCardTone { NEUTRAL, OK, WARN, INFO }

/**
 * The phone control center in parent mode and while child mode is temporarily exited. Both
 * parent states keep entries for Personalize, Parent Center and the status check, plus the
 * always-present Version & Upgrade card; only the state card and its Enter child mode button
 * differ.
 */
@Composable
internal fun PhoneControlParentPage(
    vm: HomeViewModel,
    onBack: () -> Unit,
    onPersonalize: () -> Unit,
    onOpenParentCenter: () -> Unit,
    onOpenStatusCheck: () -> Unit,
    onOpenUpdate: () -> Unit,
    onOpenSettings: () -> Unit,
    onEnterChildMode: () -> Unit,
) {
    val overrideActive = rememberParentOverrideActive()
    val context = LocalContext.current
    val health = vm.guardHealth
    val statusKey = health to vm.guardHealthChecking to vm.guardHealthRepairing
    val ownerLevel = remember(statusKey) { OwnerStatus.level(context) }
    val installAllowed = remember(statusKey) { PhonePermissionChecks.installAllowed(context) }
    val micGranted = remember(statusKey) { PhonePermissionChecks.micGranted(context) }
    val debuggingClosed = remember(statusKey) { PhoneDebuggingGuard.read(context).closed }
    val guardStatus = GuardStatusEvaluator.evaluate(
        phone = true,
        health = health,
        ownerLevel = ownerLevel,
        installAllowed = installAllowed,
        micGranted = micGranted,
        debuggingClosed = debuggingClosed,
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
    val guardGlyph = when (guardStatus.kind) {
        GuardStatusKind.OK -> Glyph.Check
        GuardStatusKind.WARN -> Glyph.Shield
        GuardStatusKind.REPAIRING -> Glyph.Power
        GuardStatusKind.CHECKING, GuardStatusKind.UNKNOWN -> Glyph.Info
    }
    val guardTone = when (guardStatus.kind) {
        GuardStatusKind.OK -> PhoneLightColors.Success
        GuardStatusKind.WARN, GuardStatusKind.REPAIRING -> PhoneLightColors.Warning
        GuardStatusKind.CHECKING, GuardStatusKind.UNKNOWN -> PhoneLightColors.Secondary
    }
    val latest = Updates.available
    val updatePill = when {
        latest != null -> stringResource(R.string.cc_phone_update_pill) to PhoneRowPurple
        Updates.checkFailed -> stringResource(R.string.cc_phone_check_failed) to PhoneLightColors.Warning
        else -> stringResource(R.string.cc_about_latest) to PhoneLightColors.Success
    }
    LaunchedEffect(Unit) {
        Updates.checkIfStale(maxAgeMs = Updates.CONTROL_CENTER_MAX_AGE_MS)
    }
    PhoneControlScaffold(
        title = stringResource(R.string.cc_title),
        onBack = onBack,
        trailing = { PhoneSettingsTrailing(onClick = onOpenSettings) },
    ) {
        if (overrideActive) {
            PhoneStateCard(
                tone = PhoneCardTone.WARN,
                title = stringResource(R.string.cc_phone_paused),
                subtitle = stringResource(R.string.cc_phone_paused_sub),
                icon = { GlyphIcon(Glyph.Shield, Color.White, 22.dp) },
                extra = {
                    PhonePrimaryButton(
                        label = stringResource(R.string.cc_enter_child_mode),
                        onClick = onEnterChildMode,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
            )
        } else {
            PhoneStateCard(
                tone = PhoneCardTone.NEUTRAL,
                title = stringResource(R.string.cc_phone_parent_mode),
                subtitle = stringResource(R.string.cc_phone_parent_mode_sub),
                icon = { GlyphIcon(Glyph.Shield, Color.White, 22.dp) },
            )
        }
        PhoneControlCard {
            PhoneControlRow(
                title = stringResource(R.string.cc_parent_control),
                icon = { color, size -> PhoneMenuPathIcon(PHONE_MENU_QR_PATH, color, size) },
                tone = PhoneRowGreen,
                onClick = onOpenParentCenter,
            )
            PhoneControlDivider()
            PhoneControlRow(
                title = stringResource(R.string.cc_status_title),
                icon = { color, size -> GlyphIcon(guardGlyph, color, size) },
                tone = guardTone,
                pill = guardSummary,
                pillTone = guardTone,
                onClick = onOpenStatusCheck,
            )
            PhoneControlDivider()
            PhoneControlRow(
                title = stringResource(R.string.cc_personalize),
                icon = { color, size -> GlyphIcon(Glyph.Photo, color, size) },
                tone = PhoneRowBlue,
                onClick = onPersonalize,
            )
        }
        PhoneControlCard {
            PhoneControlRow(
                title = stringResource(R.string.cc_phone_version_upgrade),
                subtitle = stringResource(
                    R.string.cc_phone_current_version_sub,
                    BuildConfig.VERSION_NAME,
                ),
                icon = { color, size -> GlyphIcon(Glyph.Download, color, size) },
                tone = PhoneRowPurple,
                pill = updatePill.first,
                pillTone = updatePill.second,
                onClick = onOpenUpdate,
            )
        }
    }
}

/**
 * The phone control center while the child owns the desktop: locked (waiting for the parent),
 * an active timed session, or study focus. It carries no settings gear and no update entry.
 * [canExit] is false when the page is reached without the lock screen's PIN flow.
 */
@Composable
internal fun PhoneControlChildPage(
    mode: PhoneChildPanelMode,
    onBack: () -> Unit,
    onPersonalize: () -> Unit,
    onExit: () -> Unit,
    onOpenParentCenter: () -> Unit,
    canExit: Boolean = true,
    canPersonalize: Boolean = true,
) {
    PhoneControlScaffold(
        title = stringResource(R.string.cc_title),
        onBack = onBack,
    ) {
        PhoneChildStateCard(mode)
        if (canPersonalize || canExit) {
            PhoneControlCard {
                if (canPersonalize) {
                    PhoneControlRow(
                        title = stringResource(R.string.cc_personalize),
                        icon = { color, size -> GlyphIcon(Glyph.Photo, color, size) },
                        tone = PhoneRowBlue,
                        onClick = onPersonalize,
                    )
                }
                if (canPersonalize && canExit) PhoneControlDivider()
                if (canExit) {
                    when (mode) {
                        PhoneChildPanelMode.LOCKED -> PhoneControlRow(
                            title = stringResource(R.string.policy_exit_child_mode),
                            subtitle = stringResource(R.string.cc_phone_exit_pin_sub),
                            icon = { color, size ->
                                PhoneMenuPathIcon(PHONE_MENU_EXIT_PATH, color, size)
                            },
                            tone = PhoneRowOrange,
                            showChevron = false,
                            onClick = onExit,
                        )
                        PhoneChildPanelMode.TIMING -> PhoneControlRow(
                            title = stringResource(R.string.policy_exit_timer),
                            subtitle = stringResource(R.string.policy_exit_timer_body),
                            icon = { color, size -> GlyphIcon(Glyph.Power, color, size) },
                            tone = PhoneRowOrange,
                            showChevron = false,
                            onClick = onExit,
                        )
                        PhoneChildPanelMode.STUDY -> PhoneControlRow(
                            title = stringResource(R.string.policy_study_exit),
                            icon = { color, size -> GlyphIcon(Glyph.Kids, color, size) },
                            tone = PhoneRowOrange,
                            showChevron = false,
                            onClick = onExit,
                        )
                    }
                }
            }
        }
        if (parentQrVisible()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(PhoneLightColors.Card)
                    .padding(16.dp),
            ) {
                ParentCenterQrHint(
                    load = true,
                    compact = false,
                    onLight = true,
                    onClick = onOpenParentCenter,
                )
                Spacer(Modifier.height(6.dp))
                BasicText(
                    stringResource(R.string.cc_phone_qr_tap_hint),
                    style = Type.Caption.copy(
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = PhoneLightColors.Secondary,
                    ),
                )
            }
        } else {
            PhoneControlCard {
                PhoneControlRow(
                    title = stringResource(R.string.cc_parent_control),
                    icon = { color, size -> PhoneMenuPathIcon(PHONE_MENU_QR_PATH, color, size) },
                    tone = PhoneRowGreen,
                    onClick = onOpenParentCenter,
                )
            }
        }
    }
}

/**
 * The phone Version & Upgrade page reached from the parent states' card. It keeps the same
 * update engine as the TV page (Updates), with a light layout and no TV-only QR code.
 */
@Composable
internal fun PhoneUpdatePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(Updates.checking) }
    var checkFailed by remember { mutableStateOf(Updates.checkFailed) }
    val checkNow: () -> Unit = {
        if (!checking) {
            checking = true
            checkFailed = false
            Updates.checkIfStale(force = true)
            scope.launch {
                delay(120)
                while (Updates.checking) delay(150)
                checking = false
                checkFailed = Updates.checkFailed
            }
        }
    }
    LaunchedEffect(Unit) {
        Updates.checkIfStale(maxAgeMs = Updates.CONTROL_CENTER_MAX_AGE_MS)
        if (Updates.notes.isEmpty()) Updates.loadNotes()
    }
    val latest = Updates.available
    val canInstall = remember { Updates.canInstall(context) }
    val installState = Updates.install
    val installLabel = when (installState) {
        is Updates.Install.Downloading ->
            stringResource(R.string.cc_update_downloading, (installState.fraction * 100).toInt())
        Updates.Install.Waiting -> stringResource(R.string.cc_update_waiting)
        else -> stringResource(R.string.cc_update_install)
    }
    val installMessage = when (installState) {
        is Updates.Install.Downloading ->
            stringResource(R.string.cc_update_downloading, (installState.fraction * 100).toInt())
        Updates.Install.Waiting -> stringResource(R.string.cc_update_waiting)
        Updates.Install.Opened -> stringResource(R.string.cc_update_opened)
        Updates.Install.NeedsPermission -> stringResource(R.string.cc_update_permission)
        Updates.Install.NeedsStoragePermission ->
            stringResource(R.string.cc_update_storage_permission)
        is Updates.Install.Failed -> stringResource(
            when (installState.reason) {
                Updates.Failure.Download -> R.string.cc_update_failed_download
                Updates.Failure.Blocked -> R.string.cc_update_failed_blocked
                Updates.Failure.NotOfficial -> R.string.cc_update_failed_signature
                Updates.Failure.NotNewer -> R.string.cc_update_failed_older
            },
        )
        Updates.Install.Idle -> null
    }
    PhoneControlScaffold(
        title = stringResource(R.string.cc_phone_version_upgrade),
        onBack = onBack,
        onRefresh = checkNow,
        refreshEnabled = !checking,
        refreshDescription = stringResource(R.string.cc_phone_check_update),
    ) {
        when {
            latest != null -> PhoneStateCard(
                tone = PhoneCardTone.INFO,
                title = stringResource(R.string.cc_update_available, latest),
                subtitle = stringResource(
                    R.string.cc_phone_update_sub,
                    BuildConfig.VERSION_NAME,
                ),
                icon = { GlyphIcon(Glyph.Download, Color.White, 22.dp) },
                extra = {
                    if (canInstall) {
                        PhonePrimaryButton(
                            label = installLabel,
                            onClick = { Updates.install(context) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (installMessage != null) {
                        BasicText(
                            installMessage,
                            style = Type.Caption.copy(
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = PhoneInfoCardBody,
                            ),
                        )
                    }
                },
            )
            checking -> PhoneStateCard(
                tone = PhoneCardTone.NEUTRAL,
                title = stringResource(R.string.cc_status_checking),
                subtitle = stringResource(
                    R.string.cc_phone_current_version_sub,
                    BuildConfig.VERSION_NAME,
                ),
                icon = {
                    PhoneMenuPathIcon(PHONE_REFRESH_ICON_PATH, Color.White, 22.dp)
                },
            )
            checkFailed -> PhoneStateCard(
                tone = PhoneCardTone.WARN,
                title = stringResource(R.string.cc_phone_check_failed),
                subtitle = stringResource(
                    R.string.cc_phone_current_version_sub,
                    BuildConfig.VERSION_NAME,
                ),
                icon = { GlyphIcon(Glyph.Info, Color.White, 22.dp) },
            )
            else -> PhoneStateCard(
                tone = PhoneCardTone.OK,
                title = stringResource(R.string.cc_phone_latest_version),
                subtitle = stringResource(
                    R.string.cc_phone_current_version_sub,
                    BuildConfig.VERSION_NAME,
                ),
                icon = { GlyphIcon(Glyph.Check, Color.White, 22.dp) },
            )
        }
        PhoneControlCard {
            PhoneControlRow(
                title = stringResource(R.string.cc_phone_check_update),
                subtitle = if (checking) {
                    stringResource(R.string.cc_status_checking)
                } else {
                    stringResource(R.string.cc_phone_check_update_sub)
                },
                icon = { color, size -> PhoneMenuPathIcon(PHONE_REFRESH_ICON_PATH, color, size) },
                tone = PhoneRowBlue,
                enabled = !checking,
                onClick = checkNow,
            )
            PhoneControlDivider()
            PhoneControlRow(
                title = stringResource(R.string.cc_phone_current_version),
                value = BuildConfig.VERSION_NAME,
                icon = { color, size -> GlyphIcon(Glyph.Info, color, size) },
                tone = PhoneLightColors.Secondary,
                showChevron = false,
            )
        }
        val notes = Updates.notes
        if (notes.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(PhoneLightColors.Card)
                    .padding(16.dp),
            ) {
                notes.forEachIndexed { index, release ->
                    if (index > 0) Spacer(Modifier.height(10.dp))
                    BasicText(
                        stringResource(R.string.cc_update_notes, release.version),
                        style = Type.Headline.copy(fontSize = 15.sp, color = PhoneLightColors.Ink),
                    )
                    release.changes.forEach { line ->
                        Row(Modifier.padding(top = 4.dp)) {
                            BasicText(
                                "•",
                                style = Type.Caption.copy(
                                    fontSize = 12.sp,
                                    color = PhoneLightColors.Secondary,
                                ),
                                modifier = Modifier.width(10.dp),
                            )
                            BasicText(
                                line,
                                style = Type.Caption.copy(
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = PhoneLightColors.Secondary,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneControlScaffold(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    refreshEnabled: Boolean = false,
    refreshDescription: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // A touch page never routes BACK through the TV key catcher, so the page itself owns it.
    BackHandler { onBack() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneLightColors.Background)
            .padding(bottom = phoneBottomSafeInset()),
    ) {
        PhonePageHeader(
            title = title,
            onBack = onBack,
            trailing = trailing,
            refreshEnabled = refreshEnabled,
            refreshDescription = refreshDescription,
            onRefresh = onRefresh,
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
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun PhoneSettingsTrailing(onClick: () -> Unit) {
    val description = stringResource(R.string.cc_settings)
    PhonePressable(
        onClick = onClick,
        role = Role.Button,
        contentDescription = description,
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(PhoneGearBackground),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.Gear, PhoneGearInk, 19.dp)
        }
    }
}

@Composable
private fun PhoneChildStateCard(mode: PhoneChildPanelMode) {
    when (mode) {
        PhoneChildPanelMode.LOCKED -> PhoneStateCard(
            tone = PhoneCardTone.OK,
            title = stringResource(R.string.cc_phone_locked),
            subtitle = stringResource(R.string.cc_phone_locked_sub),
            icon = { PhoneMenuPathIcon(PHONE_LOCK_ICON_PATH, Color.White, 22.dp) },
        )
        PhoneChildPanelMode.TIMING -> {
            val state by remember { PolicyModeCoordinator.state }.collectAsState()
            val remaining = state.effectiveRemainingSeconds.coerceAtLeast(0L)
            val total = state.totalSeconds.coerceAtLeast(0L)
            PhoneStateCard(
                tone = PhoneCardTone.OK,
                title = stringResource(R.string.cc_phone_timing),
                subtitle = stringResource(
                    R.string.cc_phone_timing_sub,
                    phoneDurationText(remaining),
                ),
                icon = { PhoneMenuPathIcon(PHONE_CLOCK_ICON_PATH, Color.White, 22.dp) },
                extra = { PhoneTimingProgress(remaining, total) },
            )
        }
        PhoneChildPanelMode.STUDY -> {
            val state by remember { PolicyModeCoordinator.state }.collectAsState()
            val round = state.studyRound
            PhoneStateCard(
                tone = PhoneCardTone.OK,
                title = stringResource(R.string.cc_phone_study),
                subtitle = round?.let {
                    stringResource(
                        R.string.cc_phone_study_sub,
                        phoneDurationText(it.remainingSeconds.coerceAtLeast(0L)),
                    )
                },
                icon = { GlyphIcon(Glyph.Kids, Color.White, 22.dp) },
            )
        }
    }
}

@Composable
private fun PhoneTimingProgress(remainingSeconds: Long, totalSeconds: Long) {
    if (totalSeconds <= 0L) return
    val total = totalSeconds
    val remaining = remainingSeconds.coerceIn(0L, total)
    val fraction = (remaining.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val used = (total - remaining).coerceAtLeast(0L)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(PhoneLightColors.Success.copy(alpha = 0.18f)),
        ) {
            if (fraction > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(PhoneLightColors.Success),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        BasicText(
            stringResource(
                R.string.cc_phone_timing_progress,
                phoneDurationText(used),
                phoneDurationText(total),
            ),
            style = Type.Caption.copy(fontSize = 12.sp, color = PhoneLightColors.SuccessCardBody),
            maxLines = 1,
        )
    }
}

@Composable
private fun PhoneStateCard(
    tone: PhoneCardTone,
    title: String,
    subtitle: String?,
    icon: @Composable () -> Unit,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val background = when (tone) {
        PhoneCardTone.NEUTRAL -> PhoneLightColors.Card
        PhoneCardTone.OK -> PhoneLightColors.SuccessCard
        PhoneCardTone.WARN -> PhoneLightColors.WarningCard
        PhoneCardTone.INFO -> PhoneInfoCard
    }
    val stroke = when (tone) {
        PhoneCardTone.NEUTRAL -> PhoneLightColors.Divider
        PhoneCardTone.OK -> PhoneLightColors.SuccessCardStroke
        PhoneCardTone.WARN -> PhoneLightColors.WarningCardStroke
        PhoneCardTone.INFO -> PhoneInfoCardStroke
    }
    val titleColor = when (tone) {
        PhoneCardTone.NEUTRAL -> PhoneLightColors.Ink
        PhoneCardTone.OK -> PhoneLightColors.SuccessCardTitle
        PhoneCardTone.WARN -> PhoneLightColors.Warning
        PhoneCardTone.INFO -> PhoneInfoCardTitle
    }
    val bodyColor = when (tone) {
        PhoneCardTone.NEUTRAL -> PhoneLightColors.Secondary
        PhoneCardTone.OK -> PhoneLightColors.SuccessCardBody
        PhoneCardTone.WARN -> PhoneLightColors.WarningCardBody
        PhoneCardTone.INFO -> PhoneInfoCardBody
    }
    val iconBackground = when (tone) {
        PhoneCardTone.NEUTRAL -> PhoneLightColors.Success
        PhoneCardTone.OK -> PhoneLightColors.Success
        PhoneCardTone.WARN -> PhoneLightColors.Warning
        PhoneCardTone.INFO -> PhoneLightColors.Accent
    }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(background)
            .border(1.dp, stroke, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(iconBackground),
                contentAlignment = Alignment.Center,
            ) {
                icon()
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                BasicText(
                    title,
                    style = Type.Headline.copy(fontSize = 17.sp, color = titleColor),
                )
                if (!subtitle.isNullOrEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    BasicText(
                        subtitle,
                        style = Type.Caption.copy(
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = bodyColor,
                        ),
                    )
                }
            }
        }
        extra?.invoke(this)
    }
}

@Composable
private fun PhoneControlCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PhoneLightColors.Card),
        content = content,
    )
}

@Composable
private fun PhoneControlDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 58.dp)
            .height(1.dp)
            .background(PhoneLightColors.Divider),
    )
}

@Composable
private fun PhoneControlRow(
    title: String,
    icon: @Composable (Color, Dp) -> Unit,
    tone: Color,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    pill: String? = null,
    pillTone: Color = tone,
    value: String? = null,
    showChevron: Boolean = true,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(tone.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                icon(tone, 17.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                BasicText(
                    title,
                    style = Type.Body.copy(fontSize = 16.sp, color = PhoneLightColors.Ink),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    BasicText(
                        subtitle,
                        style = Type.Caption.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = PhoneLightColors.Secondary,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (pill != null) {
                Spacer(Modifier.width(8.dp))
                BasicText(
                    pill,
                    style = Type.Caption.copy(fontSize = 11.sp, color = pillTone),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(pillTone.copy(alpha = 0.12f))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
            if (value != null) {
                Spacer(Modifier.width(8.dp))
                BasicText(
                    value,
                    style = Type.Body.copy(fontSize = 14.sp, color = PhoneLightColors.Secondary),
                    maxLines = 1,
                )
            }
            if (onClick != null && showChevron) {
                Spacer(Modifier.width(4.dp))
                Image(
                    painter = painterResource(R.drawable.ic_up_chevron),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    colorFilter = ColorFilter.tint(PhoneLightColors.Secondary),
                )
            }
        }
    }
    if (onClick != null) {
        PhonePressable(
            onClick = onClick,
            enabled = enabled,
            role = Role.Button,
            modifier = modifier.fillMaxWidth(),
        ) {
            content()
        }
    } else {
        Box(modifier.fillMaxWidth()) {
            content()
        }
    }
}

/** Formats a duration the same way the lock screen and parent center do. */
@Composable
private fun phoneDurationText(seconds: Long): String {
    val totalMinutes = ((seconds.coerceAtLeast(0L) + 59L) / 60L).toInt()
    if (totalMinutes <= 0) return stringResource(R.string.policy_lock_detail_under_minute)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 ->
            stringResource(R.string.policy_duration_hours_minutes, hours, minutes)
        hours > 0 -> stringResource(R.string.policy_duration_hours, hours)
        else -> stringResource(R.string.policy_duration_minutes, minutes)
    }
}
