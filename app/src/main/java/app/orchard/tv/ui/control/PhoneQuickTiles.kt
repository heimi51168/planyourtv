package app.orchard.tv.ui.control

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.HomeViewModel
import app.orchard.tv.R
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.PhoneNetworkControls
import app.orchard.tv.system.PhoneScreenControls
import app.orchard.tv.system.PhoneTorch
import app.orchard.tv.system.Sounds
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.phonePanelContentWidth
import app.orchard.tv.ui.phoneQuickTileWidth
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type

/**
 * The phone's quick-entry row: network, mobile data, Bluetooth, rotation lock and the torch, as
 * one row of round buttons with the state line under each label. Parent and child panels share
 * the same row, so the two surfaces read alike and a child's lock panel keeps every control the
 * disabled quick-settings shade would otherwise provide.
 *
 * Wi-Fi, mobile data and Bluetooth open their system settings pages, which the child guard
 * already lets through; rotation lock and the torch are direct switches. A tile whose feature is
 * on (Wi-Fi enabled, mobile data enabled, Bluetooth enabled, rotation locked, torch lit) is drawn
 * with the blue active circle, whatever the tap does. Every read is refreshed when the activity
 * resumes (returning from one of those pages), and an unreadable state simply leaves its line out
 * rather than guessing. TV panels never build this row.
 */
