package app.orchard.tv.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Paged Home geometry: pad 6x4, phone 4x5 app pages / 4x3 clock page (2026-12-27 design). */
class PhoneHomePagesLayoutTest {
    private fun assertDp(expected: Float, actual: Float, label: String, tol: Float = 0.05f) {
        assertEquals(label, expected, actual, tol)
    }

    @Test fun pad116PortraitIsSixByFourWithPlateAndCenteredIndicator() {
        val spec = PhoneLayout.homePageSpec(width = 800.dp, usableHeight = 1237.dp, contentTop = 92.dp)
        assertNotNull(spec)
        spec!!
        assertEquals(6, spec.columns)
        assertEquals(4, spec.rows)
        assertEquals(24, spec.pageSize)
        assertDp(68f, spec.tile.value, "tile")
        assertDp(108f, spec.pitchX.value, "pitchX")
        assertDp(76f, spec.x0.value, "x0")
        // Dock plate top = 1237 - 20 - 84 = 1133; icon top 1141; grid limit 1117.
        assertDp(1141f, spec.dockTop.value, "dockTop", 0.01f)
        // Four rows spread evenly between contentTop 92 and limit 1117: free 633 / 5 = 126.6.
        assertDp(224.6f, spec.pitchY.value, "pitchY")
        assertDp(218.6f, spec.gridTop.value, "gridTop")
        val lastBottom = spec.gridTop + spec.pitchY * 3 + spec.tile + PhoneLayout.pageNameRoom
        assertDp(990.4f, lastBottom.value, "last row bottom")
        // Indicator centered between the last row bottom and the plate top: (990.4 + 1133)/2 + 3.
        assertDp(1064.7f, spec.indicatorY.value, "indicatorY")
        assertDp((lastBottom + (spec.dockTop - PhoneLayout.padDockBoxPadV)).value / 2f + 3f, spec.indicatorY.value, "indicator center")
    }

    @Test fun pad116LandscapeIsSixByFour() {
        val spec = PhoneLayout.homePageSpec(width = 1333.dp, usableHeight = 764.dp, contentTop = 92.dp)
        assertNotNull(spec)
        spec!!
        assertEquals(6, spec.columns)
        assertEquals(4, spec.rows)
        assertEquals(24, spec.pageSize)
        assertDp(144f, spec.pitchX.value, "pitchX")
        assertDp(234.5f, spec.x0.value, "x0")
        assertDp(130f, spec.pitchY.value, "pitchY")
        assertDp(124f, spec.gridTop.value, "gridTop")
        assertDp(668f, spec.dockTop.value, "dockTop", 0.01f)
        assertDp(639f, spec.indicatorY.value, "indicatorY")
    }

    @Test fun honor120PadLandscapeFitsFourRowsAboveIndicator() {
        val spec = PhoneLayout.homePageSpec(width = 1097.dp, usableHeight = 686.dp, contentTop = 92.dp)!!
        assertEquals(6, spec.columns)
        assertEquals(4, spec.rows)
        assertDp(144f, spec.pitchX.value, "pitchX")
        assertDp(116.5f, spec.x0.value, "x0")
        assertTrue(spec.pitchY >= 110.dp)
        // Plate top 582, icon top 590.
        assertDp(590f, spec.dockTop.value, "dockTop", 0.01f)
        assertDp(568.8f, spec.indicatorY.value, "indicatorY")
        val lastRowBottom = spec.gridTop + spec.pitchY * (spec.rows - 1) + spec.tile + PhoneLayout.pageNameRoom
        assertTrue("last row stays inside the grid limit: $lastRowBottom", lastRowBottom <= spec.indicatorY - 12.dp)
        assertDp((lastRowBottom + (spec.dockTop - PhoneLayout.padDockBoxPadV)).value / 2f + 3f, spec.indicatorY.value, "indicator center")
    }

    @Test fun honor120PadPortraitPlateSitsTwentyDpAboveTheNavBar() {
        val usableH = 1061.71f
        val spec = PhoneLayout.homePageSpec(width = 686.dp, usableHeight = usableH.dp, contentTop = 92.dp)!!
        val dock = PhoneLayout.padDockSpec(686.dp, usableH.dp, shortSide = 686.dp)!!
        assertDp(usableH - 20f - 68f - 8f, dock.top.value, "icon top", 0.02f)
        assertDp(usableH - 104f, dock.boxTop.value, "box top", 0.02f)
        assertDp(usableH - 20f, dock.boxBottom.value, "box bottom", 0.02f)
        assertDp(84f, dock.boxHeight.value, "box height", 0.02f)
        assertDp((usableH - 104f), spec.dockTop.value - PhoneLayout.padDockBoxPadV.value, "spec box top", 0.02f)
        assertEquals(6, spec.columns)
        assertEquals(4, spec.rows)
    }

