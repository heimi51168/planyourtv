package app.orchard.tv.ui.phone

import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.owner.OwnerBridgeProbe
import app.orchard.tv.R
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.OutputDevice
import app.orchard.tv.system.PhoneNetworkControls
import app.orchard.tv.system.PhoneQuickControls
import app.orchard.tv.system.PhoneScreenControls
import app.orchard.tv.system.PhoneTorch
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.system.VolumeStatus
import app.orchard.tv.ui.components.consumeTaps
import app.orchard.tv.ui.components.smoothBackground
import app.orchard.tv.ui.components.smoothBorder
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// Vivo OriginOS quick-panel palette: translucent white plates on a neutral gray glass veil,
// selected tiles in the system blue, and white iconography / labels.
private val QuickPanelCard = Color.White.copy(alpha = 0.045f)
private val QuickPanelRim = Color.White.copy(alpha = 0.20f)
private val QuickPanelInk = Color.White
private val QuickPanelInkSecondary = Color.White.copy(alpha = 0.72f)
private val QuickPanelCircleOff = Color.White.copy(alpha = 0.18f)
private val QuickPanelCircleRim = Color.White.copy(alpha = 0.24f)
private val QuickPanelBlue = Color(0xFF3F92FF)
private val QuickPanelSliderBg = Color.White.copy(alpha = 0.16f)
private val QuickPanelSliderRim = Color.White.copy(alpha = 0.24f)
private val QuickPanelSliderFill = Color(0xFFFAFAFC)
private val QuickPanelSliderIcon = Color(0xFF3A3A3C)
private val QuickPanelSliderText = Color(0xFF141416)
private val QuickPanelFallback = Color(0xFF8E8E90)
private const val SCREENSHOT_PATH =
    "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zm0 2v14h14V5H5z" +
        "m3 9h8v2H8v-2zm0-4h8v2H8v-2z"
private val SCREENSHOT_PATHS = listOf(SCREENSHOT_PATH)
private val VIVO_DATA_PATHS = listOf(
    "M7.4 3H10v11.6h2.6L8.7 21.5 4.8 14.6h2.6V3z",
    "M14 21h2.6V9.4h2.6L15.3 2.5 11.4 9.4H14V21z",
)
private const val PANEL_ANIM_MS = 180

/**
 * The child-mode quick panel drawn in the guard's accessibility overlay window. Phone and tablet
 * share the same 360dp phone layout (reference: Honor phone 118); on a tablet [phoneQuickPanelSpec]
 * only anchors the block to the right edge. A downward pull from the top edge follows the finger
 * ([reveal] 0..1); an upward swipe on the open panel lifts it under the finger and closes it past
 * a threshold. There is no close button: tapping the scrim or swiping up closes the panel.
 *
 * Wi-Fi, mobile data and Bluetooth open the child-safe system settings pages, rotation lock and
 * the torch switch directly, and brightness / volume are absolute sliders on the right half.
 * Screenshot is a text hint only. TV builds never compose this panel.
 */
