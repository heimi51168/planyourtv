package app.orchard.tv.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone home's iPad-style geometry: fixed square icons, margins that clear the glass plate,
 * and gutters that fill the row exactly. Pure arithmetic, so it runs as a JVM test.
 */
class PhoneLayoutTest {
    private val widths = listOf(320, 340, 360, 412, 600, 686, 820, 900, 1097, 1280)

    @Test
    fun columnsFollowTheBreakpoints() {
        assertEquals(3, PhoneLayout.homeColumns(320.dp))
        assertEquals(4, PhoneLayout.homeColumns(340.dp))
        assertEquals(4, PhoneLayout.homeColumns(412.dp))
        assertEquals(5, PhoneLayout.homeColumns(600.dp))
        assertEquals(5, PhoneLayout.homeColumns(686.dp))
        assertEquals(5, PhoneLayout.homeColumns(820.dp))
        assertEquals(6, PhoneLayout.homeColumns(900.dp))
        assertEquals(6, PhoneLayout.homeColumns(1097.dp))
        assertEquals(6, PhoneLayout.homeColumns(1280.dp))
    }

    @Test
    fun aRowSpansExactlyTheMargins() {
        for (dp in widths) {
            val width = dp.dp
            val columns = PhoneLayout.homeColumns(width)
            val margin = PhoneLayout.gridMargin(width)
            val icon = PhoneLayout.iconSize(width, width, columns)
            val gap = PhoneLayout.iconGap(width, width, columns)
            assertTrue("icon at ${dp}dp", icon > 0.dp)
            assertTrue("gap at ${dp}dp", gap >= 0.dp)
            val row = margin * 2 + icon * columns + gap * (columns - 1)
            assertEquals("row width at ${dp}dp", width.value, row.value, 0.01f)
        }
    }

    @Test
    fun marginsClearTheGlassPlate() {
        for (dp in widths) {
            // The plate extends PlatePadH (26dp) outside the grid on each side.
            assertTrue("margin at ${dp}dp", PhoneLayout.gridMargin(dp.dp) >= 32.dp)
        }
    }

    @Test
    fun iconsKeepTheirBaseSizeOnRealWidths() {
        for (dp in widths) {
            val width = dp.dp
            val base = when {
                dp >= 600 -> 68.dp
                dp >= 340 -> 56.dp
                else -> 52.dp // very narrow phones get the smallest base icon
            }
            val icon = PhoneLayout.iconSize(width, width, PhoneLayout.homeColumns(width))
            assertEquals("icon at ${dp}dp", base.value, icon.value, 0.01f)
        }
    }

    @Test
    fun iconsKeepTheirSizeWhenTheWindowRotates() {
        // The base size follows the shorter side: a rotated phone or tablet keeps the icons of
        // its portrait and landscape windows the same size.
        assertEquals(56.dp, PhoneLayout.iconSize(360.dp, 800.dp, 4))
        assertEquals(56.dp, PhoneLayout.iconSize(722.dp, 360.dp, 5))
        assertEquals(68.dp, PhoneLayout.iconSize(800.dp, 1280.dp, 5))
        assertEquals(68.dp, PhoneLayout.iconSize(1280.dp, 800.dp, 6))
    }

    @Test
    fun dockRowTopSitsTwentyDpAboveTheBottomAndInsideThePadPlate() {
        // Phone: 20dp above the bottom edge (above the navigation bar).
        assertEquals(766.dp - 56.dp - 20.dp, PhoneLayout.dockRowTop(360.dp, 766.dp, 56.dp))
        assertEquals(360.dp - 56.dp - 20.dp, PhoneLayout.dockRowTop(722.dp, 360.dp, 56.dp))
        // Tablet (pad): 20dp bottom margin plus the 8dp plate padding above the icon row.
        assertEquals(800.dp - 68.dp - 20.dp - 8.dp, PhoneLayout.dockRowTop(1280.dp, 800.dp, 68.dp))
        // The plate top edge is 8dp above the icon row on a pad and equals the icon top on a phone.
        assertEquals(800.dp - 68.dp - 20.dp - 8.dp - 8.dp, PhoneLayout.dockTopEdge(1280.dp, 800.dp, 68.dp))
        assertEquals(766.dp - 56.dp - 20.dp, PhoneLayout.dockTopEdge(360.dp, 766.dp, 56.dp))
    }