    @Test fun phone121UsesFourByFiveAtMainstreamPitch() {
        val spec = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 758.dp, contentTop = 96.dp)!!
        assertEquals(4, spec.columns)
        assertEquals(5, spec.rows)
        assertEquals(20, spec.pageSize)
        assertDp(56f, spec.tile.value, "tile", 0.01f)
        assertDp(32f, spec.x0.value, "x0", 0.01f)
        assertDp(100f, spec.pitchY.value, "pitchY", 0.01f)
        assertDp(682f, spec.dockTop.value, "dockTop", 0.01f)
        assertDp(618f, spec.gridBottom.value, "gridBottom", 0.01f)
        assertDp(132f, spec.gridTop.value, "gridTop", 0.01f)
        assertDp(36f, (spec.gridTop - 96.dp).value, "top padding", 0.01f)
        assertDp(653f, spec.indicatorY.value, "indicatorY", 0.01f)
        assertDp(650f, (spec.indicatorY - 3.dp).value, "indicator center", 0.01f)
        // Indicator is centered between grid bottom and dock top on the phone.
        assertDp(((spec.gridBottom + spec.dockTop) / 2).value + 3f, spec.indicatorY.value, "centered indicator")
    }

    @Test fun phone118And114FollowTheSameRules() {
        val spec118 = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 766.dp, contentTop = 103.dp)!!
        assertEquals(5, spec118.rows)
        assertEquals(20, spec118.pageSize)
        assertDp(100f, spec118.pitchY.value, "118 pitch")
        assertDp(690f, spec118.dockTop.value, "118 dock")
        assertDp(626f, spec118.gridBottom.value, "118 baseline")
        assertDp(140f, spec118.gridTop.value, "118 gridTop")
        assertDp(37f, (spec118.gridTop - 103.dp).value, "118 top padding")
        assertDp(661f, spec118.indicatorY.value, "118 indicator")

        val spec114 = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 776.dp, contentTop = 103.dp)!!
        assertEquals(5, spec114.rows)
        assertDp(700f, spec114.dockTop.value, "114 dock")
        assertDp(636f, spec114.gridBottom.value, "114 baseline")
        assertDp(150f, spec114.gridTop.value, "114 gridTop")
        assertDp(47f, (spec114.gridTop - 103.dp).value, "114 top padding")
        assertDp(671f, spec114.indicatorY.value, "114 indicator")
        assertDp(20f, PhoneLayout.dockMarginBottom(360.dp, 776.dp).value, "114 dock bottom gap", 0.01f)
        assertDp(20f, PhoneLayout.dockMarginBottom(686.dp, 1097.dp).value, "pad dock bottom gap", 0.01f)
    }

    @Test fun shortPhoneWindowLowersBaselineBeforeCompressingRowGap() {
        // usable 718 / contentTop 94: 5 rows at pitch 100 need 486; ideal baseline 578 leaves 484.
        val tight = PhoneLayout.homePageSpec(width = 431.dp, usableHeight = 718.dp, contentTop = 94.dp)!!
        assertEquals(5, tight.rows)
        assertDp(642f, tight.dockTop.value, "dockTop")
        assertDp(62f, (tight.dockTop - tight.gridBottom).value, "gap lowered to 62", 0.01f)
        assertDp(580f, tight.gridBottom.value, "baseline", 0.01f)
        assertDp(100f, tight.pitchY.value, "pitch kept 100", 0.01f)
        assertDp(94f, tight.gridTop.value, "top meets contentTop", 0.01f)
        assertDp(((tight.gridBottom + tight.dockTop) / 2).value + 3f, tight.indicatorY.value, "indicator recentered")

        // usable 672: the gap already hit its 24dp floor, so the row gap compresses 14 -> 12.
        val shorter = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 672.dp, contentTop = 94.dp)!!
        assertEquals(5, shorter.rows)
        assertDp(596f, shorter.dockTop.value, "dockTop")
        assertDp(24f, (shorter.dockTop - shorter.gridBottom).value, "gap floor 24", 0.01f)
        assertDp(98f, shorter.pitchY.value, "pitch compressed to 98", 0.01f)
        assertDp(98f - PhoneLayout.pageNameRoom.value, (shorter.pitchY - PhoneLayout.pageNameRoom).value, "row gap 12", 0.01f)

        // usable 664: even 12dp gaps do not fit, so the pitch compresses proportionally (no 6-row fallback).
        val extreme = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 664.dp, contentTop = 94.dp)!!
        assertEquals(5, extreme.rows)
        assertDp(96f, extreme.pitchY.value, "pitch proportional", 0.01f)
    }

    @Test fun pageCountAndSlotMapping() {
        val spec = PhoneLayout.homePageSpec(width = 800.dp, usableHeight = 1237.dp, contentTop = 92.dp)!!
        assertEquals(0, spec.pageCount(0))
        assertEquals(1, spec.pageCount(24))
        assertEquals(2, spec.pageCount(25))
        val (x, y) = spec.slotTopLeft(7)
        assertEquals(spec.x0 + spec.pitchX, x)
        assertEquals(spec.gridTop + spec.pitchY, y)
        assertEquals(56, spec.globalIndex(page = 2, slot = 3, pageStart = 5))

        val phone = PhoneLayout.homePageSpec(width = 360.dp, usableHeight = 758.dp, contentTop = 96.dp)!!
        assertEquals(0, phone.pageCount(0))
        assertEquals(1, phone.pageCount(20))
        assertEquals(2, phone.pageCount(21))
        // Last slot of a 5-row page sits exactly one cell block above the shared baseline.
        val (_, lastY) = phone.slotTopLeft(19)
        assertDp(phone.gridBottom.value, (lastY + phone.tile + PhoneLayout.pageNameRoom).value, "last row bottom on baseline")
        assertDp(532f, lastY.value, "row 5 top")
        assertEquals(12 + 2 * 20 + 3, phone.globalIndex(page = 2, slot = 3, pageStart = 12))
    }

    @Test fun padPortraitMarginsAreSymmetricAndRowsSpread() {
        val spec = PhoneLayout.homePageSpec(width = 800.dp, usableHeight = 1237.dp, contentTop = 92.dp)!!
        val contentTop = 92.dp
        val limit = spec.dockTop - PhoneLayout.padDockBoxPadV - 16.dp
        val topMargin = spec.gridTop - contentTop
        val lastBottom = spec.gridTop + spec.pitchY * (spec.rows - 1) + spec.tile + PhoneLayout.pageNameRoom
        val bottomMargin = limit - lastBottom
        assertEquals(topMargin.value, bottomMargin.value, 0.05f)
        assertTrue(spec.pitchY > 200.dp)
        val rowGap = spec.pitchY - spec.tile - PhoneLayout.pageNameRoom
        assertEquals(topMargin.value, rowGap.value, 0.05f)
        assertEquals(bottomMargin.value, rowGap.value, 0.05f)
    }

    @Test fun pagedRowPlacementAutoAdjustsForFiveRows() {
        val available = 847.dp
        val cell = 98.dp
        val four = PhoneLayout.pagedRowPlacement(available, cell, 4)
        val five = PhoneLayout.pagedRowPlacement(available, cell, 5)
        assertEquals(91f, four.first.value, 0.01f)
        assertEquals(189f, four.second.value, 0.01f)
        assertEquals(59.5f, five.first.value, 0.01f)
        assertEquals(157.5f, five.second.value, 0.01f)
        val usedFive = five.first * 2 + cell * 5 + (five.second - cell) * 4
        assertEquals(available.value, usedFive.value, 0.05f)
    }

    @Test fun favoritesColumnsPadSixPhoneFour() {
        assertEquals(6, PhoneLayout.favoritesColumns(800.dp, 1237.dp))
        assertEquals(6, PhoneLayout.favoritesColumns(1333.dp, 764.dp))
        assertEquals(4, PhoneLayout.favoritesColumns(360.dp, 804.dp))
        assertEquals(4, PhoneLayout.favoritesColumns(400.dp, 900.dp))
    }

    @Test fun invalidWindowReturnsNull() {
        assertNull(PhoneLayout.homePageSpec(0.dp, 800.dp, 80.dp))
        assertNull(PhoneLayout.homePageSpec(360.dp, 0.dp, 80.dp))
    }
}
