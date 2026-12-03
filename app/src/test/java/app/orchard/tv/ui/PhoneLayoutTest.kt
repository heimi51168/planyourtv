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
            val icon = PhoneLayout.iconSize(width, columns)
            val gap = PhoneLayout.iconGap(width, columns)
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
            val icon = PhoneLayout.iconSize(width, PhoneLayout.homeColumns(width))
            assertEquals("icon at ${dp}dp", base.value, icon.value, 0.01f)
        }
    }

    @Test
    fun rowPitchLeavesRoomForTheName() {
        for (dp in widths) {
            val width = dp.dp
            val icon = PhoneLayout.iconSize(width, PhoneLayout.homeColumns(width))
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
        assertEquals(0.dp, PhoneLayout.iconGap(360.dp, 1))
    }

    @Test
    fun aFingerOnATileCountsItsNameToo() {
        // The drop target is the tile under the finger (AOSP Launcher3 Workspace.onDrop), and a
        // tile is the icon plus the name under it. A grab near the dragged icon's edge groups
        // just like one in the middle: the finger, not the lifted icon's centre, decides.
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
            val icon = PhoneLayout.iconSize(width, PhoneLayout.homeColumns(width))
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
            val icon = PhoneLayout.iconSize(width, columns)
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
        // Two neighbours' drop areas must not meet: the gutter is always wider than twice the
        // slop, so a release between two icons stays a move rather than a folder.
        for (dp in widths) {
            val width = dp.dp
            val gap = PhoneLayout.iconGap(width, PhoneLayout.homeColumns(width))
            assertTrue("gap at ${dp}dp", gap > PhoneLayout.mergeSlop * 2)
        }
    }
}