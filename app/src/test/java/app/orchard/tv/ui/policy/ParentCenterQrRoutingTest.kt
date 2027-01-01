package app.orchard.tv.ui.policy

import com.planyourtv.policy.PolicyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The top-right parent-center code follows the phone surface that can actually manage the TV:
 * the local web page only while LOCAL and unbound, the mini program once cloud-bound. Anything
 * else hides the hint instead of advertising a surface that would only show its blocked state.
 */
class ParentCenterQrRoutingTest {
    private fun target(
        loaded: Boolean = true,
        mode: PolicyMode = PolicyMode.LOCAL,
        bound: Boolean = false,
        cloudEnabled: Boolean = true,
        webEnabled: Boolean = true,
        qrAllowed: Boolean = true,
    ) = parentQrTarget(loaded, mode, bound, cloudEnabled, webEnabled, qrAllowed)

    @Test
    fun nothingIsShownBeforeTheModeIsLoaded() {
        assertEquals(ParentQrTarget.HIDDEN, target(loaded = false))
        assertEquals(
            ParentQrTarget.HIDDEN,
            target(loaded = false, mode = PolicyMode.CLOUD, bound = true),
        )
    }

    @Test
    fun localUnboundShowsTheWebPage() {
        assertEquals(ParentQrTarget.LOCAL_WEB, target(mode = PolicyMode.LOCAL))
        assertEquals(
            ParentQrTarget.LOCAL_WEB,
            target(mode = PolicyMode.LOCAL, cloudEnabled = false),
        )
    }

    @Test
    fun bindingSwitchesTheCodeEvenBeforeTheCloudModeReturns() {
        assertEquals(
            ParentQrTarget.MINI_PROGRAM,
            target(mode = PolicyMode.CLOUD, bound = true),
        )
        assertEquals(
            ParentQrTarget.MINI_PROGRAM,
            target(mode = PolicyMode.LOCAL, bound = true),
        )
    }

    @Test
    fun cloudWithoutABindingAndChildModeOffShowNothing() {
        assertEquals(ParentQrTarget.HIDDEN, target(mode = PolicyMode.CLOUD))
        assertEquals(ParentQrTarget.HIDDEN, target(mode = PolicyMode.NONE))
    }

    @Test
    fun aDisabledWebSurfaceHidesTheLocalCode() {
        assertEquals(
            ParentQrTarget.HIDDEN,
            target(mode = PolicyMode.LOCAL, webEnabled = false),
        )
    }

    @Test
    fun aCommunityBuildNeverAdvertisesTheMiniProgram() {
        assertEquals(
            ParentQrTarget.HIDDEN,
            target(mode = PolicyMode.CLOUD, bound = true, cloudEnabled = false),
        )
        // A stale bound flag is ignored, like ParentWebAccess.webAllowed() does.
        assertEquals(
            ParentQrTarget.LOCAL_WEB,
            target(mode = PolicyMode.LOCAL, bound = true, cloudEnabled = false),
        )
    }

    @Test
    fun theDisplaySwitchHidesBothTheLocalAndTheMiniProgramCode() {
        assertEquals(
            ParentQrTarget.HIDDEN,
            target(mode = PolicyMode.LOCAL, qrAllowed = false),
        )
        assertEquals(
            ParentQrTarget.HIDDEN,
            target(mode = PolicyMode.CLOUD, bound = true, qrAllowed = false),
        )
    }

    @Test
    fun localModeUsesTheLocalSwitch() {
        assertTrue(
            parentQrAllowed(
                mode = PolicyMode.LOCAL,
                bound = false,
                cloudEnabled = true,
                localVisible = true,
                cloudVisible = false,
            ),
        )
        assertFalse(
            parentQrAllowed(
                mode = PolicyMode.LOCAL,
                bound = false,
                cloudEnabled = true,
                localVisible = false,
                cloudVisible = true,
            ),
        )
    }

    @Test
    fun cloudOrBoundModeUsesTheCloudSwitchAndDefaultsOnForAnOldBackend() {
        assertTrue(
            parentQrAllowed(
                mode = PolicyMode.CLOUD,
                bound = true,
                cloudEnabled = true,
                localVisible = false,
                cloudVisible = null,
            ),
        )
        assertFalse(
            parentQrAllowed(
                mode = PolicyMode.CLOUD,
                bound = true,
                cloudEnabled = true,
                localVisible = true,
                cloudVisible = false,
            ),
        )
        // Binding wins before the mode flips, so the bound cloud switch rules there too.
        assertFalse(
            parentQrAllowed(
                mode = PolicyMode.LOCAL,
                bound = true,
                cloudEnabled = true,
                localVisible = true,
                cloudVisible = false,
            ),
        )
        assertTrue(
            parentQrAllowed(
                mode = PolicyMode.NONE,
                bound = false,
                cloudEnabled = true,
                localVisible = false,
                cloudVisible = false,
            ),
        )
    }
}