    @Test
    fun dockKeepsAFloatingTwentyDpGapOnPhonesAndPads() {
        assertEquals(20.dp, PhoneLayout.dockMarginBottom(722.dp, 360.dp))
        assertEquals(20.dp, PhoneLayout.dockMarginBottom(360.dp, 800.dp))
        assertEquals(20.dp, PhoneLayout.dockMarginBottom(1280.dp, 800.dp))
        assertEquals(20.dp, PhoneLayout.dockMarginBottom(686.dp, 1097.dp))
    }

    @Test
    fun topChromeClearsATallStatusBarOrCutout() {
        // Ordinary 24dp status bar: the phone/tablet reference offsets stay unchanged.
        assertEquals(28.dp, phoneTopChromeOffset(28.dp, 24.dp, 4.dp))
        assertEquals(34.dp, phoneTopChromeOffset(34.dp, 24.dp, 10.dp))
        // Huawei ELS-AN00: 154px = 46.5dp status bar / cutout; the pill moves below it and keeps
        // the same gap, instead of being covered from its 28dp top.
        assertEquals(50.5.dp, phoneTopChromeOffset(28.dp, 46.5.dp, 4.dp))
        assertEquals(56.5.dp, phoneTopChromeOffset(34.dp, 46.5.dp, 10.dp))
        // No visible status bar inset falls back to the reference base.
        assertEquals(28.dp, phoneTopChromeOffset(28.dp, 0.dp, 4.dp))
        // The control-center panel has no extra gap: ordinary 24dp stays 24dp, and the tall
        // Huawei inset becomes its own top edge so the rounded panel clears the status bar.
        assertEquals(24.dp, phoneTopChromeOffset(24.dp, 24.dp, 0.dp))
        assertEquals(46.5.dp, phoneTopChromeOffset(24.dp, 46.5.dp, 0.dp))
    }

    @Test
    fun tabletSplitUsesTheShortSideBoundary() {
        // Matches phoneIsTablet() and MainActivity's portrait lock: a phone's short side stays
        // below 600dp (52 is ~362dp, 121 is ~411dp); a tablet is at or above it.
        assertFalse(phoneIsTabletShortSide(599))
        assertTrue(phoneIsTabletShortSide(600))
        assertTrue(phoneIsTabletShortSide(800))
    }

    @Test
    fun rowPitchLeavesRoomForTheName() {
        for (dp in widths) {
            val width = dp.dp
            val icon = PhoneLayout.iconSize(width, width, PhoneLayout.homeColumns(width))
            val pitch = PhoneLayout.rowPitch(icon, width)
            assertEquals(
                "pitch at ${dp}dp",
                (icon + PhoneLayout.nameRoom + PhoneLayout.rowGap(width)).value,
                pitch.value,
                0.01f,
            )
            assertTrue("pitch at ${dp}dp", pitch > icon)
        }
    }

    @Test
    fun aSingleColumnHasNoGutter() {
        assertEquals(0.dp, PhoneLayout.iconGap(360.dp, 360.dp, 1))
    }

