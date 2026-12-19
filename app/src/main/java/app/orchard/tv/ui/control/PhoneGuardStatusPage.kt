package app.orchard.tv.ui.control

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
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
import app.orchard.tv.HomeViewModel
import app.orchard.tv.R
import app.orchard.tv.guard.BackgroundStartSelfTest
import app.orchard.tv.guard.GuardForegroundService
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.owner.UninstallProtectionActivity
import app.orchard.tv.phone.compat.BackgroundPopupRequirement
import app.orchard.tv.phone.compat.BackgroundPopupState
import app.orchard.tv.phone.compat.PowerSaveGuard
import app.orchard.tv.phone.compat.PowerSaveState
import app.orchard.tv.phone.compat.SettingsRoute
import app.orchard.tv.phone.nav.NavigationMode
import app.orchard.tv.phone.nav.PhoneNavigation
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.ui.phone.PhoneLightColors
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "PhoneGuardStatus"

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
    var micGranted by remember { mutableStateOf(recordAudioGranted(context)) }
    // Same single entry point as the read-aloud page: the first taps ask the system, and only a
    // "don't ask again" grant goes to app settings (the dialog no longer appears by then).
    var micDenied by remember { mutableStateOf(false) }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGranted = granted
        if (!granted) micDenied = true
    }
    var installAllowed by remember { mutableStateOf(installAppsAllowed(context)) }
    // GuardHealth can be structurally equal after a manual settings change (for example only the
    // quick-settings tile list moved), so the page-local reads below also key on this tick.
    var refreshTick by remember { mutableIntStateOf(0) }
    val recheck = {
        refreshTick += 1
        micGranted = recordAudioGranted(context)
        installAllowed = installAppsAllowed(context)
        vm.refreshGuardHealth()
    }

    LaunchedEffect(Unit) { vm.refreshGuardHealth() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) recheck()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val open: (Intent) -> Unit = { intent ->
        vm.whenUnlocked { openSettings(context, intent) }
    }
    val health = vm.guardHealth
    val ownerLevel = remember(refreshTick) { OwnerStatus.level(context) }
    val powerSave = remember(health, refreshTick) { PowerSaveGuard(context).read() }
    val guard = remember { SystemProbe.guardSettingsIntent(context) }
    val home = remember { SystemProbe.homeSettingsIntent(context) }
    val revival = remember { SystemProbe.revivalSettingsIntent(context) }
    val usage = remember { GuardHealth.usageAccessSettingsIntent(context) }
    val overlay = remember { GuardHealth.overlaySettingsIntent(context) }
    val notificationsPage = remember { GuardHealth.notificationSettingsIntent(context) }
    val batteryPage = remember { GuardHealth.batterySettingsIntent(context) }
    val navigationPage = remember { PhoneNavigation.settingsIntent(context) }
    // Re-read the vendor table and the background-pop-up grant on every resume: the parent may
    // have changed the switch on the page they were just sent to.
    val vendor = rememberPhoneVendorState(refreshTick)
    val checking = vm.guardHealthChecking

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneLightColors.Background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .fillMaxHeight(),
        ) {
            PhoneStatusHeader(
                onBack = onBack,
                refreshEnabled = !checking,
                onRefresh = recheck,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            ) {
                PhoneSummaryCard(vm)
                Spacer(Modifier.height(14.dp))
                PhoneStatusCard(stringResource(R.string.cc_status_group_home)) {
                    val homeGood = health?.homeReady
                    val homeValue = when {
                        health == null -> stringResource(R.string.cc_status_unknown)
                        health.homeDefault == true -> stringResource(R.string.cc_status_home_default)
                        health.guardRunning -> stringResource(R.string.cc_status_home_guarded)
                        else -> stringResource(R.string.cc_status_home_missing)
                    }
                    PhoneStatusRow(
                        glyph = Glyph.Home,
                        title = stringResource(R.string.cc_status_default_home),
                        value = homeValue,
                        tone = toneOf(homeGood),
                        onClick = home?.takeIf { health?.homeDefault != true }?.let { intent ->
                            { open(intent) }
                        },
                    )

                    val guardValue = when {
                        health == null -> stringResource(R.string.cc_status_unknown)
                        health.guardRunning -> stringResource(R.string.cc_status_running)
                        !health.accessibilityOn || !health.guardListed ->
                            stringResource(R.string.cc_status_off)
                        else -> stringResource(R.string.cc_status_not_running)
                    }
                    PhoneStatusRow(
                        glyph = Glyph.Shield,
                        title = stringResource(R.string.cc_status_guard),
                        value = guardValue,
                        tone = toneOf(health?.guardRunning),
                        onClick = guard?.let { intent -> { open(intent) } },
                    )

                    val navigation = health?.navigation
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
                            ?.takeIf { health != null && navigation?.threeButton != true }
                            ?.let { intent -> { open(intent) } },
                        hint = stringResource(R.string.cc_status_navigation_hint)
                            .takeIf { health != null && navigation?.threeButton != true },
                    )

                    val revivalValue = when (health?.revival) {
                        true -> stringResource(R.string.cc_status_on)
                        false -> stringResource(R.string.cc_status_off)
                        null -> stringResource(R.string.cc_status_unknown)
                    }
                    PhoneStatusRow(
                        glyph = Glyph.Moon,
                        title = stringResource(R.string.cc_setup_revival),
                        value = revivalValue,
                        tone = toneOf(health?.revival),
                        onClick = revival?.let { intent -> { open(intent) } },
                        showDivider = false,
                    )
                }
                Spacer(Modifier.height(14.dp))
                PhoneKeepAliveCard(
                    vendor = vendor,
                    health = health,
                    onOpen = open,
                    refreshTick = refreshTick,
                )
                Spacer(Modifier.height(14.dp))
                PhoneStatusCard(stringResource(R.string.cc_status_group_permissions)) {
                    val notifications = health?.notifications
                    PhoneStatusRow(
                        glyph = Glyph.Info,
                        title = stringResource(R.string.cc_status_notifications),
                        value = onOffValue(notifications),
                        tone = toneOf(notifications),
                        onClick = notificationsPage?.takeIf { notifications != true }?.let { intent ->
                            { open(intent) }
                        },
                        hint = stringResource(R.string.cc_status_notifications_hint)
                            .takeIf { notifications == false },
                    )

                    val foreground = health?.foregroundService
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
                    )

                    val battery = health?.batteryExempt
                    PhoneStatusRow(
                        glyph = Glyph.Gear,
                        title = stringResource(R.string.cc_status_battery),
                        value = when (battery) {
                            true -> stringResource(R.string.cc_status_battery_exempt)
                            false -> stringResource(R.string.cc_status_battery_restricted)
                            null -> stringResource(R.string.cc_status_unknown)
                        },
                        tone = toneOf(battery),
                        onClick = batteryPage?.takeIf { battery != true }?.let { intent ->
                            { open(intent) }
                        },
                        hint = stringResource(R.string.cc_status_battery_hint)
                            .takeIf { battery == false },
                    )

                    val usageAccess = health?.usageAccess
                    PhoneStatusRow(
                        glyph = Glyph.Check,
                        title = stringResource(R.string.cc_status_usage),
                        value = onOffValue(usageAccess),
                        tone = toneOf(usageAccess),
                        onClick = usage?.let { intent -> { open(intent) } },
                    )

                    val overlayGranted = health?.overlay
                    PhoneStatusRow(
                        glyph = Glyph.Sun,
                        title = stringResource(R.string.cc_status_overlay),
                        value = onOffValue(overlayGranted),
                        tone = toneOf(overlayGranted),
                        onClick = overlay?.takeIf { overlayGranted != true }?.let { intent ->
                            { open(intent) }
                        },
                    )

                    val installSettings = remember { unknownAppSourcesIntent(context) }
                    PhoneStatusRow(
                        glyph = Glyph.Download,
                        title = stringResource(R.string.cc_status_install_apps),
                        value = onOffValue(installAllowed),
                        tone = toneOf(installAllowed),
                        onClick = installSettings?.takeIf { !installAllowed }?.let { intent ->
                            { open(intent) }
                        },
                        hint = stringResource(R.string.cc_status_install_apps_hint)
                            .takeIf { !installAllowed },
                    )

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
                                    open(appDetailsIntent(context))
                                } else {
                                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        } else {
                            null
                        },
                        hint = stringResource(R.string.cc_status_microphone_hint)
                            .takeIf { !micGranted },
                    )

                    PhonePowerSaveStatusRow(powerSave.state, showDivider = false)
                }
                Spacer(Modifier.height(14.dp))
                PhoneStatusCard(stringResource(R.string.cc_status_group_extra)) {
                    PhoneStatusRow(
                        glyph = Glyph.Shield,
                        title = stringResource(R.string.super_control_title),
                        value = when (ownerLevel) {
                            OwnerStatus.Level.NONE ->
                                stringResource(R.string.super_control_status_none)
                            OwnerStatus.Level.ADMIN ->
                                stringResource(R.string.super_control_status_admin)
                            OwnerStatus.Level.PROFILE_OWNER ->
                                stringResource(R.string.super_control_status_profile)
                            OwnerStatus.Level.DEVICE_OWNER ->
                                stringResource(R.string.super_control_status_owner)
                        },
                        tone = toneOf(
                            ownerLevel == OwnerStatus.Level.PROFILE_OWNER ||
                                ownerLevel == OwnerStatus.Level.DEVICE_OWNER,
                        ),
                        onClick = {
                            vm.whenUnlocked {
                                openSettings(
                                    context,
                                    Intent(context, UninstallProtectionActivity::class.java),
                                )
                            }
                        },
                        hint = stringResource(R.string.super_control_summary),
                        showDivider = false,
                    )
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
                Spacer(Modifier.height(14.dp))
                PhoneRecheckButton(checking = checking, onClick = recheck)
            }
        }
    }
}

