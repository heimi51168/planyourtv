package app.orchard.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure time-window + overlap tests for the paged grid drop preview. */
class PagedDropDecisionTest {
    private fun sample(
        overlap: Float,
        mergeEligible: Boolean = true,
        canInsert: Boolean = true,
        key: String = "a",
        page: Int = 1,
        cell: Int = 1,
        localSlot: Int = 1,
    ) = PagedDropSample(
        page = page,
        cell = cell,
        localSlot = localSlot,
        key = key,
        overlap = overlap,
        mergeEligible = mergeEligible,
        canInsert = canInsert,
    )

    @Test
    fun continuousSixtyPercentFor300msArmsMergeWithHysteresis() {
        var d = stepPagedDrop(null, sample(0.70f), 0)
        assertNull(d.mode)
        assertNotNull(d.evidence)
        d = stepPagedDrop(d.evidence, sample(0.65f), 299)
        assertNull(d.mode)
        d = stepPagedDrop(d.evidence, sample(0.61f), 300)
        assertEquals(PagedDropMode.MERGE, d.mode)
        assertTrue(d.evidence!!.mergeHeld)
        // Between 50% and 60% the armed merge holds (hysteresis).
        d = stepPagedDrop(d.evidence, sample(0.55f), 350)
        assertEquals(PagedDropMode.MERGE, d.mode)
        // Below 50% it disarms; a gap still needs a fresh 300ms below the merge condition.
        d = stepPagedDrop(d.evidence, sample(0.45f), 400)
        assertNull(d.mode)
        assertFalse(d.evidence!!.mergeHeld)
        d = stepPagedDrop(d.evidence, sample(0.30f), 699)
        assertNull(d.mode)
        d = stepPagedDrop(d.evidence, sample(0.30f), 700)
        assertEquals(PagedDropMode.GAP, d.mode)
        assertTrue(d.evidence!!.gapOpen)
    }

    @Test
    fun aBriefDropBelowSixtyRestartsTheMergeWindow() {
        var d = stepPagedDrop(null, sample(0.70f), 0)
        d = stepPagedDrop(d.evidence, sample(0.55f), 200)
        assertNull(d.mode)
        d = stepPagedDrop(d.evidence, sample(0.70f), 250)
        assertNull(d.mode)
        d = stepPagedDrop(d.evidence, sample(0.70f), 549)
        assertNull(d.mode)
        d = stepPagedDrop(d.evidence, sample(0.70f), 550)
        assertEquals(PagedDropMode.MERGE, d.mode)
    }

    @Test
    fun belowMergeFor300msOpensTheGapAndNeverSwitchesToMerge() {
        var d = stepPagedDrop(null, sample(0.30f), 0)
        assertNull(d.mode)
        d = stepPagedDrop(d.evidence, sample(0.30f), 299)
        assertNull(d.mode)
        d = stepPagedDrop(d.evidence, sample(0.30f), 300)
        assertEquals(PagedDropMode.GAP, d.mode)
        assertTrue(d.evidence!!.gapOpen)
        // Even full overlap after the gap opened keeps the move preview, never merge.
        d = stepPagedDrop(d.evidence, sample(0.95f), 400)
        assertEquals(PagedDropMode.GAP, d.mode)
        assertFalse(d.evidence!!.mergeHeld)
    }

    @Test
    fun mergeIneligibleOrFullCannotOpenAMerge() {
        var d = stepPagedDrop(null, sample(0.90f, mergeEligible = false), 0)
        d = stepPagedDrop(d.evidence, sample(0.90f, mergeEligible = false), 300)
        assertEquals(PagedDropMode.GAP, d.mode)

        d = stepPagedDrop(null, sample(0.30f, canInsert = false), 0)
        d = stepPagedDrop(d.evidence, sample(0.30f, canInsert = false), 300)
        assertNull(d.mode)
        assertFalse(d.evidence!!.gapOpen)
    }

    @Test
    fun gapRestoresAfter300msBelowTenPercentAndGraceCancelsOnReturn() {
        var d = stepPagedDrop(null, sample(0.30f), 0)
        d = stepPagedDrop(d.evidence, sample(0.30f), 300)
        assertEquals(PagedDropMode.GAP, d.mode)
        // Leave the placeholder below 10%: the gap stays during the 300ms grace.
        d = stepPagedDrop(d.evidence, sample(0.05f), 400)
        assertEquals(PagedDropMode.GAP, d.mode)
        assertEquals(400L, d.evidence!!.leaveGapSinceMs)
        // Returning above 10% cancels the restore timer.
        d = stepPagedDrop(d.evidence, sample(0.15f), 500)
        assertEquals(PagedDropMode.GAP, d.mode)
        assertNull(d.evidence!!.leaveGapSinceMs)
        // A fresh continuous below-10% window restores on its 300ms boundary.
        d = stepPagedDrop(d.evidence, sample(0.05f), 600)
        assertEquals(PagedDropMode.GAP, d.mode)
        d = stepPagedDrop(d.evidence, sample(0.05f), 899)
        assertEquals(PagedDropMode.GAP, d.mode)
        d = stepPagedDrop(d.evidence, sample(0.05f), 900)
        assertNull(d.mode)
        assertNull(d.evidence)
    }

    @Test
    fun targetChangeClearsTheOldPreviewImmediately() {
        var d = stepPagedDrop(null, sample(0.30f), 0)
        d = stepPagedDrop(d.evidence, sample(0.30f), 300)
        assertEquals(PagedDropMode.GAP, d.mode)
        // Moving to another target resets the record (old gap must disappear immediately).
        d = stepPagedDrop(d.evidence, sample(0.30f, key = "b", cell = 2, localSlot = 2), 350)
        assertNull(d.mode)
        assertNotNull(d.evidence)
        assertEquals("b", d.evidence!!.key)
        assertFalse(d.evidence!!.gapOpen)
        assertNull(d.evidence!!.leaveGapSinceMs)
        // Leaving a target (overlap < entry) clears it entirely.
        assertNull(stepPagedDrop(d.evidence, sample(0.05f), 360).evidence)
        assertNull(stepPagedDrop(null, sample(0.05f), 0).evidence)
        assertNull(stepPagedDrop(d.evidence, null, 370).evidence)
    }

    @Test
    fun targetEntryStartsTheWindowWithoutJumpingAtEntry() {
        val d = stepPagedDrop(null, sample(0.59f), 1000)
        assertNull(d.mode)
        assertNotNull(d.evidence)
        assertFalse(d.evidence!!.mergeHeld)
        assertFalse(d.evidence!!.gapOpen)
        assertEquals(1000L, d.evidence!!.notMergeSinceMs)
    }
}
