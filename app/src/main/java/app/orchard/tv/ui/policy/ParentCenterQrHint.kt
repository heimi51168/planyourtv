package app.orchard.tv.ui.policy

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.R
import app.orchard.tv.policy.ParentQrSettings
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.policy.web.ParentWebCenter
import app.orchard.tv.ui.phone.PhoneLightColors
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicyRuntime

private val ParentQrPlateSize = 120.dp
private val ParentQrPlatePadding = 10.dp
private val ParentQrPlaceholder = Color(0xFF6E6E73)

internal enum class ParentQrTarget { HIDDEN, LOCAL_WEB, MINI_PROGRAM }

/**
 * Whether the parent-center QR display switch allows drawing the high-frequency code on the
 * top-right panels and quiz level screens.
 *
 * LOCAL mode reads the device's local switch (web「系统配置」); CLOUD/bound reads the cloud
 * device field projected by the backend (`null` = an older backend, default shown). The two
 * switches are independent, so binding a TV never leaves a stale local "off" that the phone
 * cannot turn back on.
 */
internal fun parentQrAllowed(
    mode: PolicyMode,
    bound: Boolean,
    cloudEnabled: Boolean,
    localVisible: Boolean,
    cloudVisible: Boolean?,
): Boolean = when {
    cloudEnabled && bound -> cloudVisible != false
    mode == PolicyMode.LOCAL -> localVisible
    mode == PolicyMode.CLOUD -> cloudVisible != false
    else -> true
}

/** The active mode's parent-center QR display switch, collected for recomposition. */
@Composable
internal fun rememberParentQrAllowed(): Boolean {
    val coordinator by PolicyModeCoordinator.state.collectAsState()
    val runtime by PolicyRuntime.state.collectAsState()
    val remote by PolicyRuntime.remotePolicy.collectAsState()
    val localVisible by ParentQrSettings.visible.collectAsState()
    return parentQrAllowed(
        mode = coordinator.mode,
        bound = runtime.bound,
        cloudEnabled = PolicyProduct.cloudEnabled,
        localVisible = localVisible,
        cloudVisible = remote?.parentQrVisible,
    )
}

/**
 * Which phone surface the top-right hint advertises. A binding wins over the mode so the hint
 * matches ParentWebAccess.webAllowed(): the local page is blocked while bound, and the mini
 * program is the remaining management surface. A community build without cloud never advertises
 * a mini program, even if a stale bound flag survived a build change.
 *
 * [qrAllowed] carries the parent-center QR display switch (both local and cloud modes); when
 * false the code is hidden before any surface is picked.
 */
internal fun parentQrTarget(
    loaded: Boolean,
    mode: PolicyMode,
    bound: Boolean,
    cloudEnabled: Boolean,
    webEnabled: Boolean,
    qrAllowed: Boolean = true,
): ParentQrTarget = when {
    !loaded || !qrAllowed -> ParentQrTarget.HIDDEN
    cloudEnabled && bound -> ParentQrTarget.MINI_PROGRAM
    webEnabled && mode == PolicyMode.LOCAL -> ParentQrTarget.LOCAL_WEB
    else -> ParentQrTarget.HIDDEN
}

/**
 * True when the hint block has a phone surface to advertise. The phone panel uses it to decide
 * between the TV-style block and its own in-app row when no code would be shown at all.
 */
@Composable
internal fun parentQrVisible(): Boolean {
    val coordinator by PolicyModeCoordinator.state.collectAsState()
    val runtime by PolicyRuntime.state.collectAsState()
    return parentQrTarget(
        loaded = coordinator.loaded,
        mode = coordinator.mode,
        bound = runtime.bound,
        cloudEnabled = PolicyProduct.cloudEnabled,
        webEnabled = ParentWebCenter.ENABLED,
        qrAllowed = rememberParentQrAllowed(),
    ) != ParentQrTarget.HIDDEN
}

/**
 * A compact parent-center QR beside its label, for the two top-right panels a child can open.
 * The code follows the phone surface that actually manages this TV. A LOCAL, unbound TV shows
 * the local web page (same Wi-Fi); a cloud-bound TV shows the Youxiaobei Orchard mini program,
 * because the local page is read-only there. Cloud mode without a binding and child mode off
 * have no usable phone surface, so nothing is advertised.
 *
 * The plate has a fixed size, so loading and offline states never move the panel. The block is
 * not focusable: the rows above keep the remote's focus chain, and a child cannot "open" it.
 * [load] keeps a warmed but hidden Control Center copy from starting PhoneServer.
 */
