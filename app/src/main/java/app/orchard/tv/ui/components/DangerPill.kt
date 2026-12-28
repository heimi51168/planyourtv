package app.orchard.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type

/**
 * The red pill for a destructive action in a TV page header (卸载 on the status page,
 * 退出防卸载 on the uninstall-protection page), matching the phone status page's danger pill.
 * Focused, it takes the standard near-white focus plate.
 */
@Composable
internal fun DangerPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Pressable(
        onClick = onClick,
        enabled = enabled,
        focusedScale = 1.04f,
        label = label,
        modifier = modifier,
    ) { press ->
        val background by animateColorAsState(
            when {
                press.focused -> Palette.Focus
                enabled -> Palette.Red.copy(alpha = 0.16f)
                else -> Palette.Red.copy(alpha = 0.08f)
            },
            tween(120),
            label = "danger-pill",
        )
        val foreground = when {
            press.focused -> Palette.OnFocus
            enabled -> Palette.Red
            else -> Palette.Red.copy(alpha = 0.4f)
        }
        Box(
            Modifier
                .height(34.dp)
                .smoothBackground(background, 10.dp)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                label,
                style = Type.Callout.copy(color = foreground),
                maxLines = 1,
            )
        }
    }
}
