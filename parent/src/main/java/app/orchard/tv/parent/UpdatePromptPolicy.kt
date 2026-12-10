package app.orchard.tv.parent

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Stored state for the once-a-day update prompt.
 *
 * [snoozeVersionCode] scopes a snooze to one release. A newer release is
 * allowed to prompt immediately even while an older one is snoozed, so a
 * security fix cannot be silenced for a week by an earlier "update later" tap.
 */
internal data class UpdatePromptState(
    val lastPromptDate: String?,
    val snoozeVersionCode: Int,
    val snoozeUntilMs: Long,
)

/**
 * Whether the automatic update prompt may be shown now.
 *
 * The prompt is at most one per local calendar day. "Update later" stores a
 * snooze for the exact release; a different (newer) release ignores it. Manual
 * checks do not use this gate.
 */
internal fun shouldPromptForUpdate(
    releaseVersionCode: Int,
    installedVersionCode: Int,
    today: String,
    nowMs: Long,
    state: UpdatePromptState,
): Boolean {
    if (releaseVersionCode <= installedVersionCode) return false
    if (state.snoozeVersionCode == releaseVersionCode && nowMs < state.snoozeUntilMs) return false
    if (state.lastPromptDate == today) return false
    return true
}

/** Local calendar day used by the once-a-day gate. */
internal fun promptDateStamp(nowMs: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))