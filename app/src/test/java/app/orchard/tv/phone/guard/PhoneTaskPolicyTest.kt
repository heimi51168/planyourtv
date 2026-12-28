package app.orchard.tv.phone.guard

import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTaskPolicyTest {
    @Test
    fun desktopTaskIsAlwaysHiddenFromRecents() {
        // The desktop must never appear in Recents in any policy mode, otherwise it can be
        // swiped away and the guard killed. Trimming ROMs are handled by the floating seam.
        assertTrue(PhoneTaskPolicy.excludeOwnTask())
    }
}