    @Test
    fun aFingerOnATileCountsItsNameToo() {
        // The return-to-folder check hits the tile under the finger or the lifted icon, and a
        // tile is the icon plus the name under it: an app dragged back over its own folder's
        // name also returns rather than dropping next to it.
        val tile = 100f
        val cell = 150f // icon + name room
        val slop = 10f
        val at = Offset(0f, 0f)
        assertTrue(PhoneLayout.fingerOnTile(Offset(50f, 50f), at, tile, cell, slop))
        assertTrue(PhoneLayout.fingerOnTile(Offset(0f, 0f), at, tile, cell, slop))
        assertTrue(PhoneLayout.fingerOnTile(Offset(100f, 100f), at, tile, cell, slop))
        assertTrue(PhoneLayout.fingerOnTile(Offset(-slop, 50f), at, tile, cell, slop))
        assertTrue(PhoneLayout.fingerOnTile(Offset(tile + slop, 50f), at, tile, cell, slop))
        assertFalse(PhoneLayout.fingerOnTile(Offset(-slop - 1f, 50f), at, tile, cell, slop))
        assertFalse(PhoneLayout.fingerOnTile(Offset(tile + slop + 1f, 50f), at, tile, cell, slop))
        assertFalse(PhoneLayout.fingerOnTile(Offset(50f, -slop - 1f), at, tile, cell, slop))
        // The name is part of the drop area; the floor of the cell is the last pixel that counts.
        assertTrue(PhoneLayout.fingerOnTile(Offset(50f, tile + 10f), at, tile, cell, slop))
        assertTrue(PhoneLayout.fingerOnTile(Offset(50f, cell + slop), at, tile, cell, slop))
        assertFalse(PhoneLayout.fingerOnTile(Offset(50f, cell + slop + 1f), at, tile, cell, slop))
    }

    @Test
    fun theRowGapStaysOutsideTheDropArea() {
        // The drop area ends at the tile's name; the next row's icon starts a clear gutter later,
        // so a release between two rows is still a move rather than a folder.
        for (dp in widths) {
            val width = dp.dp
            val icon = PhoneLayout.iconSize(width, width, PhoneLayout.homeColumns(width))
            val cell = icon + PhoneLayout.nameRoom
            val gapToNextRow = PhoneLayout.rowPitch(icon, width) - cell
            assertTrue("row gap at ${dp}dp", gapToNextRow > PhoneLayout.mergeSlop * 2)
        }
    }

    @Test
    fun theFolderPopupRowFitsItsCard() {
        // The popup card keeps the home icon size and column count but is narrower than the
        // window; its gutter is whatever the card leaves over, and a row never overflows it.
        for (dp in widths) {
            val width = dp.dp
            val columns = PhoneLayout.homeColumns(width)
            val icon = PhoneLayout.iconSize(width, width, columns)
            val card = minOf(PhoneLayout.dialogMaxWidth, width - PhoneLayout.overlayMargin * 2)
            val content = card - 20.dp * 2 // the card's own side padding
            val gap = PhoneLayout.folderGap(content, icon, columns)
            assertTrue("gap at ${dp}dp", gap >= 0.dp)
            val row = icon * columns + gap * (columns - 1)
            assertTrue("row at ${dp}dp fits the card", row <= content)
            assertEquals("single-column card at ${dp}dp", 0.dp, PhoneLayout.folderGap(content, icon, 1))
        }
    }

    @Test
    fun theGutterBetweenMergeAreasKeepsAReorderBand() {
        // Two neighbours' finger hit areas must not meet: the gutter is always wider than twice
        // the slop, so a return-to-folder hit never straddles two tiles.
        for (dp in widths) {
            val width = dp.dp
            val gap = PhoneLayout.iconGap(width, width, PhoneLayout.homeColumns(width))
            assertTrue("gap at ${dp}dp", gap > PhoneLayout.mergeSlop * 2)
        }
    }

