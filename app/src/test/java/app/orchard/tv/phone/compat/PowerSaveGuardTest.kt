package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Test

class PowerSaveGuardTest {
    @Test
    fun presentTileNeedsPermissionOrKeepAlive() {
        assertEquals(
            PowerSaveState.NEEDS_PERMISSION,
            powerSaveState(present = true, permission = false, guardRunning = true, removedBefore = true),
        )
        assertEquals(
            PowerSaveState.GUARD_OFF,
            powerSaveState(present = true, permission = true, guardRunning = false, removedBefore = true),
        )
        assertEquals(
            PowerSaveState.TILE_PRESENT,
            powerSaveState(present = true, permission = true, guardRunning = true, removedBefore = true),
        )
    }

    @Test
    fun absentTileIsGreenOnlyAfterARealRemovalWithBothSafeguards() {
        assertEquals(
            PowerSaveState.BLOCKED,
            powerSaveState(present = false, permission = true, guardRunning = true, removedBefore = true),
        )
        assertEquals(
            PowerSaveState.NEEDS_PERMISSION,
            powerSaveState(present = false, permission = false, guardRunning = true, removedBefore = true),
        )
        assertEquals(
            PowerSaveState.GUARD_OFF,
            powerSaveState(present = false, permission = true, guardRunning = false, removedBefore = true),
        )
    }

    @Test
    fun neverRemovedIsGrey() {
        assertEquals(
            PowerSaveState.NO_TILE,
            powerSaveState(present = false, permission = true, guardRunning = true, removedBefore = false),
        )
        assertEquals(
            PowerSaveState.NO_TILE,
            powerSaveState(present = false, permission = false, guardRunning = false, removedBefore = false),
        )
    }
}