package app.orchard.tv.parent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentUpdatePolicyTest {
    private val dayMs = 24L * 60L * 60L * 1000L
    private val today = "2026-12-09"
    private val nowMs = 1_000_000L

    private fun state(
        lastPromptDate: String? = null,
        snoozeVersionCode: Int = 0,
        snoozeUntilMs: Long = 0L,
    ) = UpdatePromptState(lastPromptDate, snoozeVersionCode, snoozeUntilMs)

    @Test
    fun promptsWhenANewerReleaseHasNeverBeenShown() {
        assertTrue(shouldPromptForUpdate(8, 7, today, nowMs, state()))
    }

    @Test
    fun doesNotPromptForTheSameOrAnOlderRelease() {
        assertFalse(shouldPromptForUpdate(7, 7, today, nowMs, state()))
        assertFalse(shouldPromptForUpdate(6, 7, today, nowMs, state()))
    }

    @Test
    fun promptsAtMostOncePerLocalCalendarDay() {
        assertFalse(
            shouldPromptForUpdate(8, 7, today, nowMs, state(lastPromptDate = today)),
        )
        assertTrue(
            shouldPromptForUpdate(
                8,
                7,
                "2026-12-10",
                nowMs + dayMs,
                state(lastPromptDate = today),
            ),
        )
    }

    @Test
    fun honorsTheSevenDaySnoozeForTheSameRelease() {
        val snoozed = state(snoozeVersionCode = 8, snoozeUntilMs = nowMs + 7 * dayMs)
        assertFalse(shouldPromptForUpdate(8, 7, today, nowMs, snoozed))
        assertFalse(shouldPromptForUpdate(8, 7, today, nowMs + 7 * dayMs - 1, snoozed))
        assertTrue(shouldPromptForUpdate(8, 7, today, nowMs + 7 * dayMs, snoozed))
    }

    @Test
    fun snoozeStillRespectsTheDailyPromptGate() {
        val snoozed = state(
            lastPromptDate = today,
            snoozeVersionCode = 8,
            snoozeUntilMs = nowMs + dayMs,
        )
        assertFalse(shouldPromptForUpdate(8, 7, today, nowMs, snoozed))
    }

    @Test
    fun aNewerReleaseOverridesTheSnooze() {
        val snoozed = state(snoozeVersionCode = 8, snoozeUntilMs = nowMs + 7 * dayMs)
        assertTrue(shouldPromptForUpdate(9, 7, today, nowMs, snoozed))
    }
}