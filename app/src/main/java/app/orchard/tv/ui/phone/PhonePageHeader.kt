package app.orchard.tv.ui.phone

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.R
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.phoneTopChromeTop
import app.orchard.tv.ui.theme.Type

/**
 * The one title bar of the light phone / tablet full pages (parent center, its PIN gate, the
 * legal reader and the status check), so every page a parent reaches from the control center
 * reads as the same system.
 *
 * The phone build draws edge-to-edge behind the visible transparent status bar (MainActivity),
 * so the header must clear the window's safe drawing inset instead of assuming a ~24dp bar:
 * [phoneTopChromeTop] keeps the design top gap on ordinary devices, clears a tall status bar or
 * display cutout (Huawei ELS-AN00: 154px = 46.5dp), and recomposes when the window changes.
 * Both grow on a tablet, whose larger window carries bigger touch targets.
 *
 * [trailing] draws page-specific actions (the status check puts its red uninstall pill here)
 * immediately before the refresh button; pages without a refresh pass no [onRefresh].
 */
@Composable
internal fun PhonePageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    titleSize: TextUnit? = null,
    maxTitleLines: Int = 1,
    refreshEnabled: Boolean = false,
    refreshDescription: String? = null,
    onRefresh: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val tablet = phoneIsTablet()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = phoneTopChromeTop(
                    base = if (tablet) 20.dp else 12.dp,
                    gap = 0.dp,
                ),
            )
            .heightIn(min = if (tablet) 72.dp else 64.dp)
            .padding(horizontal = if (tablet) 28.dp else 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PhoneHeaderIconButton(
            icon = R.drawable.ic_up_back,
            description = stringResource(R.string.policy_phone_back),
            onClick = onBack,
        )
        Spacer(Modifier.width(if (tablet) 8.dp else 4.dp))
        BasicText(
            title,
            style = Type.Headline.copy(
                fontSize = titleSize ?: if (tablet) 22.sp else 20.sp,
                color = PhoneLightColors.Ink,
            ),
            maxLines = maxTitleLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke(this)
        if (onRefresh != null) {
            Spacer(Modifier.width(4.dp))
            PhoneHeaderIconButton(
                icon = R.drawable.ic_up_refresh,
                description = refreshDescription
                    ?: stringResource(R.string.policy_phone_refresh),
                onClick = onRefresh,
                enabled = refreshEnabled,
            )
        }
    }
}

/** The round back / refresh target of [PhonePageHeader]; 44dp on a phone, 48dp on a tablet. */
@Composable
internal fun PhoneHeaderIconButton(
    icon: Int,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val tablet = phoneIsTablet()
    PhonePressable(
        onClick = onClick,
        enabled = enabled,
        contentDescription = description,
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(if (tablet) 48.dp else 44.dp)
            .clip(CircleShape),
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(if (tablet) 26.dp else 24.dp),
            colorFilter = ColorFilter.tint(
                if (enabled) PhoneLightColors.Ink
                else PhoneLightColors.Secondary.copy(alpha = 0.35f),
            ),
        )
    }
}