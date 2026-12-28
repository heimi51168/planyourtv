package app.orchard.tv.ui.policy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.R
import app.orchard.tv.ui.components.consumeTaps
import app.orchard.tv.ui.components.dismissOnTap
import app.orchard.tv.ui.phone.PhoneLightColors
import app.orchard.tv.ui.phone.PhonePressable
import app.orchard.tv.ui.theme.Type
import kotlin.math.min

/** The phone modal's rounded light-glass card width cap. */
internal val PhonePinCardMaxWidth: Dp = 320.dp

private val PhonePinKeyBg = Color.White
private val PhonePinBoxBg = Color(0x0F141416)
private const val PHONE_PIN_BACKSPACE_PATH =
    "M22 3H7c-.69 0-1.23.35-1.59.88L0 12l5.41 8.11c.36.53.9.89 1.59.89h15c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z" +
        "m-3 12.59L17.59 17 14 13.41 10.41 17 9 15.59 12.59 12 9 8.41 10.41 7 14 10.59 17.59 7 19 8.41 15.41 12 19 15.59z"

/**
 * Phone-only light PIN modal shell: dim scrim, centered frosted light card and a small close
 * cross at the top-right corner (same dismissal as tapping the scrim). Used by every phone PIN
 * prompt so the exit prompt, parent centre prompts and setup prompts share one card shape. TV
 * keeps its dark glass dialog frame.
 */
