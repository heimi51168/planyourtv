package app.orchard.tv.owner

/** One line of feedback shown below the account card on the uninstall-protection page. */
data class UninstallProtectionNote(val text: String, val warning: Boolean)

/**
 * Everything the uninstall-protection page draws. Account removal still happens on the system
 * pages; the optional diagnostic log may name the accounts seen by the privileged helper.
 */
data class UninstallProtectionUiState(
    val snapshot: OwnerStatus.Snapshot? = null,
    val checking: Boolean = true,
    val busy: Boolean = false,
    val removalUnsupported: Boolean = false,
    val note: UninstallProtectionNote? = null,
    /** Null when this build has no owner bridge; false/true is the live Shizuku binder state. */
    val ownerBridgeReady: Boolean? = null,
    val ownerBridgePhase: OwnerBridgeStatus.Phase? = null,
    val ownerBridgeAccounts: Int? = null,
    val ownerBridgeUsers: Int? = null,
    val ownerBridgeEvents: List<String> = emptyList(),
    val ownerBlockingApps: List<OwnerBridgeStatus.BlockingApp> = emptyList(),
    /** True when USB and wireless debugging are both off; null when unreadable. */
    val debuggingClosed: Boolean? = null,
    /**
     * Every required item except USB debugging is ready, so closing debugging is allowed as the
     * final step. Phone requires Device Owner, install permission and microphone; TV only health.
     */
    val otherRequiredReady: Boolean = false,
)