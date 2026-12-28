package app.orchard.tv.ui.policy

import com.planyourtv.policy.LockReason
import com.planyourtv.policy.PolicyUiState
import com.planyourtv.policy.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The waiting-notice predicate is shared by the phone and TV lock desktops (and the info band
 * copy), so the two shells can never disagree on when the desktop gives way to the wait text.
 */
class LockWaitNoticeTest {
    private fun state(
        lockReason: LockReason = LockReason.NONE,
        restRemainingSeconds: Long = 0L,
        windowRemainingSeconds: Long = 0L,
        sessionState: SessionState = SessionState.IDLE,
        localRulesConfigured: Boolean = true,
        setupRequired: Boolean = false,
        noTimedApps: Boolean = false,
    ) = PolicyUiState(
        lockReason = lockReason,
        restRemainingSeconds = restRemainingSeconds,
        windowRemainingSeconds = windowRemainingSeconds,
        sessionState = sessionState,
        localRulesConfigured = localRulesConfigured,
        setupRequired = setupRequired,
        noTimedApps = noTimedApps,
    )

    @Test
    fun restingWithRemainingSecondsIsANotice() {
        assertEquals(
            LockWaitNoticeKind.RESTING,
            lockWaitNoticeKind(
                state(lockReason = LockReason.RESTING, restRemainingSeconds = 120L),
            ),
        )
    }

    @Test
    fun restingWhenTheCountdownEndedIsNotANotice() {
        assertNull(
            lockWaitNoticeKind(
                state(lockReason = LockReason.RESTING, restRemainingSeconds = 0L),
            ),
        )
    }

    @Test
    fun timeUpIsANotice() {
        assertEquals(
            LockWaitNoticeKind.TIME_UP,
            lockWaitNoticeKind(state(lockReason = LockReason.TIME_UP)),
        )
    }

    @Test
    fun outsideWindowIsANotice() {
        assertEquals(
            LockWaitNoticeKind.OUTSIDE_WINDOW,
            lockWaitNoticeKind(state(lockReason = LockReason.OUTSIDE_WINDOW)),
        )
    }

    @Test
    fun manualWaitingWithAClosedWindowIsANotice() {
        assertEquals(
            LockWaitNoticeKind.WINDOW_CLOSED,
            lockWaitNoticeKind(
                state(
                    lockReason = LockReason.MANUAL_WAITING,
                    windowRemainingSeconds = 0L,
                ),
            ),
        )
    }

    @Test
    fun manualWaitingWithAnOpenWindowIsNotANotice() {
        assertNull(
            lockWaitNoticeKind(
                state(
                    lockReason = LockReason.MANUAL_WAITING,
                    windowRemainingSeconds = 60L,
                ),
            ),
        )
    }

    @Test
    fun anIdleLockWithoutABlockedReasonIsNotANotice() {
        assertNull(lockWaitNoticeKind(state()))
    }

    @Test
    fun anActiveSessionIsNeverANotice() {
        assertNull(
            lockWaitNoticeKind(
                state(
                    lockReason = LockReason.RESTING,
                    restRemainingSeconds = 120L,
                    sessionState = SessionState.ACTIVE,
                ),
            ),
        )
    }

    @Test
    fun unconfiguredOrEmptyRulesAreNeverANotice() {
        assertNull(
            lockWaitNoticeKind(
                state(
                    lockReason = LockReason.RESTING,
                    restRemainingSeconds = 120L,
                    localRulesConfigured = false,
                ),
            ),
        )
        assertNull(
            lockWaitNoticeKind(
                state(
                    lockReason = LockReason.RESTING,
                    restRemainingSeconds = 120L,
                    setupRequired = true,
                ),
            ),
        )
        assertNull(
            lockWaitNoticeKind(
                state(
                    lockReason = LockReason.RESTING,
                    restRemainingSeconds = 120L,
                    noTimedApps = true,
                ),
            ),
        )
    }
}
