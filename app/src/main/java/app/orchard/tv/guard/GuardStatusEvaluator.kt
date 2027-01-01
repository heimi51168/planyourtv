package app.orchard.tv.guard

import app.orchard.tv.owner.OwnerStatus

/** Aggregate state shown by every status-check entry point and summary card. */
internal enum class GuardStatusKind { OK, WARN, CHECKING, UNKNOWN, REPAIRING }

internal data class GuardStatusSummary(
    val kind: GuardStatusKind,
    val issueCount: Int,
)

/**
 * Single source of truth for the status-check summary.
 *
 * Phone / tablet requires every necessary item plus Device Owner and closed debugging. TV never
 * requires Device Owner (it is hard to obtain on TV firmware); closed USB / wireless debugging is
 * its mandatory security item. Unreadable values are never treated as green.
 */
internal object GuardStatusEvaluator {
    fun evaluate(
        phone: Boolean,
        health: GuardHealth?,
        ownerLevel: OwnerStatus.Level? = null,
        installAllowed: Boolean? = null,
        micGranted: Boolean? = null,
        debuggingClosed: Boolean? = null,
        checking: Boolean = false,
        repairing: Boolean = false,
    ): GuardStatusSummary {
        if (repairing) return GuardStatusSummary(GuardStatusKind.REPAIRING, 0)
        if (health == null) {
            return GuardStatusSummary(
                if (checking) GuardStatusKind.CHECKING else GuardStatusKind.UNKNOWN,
                0,
            )
        }
        val extraIssues = buildList {
            if (phone) {
                if (ownerLevel != OwnerStatus.Level.DEVICE_OWNER) add("owner")
                if (installAllowed == false) add("install")
                if (micGranted == false) add("mic")
            }
            if (debuggingClosed == false) add("debugging")
        }.size
        val issues = health.issues + extraIssues
        val allRequiredOn = health.healthy &&
            debuggingClosed == true &&
            otherRequiredReady(phone, health, ownerLevel, installAllowed, micGranted)
        return when {
            allRequiredOn -> GuardStatusSummary(GuardStatusKind.OK, 0)
            issues > 0 -> GuardStatusSummary(GuardStatusKind.WARN, issues)
            else -> GuardStatusSummary(GuardStatusKind.UNKNOWN, 0)
        }
    }

    /**
     * Whether every required item except USB debugging is satisfied, so closing USB debugging is
     * the proper next step. TV never requires Device Owner; phone requires it.
     */
    fun otherRequiredReady(
        phone: Boolean,
        health: GuardHealth?,
        ownerLevel: OwnerStatus.Level? = null,
        installAllowed: Boolean? = null,
        micGranted: Boolean? = null,
    ): Boolean {
        if (health == null || !health.healthy) return false
        if (!phone) return true
        return ownerLevel == OwnerStatus.Level.DEVICE_OWNER &&
            installAllowed == true &&
            micGranted == true
    }

    /**
     * Whether opening (or re-reading) the permission-check page should immediately offer the
     * close-USB-debugging dialog: every other required item is ready and debugging is still on.
     * An active check/repair or another busy action never triggers the prompt.
     */
    fun shouldAutoPromptDebugClose(
        otherRequiredReady: Boolean,
        debuggingClosed: Boolean?,
        checking: Boolean = false,
        repairing: Boolean = false,
        busy: Boolean = false,
    ): Boolean = otherRequiredReady &&
        debuggingClosed == false &&
        !checking &&
        !repairing &&
        !busy
}