    @Test
    fun aFolderDragStartsWhenTheIconCoversHalfTheTarget() {
        // A drag out of a folder, and the lock desktop, judge the fragment on the base tile: a
        // release folds the two once the icon covers half of the target (owner's vivo rule,
        // 2026-12-06). The Home drag judges the drawn icon instead — see
        // theHomeFoldJudgesTheDrawnIcon. A release on the name under the icon or a loose drop
        // is still a plain move.
        val tile = 100f
        val threshold = PhoneLayout.mergeOverlapFraction
        assertEquals(1f, PhoneLayout.iconOverlapFraction(Offset.Zero, Offset.Zero, tile, tile), 0.0001f)
        // The helper is the covered share: a tenth of the edge off along one axis covers 90%.
        assertEquals(0.9f, PhoneLayout.iconOverlapFraction(Offset(10f, 0f), Offset.Zero, tile, tile), 0.0001f)
        // The boundary: half the edge off along one axis is exactly half the icon and folds;
        // a hair more moves.
        assertTrue(
            PhoneLayout.iconOverlapFraction(Offset(tile / 2, 0f), Offset.Zero, tile, tile) >= threshold,
        )
        assertFalse(
            PhoneLayout.iconOverlapFraction(Offset(tile / 2 + 0.01f, 0f), Offset.Zero, tile, tile) >= threshold,
        )
        // A diagonal drop is tighter than a single-axis one: a quarter off both folds (0.5625),
        // 30% off both moves (0.49).
        assertTrue(
            PhoneLayout.iconOverlapFraction(Offset(25f, 25f), Offset.Zero, tile, tile) >= threshold,
        )
        assertFalse(
            PhoneLayout.iconOverlapFraction(Offset(30f, 30f), Offset.Zero, tile, tile) >= threshold,
        )
        // The name sits under the icon: with the lifted icon over the name it covers none of
        // the icon, so landing on the name is a move, not a folder.
        assertFalse(
            PhoneLayout.iconOverlapFraction(Offset(0f, tile), Offset.Zero, tile, tile) >= threshold,
        )
        // Icons that do not overlap at all cover nothing of each other.
        assertEquals(0f, PhoneLayout.iconOverlapFraction(Offset(tile, 0f), Offset.Zero, tile, tile), 0.0001f)
        assertEquals(0f, PhoneLayout.iconOverlapFraction(Offset(200f, 200f), Offset.Zero, tile, tile), 0.0001f)
    }

    @Test
    fun aReleaseBetweenTwoIconsIsAMove() {
        // Halfway to the neighbour's slot the lifted icon covers none of the neighbour icon, so
        // dragging an app out of a folder and letting go in the gap moves it instead of folding
        // it into whatever tile happens to be nearest.
        for (dp in widths) {
            val width = dp.dp
            val columns = PhoneLayout.homeColumns(width)
            val icon = PhoneLayout.iconSize(width, width, columns)
            val gap = PhoneLayout.iconGap(width, width, columns)
            val halfway = ((icon + gap) / 2).value
            assertFalse(
                "halfway at ${dp}dp",
                PhoneLayout.iconOverlapFraction(Offset(halfway, 0f), Offset.Zero, icon.value, icon.value) >=
                    PhoneLayout.mergeOverlapFraction,
            )
        }
    }

    @Test
    fun theHomeFoldJudgesTheDrawnIcon() {
        // The picked-up icon is drawn 1.08x on the phone home, and a fingertip aims the icon it
        // sees. The owner's own merge landing covered 0.4996 of the target as drawn (measured
        // on the OnePlus 9) but only about 0.46 on the 56dp base tile — under the shared half
        // rule, which is why horizontal folds almost never armed (owner report, 2026-12-06).
        val tile = 100f
        val scale = PhoneLayout.dragLiftScale
        val grow = tile * (scale - 1f) / 2f
        assertEquals(
            1f,
            PhoneLayout.iconOverlapFraction(Offset.Zero, Offset.Zero, tile, tile, scale),
            0.0001f,
        )
        // Grown about its centre: shifted by the overhang it still covers the whole target.
        assertEquals(
            1f,
            PhoneLayout.iconOverlapFraction(Offset(grow, 0f), Offset.Zero, tile, tile, scale),
            0.0001f,
        )
        // Half the drawn icon past the target's left edge covers exactly half the target.
        val halfOff = tile / 2f + grow
        assertEquals(
            0.5f,
            PhoneLayout.iconOverlapFraction(Offset(halfOff, 0f), Offset.Zero, tile, tile, scale),
            0.0001f,
        )
        assertTrue(
            PhoneLayout.iconOverlapFraction(Offset(halfOff, 0f), Offset.Zero, tile, tile, scale) >=
                PhoneLayout.homeMergeEntryFraction,
        )
        // The base tile at the same pose is short of the shared half rule, which is the Home
        // bug this scale fixes.
        assertEquals(
            0.5f - grow / tile,
            PhoneLayout.iconOverlapFraction(Offset(halfOff, 0f), Offset.Zero, tile, tile),
            0.0001f,
        )
        assertFalse(
            PhoneLayout.iconOverlapFraction(Offset(halfOff, 0f), Offset.Zero, tile, tile) >=
                PhoneLayout.mergeOverlapFraction,
        )
    }