@Composable
private fun PhoneStatusHeader(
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
        PhoneRoundIconButton(
            icon = R.drawable.ic_up_back,
            description = stringResource(R.string.policy_phone_back),
            onClick = onBack,
        )
        Spacer(Modifier.width(4.dp))
        BasicText(
            stringResource(R.string.cc_status_title),
            style = Type.Headline.copy(fontSize = 20.sp, color = PhoneLightColors.Ink),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        PhoneRoundIconButton(
            icon = R.drawable.ic_up_refresh,
            description = stringResource(R.string.cc_status_recheck),
            enabled = refreshEnabled,
            onClick = onRefresh,
        )
    }
}

@Composable
private fun PhoneRoundIconButton(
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
                if (enabled) PhoneLightColors.Ink
                else PhoneLightColors.Secondary.copy(alpha = 0.35f),
            ),
        )
    }
}

/** The headline: how far Home is from coming back after standby, plus the page's one-line rule. */
@Composable
private fun PhoneSummaryCard(vm: HomeViewModel) {
    val health = vm.guardHealth
    val (tone, glyph, title) = when {
        vm.guardHealthRepairing ->
            Triple(PhoneLightColors.Warning, Glyph.Power, stringResource(R.string.cc_status_repairing))
        health == null ->
            Triple(PhoneLightColors.Secondary, Glyph.Info, stringResource(R.string.cc_status_checking))
        health.healthy ->
            Triple(PhoneLightColors.Success, Glyph.Check, stringResource(R.string.cc_status_summary_ok))
        health.issues > 0 -> Triple(
            PhoneLightColors.Warning,
            Glyph.Shield,
            stringResource(R.string.cc_status_summary_issue, health.issues),
        )
        else -> Triple(
            PhoneLightColors.Secondary,
            Glyph.Info,
            stringResource(R.string.cc_status_summary_unknown),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PhoneLightColors.Card)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(tone.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(glyph, tone, 22.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(
                title,
                style = Type.Headline.copy(fontSize = 17.sp, color = PhoneLightColors.Ink),
            )
            Spacer(Modifier.height(4.dp))
            BasicText(
                stringResource(R.string.cc_status_hint),
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = PhoneLightColors.Secondary,
                ),
            )
        }
    }
}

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
    onClick: (() -> Unit)? = null,
    hint: String? = null,
    showDivider: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneRowGlyph(glyph, tone)
            Spacer(Modifier.width(12.dp))
            BasicText(
                title,
                style = Type.Body.copy(fontSize = 16.sp, color = PhoneLightColors.Ink),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            PhoneStatusPill(value, tone)
            if (onClick != null) {
                Spacer(Modifier.width(4.dp))
                Image(
                    painter = painterResource(R.drawable.ic_up_chevron),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    colorFilter = ColorFilter.tint(PhoneLightColors.Secondary),
                )
            }
        }
        if (hint != null) {
            BasicText(
                hint,
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = PhoneLightColors.Secondary,
                ),
                modifier = Modifier.padding(start = 58.dp, end = 16.dp, bottom = 10.dp),
            )
        }
        if (showDivider) CardDivider(start = 58.dp)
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
 * measured settings page plus the vendor's own manual steps; a vendor permission (Huawei) is the
 * one state that really reads. Unknown is never painted green.
 */