@Composable
internal fun PhonePinModal(
    onDismiss: (() -> Unit)?,
    dismissible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (onDismiss != null) {
        BackHandler(enabled = dismissible) { onDismiss() }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.48f))
            .then(
                if (onDismiss != null) {
                    Modifier.dismissOnTap { if (dismissible) onDismiss() }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val maxCardHeight = (maxHeight - 24.dp).coerceAtLeast(1.dp)
        Box(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = PhonePinCardMaxWidth)
                .fillMaxWidth()
                .heightIn(max = maxCardHeight)
                .phoneLightCard(28.dp)
                .consumeTaps(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
            if (onDismiss != null) {
                val closeLabel = stringResource(R.string.policy_parent_close)
                PhonePressable(
                    onClick = { if (dismissible) onDismiss() },
                    enabled = dismissible,
                    contentDescription = closeLabel,
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 10.dp)
                        .size(32.dp)
                        .clip(CircleShape),
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_up_close),
                        contentDescription = closeLabel,
                        modifier = Modifier.size(13.dp),
                        colorFilter = ColorFilter.tint(
                            if (dismissible) {
                                PhoneLightColors.Secondary
                            } else {
                                PhoneLightColors.Secondary.copy(alpha = 0.35f)
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PhonePinHeading(
    title: String,
    subtitle: String?,
    note: String? = null,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(
            title,
            style = Type.Headline.copy(
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = PhoneLightColors.Ink,
                textAlign = TextAlign.Center,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
        )
        if (subtitle != null) {
            Spacer(Modifier.height(5.dp))
            BasicText(
                subtitle,
                style = Type.Caption.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = PhoneLightColors.Secondary,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            )
        }
        if (note != null) {
            Spacer(Modifier.height(6.dp))
            BasicText(
                note,
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = PhoneLightColors.Secondary,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Rounded PIN boxes shared by all phone PIN prompts: filled entries show a dot and the next box
 * carries a blue ring. Twelve-digit recovery codes wrap into two rows of six.
 */
@Composable
internal fun PhonePinBoxes(
    enteredLength: Int,
    length: Int = 6,
    modifier: Modifier = Modifier,
) {
    val columns = min(length, 6)
    val rows = (length + columns - 1) / columns
    val gap = 6.dp
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val boxWidth = ((maxWidth - gap * (columns - 1)) / columns).coerceIn(26.dp, 38.dp)
        val shape = RoundedCornerShape(12.dp)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (row in 0 until rows) {
                val start = row * columns
                val end = min(length, start + columns)
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (index in start until end) {
                        val filled = index < enteredLength
                        val active = index == enteredLength && enteredLength < length
                        Box(
                            modifier = Modifier
                                .width(boxWidth)
                                .height(40.dp)
                                .clip(shape)
                                .background(
                                    if (active) PhoneLightColors.SelectedTint else PhonePinBoxBg,
                                )
                                .border(
                                    width = 1.5.dp,
                                    color = if (active) {
                                        PhoneLightColors.Accent.copy(alpha = 0.65f)
                                    } else {
                                        Color.Transparent
                                    },
                                    shape = shape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (filled) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF151517)),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Fixed-height error line shared by the phone PIN prompts; keeps the keypad from moving. */
@Composable
internal fun PhonePinErrorSlot(text: String?) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (!text.isNullOrBlank()) {
            BasicText(
                text,
                style = Type.Caption.copy(
                    fontSize = 12.sp,
                    color = PhoneLightColors.Danger,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Spacer(Modifier.height(18.dp))
        }
    }
}

/** Round phone keypad: 3x4, 62dp circles, an empty slot left of 0 and a backspace icon key. */
@Composable
internal fun PhonePinKeypad(
    enabled: Boolean,
    onDigit: (Char) -> Unit,
    onErase: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = listOf("123", "456", "789")
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { digit ->
                    PhonePinDigitKey(
                        label = digit.toString(),
                        enabled = enabled,
                        onClick = { onDigit(digit) },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Spacer(Modifier.size(62.dp))
            PhonePinDigitKey(label = "0", enabled = enabled, onClick = { onDigit('0') })
            PhonePinBackspaceKey(enabled = enabled, onClick = onErase)
        }
    }
}

@Composable
private fun PhonePinDigitKey(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    PhonePressable(
        onClick = onClick,
        enabled = enabled,
        role = Role.Button,
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(62.dp)
            .shadow(elevation = 1.dp, shape = CircleShape, clip = false)
            .clip(CircleShape)
            .background(if (enabled) PhonePinKeyBg else PhonePinKeyBg.copy(alpha = 0.55f)),
    ) {
        BasicText(
            label,
            style = Type.Headline.copy(
                fontSize = 25.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) PhoneLightColors.Ink else PhoneLightColors.Secondary.copy(alpha = 0.5f),
            ),
        )
    }
}

@Composable
private fun PhonePinBackspaceKey(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.policy_delete)
    val path = remember { PathParser().parsePathString(PHONE_PIN_BACKSPACE_PATH).toPath() }
    PhonePressable(
        onClick = onClick,
        enabled = enabled,
        role = Role.Button,
        onClickLabel = label,
        contentDescription = label,
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(62.dp)
            .clip(CircleShape),
    ) {
        Canvas(Modifier.size(26.dp)) {
            val unit = size.minDimension / 24f
            scale(unit, unit, pivot = Offset.Zero) {
                drawPath(
                    path,
                    if (enabled) Color(0xFF3C3C43) else PhoneLightColors.Secondary.copy(alpha = 0.4f),
                )
            }
        }
    }
}

/** Blue pill link used for "Use recovery code" on every phone PIN prompt. */
@Composable
internal fun PhonePinRecoveryButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PhonePressable(
        onClick = onClick,
        enabled = enabled,
        role = Role.Button,
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(PhoneLightColors.Accent.copy(alpha = if (enabled) 0.10f else 0.05f)),
    ) {
        BasicText(
            label,
            style = Type.Caption.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) PhoneLightColors.Accent else PhoneLightColors.Secondary.copy(alpha = 0.6f),
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/** Filled primary action for phone PIN flows (for example, confirming the recovery code). */
@Composable
internal fun PhonePinPrimaryButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PhonePressable(
        onClick = onClick,
        enabled = enabled,
        role = Role.Button,
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) PhoneLightColors.Accent else PhoneLightColors.TrackOff),
    ) {
        BasicText(
            label,
            style = Type.Headline.copy(fontSize = 15.sp, color = Color.White),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * One shared phone PIN prompt: heading, boxes, error slot, round keypad and optional recovery
 * pill. Every single-step phone PIN prompt delegates here; multi-step flows reuse the pieces.
 */
@Composable
internal fun PhonePinPromptDialog(
    title: String,
    subtitle: String?,
    enteredLength: Int,
    errorText: String?,
    busy: Boolean,
    onDigit: (Char) -> Unit,
    onErase: () -> Unit,
    onDismiss: () -> Unit,
    length: Int = 6,
    note: String? = null,
    recoveryLabel: String? = null,
    onRecovery: (() -> Unit)? = null,
) {
    PhonePinModal(onDismiss = onDismiss, dismissible = !busy) {
        PhonePinHeading(title = title, subtitle = subtitle, note = note)
        Spacer(Modifier.height(18.dp))
        PhonePinBoxes(enteredLength = enteredLength, length = length)
        Spacer(Modifier.height(8.dp))
        PhonePinErrorSlot(errorText)
        Spacer(Modifier.height(8.dp))
        PhonePinKeypad(enabled = !busy, onDigit = onDigit, onErase = onErase)
        if (recoveryLabel != null && onRecovery != null) {
            Spacer(Modifier.height(14.dp))
            PhonePinRecoveryButton(
                label = recoveryLabel,
                enabled = !busy,
                onClick = onRecovery,
            )
        }
    }
}
