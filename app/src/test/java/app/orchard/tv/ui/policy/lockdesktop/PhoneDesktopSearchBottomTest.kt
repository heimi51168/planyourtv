package app.orchard.tv.ui.policy.lockdesktop

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The bottom seat of the phone search box: clear of the navigation bar band, and above the
 * soft keyboard while it is up. The phone window is edge to edge (decor-fits off), so Android
 * does not resize it for the IME; the search overlay has to apply the IME inset itself.
 */
class PhoneDesktopSearchBottomTest {
    @Test
    fun withoutKeyboardTheBoxSitsAboveTheNavigationBar() {
        assertEquals(
            LockDockSearchBarGap,
            phoneSearchBarBottom(navBottom = 0.dp, imeBottom = 0.dp),
        )
        assertEquals(
            48.dp + LockDockSearchBarGap,
            phoneSearchBarBottom(navBottom = 48.dp, imeBottom = 0.dp),
        )
    }

    @Test
    fun theKeyboardInsetLiftsTheBoxAndItsFieldAboveTheIme() {
        // Honor CLK-AN00 (118): 949px = ~316dp keyboard inset, larger than the nav bar band.
        assertEquals(
            316.dp + LockDockSearchBarGap,
            phoneSearchBarBottom(navBottom = 48.dp, imeBottom = 316.dp),
        )
        // The nav band never adds to the IME inset (the IME inset already covers the bottom edge).
        assertEquals(
            phoneSearchBarBottom(navBottom = 0.dp, imeBottom = 316.dp),
            phoneSearchBarBottom(navBottom = 48.dp, imeBottom = 316.dp),
        )
        assertEquals(
            phoneSearchBarBottom(navBottom = 0.dp, imeBottom = 316.dp),
            phoneSearchBarBottom(navBottom = 316.dp, imeBottom = 316.dp),
        )
    }
}
