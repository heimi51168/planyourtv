package app.orchard.tv.ui.policy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.ui.phone.PhoneLightColors
import app.orchard.tv.ui.phone.PhonePressable
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Type

/** Tone of a compact phone popup menu icon: soft tinted circle plus a saturated glyph. */
internal enum class PhoneMenuTone(val bg: Color, val fg: Color) {
    Blue(Color(0x240A84FF), Color(0xFF0A84FF)),
    Orange(Color(0x2BFF9500), Color(0xFFE07B00)),
    Green(Color(0x2934C759), Color(0xFF1D9E48)),
    Purple(Color(0x265856D6), Color(0xFF5856D6)),
    Neutral(Color(0x147A7A7A), Color(0xFF7A7A7A)),
}

internal const val PHONE_MENU_EXIT_PATH =
    "M17 7l-1.41 1.41L18.17 11H8v2h10.17l-2.58 2.58L17 17l5-5z" +
        "M4 5h8V3H4c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h8v-2H4V5z"

internal const val PHONE_MENU_QR_PATH =
    "M3 3h8v8H3V3zm2 2v4h4V5H5zm8-2h8v8h-8V3zm2 2v4h4V5h-4z" +
        "M3 13h8v8H3v-8zm2 2v4h4v-4H5zm8-2h3v3h-3v-3zm5 0h3v3h-3v-3z" +
        "m-5 5h3v3h-3v-3zm5 0h3v3h-3v-3z"

@Composable
internal fun PhoneMenuPathIcon(pathData: String, color: Color, size: Dp) {
    val path = remember(pathData) { PathParser().parsePathString(pathData).toPath() }
    Canvas(Modifier.size(size)) {
        val unit = this.size.minDimension / 24f
        scale(unit, unit, pivot = Offset.Zero) {
            drawPath(path, color)
        }
    }
}

/** One compact menu row of the phone top-right popup (icon in a 30dp tinted circle). */
@Composable
internal fun PhoneCompactMenuRow(
    label: String,
    tone: PhoneMenuTone,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleTone: Color = PhoneLightColors.Secondary,
    icon: @Composable (Color, Dp) -> Unit,
    trailing: Boolean = true,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    PhonePressable(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(15.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(tone.bg),
                contentAlignment = Alignment.Center,
            ) {
                icon(tone.fg, 17.dp)
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                BasicText(
                    label,
                    style = Type.Headline.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PhoneLightColors.Ink,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    BasicText(
                        subtitle,
                        style = Type.Caption.copy(
                            fontSize = 10.5.sp,
                            color = subtitleTone,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing) {
                GlyphIcon(Glyph.ChevronRight, Color(0xFF8B8B92), 14.dp)
            }
        }
    }
}

/** Thin hairline between compact menu rows. */
@Composable
internal fun PhoneCompactMenuDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(1.dp)
            .background(Color(0x0F141416)),
    )
}

/**
 * The opaque light card shared by the phone top-right popups and the phone PIN modal. It
 * replaces the dark liquid glass on phone surfaces so text stays readable over a sharp desktop.
 */
internal fun Modifier.phoneLightCard(corner: Dp): Modifier {
    val shape = RoundedCornerShape(corner)
    return this
        .shadow(elevation = 14.dp, shape = shape, clip = false)
        .clip(shape)
        .background(Color(0xFFF8F8FB))
        .border(1.dp, Color.White.copy(alpha = 0.7f), shape)
}