@Composable
internal fun PhoneQuickTiles(
    vm: HomeViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick += 1
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val net = vm.network
    val wifiOn = remember(tick, net) { PhoneNetworkControls.isWifiEnabled(context) }
    val hasMobileData = remember(tick) {
        PhoneNetworkControls.hasMobileData(context) && PhoneNetworkControls.mobileDataSettingsAction(context) != null
    }
    val mobileDataOn = remember(tick, hasMobileData) {
        if (hasMobileData) PhoneNetworkControls.isMobileDataEnabled(context) else null
    }
    val hasBluetooth = remember { PhoneNetworkControls.hasBluetooth(context) }
    val bluetoothOn = remember(tick, hasBluetooth) {
        if (hasBluetooth) PhoneNetworkControls.isBluetoothEnabled(context) else null
    }
    val canWriteRotation = remember { PhoneScreenControls.canWrite(context) }
    var rotationLocked by remember { mutableStateOf(PhoneScreenControls.rotationLocked(context)) }
    DisposableEffect(tick) {
        rotationLocked = PhoneScreenControls.rotationLocked(context)
        onDispose { }
    }

    val torchId = remember { PhoneTorch.cameraId(context) }
    var torchOn by remember { mutableStateOf(false) }
    DisposableEffect(torchId) {
        val cm = PhoneTorch.cameraManager(context)
        var callback: CameraManager.TorchCallback? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && cm != null && torchId != null) {
            val cb = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == torchId) torchOn = enabled
                }

                override fun onTorchModeUnavailable(cameraId: String) {
                    if (cameraId == torchId) torchOn = false
                }
            }
            callback = cb
            runCatching { cm.registerTorchCallback(cb, null) }
                .onFailure { DiagLog.e("torch: registerTorchCallback failed", it) }
        }
        onDispose {
            val cb = callback
            if (cb != null && cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching { cm.unregisterTorchCallback(cb) }
            }
        }
    }

    val netSub = when {
        net.kind == NetKind.Wifi -> net.name ?: stringResource(R.string.cc_state_connected)
        net.kind == NetKind.Ethernet -> stringResource(R.string.net_ethernet)
        wifiOn == false -> stringResource(R.string.cc_state_off)
        wifiOn == true -> stringResource(R.string.net_offline)
        else -> null
    }
    val wifiGlyph = if (net.kind == NetKind.Wifi || wifiOn != false) Glyph.Wifi else Glyph.Offline
    val mobileDataAction = remember(tick, hasMobileData) {
        if (hasMobileData) PhoneNetworkControls.mobileDataSettingsAction(context) else null
    }
    val mobileSub = when (mobileDataOn) {
        true -> stringResource(R.string.cc_status_on)
        false -> stringResource(R.string.cc_state_off)
        null -> null
    }
    val bluetoothSub = when (bluetoothOn) {
        true -> stringResource(R.string.cc_status_on)
        false -> stringResource(R.string.cc_state_off)
        null -> null
    }
    val rotationSub = when {
        !canWriteRotation -> stringResource(R.string.cc_unavailable)
        rotationLocked == null -> null
        rotationLocked == true -> stringResource(R.string.cc_locked)
        else -> stringResource(R.string.cc_follow_rotate_short)
    }
    val torchFailed = stringResource(R.string.cc_unavailable)
    // PHONE-SEAM: the column width follows the panel content width (five tiles fill it, capped
    // at 60dp) so a narrow phone never overflows and a 360dp+ phone gets the larger circle.
    val tileWidth = phoneQuickTileWidth(phonePanelContentWidth())
    val circleSize = (tileWidth - 8.dp).coerceAtMost(52.dp)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        PhoneQuickTile(
            glyph = wifiGlyph,
            label = stringResource(R.string.cc_network),
            sub = netSub,
            active = wifiOn == true || net.kind != NetKind.Offline,
            level = if (net.kind == NetKind.Wifi) net.level else 1f,
            width = tileWidth,
            circleSize = circleSize,
        ) { openPhoneSettings(context, Settings.ACTION_WIFI_SETTINGS) }

        if (hasMobileData && mobileDataAction != null) {
            PhoneQuickTile(
                glyph = Glyph.DataArrows,
                label = stringResource(R.string.cc_mobile_data),
                sub = mobileSub,
                active = mobileDataOn == true,
                width = tileWidth,
                circleSize = circleSize,
            ) { openPhoneSettings(context, mobileDataAction) }
        }

        if (hasBluetooth) {
            PhoneQuickTile(
                glyph = Glyph.Bluetooth,
                label = stringResource(R.string.cc_bluetooth),
                sub = bluetoothSub,
                active = bluetoothOn == true,
                width = tileWidth,
                circleSize = circleSize,
            ) { openPhoneSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS) }
        }

        PhoneQuickTile(
            glyph = Glyph.LockRotation,
            label = stringResource(R.string.cc_screen_lock),
            sub = rotationSub,
            active = rotationLocked == true,
            enabled = canWriteRotation,
            width = tileWidth,
            circleSize = circleSize,
        ) {
            if (canWriteRotation) {
                val next = !(rotationLocked ?: false)
                if (PhoneScreenControls.setRotationLocked(context, next)) {
                    rotationLocked = next
                } else {
                    rotationLocked = PhoneScreenControls.rotationLocked(context)
                    Toast.makeText(context, R.string.cc_rotation_lock_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }

        if (torchId != null) {
            PhoneQuickTile(
                glyph = Glyph.Flashlight,
                label = stringResource(R.string.cc_flashlight),
                sub = if (torchOn) stringResource(R.string.cc_status_on) else stringResource(R.string.cc_state_off),
                active = torchOn,
                width = tileWidth,
                circleSize = circleSize,
            ) {
                if (PhoneTorch.setTorch(context, torchId, !torchOn)) {
                    torchOn = !torchOn
                } else {
                    Toast.makeText(context, torchFailed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

/** Opens a system settings page the child guard already lets through; failure is spoken. */
private fun openPhoneSettings(context: Context, action: String) {
    runCatching {
        val intent = PhoneNetworkControls.childSettingsIntent(context, action)
        PhoneNetworkControls.beginChildSettingsVisit(context, action)
        context.startActivity(intent)
    }.onFailure {
        DiagLog.e("system settings page $action did not open", it)
        Toast.makeText(context, R.string.cc_settings_unavailable, Toast.LENGTH_SHORT).show()
    }
}

/**
 * One round quick tile: the circle over an 11.5 sp label and its optional 10.5 sp state line
 * (the circle is 52 dp on a full-width phone panel, a little smaller on a narrow one).
 * The circle carries the state: blue with a white glyph while the feature is on, white with a dark
 * glyph while it is off. A phone has no remote focus, so a tile keeps no focused plate or focus
 * growth; only the finger's press gives a small scale feedback.
 */
@Composable
private fun PhoneQuickTile(
    glyph: Glyph,
    label: String,
    sub: String?,
    width: Dp,
    circleSize: Dp,
    active: Boolean = false,
    enabled: Boolean = true,
    level: Float = 1f,
    onClick: () -> Unit,
) {
    val click by rememberUpdatedState(onClick)
    val reduced = LocalReducedMotion.current
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (reduced) 1f else if (pressed) 0.94f else 1f,
        animationSpec = if (pressed) tween(100, easing = Motion.EaseOut) else spring(dampingRatio = 1f, stiffness = 520f),
        label = "quick-tile-press",
    )
    val bg by animateColorAsState(
        if (active) Palette.Blue else Palette.Focus,
        tween(140, easing = Motion.EaseOut),
        label = "quick-tile-bg",
    )
    val glyphColor = if (active) Palette.Label else Palette.OnFocus
    val subColor = if (active) Palette.Label.copy(alpha = 0.72f) else Palette.SecondaryLabel
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(width)
            .graphicsLayer {
                alpha = if (enabled) 1f else 0.38f
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = {
                        Sounds.select()
                        click()
                    },
                )
            }
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
                onClick(label = label) {
                    if (enabled) {
                        click()
                        true
                    } else {
                        false
                    }
                }
            },
    ) {
        Box(
            Modifier.size(circleSize).clip(CircleShape).drawBehind { drawRect(bg) },
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(glyph, glyphColor, circleSize * 0.46f, level = level)
        }
        Spacer(Modifier.height(7.dp))
        BasicText(
            label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = Type.Caption.copy(
                color = Palette.Label,
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
            ),
        )
        if (sub != null) {
            BasicText(
                sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = Type.Caption.copy(
                    color = subColor,
                    fontSize = 10.5.sp,
                    textAlign = TextAlign.Center,
                ),
            )
        }
    }
}

/** The round settings gear at the phone Control Center's top-right (replaces the old button row). */
@Composable
internal fun PhoneHeaderGear(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Pressable(onClick = onClick, modifier = modifier, focusedScale = 1.1f) { state ->
        val bg by animateColorAsState(
            if (state.focused) Palette.Focus else Palette.Fill,
            tween(140, easing = Motion.EaseOut),
            label = "phone-gear-bg",
        )
        Box(
            Modifier.size(38.dp).clip(CircleShape).drawBehind { drawRect(bg) },
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.Gear, if (state.focused) Palette.OnFocus else Palette.Label, 20.dp)
        }
    }
}
