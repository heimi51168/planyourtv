package app.orchard.tv.ui.components

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * D-pad rule for a dialog whose two answers sit left to right (cancel left, confirm right):
 * Up and Right both target the right button, Down and Left both target the left button. The
 * direction keys are consumed so Compose's spatial search never wanders onto dialog text or
 * behind the dialog.
 */
internal fun dialogDpadFocus(
    left: FocusRequester,
    right: FocusRequester,
): (KeyEvent) -> Boolean = { event ->
    val target = when (event.nativeKeyEvent.keyCode) {
        NativeKeyEvent.KEYCODE_DPAD_UP,
        NativeKeyEvent.KEYCODE_DPAD_RIGHT,
        -> right

        NativeKeyEvent.KEYCODE_DPAD_DOWN,
        NativeKeyEvent.KEYCODE_DPAD_LEFT,
        -> left

        else -> null
    }
    if (target == null) {
        false
    } else {
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
            runCatching { target.requestFocus() }
        }
        true
    }
}

/**
 * Keeps initial focus on a dialog button while its window settles. A single early
 * `requestFocus` is dropped on some TVs (MiTV-MFTR0), leaving the dialog with no focused
 * button (the Page's own focus request can win the race or the window attach clears it);
 * re-assert it for the first two seconds unless [shouldStop] reports the user already moved
 * focus, so a deliberate remote move is never overridden.
 */
@Composable
internal fun dialogInitialFocus(
    requester: FocusRequester,
    dialogKey: Any?,
    shouldStop: () -> Boolean,
) {
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(dialogKey, requester) {
        withTimeoutOrNull(300) {
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
        }
        repeat(120) {
            if (shouldStop()) return@LaunchedEffect
            withFrameNanos { }
            // A remote key may have arrived during the frame; never move focus back after it.
            if (shouldStop()) return@LaunchedEffect
            runCatching { requester.requestFocus() }
        }
    }
}