@Composable
internal fun ParentCenterQrHint(
    load: Boolean,
    modifier: Modifier = Modifier,
    // PHONE-SEAM: the phone panel keeps the TV's block verbatim, only the code plate shrinks.
    // A phone cannot scan its own screen, so the same block also opens the in-app parent
    // center (behind the PIN gate) when tapped; TV leaves the block non-interactive.
    compact: Boolean = false,
    // PHONE-SEAM: the phone control center card is white, so the non-compact layout needs the
    // light ink tokens and a hairline around the code plate; the TV panel keeps its glass ink.
    onLight: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val coordinator by PolicyModeCoordinator.state.collectAsState()
    val runtime by PolicyRuntime.state.collectAsState()
    val target = parentQrTarget(
        loaded = coordinator.loaded,
        mode = coordinator.mode,
        bound = runtime.bound,
        cloudEnabled = PolicyProduct.cloudEnabled,
        webEnabled = ParentWebCenter.ENABLED,
        qrAllowed = rememberParentQrAllowed(),
    )
    if (target == ParentQrTarget.HIDDEN) return
    val remote = target == ParentQrTarget.MINI_PROGRAM
    // The mini program code is static; only the local page needs PhoneServer and its status.
    val web = rememberParentWebQr(
        scale = 8,
        enabled = load && target == ParentQrTarget.LOCAL_WEB,
    )
    val plateSize = if (compact) 96.dp else ParentQrPlateSize
    val platePadding = if (compact) 8.dp else ParentQrPlatePadding
    val plate: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(plateSize)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White)
                .then(
                    if (onLight) {
                        Modifier.border(1.dp, PhoneLightColors.Divider, RoundedCornerShape(12.dp))
                    } else {
                        Modifier
                    },
                )
                .padding(platePadding),
            contentAlignment = Alignment.Center,
        ) {
            if (remote) {
                // The same asset the parent center's remote-management pane shows.
                Image(
                    painter = painterResource(R.drawable.policy_mini_program_qr),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                when {
                    web.qr.bitmap != null -> Image(
                        bitmap = web.qr.bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        // The bitmap is generated above the on-screen size, so it is reduced here.
                        filterQuality = FilterQuality.Low,
                        modifier = Modifier.fillMaxSize(),
                    )
                    web.qr.loading -> BasicText(
                        "…",
                        style = Type.Caption.copy(fontSize = 16.sp, color = ParentQrPlaceholder),
                    )
                    else -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        GlyphIcon(Glyph.Offline, ParentQrPlaceholder, 22.dp)
                        BasicText(
                            stringResource(R.string.policy_parent_qr_offline),
                            style = Type.Caption.copy(
                                fontSize = 9.sp,
                                color = ParentQrPlaceholder,
                                textAlign = TextAlign.Center,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
    val hintText = stringResource(
        if (remote) R.string.policy_parent_qr_remote_hint else R.string.policy_parent_qr_hint,
    )
    val touchModifier = if (onClick != null) {
        Modifier.pointerInput(Unit) { detectTapGestures { onClick() } }
    } else {
        Modifier
    }
    if (compact) {
        // Phone half-width popup: the QR stays full-size and sits above its label, hint and
        // status, centered in the narrow card. The whole block still opens the parent center.
        Column(
            modifier = modifier
                .fillMaxWidth()
                .then(touchModifier),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            plate()
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    stringResource(R.string.cc_parent_control),
                    style = Type.Body.copy(fontSize = 13.sp, color = PhoneLightColors.Ink),
                )
                if (onClick != null) {
                    Spacer(Modifier.width(3.dp))
                    BasicText(
                        "›",
                        style = Type.Body.copy(fontSize = 15.sp, color = PhoneLightColors.Secondary),
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            BasicText(
                hintText,
                style = Type.Caption.copy(
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = PhoneLightColors.Secondary,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!remote) {
                Spacer(Modifier.height(3.dp))
                ParentWebStatusCompact(web.status)
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .then(touchModifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            plate()
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        stringResource(R.string.cc_parent_control),
                        style = Type.Body.copy(
                            color = if (onLight) PhoneLightColors.Ink else Palette.Label,
                        ),
                    )
                    // Only the tappable phone copy advertises the extra door.
                    if (onClick != null) {
                        Spacer(Modifier.weight(1f))
                        BasicText(
                            "›",
                            style = Type.Body.copy(
                                color = if (onLight) {
                                    PhoneLightColors.Secondary
                                } else {
                                    Palette.SecondaryLabel
                                },
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                BasicText(
                    hintText,
                    style = Type.Caption.copy(
                        color = if (onLight) PhoneLightColors.Secondary else Palette.SecondaryLabel,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!remote) {
                    Spacer(Modifier.height(4.dp))
                    ParentWebStatusCompact(web.status)
                }
            }
        }
    }
}