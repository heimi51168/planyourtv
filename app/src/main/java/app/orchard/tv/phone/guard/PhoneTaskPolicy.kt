package app.orchard.tv.phone.guard

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.util.Log
import app.orchard.tv.system.DiagLog

/**
 * Keeps PlanYourTV's own task out of Recents in every policy mode.
 *
 * The desktop is not a recent task: the child could kill the guard from Recents, and a
 * launcher has no business appearing there. A ROM that trims an excluded task when a floating
 * window opens from Recents (Honor MagicOS 10, NDL-W09: finish-imm:recent-task-trimmed) is
 * handled by the phone floating-window seam (PhoneFloatingWindow): after the overview closes,
 * the desktop is brought back and an allowed floating window is restored over it; a blocked
 * window stays closed. The task itself must never be listed in Recents.
 *
 * The manifest ships the phone activity included; this policy is the only place that flips
 * the task attribute.
 */
object PhoneTaskPolicy {
    private const val TAG = "PhoneTaskPolicy"

    @Volatile
    private var applied = HashMap<Int, Boolean>()

    /** Applies the current policy to every task of [activity]. Safe to call repeatedly. */
    fun sync(activity: Activity) {
        apply(activity, exclude = excludeOwnTask())
    }

    /** Test seam: forget the last applied values. */
    internal fun reset() {
        applied = HashMap()
    }

    /** Whether the task must be excluded from Recents: always, in every policy mode. */
    internal fun excludeOwnTask(): Boolean = true

    private fun apply(activity: Activity, exclude: Boolean) {
        val taskId = activity.taskId
        if (applied[taskId] == exclude) return
        val manager = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (manager == null) {
            Log.e(TAG, "could not read app tasks: activity manager missing")
            DiagLog.i("$TAG could not read app tasks: activity manager missing")
            return
        }
        val tasks = runCatching { manager.appTasks }.onFailure {
            Log.e(TAG, "could not read app tasks", it)
            DiagLog.e("$TAG could not read app tasks", it)
        }.getOrNull() ?: return
        var changed = false
        for (task in tasks) {
            runCatching {
                task.setExcludeFromRecents(exclude)
                changed = true
            }.onFailure {
                Log.e(TAG, "could not set excludeFromRecents=$exclude", it)
                DiagLog.e("$TAG could not set excludeFromRecents=$exclude", it)
            }
        }
        if (changed) {
            applied[taskId] = exclude
            Log.i(TAG, "task excludeFromRecents=$exclude")
            DiagLog.i("phone task excludeFromRecents=$exclude")
        }
    }
}
