package app.orchard.tv.ui.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.NetworkStatus
import app.orchard.tv.system.PhoneNetworkControls
import app.orchard.tv.ui.home.LocalStatusPillTrailing
import app.orchard.tv.ui.home.VpnBadge
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type

/**
 * The phone's status pill content: whether Wi-Fi and mobile data are on, the battery percentage
 * and the guard badge. The system status bar and its shade are hidden on the phone shell (and
 * taken away by the device owner in child mode), so this pill is the only place those states stay
 * visible while the control panel is closed.
 *
 * The connected network's name is not shown here: the control panel's Network tile carries it.
 * State colour is opacity — full strength for on/connected, half for Wi-Fi switched on but not
 * connected, a third for switched off; a battery at 20% or less turns red and a charging plug adds
 * a bolt. The trailing product badge (guard status) is drawn by StatusPill after this content.
 */
@Composable
internal fun PhoneStatusPillContent(
    fg: Color,
    network: NetworkStatus,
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

    val wifiOn = remember(tick, network) { PhoneNetworkControls.isWifiEnabled(context) }
    val hasMobileData = remember(tick) { PhoneNetworkControls.hasMobileData(context) }
    val mobileDataOn = remember(tick, hasMobileData) {
        if (hasMobileData) PhoneNetworkControls.isMobileDataEnabled(context) else null
    }

    val wifiGlyph: Glyph
    val wifiColor: Color
    when {
        network.kind == NetKind.Wifi -> {
            wifiGlyph = Glyph.Wifi
            wifiColor = fg
        }
        network.kind == NetKind.Ethernet -> {
            wifiGlyph = Glyph.Ethernet
            wifiColor = fg
        }
        wifiOn == true -> {
            // Switched on but not connected to anything.
            wifiGlyph = Glyph.Wifi
            wifiColor = fg.copy(alpha = fg.alpha * 0.5f)
        }
        else -> {
            wifiGlyph = Glyph.Offline
            wifiColor = fg.copy(alpha = fg.alpha * 0.32f)
        }
    }

    // PHONE-SEAM: the tablet step keeps the pill's proportions at 1.3x (see StatusPill).
    val tablet = phoneIsTablet()
    val iconSize = if (tablet) 22.dp else 17.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (tablet) 10.dp else 8.dp),
    ) {
        GlyphIcon(wifiGlyph, wifiColor, iconSize, level = network.level)
        if (network.vpn) VpnBadge(fg)
        if (hasMobileData && mobileDataOn != null) {
            val dataColor = if (mobileDataOn) fg else fg.copy(alpha = fg.alpha * 0.32f)
            GlyphIcon(Glyph.DataArrows, dataColor, iconSize)
        }
        PillDivider(fg)
        rememberPhoneBattery()?.let { PhoneBatteryBadge(it, fg) }
        if (LocalStatusPillTrailing.current != null) PillDivider(fg)
    }
}

@Composable
private fun PillDivider(fg: Color) {
    Box(
        Modifier
            .width(1.dp)
            .height(if (phoneIsTablet()) 17.dp else 13.dp)
            .drawBehind { drawRect(fg.copy(alpha = 0.22f)) },
    )
}

/** Battery level plus whether a charger is plugged in; null when no battery is readable. */
private data class PhoneBattery(val percent: Int, val charging: Boolean)

/**
 * The phone always runs on a battery, so its level is shown even while plugged in (unlike the
 * TV's optional BatteryBadge, where a "battery" on mains power is a box reporting nonsense).
 */
@Composable
private fun rememberPhoneBattery(): PhoneBattery? {
    val context = LocalContext.current
    var battery by remember { mutableStateOf<PhoneBattery?>(null) }
    DisposableEffect(Unit) {
        fun read(i: android.content.Intent?) {
            if (i == null || !i.getBooleanExtra(android.os.BatteryManager.EXTRA_PRESENT, false)) {
                battery = null
                return
            }
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val percent = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100 / scale
            val plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
            val status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, 0)
            val charging = plugged || status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
            battery = if (percent <= 0) null else PhoneBattery(percent.coerceAtMost(100), charging)
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) = read(i)
        }
        read(
            runCatching {
                context.registerReceiver(receiver, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull(),
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return battery
}

/** The battery outline, percentage and, while charging, a small bolt; red at 20% and under. */
@Composable
private fun PhoneBatteryBadge(battery: PhoneBattery, fg: Color) {
    val low = battery.percent <= 20
    val fill = if (low) Palette.Red else fg
    val textColor = if (low) Palette.Red else fg
    val outline = if (low) Palette.Red.copy(alpha = 0.55f) else fg.copy(alpha = 0.55f)
    // PHONE-SEAM: the tablet step keeps the pill's proportions at 1.3x (see StatusPill).
    val tablet = phoneIsTablet()
    val k = if (tablet) 1.28f else 1f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (tablet) 5.dp else 4.dp),
    ) {
        Canvas(Modifier.size(if (tablet) 28.dp else 22.dp, if (tablet) 14.dp else 11.dp)) {
            val stroke = 1.2.dp.toPx() * k
            val body = Size(size.width - 2.5.dp.toPx() * k, size.height)
            drawRoundRect(outline, size = body, cornerRadius = CornerRadius(3.dp.toPx() * k), style = Stroke(stroke))
            drawRoundRect(
                outline,
                topLeft = Offset(body.width + 0.8.dp.toPx() * k, size.height * 0.32f),
                size = Size(1.7.dp.toPx() * k, size.height * 0.36f),
                cornerRadius = CornerRadius(1.dp.toPx() * k),
            )
            val inset = stroke + 1.dp.toPx() * k
            drawRoundRect(
                fill,
                topLeft = Offset(inset, inset),
                size = Size((body.width - 2 * inset) * battery.percent.coerceIn(0, 100) / 100f, body.height - 2 * inset),
                cornerRadius = CornerRadius(1.5.dp.toPx() * k),
            )
        }
        BasicText(
            "${battery.percent}%",
            style = Type.Callout.copy(color = textColor, fontSize = if (tablet) 17.sp else 13.sp),
        )
        if (battery.charging) {
            Canvas(Modifier.size(if (tablet) 11.dp else 8.dp, if (tablet) 14.dp else 11.dp)) {
                val w = size.width
                val h = size.height
                val bolt = Path().apply {
                    moveTo(w * 0.62f, 0f)
                    lineTo(w * 0.10f, h * 0.58f)
                    lineTo(w * 0.46f, h * 0.58f)
                    lineTo(w * 0.36f, h)
                    lineTo(w * 0.90f, h * 0.42f)
                    lineTo(w * 0.54f, h * 0.42f)
                    close()
                }
                drawPath(bolt, Palette.Orange)
            }
        }
    }
}
