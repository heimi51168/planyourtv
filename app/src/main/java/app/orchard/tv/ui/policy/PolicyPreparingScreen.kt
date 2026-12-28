package app.orchard.tv.ui.policy

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.theme.Type

/**
 * The short "preparing desktop" wait shown by the Home gate on TV and phone. The backdrop keeps
 * the target wallpaper when one is available and otherwise paints the branded dark blue-teal
 * glow, so the wait never drops to a plain black screen.
 */
@Composable
internal fun DesktopPreparingScreen(
    childWallpaper: PolicyChildWallpaper?,
    childActive: Boolean,
) {
    val phone = ProductTraits.isPhone
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        PolicyPreparingBackdrop(childWallpaper, childActive)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (phone) 12.dp else 14.dp),
        ) {
            PreparingSpinner(
                size = if (phone) 28.dp else 36.dp,
                strokeWidth = if (phone) 2.8.dp else 2.6.dp,
            )
            BasicText(
                text = stringResource(R.string.policy_desktop_preparing),
                style = Type.Title.copy(
                    fontSize = if (phone) 16.sp else 19.sp,
                    color = Color(0xFFF5F7FA),
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.45f),
                        offset = Offset(0f, 1.5f),
                        blurRadius = 8f,
                    ),
                ),
            )
        }
    }
}

@Composable
private fun PreparingSpinner(size: Dp, strokeWidth: Dp) {
    val angle = if (LocalReducedMotion.current) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "preparing-spinner")
        val animatedAngle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
            ),
            label = "preparing-spinner-angle",
        )
        animatedAngle
    }
    Canvas(Modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
        val topLeft = Offset(strokePx / 2f, strokePx / 2f)
        drawArc(
            color = Color.White.copy(alpha = 0.16f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
        rotate(
            degrees = angle,
            pivot = Offset(this.size.width / 2f, this.size.height / 2f),
        ) {
            drawArc(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF0A84FF), Color(0xFF5AC8FA)),
                    start = Offset.Zero,
                    end = Offset(this.size.width, this.size.height),
                ),
                startAngle = -90f,
                sweepAngle = 236f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
    }
}
