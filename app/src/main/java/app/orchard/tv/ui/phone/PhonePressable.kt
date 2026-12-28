package app.orchard.tv.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag

/** Test tag on the pressed overlay so UI tests can assert that the press state was cleared. */
internal const val PhonePressedOverlayTag = "phone-pressed-overlay"

/**
 * Subtle press tint for phone controls. The foundation `clickable` default in this module is
 * `DefaultDebugIndication`: it paints a 30% black layer and can stay stuck when a press loses its
 * release/cancel. Phone surfaces use this explicit light tint instead.
 */
internal val PhonePressedTint = Color(0x16000000)

/**
 * Phone touch control that owns its pressed state instead of Foundation's debug indication.
 *
 * The caller draws the normal background and clips the shape through [modifier]; while pressed a
 * translucent [pressedTint] overlay is drawn behind [content]. Every gesture end or cancellation
 * resets the state in a `finally`, and disabling the control also clears it, so a dark pressed
 * background can never stick to the control.
 */
@Composable
internal fun PhonePressable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    contentDescription: String? = null,
    pressedTint: Color = PhonePressedTint,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val click by rememberUpdatedState(onClick)
    val active by rememberUpdatedState(enabled)
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) {
        if (!enabled) pressed = false
    }
    Box(
        modifier = modifier
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                        }
                    },
                    onTap = {
                        if (active) click()
                    },
                )
            }
            .semantics(mergeDescendants = true) {
                this.role = role
                contentDescription?.let { this.contentDescription = it }
                if (enabled) {
                    onClick(label = onClickLabel) {
                        click()
                        true
                    }
                } else {
                    disabled()
                }
            },
        contentAlignment = contentAlignment,
    ) {
        if (pressed) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(pressedTint)
                    .testTag(PhonePressedOverlayTag),
            )
        }
        content()
    }
}
