package app.orchard.tv.ui.phone

/**
 * Whether a pull interrupted by the system (ACTION_CANCEL) should leave the quick panel open.
 *
 * Some EMUI builds transfer touch focus from the child-mode top strip to their status bar as
 * soon as a pull that started in the status-bar/cutout band crosses that band's lower edge.
 * Child mode has the native shade disabled there, so completing such a pull from the very top
 * edge is the only way the panel can open. Only pulls that started inside the status-bar band,
 * moved farther down than sideways, run under the device owner's status-bar policy and happen
 * while the screen is on qualify; every other cancel still closes the panel.
 */
internal fun phoneTopInterruptedPullShouldOpen(
    downY: Float,
    topInset: Int,
    dy: Float,
    dx: Float,
    touchSlop: Int,
    deviceOwner: Boolean,
    screenInteractive: Boolean,
): Boolean {
    if (!deviceOwner || !screenInteractive) return false
    if (downY < 0f || downY > topInset.toFloat()) return false
    return dy > touchSlop && dy > kotlin.math.abs(dx)
}

/**
 * Whether releasing a downward pull from the top edge should leave the quick panel open.
 * [velocityPxPerSec] is positive downward, [panelHeightPx] the full panel height.
 */
internal fun phoneQuickPanelOpenOnRelease(
    dyPx: Float,
    velocityPxPerSec: Float,
    panelHeightPx: Float,
    density: Float,
): Boolean {
    if (panelHeightPx <= 0f || density <= 0f) return false
    return dyPx >= panelHeightPx * PhoneQuickPanelLayout.OpenDistanceFraction ||
        velocityPxPerSec >= PhoneQuickPanelLayout.FlingDpPerSec * density
}

/**
 * Whether releasing an upward swipe on the open panel should close it. [liftPx] is how far the
 * panel has followed the finger up, [upwardVelocityPxPerSec] positive upward.
 */
internal fun phoneQuickPanelCloseOnRelease(
    liftPx: Float,
    upwardVelocityPxPerSec: Float,
    panelHeightPx: Float,
    density: Float,
): Boolean {
    if (panelHeightPx <= 0f || density <= 0f) return false
    return liftPx >= panelHeightPx * PhoneQuickPanelLayout.CloseDistanceFraction ||
        upwardVelocityPxPerSec >= PhoneQuickPanelLayout.FlingDpPerSec * density
}