    @Test
    fun theHomeFoldBandsStayClearOfEveryGutter() {
        // Aiming into a gutter is a move: at its centre the drawn icon covers less than any of
        // the fold bands on every phone width, so a release there never arms and an armed fold
        // disarms before the finger gets there. The tightest is a 340dp four-column window,
        // whose 17.3dp gutter puts the drawn icon at about 0.385 of the target.
        assertTrue(PhoneLayout.homeMergeReleaseFraction < PhoneLayout.homeMergeHoverFraction)
        assertTrue(PhoneLayout.homeMergeHoverFraction < PhoneLayout.homeMergeEntryFraction)
        for (dp in widths) {
            val width = dp.dp
            val columns = PhoneLayout.homeColumns(width)
            val icon = PhoneLayout.iconSize(width, width, columns)
            val gap = PhoneLayout.iconGap(width, width, columns)
            val halfway = ((icon + gap) / 2).value
            val overlap = PhoneLayout.iconOverlapFraction(
                Offset(halfway, 0f), Offset.Zero, icon.value, icon.value, PhoneLayout.dragLiftScale,
            )
            assertTrue("hold at the ${dp}dp gutter", overlap < PhoneLayout.homeMergeReleaseFraction)
            assertTrue("hover at the ${dp}dp gutter", overlap < PhoneLayout.homeMergeHoverFraction)
            assertTrue("entry at the ${dp}dp gutter", overlap < PhoneLayout.homeMergeEntryFraction)
        }
    }

    @Test
    fun anArmedHomeFoldHoldsUntilTheDrawnIconSlipsOff() {
        // Once armed, a fingertip's small drift keeps the fold: it disarms once the drawn icon
        // covers less than homeMergeReleaseFraction of the target. Just inside the hold still
        // folds; a hair below it is a move again.
        val tile = 100f
        val scale = PhoneLayout.dragLiftScale
        val grow = tile * (scale - 1f) / 2f
        val holdOffset = tile + grow - PhoneLayout.homeMergeReleaseFraction * tile
        assertTrue(
            PhoneLayout.iconOverlapFraction(Offset(holdOffset, 0f), Offset.Zero, tile, tile, scale) >=
                PhoneLayout.homeMergeReleaseFraction,
        )
        assertFalse(
            PhoneLayout.iconOverlapFraction(Offset(holdOffset + 0.01f, 0f), Offset.Zero, tile, tile, scale) >=
                PhoneLayout.homeMergeReleaseFraction,
        )
        // The instant aim is well inside the hold band, so an armed fold never drops out on the
        // way to its own entry.
        val entryOffset = tile + grow - PhoneLayout.homeMergeEntryFraction * tile
        assertTrue(
            PhoneLayout.iconOverlapFraction(Offset(entryOffset, 0f), Offset.Zero, tile, tile, scale) >=
                PhoneLayout.homeMergeReleaseFraction,
        )
    }
}