@Composable
private fun PhoneKeepAliveCard(
    vendor: PhoneVendorState,
    health: GuardHealth?,
    onOpen: (Intent) -> Unit,
    refreshTick: Int,
) {
    PhoneStatusCard(stringResource(R.string.cc_status_group_keepalive)) {
        CardCaption(stringResource(R.string.cc_status_keepalive_hint), top = 4)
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
                PhoneStatusRow(
                    glyph = Glyph.Power,
                    title = stringResource(R.string.cc_status_autostart),
                    value = stringResource(R.string.cc_status_needs_confirm),
                    tone = PhoneLightColors.Warning,
                    onClick = autostart?.let { route -> { onOpen(route.intent) } },
                )
                PhoneManualSteps(vendor.autostartSteps)
                PhoneAutostartGuide(vendor.profile.vendor.id)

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
        Image(
            painter = painterResource(drawableId),
            contentDescription = stringResource(step.caption),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { enlarged = entry },
        )
    }
    enlarged?.let { (step, drawableId) ->
        Dialog(
            onDismissRequest = { enlarged = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .clickable { enlarged = null },
                contentAlignment = Alignment.Center,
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
    Row(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PhoneLightColors.Accent.copy(alpha = 0.12f))
            .clickable(role = Role.Button) {
                val activity = context.findActivity() ?: return@clickable
                BackgroundStartSelfTest.start(activity)
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            stringResource(R.string.cc_status_selftest),
            style = Type.Body.copy(fontSize = 14.sp, color = PhoneLightColors.Accent),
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

@Composable
private fun PhonePowerSaveStatusRow(state: PowerSaveState, showDivider: Boolean) {
    val context = LocalContext.current
    val value: Int = when (state) {
        PowerSaveState.BLOCKED -> R.string.cc_status_power_save_tile_blocked
        PowerSaveState.TILE_PRESENT -> R.string.cc_status_power_save_tile_present
        PowerSaveState.NEEDS_PERMISSION -> R.string.cc_status_power_save_needs_permission
        PowerSaveState.GUARD_OFF -> R.string.cc_status_power_save_guard_off
        PowerSaveState.NO_TILE -> R.string.cc_status_power_save_no_tile
        PowerSaveState.UNKNOWN -> R.string.cc_status_unknown
    }
    val good: Boolean? = when (state) {
        PowerSaveState.BLOCKED -> true
        PowerSaveState.TILE_PRESENT, PowerSaveState.NEEDS_PERMISSION -> false
        else -> null
    }
    val hint: String? = when (state) {
        PowerSaveState.BLOCKED -> null
        PowerSaveState.TILE_PRESENT ->
            stringResource(R.string.cc_status_power_save_hint_tile_present)
        PowerSaveState.NEEDS_PERMISSION ->
            stringResource(R.string.cc_status_power_save_hint_needs_permission, context.packageName)
        PowerSaveState.GUARD_OFF ->
            stringResource(R.string.cc_status_power_save_hint_guard_off)
        PowerSaveState.NO_TILE ->
            stringResource(R.string.cc_status_power_save_hint_no_tile)
        PowerSaveState.UNKNOWN ->
            stringResource(R.string.cc_status_power_save_hint_unknown)
    }
    PhoneStatusRow(
        glyph = Glyph.Power,
        title = stringResource(R.string.cc_status_power_save),
        value = stringResource(value),
        tone = toneOf(good),
        hint = hint,
        showDivider = showDivider,
    )
}

@Composable
private fun PhoneRecheckButton(checking: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (checking) PhoneLightColors.Accent.copy(alpha = 0.45f)
                else PhoneLightColors.Accent,
            )
            .clickable(enabled = !checking, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_up_refresh),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(Color.White),
        )
        Spacer(Modifier.width(8.dp))
        BasicText(
            stringResource(
                if (checking) R.string.cc_status_checking else R.string.cc_status_recheck,
            ),
            style = Type.Body.copy(fontSize = 15.sp, color = Color.White),
        )
    }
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

private fun installAppsAllowed(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
    return context.packageManager.canRequestPackageInstalls()
}

private fun unknownAppSourcesIntent(context: Context): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    return Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
    )
}

private fun openSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Log.e(TAG, "could not open the system settings page", e)
        Toast.makeText(context, R.string.cc_status_page_open_failed, Toast.LENGTH_SHORT).show()
    }
}