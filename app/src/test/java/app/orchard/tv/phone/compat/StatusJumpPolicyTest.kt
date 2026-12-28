package app.orchard.tv.phone.compat

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StatusJumpPolicyTest {
    private val available = SettingsRoute.Available(Intent("android.settings.ACCESSIBILITY_SETTINGS"))
    private val unavailable = SettingsRoute.Unavailable(
        UnavailableReason.ROUTE_NOT_RESOLVABLE,
        listOf("设置 → 无障碍"),
    )

    @Test
    fun pendingRowsAreClickableInEveryBuildWhenRouteExists() {
        assertTrue(StatusJumpPolicy.canJump(available, granted = false, allowGrantedJump = false))
        assertTrue(StatusJumpPolicy.canJump(available, granted = false, allowGrantedJump = true))
    }

    @Test
    fun grantedRowsFollowBuildMode() {
        assertTrue(StatusJumpPolicy.canJump(available, granted = true, allowGrantedJump = true))
        assertFalse(StatusJumpPolicy.canJump(available, granted = true, allowGrantedJump = false))
    }

    @Test
    fun unavailableRouteIsNeverClickable() {
        assertFalse(StatusJumpPolicy.canJump(null, granted = false, allowGrantedJump = true))
        assertFalse(StatusJumpPolicy.canJump(unavailable, granted = false, allowGrantedJump = true))
        assertFalse(StatusJumpPolicy.canJump(unavailable, granted = true, allowGrantedJump = true))
    }
}