@Composable
internal fun PhoneQuickPanelContent(
    windowWidthPx: Int,
    windowHeightPx: Int,
    topInsetPx: Int,
    reveal: () -> Float,
    backdrop: () -> ImageBitmap?,
    onPanelHeight: (Float) -> Unit,
    onHide: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val densityScale = density.density
    val windowWidthDp = with(density) { windowWidthPx.toDp() }
    val windowHeightDp = with(density) { windowHeightPx.toDp() }
    val topInsetDp = with(density) { topInsetPx.toDp() }
    val spec = remember(windowWidthDp, windowHeightDp) { phoneQuickPanelSpec(windowWidthDp, windowHeightDp) }
    val fallbackHeightPx = remember(topInsetPx, densityScale) {
        phoneQuickPanelEstimatedHeightPx(topInsetPx, densityScale)
    }

    var measuredHeightPx by remember { mutableFloatStateOf(0f) }
    var reportedHeightPx by remember { mutableFloatStateOf(-1f) }
    var dismissPx by remember { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }
    val totalHeightPx = if (measuredHeightPx > 0f) measuredHeightPx else fallbackHeightPx
    val scope = rememberCoroutineScope()

    var network by remember { mutableStateOf(runCatching { SystemProbe.network(context) }.getOrElse {
        DiagLog.e("quick panel: network read failed", it); app.orchard.tv.system.NetworkStatus()
    }) }
    var wifiOn by remember { mutableStateOf(PhoneNetworkControls.isWifiEnabled(context)) }
    val hasMobileData = remember { PhoneNetworkControls.hasMobileData(context) }
    val mobileDataAction = remember(hasMobileData) {
        if (hasMobileData) PhoneNetworkControls.mobileDataSettingsAction(context) else null
    }
    var mobileDataOn by remember {
        mutableStateOf(if (hasMobileData) PhoneNetworkControls.isMobileDataEnabled(context) else null)
    }
    val hasBluetooth = remember { PhoneNetworkControls.hasBluetooth(context) }
    var bluetoothOn by remember {
        mutableStateOf(if (hasBluetooth) PhoneNetworkControls.isBluetoothEnabled(context) else null)
    }
    val canWriteRotation = remember { PhoneScreenControls.canWrite(context) }
    var rotationLocked by remember { mutableStateOf(PhoneScreenControls.rotationLocked(context)) }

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
                .onFailure { DiagLog.e("quick panel: registerTorchCallback failed", it) }
        }
        onDispose {
            val cb = callback
            if (cb != null && cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching { cm.unregisterTorchCallback(cb) }
            }
        }
    }

    var canWriteBrightness by remember { mutableStateOf(PhoneScreenControls.canWrite(context)) }
    val showsVolume = remember { OutputDevice.showsVolume(context) }
    var brightness by remember { mutableStateOf(PhoneQuickControls.brightness(context)) }
    var volume by remember { mutableStateOf(if (showsVolume) PhoneQuickControls.volume(context) else VolumeStatus()) }
    var brightnessDragging by remember { mutableStateOf(false) }
    var volumeDragging by remember { mutableStateOf(false) }
    var pendingBrightness by remember { mutableFloatStateOf(-1f) }
    var lastBrightnessWrite by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        if (!PhoneScreenControls.canWrite(context)) {
            // A ROM can drop WRITE_SETTINGS after an update or reboot; when Shizuku is running
            // this re-asserts the shell grants so the brightness slider recovers without an
            // adb step. Throttled inside the bridge; a no-op when Shizuku is unavailable.
            OwnerBridgeProbe.startCommonPermissions(context)
        }
        while (isActive) {
            delay(500)
            network = runCatching { SystemProbe.network(context) }.getOrElse {
                DiagLog.e("quick panel: network read failed", it)
                network
            }
            wifiOn = PhoneNetworkControls.isWifiEnabled(context)
            if (hasMobileData) mobileDataOn = PhoneNetworkControls.isMobileDataEnabled(context)
            if (hasBluetooth) bluetoothOn = PhoneNetworkControls.isBluetoothEnabled(context)
            canWriteBrightness = PhoneScreenControls.canWrite(context)
            if (canWriteRotation) rotationLocked = PhoneScreenControls.rotationLocked(context)
            if (!brightnessDragging) brightness = PhoneQuickControls.brightness(context)
            if (!volumeDragging && showsVolume) volume = PhoneQuickControls.volume(context)
        }
    }

    fun openChildSettings(action: String) {
        onHide()
        runCatching {
            val intent = PhoneNetworkControls.childSettingsIntent(context, action)
            PhoneNetworkControls.beginChildSettingsVisit(context, action)
            context.startActivity(intent)
        }.onFailure {
            DiagLog.e("quick panel: settings page $action did not open", it)
            Toast.makeText(context, R.string.cc_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun writeBrightness(fraction: Float) {
        val applied = PhoneQuickControls.setBrightness(context, fraction)
        if (applied != null) {
            brightness = applied
        } else {
            brightness = PhoneQuickControls.brightness(context)
            Toast.makeText(context, R.string.cc_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    val wifiSub = when {
        network.kind == NetKind.Wifi -> network.name ?: stringResource(R.string.cc_state_connected)
        network.kind == NetKind.Ethernet -> stringResource(R.string.net_ethernet)
        wifiOn == false -> stringResource(R.string.cc_state_off)
        wifiOn == true -> stringResource(R.string.net_offline)
        else -> null
    }
    val wifiActive = wifiOn == true || network.kind != NetKind.Offline
    val wifiGlyph = if (network.kind == NetKind.Wifi || wifiOn != false) Glyph.Wifi else Glyph.Offline
    val wifiLevel = if (network.kind == NetKind.Wifi) network.level else 1f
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
    val torchSub = if (torchOn) stringResource(R.string.cc_status_on) else stringResource(R.string.cc_state_off)

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(totalHeightPx, closing) {
                if (closing || totalHeightPx <= 0f) return@pointerInput
                val samples = ArrayDeque<Pair<Long, Float>>()
                fun addSample(timeMs: Long, y: Float) {
                    samples.addLast(timeMs to y)
                    while (samples.size > 2 && timeMs - samples.first().first > 100L) {
                        samples.removeFirst()
                    }
                }
                fun upwardVelocityPxPerSec(): Float {
                    if (samples.size < 2) return 0f
                    val first = samples.first()
                    val last = samples.last()
                    val dt = last.first - first.first
                    if (dt <= 0L) return 0f
                    // Screen y grows downward; an upward swipe has negative velocity.
                    return -(last.second - first.second) * 1000f / dt
                }
                suspend fun settle(target: Float, then: (() -> Unit)? = null) {
                    closing = true
                    animate(
                        initialValue = dismissPx,
                        targetValue = target,
                        animationSpec = tween(durationMillis = PANEL_ANIM_MS, easing = Motion.EaseOut),
                    ) { value, _ -> dismissPx = value }
                    closing = false
                    then?.invoke()
                }
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        if (!closing) {
                            samples.clear()
                            addSample(SystemClock.uptimeMillis(), offset.y)
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        if (closing) return@detectVerticalDragGestures
                        change.consume()
                        addSample(change.uptimeMillis, change.position.y)
                        dismissPx = (dismissPx - dragAmount).coerceIn(0f, totalHeightPx)
                    },
                    onDragEnd = {
                        if (!closing) {
                            val shouldClose = phoneQuickPanelCloseOnRelease(
                                liftPx = dismissPx,
                                upwardVelocityPxPerSec = upwardVelocityPxPerSec(),
                                panelHeightPx = totalHeightPx,
                                density = densityScale,
                            )
                            scope.launch {
                                if (shouldClose) settle(totalHeightPx) { onHide() }
                                else settle(0f)
                            }
                        }
                    },
                    onDragCancel = {
                        if (!closing) scope.launch { settle(0f) }
                    },
                )
            }
    ) {
        val image = backdrop()
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val lifted = (dismissPx / totalHeightPx).coerceIn(0f, 1f)
                    alpha = reveal() * (1f - lifted)
                },
        ) {
            if (image != null) {
                // Already blurred and graded as a wallpaper-tinted frosted glass (see
                // PhoneQuickPanelBackdrop), so no flat veil is layered on top.
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // The screenshot could not be captured: an opaque neutral frosted surface keeps
                // the wallpaper from showing through sharply.
                Box(Modifier.fillMaxSize().background(QuickPanelFallback))
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { onHide() } },
        )

        val panelAlign = if (spec.tablet) Alignment.TopEnd else Alignment.TopStart
        val widthModifier = if (spec.tablet) {
            Modifier.padding(end = PhoneQuickPanelLayout.margin).width(spec.panelWidth)
        } else {
            Modifier.fillMaxWidth().padding(horizontal = PhoneQuickPanelLayout.margin)
        }
        Column(
            Modifier
                .align(panelAlign)
                .then(widthModifier)
                .graphicsLayer {
                    translationY = -(1f - reveal()) * totalHeightPx - dismissPx
                }
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        val height = size.height.toFloat()
                        measuredHeightPx = height
                        if (abs(height - reportedHeightPx) >= 0.5f) {
                            reportedHeightPx = height
                            onPanelHeight(height)
                        }
                    }
                }
        ) {
            Column(
                Modifier
                    .then(
                        if (spec.tablet) Modifier.width(spec.contentWidth)
                        else Modifier.fillMaxWidth(),
                    )
                    .padding(top = topInsetDp + PhoneQuickPanelLayout.topGap)
                    .consumeTaps()
            ) {
                Box(
                    Modifier.fillMaxWidth().height(PhoneQuickPanelLayout.headerHeight),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicText(
                        stringResource(R.string.cc_title),
                        style = Type.Title.copy(
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.2.sp,
                            color = Palette.Label,
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.35f),
                                offset = Offset(0f, 2f),
                                blurRadius = 8f,
                            ),
                        ),
                    )
                }

                // Four large tiles per row, matching the vivo quick panel proportions: Wi-Fi and
                // mobile data use circles, Bluetooth and flashlight use rounded squares.
                QuickCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = PhoneQuickPanelLayout.rowGap)
                        .height(PhoneQuickPanelLayout.quickCardHeight),
                    verticalPadding = 10.dp,
                    horizontalPadding = 14.dp,
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        QuickTile(
                            shape = CircleShape,
                            label = stringResource(R.string.cc_wireless_network),
                            sub = wifiSub,
                            active = wifiActive,
                            icon = { color, iconSize ->
                                GlyphIcon(wifiGlyph, color, iconSize, level = wifiLevel)
                            },
                            onClick = { openChildSettings(Settings.ACTION_WIFI_SETTINGS) },
                        )
                        if (hasMobileData && mobileDataAction != null) {
                            QuickTile(
                                shape = CircleShape,
                                label = stringResource(R.string.cc_mobile_data),
                                sub = mobileSub,
                                active = mobileDataOn == true,
                                icon = { color, iconSize ->
                                    QuickPanelVectorIcon(VIVO_DATA_PATHS, color, iconSize)
                                },
                                onClick = { openChildSettings(mobileDataAction) },
                            )
                        }
                        if (hasBluetooth) {
                            QuickTile(
                                shape = RoundedCornerShape(15.dp),
                                label = stringResource(R.string.cc_bluetooth),
                                sub = bluetoothSub,
                                active = bluetoothOn == true,
                                icon = { color, iconSize ->
                                    GlyphIcon(Glyph.Bluetooth, color, iconSize)
                                },
                                onClick = {
                                    openChildSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
                                },
                            )
                        }
                        // Shown on tablets without a flash too, disabled with "Not available",
                        // so phone and tablet keep the same quick-action set.
                        QuickTile(
                            shape = RoundedCornerShape(15.dp),
                            label = stringResource(R.string.cc_flashlight),
                            sub = if (torchId == null) {
                                stringResource(R.string.cc_unavailable)
                            } else {
                                torchSub
                            },
                            active = torchOn && torchId != null,
                            enabled = torchId != null,
                            icon = { color, iconSize ->
                                GlyphIcon(Glyph.Flashlight, color, iconSize)
                            },
                            onClick = torchId?.let { id ->
                                {
                                    if (PhoneTorch.setTorch(context, id, !torchOn)) {
                                        torchOn = !torchOn
                                    } else {
                                        Toast.makeText(
                                            context,
                                            R.string.cc_unavailable,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            },
                        )
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = PhoneQuickPanelLayout.rowGap)
                        .height(PhoneQuickPanelLayout.bottomRowHeight),
                    horizontalArrangement = Arrangement.spacedBy(PhoneQuickPanelLayout.cardGap),
                ) {
                    QuickCard(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalPadding = 8.dp,
                        horizontalPadding = 8.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            QuickTile(
                                shape = RoundedCornerShape(14.dp),
                                label = stringResource(R.string.cc_screen_lock),
                                sub = rotationSub,
                                active = rotationLocked == true,
                                enabled = canWriteRotation,
                                icon = { color, iconSize ->
                                    VivoRotationLockIcon(color, iconSize)
                                },
                                onClick = if (canWriteRotation) {
                                    {
                                        val next = !(rotationLocked ?: false)
                                        if (PhoneScreenControls.setRotationLocked(context, next)) {
                                            rotationLocked = next
                                        } else {
                                            rotationLocked = PhoneScreenControls.rotationLocked(context)
                                            Toast.makeText(
                                                context,
                                                R.string.cc_rotation_lock_failed,
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                            QuickTile(
                                shape = RoundedCornerShape(14.dp),
                                label = stringResource(R.string.cc_screenshot),
                                sub = stringResource(R.string.cc_screenshot_keys),
                                subMaxLines = 3,
                                icon = { color, iconSize ->
                                    QuickPanelVectorIcon(SCREENSHOT_PATHS, color, iconSize)
                                },
                            )
                        }
                    }
                    // Volume sits inside, brightness stays the outermost bar on the right.
                    if (showsVolume) {
                        QuickVerticalSlider(
                            modifier = Modifier
                                .width(spec.sliderWidth)
                                .height(PhoneQuickPanelLayout.sliderHeight)
                                .align(Alignment.CenterVertically),
                            glyph = Glyph.Speaker,
                            fraction = volume.fraction.coerceIn(0f, 1f),
                            enabled = true,
                            unavailableText = stringResource(R.string.cc_unavailable),
                            onFraction = { f ->
                                val max = volume.max.coerceAtLeast(1)
                                val step = (f * max).roundToInt().coerceIn(0, max)
                                if (step != volume.level) {
                                    val updated = PhoneQuickControls.setVolumeStep(context, step)
                                    if (updated != null) {
                                        volume = updated
                                    } else {
                                        Toast.makeText(
                                            context,
                                            R.string.cc_unavailable,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            },
                            onDraggingChange = { dragging -> volumeDragging = dragging },
                        )
                    }
                    QuickVerticalSlider(
                        modifier = Modifier
                            .width(spec.sliderWidth)
                            .height(PhoneQuickPanelLayout.sliderHeight)
                            .align(Alignment.CenterVertically),
                        glyph = Glyph.Sun,
                        fraction = (brightness ?: 0f).coerceIn(0f, 1f),
                        enabled = canWriteBrightness && brightness != null,
                        unavailableText = stringResource(R.string.cc_unavailable),
                        onFraction = { f ->
                            pendingBrightness = f
                            val now = SystemClock.uptimeMillis()
                            if (now - lastBrightnessWrite >= 32L) {
                                lastBrightnessWrite = now
                                pendingBrightness = -1f
                                writeBrightness(f)
                            }
                        },
                        onDraggingChange = { dragging ->
                            brightnessDragging = dragging
                            if (!dragging && pendingBrightness >= 0f) {
                                val pending = pendingBrightness
                                pendingBrightness = -1f
                                writeBrightness(pending)
                            }
                        },
                    )
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = PhoneQuickPanelLayout.collapseGap)
                        .height(PhoneQuickPanelLayout.collapseHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    QuickPanelCollapseHint()
                }
                Spacer(Modifier.height(PhoneQuickPanelLayout.bottomGap))
            }
        }
    }
}

@Composable
private fun QuickCard(
    modifier: Modifier,
    verticalPadding: Dp,
    horizontalPadding: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .smoothBackground(QuickPanelCard, 28.dp)
            .smoothBorder(1.dp, QuickPanelRim, 28.dp)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        content = content,
    )
}

@Composable
private fun QuickTile(
    shape: Shape,
    label: String,
    sub: String?,
    active: Boolean = false,
    enabled: Boolean = true,
    subMaxLines: Int = 1,
    icon: @Composable (Color, Dp) -> Unit,
    onClick: (() -> Unit)? = null,
) {
    val click by rememberUpdatedState(onClick)
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (enabled && onClick != null && pressed) 0.95f else 1f,
        animationSpec = if (pressed) tween(90, easing = Motion.EaseOut)
        else spring(dampingRatio = 1f, stiffness = 520f),
        label = "quick-tile-press",
    )
    val plateBg by animateColorAsState(
        targetValue = if (active) QuickPanelBlue else QuickPanelCircleOff,
        animationSpec = tween(140, easing = Motion.EaseOut),
        label = "quick-tile-plate",
    )
    val clickModifier = if (enabled && onClick != null) {
        Modifier.pointerInput(enabled) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { click?.invoke() },
            )
        }
    } else {
        Modifier
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(64.dp)
            .graphicsLayer {
                alpha = if (enabled) 1f else 0.45f
                scaleX = scale
                scaleY = scale
            }
            .then(clickModifier),
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(shape)
                .background(plateBg)
                .then(
                    if (active) {
                        Modifier
                    } else {
                        Modifier.border(1.dp, QuickPanelCircleRim, shape)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            icon(Color.White, 28.dp)
        }
        Spacer(Modifier.height(5.dp))
        BasicText(
            label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = Type.Caption.copy(
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = QuickPanelInk,
                textAlign = TextAlign.Center,
                shadow = Shadow(Color.Black.copy(alpha = 0.28f), Offset(0f, 1f), 3f),
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (sub != null) {
            BasicText(
                sub,
                maxLines = subMaxLines,
                overflow = TextOverflow.Ellipsis,
                style = Type.Caption.copy(
                    fontSize = 9.5.sp,
                    lineHeight = 11.sp,
                    color = QuickPanelInkSecondary,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            )
        }
    }
}

@Composable
private fun QuickPanelVectorIcon(paths: List<String>, color: Color, size: Dp) {
    val parsed = remember(paths) {
        paths.map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(Modifier.size(size)) {
        val unit = this.size.minDimension / 24f
        scale(unit, unit, pivot = Offset.Zero) {
            parsed.forEach { drawPath(it, color) }
        }
    }
}

@Composable
private fun QuickVerticalSlider(
    modifier: Modifier,
    glyph: Glyph,
    fraction: Float,
    enabled: Boolean,
    unavailableText: String,
    onFraction: (Float) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
) {
    val currentOnFraction by rememberUpdatedState(onFraction)
    val currentOnDraggingChange by rememberUpdatedState(onDraggingChange)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val shownFraction = (dragFraction ?: fraction).coerceIn(0f, 1f)
    val shape = RoundedCornerShape(20.dp)
    val fillShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val dragModifier = if (enabled) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                val heightPx = size.height.toFloat()
                if (heightPx <= 0f) return@awaitEachGesture
                fun fractionAt(y: Float): Float = (1f - (y / heightPx)).coerceIn(0f, 1f)
                down.consume()
                dragging = true
                currentOnDraggingChange(true)
                var f = fractionAt(down.position.y)
                dragFraction = f
                currentOnFraction(f)
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        f = fractionAt(change.position.y)
                        dragFraction = f
                        currentOnFraction(f)
                        change.consume()
                    }
                } finally {
                    dragging = false
                    dragFraction = null
                    currentOnDraggingChange(false)
                }
            }
        }
    } else {
        Modifier
    }
    Box(
        modifier
            .clip(shape)
            .background(if (enabled) QuickPanelSliderBg else QuickPanelCard)
            .border(1.dp, QuickPanelSliderRim, shape)
            .then(dragModifier)
    ) {
        if (enabled) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(shownFraction)
                    .clip(fillShape)
                    .background(QuickPanelSliderFill)
            )
            if (dragging) {
                BasicText(
                    text = "${(shownFraction * 100).roundToInt()}%",
                    maxLines = 1,
                    style = Type.Headline.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = QuickPanelSliderText,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(glyph, QuickPanelSliderIcon, 26.dp, level = shownFraction)
            }
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                GlyphIcon(glyph, QuickPanelInkSecondary, 24.dp, level = 0f)
                Spacer(Modifier.height(4.dp))
                BasicText(
                    unavailableText,
                    maxLines = 2,
                    style = Type.Caption.copy(
                        fontSize = 10.sp,
                        color = QuickPanelInkSecondary,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }
    }
}

/** The vivo V2309A "portrait lock" glyph (arc arrow + open padlock), with the lock enlarged 55%. */
@Composable
private fun VivoRotationLockIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val unit = this.size.minDimension / 24f
        scale(1.16f, pivot = Offset(12f * unit, 12f * unit)) {
            drawArc(
                color = color,
                startAngle = 62f,
                sweepAngle = 326f,
                useCenter = false,
                topLeft = Offset(2.8f * unit, 2.8f * unit),
                size = Size(18.4f * unit, 18.4f * unit),
                style = Stroke(width = 2f * unit, cap = StrokeCap.Round),
            )
            val arrow = Path().apply {
                moveTo(18.71f * unit, 18.97f * unit)
                lineTo(22.24f * unit, 17.22f * unit)
                lineTo(18.18f * unit, 15.06f * unit)
                close()
            }
            drawPath(arrow, color)
            scale(1.55f, pivot = Offset(12f * unit, 12f * unit)) {
                drawLine(
                    color = color,
                    start = Offset(10.3f * unit, 11.8f * unit),
                    end = Offset(10.3f * unit, 10.3f * unit),
                    strokeWidth = 1.35f * unit,
                    cap = StrokeCap.Round,
                )
                drawArc(
                    color = color,
                    startAngle = 183.4f,
                    sweepAngle = 145.3f,
                    useCenter = false,
                    topLeft = Offset(10.297f * unit, 8.702f * unit),
                    size = Size(3.4f * unit, 3.4f * unit),
                    style = Stroke(width = 1.35f * unit, cap = StrokeCap.Round),
                )
                drawRoundRect(
                    color = color,
                    topLeft = Offset(8.9f * unit, 11.8f * unit),
                    size = Size(6.2f * unit, 4.6f * unit),
                    cornerRadius = CornerRadius(1.1f * unit, 1.1f * unit),
                )
            }
        }
    }
}

@Composable
private fun QuickPanelCollapseHint() {
    Canvas(Modifier.size(24.dp, 15.dp)) {
        val unit = size.minDimension / 24f
        val offsetX = (size.width - 24f * unit) / 2f
        val offsetY = (size.height - 24f * unit) / 2f
        val path = Path().apply {
            moveTo(offsetX + 12f * unit, offsetY + 8f * unit)
            lineTo(offsetX + 6f * unit, offsetY + 14f * unit)
            lineTo(offsetX + 7.41f * unit, offsetY + 15.41f * unit)
            lineTo(offsetX + 12f * unit, offsetY + 10.83f * unit)
            lineTo(offsetX + 16.59f * unit, offsetY + 15.41f * unit)
            lineTo(offsetX + 18f * unit, offsetY + 14f * unit)
            close()
        }
        drawPath(path, Color.White.copy(alpha = 0.72f))
    }
}
