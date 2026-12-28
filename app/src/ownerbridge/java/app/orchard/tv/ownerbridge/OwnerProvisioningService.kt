package app.orchard.tv.ownerbridge

import android.accounts.AccountManager
import android.accounts.OnAccountsUpdateListener
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.guard.RevivalSync
import app.orchard.tv.phone.compat.QsTileGuard
import app.orchard.tv.phone.compat.VendorCompat
import app.orchard.tv.owner.OwnerAccounts
import app.orchard.tv.owner.OwnerBridgeStatus
import app.orchard.tv.owner.OwnerProvisioning
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.owner.UninstallProtectionActivity
import app.orchard.tv.system.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One-shot owner provisioning worker for the phone / guard builds.
 *
 * The computer starts the embedded Shizuku server, then starts this service. The
 * service waits while user 0 still has accounts, removes only this app's own
 * revival account, and retries device owner (phone) / device or profile owner
 * (TV) as soon as the remaining accounts are gone. It never removes another
 * app's account.
 *
 * It is exported so `adb shell am start-foreground-service` can start it. It can
 * only ask the shell-side Shizuku server to make THIS package the owner; it does
 * not grant any privilege to the caller.
 */
class OwnerProvisioningService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var commonJob: Job? = null
    private var commonAttempted = false
    private var lastAccounts: Int? = null
    private var lastUsers: Int? = null
    private var ownAccountsSuspended = false
    @Volatile
    private var removingApp = false
    private var lastLoggedPhase: OwnerBridgeStatus.Phase? = null
    private var lastLoggedAccounts: Int? = null
    private var lastLoggedUsers: Int? = null
    private var lastAccountDetails: String? = null

    /**
     * `dumpsys account` does not always print an AuthenticatorDescription for a
     * shared account. Honor's Douyin (aweme) is one: the account list shows the
     * type but no owner package, so the page cannot offer its app. Discover the
     * installed authenticator services once and map their accountType back to
     * the package that declares them.
     */
    private val discoveredAuthenticators: Map<String, String> by lazy {
        discoverAuthenticatorPackages()
    }

    /**
     * Account types whose owning app does not appear in `dumpsys account`'s
     * AuthenticatorDescription table. Verified against Honor's Douyin account
     * ("aweme"): the account is listed, but without a package, so the page had
     * no app row and the parent could not reach it.
     */
    private val knownAccountTypePackages = mapOf(
        "aweme" to listOf("com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite"),
    )

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            publish(
                OwnerBridgeStatus.Phase.STOPPED,
                lastAccounts,
                lastUsers,
                ShizukuOwnerClient.available(),
                null,
            )
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT < 24) {
            DiagLog.i("$TAG owner bridge requires Android 7.0+")
            stopSelf()
            return START_NOT_STICKY
        }
        // Layer 1: common permissions are independent of owner state and of the
        // explicit-exit pause below. The computer starts this action right after
        // the Shizuku server; the app also calls it when it comes to the front.
        if (intent?.action == ACTION_GRANT_COMMON) {
            if (commonJob?.isActive == true) return START_NOT_STICKY
            // An active owner worker already owns the foreground notification;
            // run beside it instead of replacing it or stopping the service later.
            if (job?.isActive != true) startCommonForeground()
            commonJob = scope.launch { runCommonPermissions() }
            return START_NOT_STICKY
        }
        val force = intent?.getBooleanExtra(EXTRA_FORCE, false) ?: false
        val auto = intent?.getBooleanExtra(EXTRA_AUTO, false) ?: false
        if (intent?.action == ACTION_REMOVE_APP) {
            val packageName = intent.getStringExtra(EXTRA_PACKAGE)
            if (job?.isActive != true) {
                startInForeground()
                job = scope.launch { runProvisioning(false, false) }
            }
            scope.launch { removeBlockingApp(packageName) }
            return START_NOT_STICKY
        }
        // An explicit exit from owner mode pauses setup until someone asks for
        // it again with EXTRA_FORCE. This is the service-side guard: even a
        // stale start request cannot silently undo the exit.
        if (OwnerBridgeStatus.isAutoStartSuppressed(this) && !force) {
            DiagLog.i("$TAG owner setup is paused after an explicit exit")
            publish(
                OwnerBridgeStatus.Phase.STOPPED,
                lastAccounts,
                lastUsers,
                ShizukuOwnerClient.available(),
                null,
            )
            stopSelf()
            return START_NOT_STICKY
        }
        if (force) {
            OwnerBridgeStatus.setAutoStartSuppressed(this, false)
        }
        // Re-starting an already active worker must not reset its phase back to
        // WAITING_SHIZUKU; the page starts the service on every return.
        if (job?.isActive == true) return START_NOT_STICKY
        OwnerBridgeStatus.appendEvent(this, getString(R.string.ownerbridge_log_started))
        startInForeground()
        job = scope.launch { runProvisioning(force, auto) }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startInForeground() {
        val available = ShizukuOwnerClient.available()
        publish(
            OwnerBridgeStatus.Phase.WAITING_SHIZUKU,
            lastAccounts,
            lastUsers,
            available,
            null,
        )
        val type = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(
                OwnerBridgeStatus.Phase.WAITING_SHIZUKU,
                lastAccounts,
                lastUsers,
                available,
            ),
            type,
        )
    }

    private fun startCommonForeground() {
        ensureChannel()
        val type = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildCommonNotification(), type)
    }

    private fun buildCommonNotification(): android.app.Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val open = PendingIntent.getActivity(
            this,
            3,
            Intent(this, UninstallProtectionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            flags,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ownerbridge)
            .setContentTitle(getString(R.string.ownerbridge_common_title))
            .setContentText(getString(R.string.ownerbridge_common_running))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    private fun runCommonPermissions() {
        try {
            // The launcher starts this action as soon as `pidof shizuku_server` succeeds,
            // but the binder can still be a few seconds away from being ready. Wait here
            // instead of recording a false "not ready" and leaving the permissions off.
            if (!ShizukuOwnerClient.ensureReady(COMMON_READY_WAIT_MS)) {
                DiagLog.i("$TAG Shizuku did not become ready within the common-permission wait")
            }
            ShizukuCommonPermissions.grant(this)
        } catch (t: Throwable) {
            DiagLog.e("$TAG common-permission run failed", t)
        } finally {
            // An owner worker started while this run was in flight owns the
            // service now; only a standalone common run may stop it.
            if (job?.isActive != true) stopSelf()
        }
    }

    private suspend fun runProvisioning(force: Boolean, auto: Boolean) {
        val accountManager = getSystemService(Context.ACCOUNT_SERVICE) as AccountManager
        val wake = Channel<Unit>(Channel.CONFLATED)
        val listener = OnAccountsUpdateListener { wake.trySend(Unit) }
        var listenerRegistered = false
        try {
            try {
                accountManager.addOnAccountsUpdatedListener(
                    listener,
                    Handler(Looper.getMainLooper()),
                    true,
                )
                listenerRegistered = true
            } catch (t: Throwable) {
                // Android 8+ may hide accounts and refuse this listener; the
                // three-second read below is the actual source of truth.
                DiagLog.e("$TAG account listener unavailable", t)
            }
            val deadline = SystemClock.elapsedRealtime() +
                if (auto) AUTO_TIMEOUT_MS else TIMEOUT_MS
            while (scope.isActive && SystemClock.elapsedRealtime() < deadline) {
                if (tick(force, auto)) return
                withTimeoutOrNull(POLL_MS) { wake.receive() }
            }
            if (scope.isActive) {
                publish(
                    OwnerBridgeStatus.Phase.TIMEOUT,
                    lastAccounts,
                    lastUsers,
                    ShizukuOwnerClient.available(),
                    null,
                )
            }
        } finally {
            if (listenerRegistered) {
                runCatching {
                    accountManager.removeOnAccountsUpdatedListener(listener)
                }.onFailure { DiagLog.e("$TAG account listener removal failed", it) }
            }
            // The account is removed only to let dpm run. If this worker stops without
            // acquiring an owner (account conflict, timeout, Shizuku failure, explicit stop),
            // put it back so a failed setup does not silently disable guard revival.
            // Phones only count Device Owner; a residual profile owner or admin must not
            // keep the account suspended when the upgrade attempt fails.
            val levelAfter = OwnerStatus.level(this)
            val noOwnerAfter = if (ProductTraits.isPhone) {
                levelAfter != OwnerStatus.Level.DEVICE_OWNER
            } else {
                levelAfter == OwnerStatus.Level.NONE
            }
            if (noOwnerAfter && OwnerAccounts.isRevivalSuspended(this)) {
                runCatching { RevivalSync.restoreAccount(this) }
                    .onSuccess { DiagLog.i("$TAG keep-alive account restored after the worker stopped") }
                    .onFailure {
                        DiagLog.e("$TAG could not restore the keep-alive account", it)
                    }
            }
            stopSelf()
        }
    }

    /** Returns true when the service should stop (owner ready or an unrecoverable failure). */
    private fun tick(force: Boolean, auto: Boolean): Boolean {
        // The exit action may race with an in-flight worker. Re-check the
        // persisted choice every tick so the worker stops even if the service
        // could not be stopped before the owner role was cleared.
        if (OwnerBridgeStatus.isAutoStartSuppressed(this)) {
            publish(
                OwnerBridgeStatus.Phase.STOPPED,
                lastAccounts,
                lastUsers,
                ShizukuOwnerClient.available(),
                null,
            )
            return true
        }
        val level = OwnerStatus.level(this)
        val ownerReady = if (ProductTraits.isPhone) {
            // Phone builds only recognize Device Owner as uninstall protection: profile owner
            // and device admin can neither suspend apps nor run the process killer, so they
            // must not stop provisioning.
            level == OwnerStatus.Level.DEVICE_OWNER
        } else {
            level == OwnerStatus.Level.DEVICE_OWNER || level == OwnerStatus.Level.PROFILE_OWNER
        }
        if (ownerReady) {
            // Layer 1 is independent of the owner role: a phone that already holds Device Owner
            // still needs the shell-level grants re-asserted (WRITE_SETTINGS in particular can
            // be dropped by a ROM after an update or reboot), otherwise brightness stays
            // unavailable even though the setup assistant was run again.
            applyCommonPermissionsIfReady()
            return finishOwner(level)
        }
        if (removingApp) {
            publish(OwnerBridgeStatus.Phase.REMOVING_APP, lastAccounts, lastUsers, true, null)
            return false
        }

        val available = ShizukuOwnerClient.available()
        if (!available || !ShizukuOwnerClient.ensureReady()) {
            publish(
                OwnerBridgeStatus.Phase.WAITING_SHIZUKU,
                lastAccounts,
                lastUsers,
                available,
                null,
            )
            return false
        }

        // Layer 1 first: the owner page also triggers this worker, so opening
        // uninstall protection applies the common grants before the owner role.
        applyCommonPermissionsIfReady()

        val accountRead = ShizukuOwnerClient.exec("dumpsys account")
        if (accountRead == null || !accountRead.ok) {
            DiagLog.i("$TAG dumpsys account failed: ${accountRead?.combined}")
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_read_failed, "dumpsys account"),
            )
            accountRead?.combined?.takeIf { it.isNotBlank() }?.let {
                OwnerBridgeStatus.appendEvent(this, it)
            }
            publish(OwnerBridgeStatus.Phase.FAILED, lastAccounts, lastUsers, true, null)
            return true
        }
        val parsedAccounts = parseAccounts(accountRead.combined)
        if (parsedAccounts == null) {
            DiagLog.i("$TAG could not parse dumpsys account output")
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_parse_failed, "dumpsys account"),
            )
            publish(OwnerBridgeStatus.Phase.FAILED, lastAccounts, lastUsers, true, null)
            return true
        }
        var accounts: AccountCounts = parsedAccounts
        lastAccounts = accounts.total
        logAccountDetails(accounts)
        OwnerBridgeStatus.writeBlockingApps(this, accounts.blockingApps)

        if (!ownAccountsSuspended && accounts.own > 0) {
            ownAccountsSuspended = true
            runCatching { OwnerAccounts.suspendRevivalAccount(this) }
                .onSuccess {
                    DiagLog.i("$TAG removed $it own revival account(s)")
                    if (it > 0) {
                        OwnerBridgeStatus.appendEvent(
                            this,
                            getString(R.string.ownerbridge_log_own_removed, it),
                        )
                    }
                }
                .onFailure {
                    DiagLog.e("$TAG could not remove the revival account", it)
                    OwnerBridgeStatus.appendEvent(
                        this,
                        getString(
                            R.string.ownerbridge_log_own_remove_failed,
                            it.message ?: it.javaClass.simpleName,
                        ),
                    )
                }
            val refreshed = ShizukuOwnerClient.exec("dumpsys account")
            if (refreshed != null && refreshed.ok) {
                parseAccounts(refreshed.combined)?.let {
                    accounts = it
                    lastAccounts = it.total
                    logAccountDetails(it)
                    OwnerBridgeStatus.writeBlockingApps(this, it.blockingApps)
                }
            }
        }

        val userRead = ShizukuOwnerClient.exec("pm list users")
        if (userRead == null || !userRead.ok) {
            DiagLog.i("$TAG pm list users failed: ${userRead?.combined}")
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_read_failed, "pm list users"),
            )
            publish(OwnerBridgeStatus.Phase.FAILED, accounts.total, lastUsers, true, null)
            return true
        }
        val users = Regex("UserInfo\\{").findAll(userRead.combined).count()
        if (users <= 0) {
            DiagLog.i("$TAG could not parse pm list users output")
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_parse_failed, "pm list users"),
            )
            publish(OwnerBridgeStatus.Phase.FAILED, accounts.total, null, true, null)
            return true
        }
        lastUsers = users
        if (users > 1) {
            publish(OwnerBridgeStatus.Phase.USER_CONFLICT, accounts.total, users, true, null)
            // A background automatic attempt reports the conflict and stops instead of
            // holding a foreground notification for an hour; the protection page and an
            // explicit start still wait for the user to resolve it.
            return auto
        }

        if (accounts.total > 0 && !force) {
            publish(OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT, accounts.total, users, true, null)
            return auto
        }

        val owners = ShizukuOwnerClient.exec("dpm list-owners")
        if (owners != null && owners.ok) {
            val text = owners.combined
            val anotherOwner = (text.contains("Device Owner:", ignoreCase = true) ||
                text.contains("Profile Owner:", ignoreCase = true)) &&
                !text.contains(packageName)
            if (anotherOwner) {
                DiagLog.i("$TAG another owner is already present: $text")
                OwnerBridgeStatus.appendEvent(
                    this,
                    getString(R.string.ownerbridge_log_owner_conflict_detail, text.trim()),
                )
                publish(OwnerBridgeStatus.Phase.OWNER_CONFLICT, accounts.total, users, true, null)
                return true
            }
        }

        publish(OwnerBridgeStatus.Phase.ATTEMPTING, accounts.total, users, true, null)
        val component = OwnerProvisioning.adminId(this)
        if (ProductTraits.isPhone) {
            // Older phone builds could leave a profile owner or device admin behind. Clear
            // that residual role explicitly and verify it is gone before asking for Device
            // Owner; keeping it would make the status disagree with the actual role.
            val legacyLevel = OwnerStatus.level(this)
            if (legacyLevel != OwnerStatus.Level.NONE &&
                legacyLevel != OwnerStatus.Level.DEVICE_OWNER
            ) {
                OwnerBridgeStatus.appendEvent(
                    this,
                    getString(R.string.ownerbridge_log_clear_legacy_role, legacyLevel.name),
                )
                try {
                    OwnerStatus.clearOwner(this)
                } catch (t: Throwable) {
                    DiagLog.e("$TAG could not clear legacy owner role $legacyLevel", t)
                    OwnerBridgeStatus.appendEvent(
                        this,
                        getString(
                            R.string.ownerbridge_log_clear_legacy_role_failed,
                            t.message ?: t.javaClass.simpleName,
                        ),
                    )
                    publish(OwnerBridgeStatus.Phase.FAILED, accounts.total, users, true, null)
                    return true
                }
                val remaining = OwnerStatus.level(this)
                if (remaining != OwnerStatus.Level.NONE) {
                    OwnerBridgeStatus.appendEvent(
                        this,
                        getString(
                            R.string.ownerbridge_log_clear_legacy_role_failed,
                            remaining.name,
                        ),
                    )
                    publish(OwnerBridgeStatus.Phase.FAILED, accounts.total, users, true, null)
                    return true
                }
            }
        }
        OwnerBridgeStatus.appendEvent(
            this,
            getString(R.string.ownerbridge_log_attempt_do, component),
        )
        val deviceOwner = ShizukuOwnerClient.exec("dpm set-device-owner --user 0 $component 2>&1")
        DiagLog.i(
            "$TAG device-owner exit=${deviceOwner?.exitCode} output=${deviceOwner?.combined}",
        )
        logCommandResult("dpm set-device-owner", deviceOwner)
        if (waitForLevel(OwnerStatus.Level.DEVICE_OWNER)) {
            return finishOwner(OwnerStatus.Level.DEVICE_OWNER)
        }

        if (!ProductTraits.isPhone) {
            // TV builds keep the existing profile-owner fallback; phone builds never
            // downgrade to a role that cannot suspend apps.
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_attempt_po, component),
            )
            val profileOwner = ShizukuOwnerClient.exec(
                "dpm set-profile-owner --user 0 $component 2>&1",
            )
            DiagLog.i(
                "$TAG profile-owner exit=${profileOwner?.exitCode} output=${profileOwner?.combined}",
            )
            logCommandResult("dpm set-profile-owner", profileOwner)
            if (waitForLevel(OwnerStatus.Level.PROFILE_OWNER)) {
                return finishOwner(OwnerStatus.Level.PROFILE_OWNER)
            }
        }

        OwnerBridgeStatus.appendEvent(
            this,
            getString(
                if (ProductTraits.isPhone) {
                    R.string.ownerbridge_log_device_owner_attempt_failed
                } else {
                    R.string.ownerbridge_log_owner_attempts_failed
                },
            ),
        )
        publish(OwnerBridgeStatus.Phase.FAILED, accounts.total, users, true, null)
        return true
    }

    /**
     * Removes one app whose account is blocking owner setup. The package must
     * currently be listed by `dumpsys account` and must be installed; this prevents
     * the exported service from becoming a generic uninstall endpoint. Preinstalled
     * system apps are allowed: they are uninstalled for user 0 only and recorded so
     * the package can be restored when the owner protection is cleared.
     */
    private fun removeBlockingApp(packageName: String?) {
        if (packageName.isNullOrBlank() ||
            packageName == this.packageName ||
            !OwnerBridgeStatus.isValidPackageName(packageName)
        ) {
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_remove_refused, packageName ?: "?"),
            )
            return
        }
        if (removingApp) return
        removingApp = true
        try {
            val accountRead = ShizukuOwnerClient.exec("dumpsys account")
            if (accountRead == null || !accountRead.ok) {
                OwnerBridgeStatus.appendEvent(
                    this,
                    getString(R.string.ownerbridge_log_read_failed, "dumpsys account"),
                )
                return
            }
            val accounts = parseAccounts(accountRead.combined) ?: run {
                OwnerBridgeStatus.appendEvent(
                    this,
                    getString(R.string.ownerbridge_log_parse_failed, "dumpsys account"),
                )
                return
            }
            val app = accounts.blockingApps.firstOrNull {
                it.packageName == packageName && it.removable
            }
            if (app == null) {
                OwnerBridgeStatus.appendEvent(
                    this,
                    getString(R.string.ownerbridge_log_remove_refused, packageName),
                )
                return
            }
            publish(OwnerBridgeStatus.Phase.REMOVING_APP, accounts.total, lastUsers, true, null)
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_remove_app, app.label, packageName),
            )
            val result = ShizukuOwnerClient.exec("pm uninstall --user 0 $packageName")
            logCommandResult("pm uninstall --user 0 $packageName", result)
            val installedAfter = if (result?.ok == true) isInstalledForUser0(packageName) else null
            val removed = result?.ok == true && installedAfter == false
            if (removed && app.restorable) {
                OwnerBridgeStatus.recordRemovedBlockingApp(
                    this,
                    packageName,
                    app.label.ifBlank { packageName },
                    System.currentTimeMillis(),
                )
            }
            OwnerBridgeStatus.appendEvent(
                this,
                getString(
                    if (removed) {
                        R.string.ownerbridge_log_remove_success
                    } else {
                        R.string.ownerbridge_log_remove_failed
                    },
                    packageName,
                ),
            )
        } finally {
            removingApp = false
        }
    }

    /**
     * Read-back after `pm uninstall --user 0`: true only when the package is still
     * listed for user 0, false when it is gone, null when the check itself failed.
     */
    private fun isInstalledForUser0(packageName: String): Boolean? {
        val result = ShizukuOwnerClient.exec("pm list packages --user 0 $packageName") ?: return null
        if (!result.ok) return null
        return result.stdout.lineSequence().any { it.trim() == "package:$packageName" }
    }

private fun waitForLevel(target: OwnerStatus.Level): Boolean {
        val deadline = SystemClock.elapsedRealtime() + LEVEL_WAIT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (OwnerStatus.level(this) == target) return true
            try {
                Thread.sleep(150)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        return OwnerStatus.level(this) == target
    }

    /**
     * Runs the shell-level common grants once per service instance when Shizuku is reachable.
     * Kept outside the owner-role path so a device that already has Device Owner still gets its
     * permissions re-applied by start_shizuku / install_phone's setup action. A missing or
     * not-yet-ready Shizuku leaves [commonAttempted] false; a later start retries.
     */
    private fun applyCommonPermissionsIfReady() {
        if (commonAttempted) return
        if (!ShizukuOwnerClient.available()) return
        if (!ShizukuOwnerClient.ensureReady()) return
        commonAttempted = true
        // An unexpected layer-1 failure must not stop the owner (layer 2).
        runCatching { ShizukuCommonPermissions.grant(this) }
            .onFailure { DiagLog.e("$TAG layer-1 grants failed; continuing with owner setup", it) }
    }

    private fun finishOwner(level: OwnerStatus.Level): Boolean {
        val blocked = try {
            OwnerStatus.setUninstallBlocked(this, true)
            OwnerStatus.read(this).uninstallBlocked
        } catch (t: Throwable) {
            DiagLog.e("$TAG owner is set but uninstall blocking failed", t)
            false
        }
        val phase = if (level == OwnerStatus.Level.DEVICE_OWNER) {
            OwnerBridgeStatus.Phase.DEVICE_OWNER
        } else {
            OwnerBridgeStatus.Phase.PROFILE_OWNER
        }
        // The keep-alive account only has to be absent while dpm runs. Restore it as soon
        // as either owner role is active: profile owner also blocks uninstall, and the
        // sync account is what revives the guard if the firmware kills the app.
        val keepAliveRestored = runCatching { RevivalSync.restoreAccount(this) }
            .onSuccess {
                OwnerBridgeStatus.appendEvent(
                    this,
                    getString(R.string.super_control_restore_account_done),
                )
            }
            .onFailure {
                DiagLog.e("$TAG owner is set but the keep-alive account was not restored", it)
            }
            .isSuccess
        // Parent-control parity: with DO/PO active the vendor super-power-save tile
        // must not be able to interrupt the guard. QsTileGuard removes only that token
        // (and keeps it out on the guard sweep); TV builds have no phone QS panel.
        val powerTileRemoved = if (ProductTraits.isPhone) {
            runCatching { QsTileGuard.disableSuperPowerSaveForOwner(this, "owner-ready") }
                .onFailure {
                    DiagLog.e("$TAG owner is set but the super-power-save tile was not removed", it)
                }
                .getOrElse { false }
        } else {
            true
        }
        // PHONE-SEAM: as device owner the phone build pins itself as the persistent Home
        // handler, so the Home key cannot fall back to the vendor launcher. ROMs whose vendor
        // hook declares persistent preferred Home unsupported (Honor, Huawei) accept the
        // policy yet keep resolving their own launcher, so skip the attempt instead of
        // logging a false failure; the Home Guard accessibility fallback keeps handling the key.
        val homeSupported = level == OwnerStatus.Level.DEVICE_OWNER && ProductTraits.isPhone &&
            VendorCompat.hooks(this).deviceOwnerHomeDefaultSupported()
        val homePinned = if (homeSupported) {
            runCatching { OwnerStatus.setHomeDefault(this, true) }
                .onSuccess { DiagLog.i("$TAG owner ready: default Home pinned") }
                .onFailure {
                    DiagLog.e("$TAG owner is set but the default Home was not accepted", it)
                }
                .isSuccess
        } else {
            if (level == OwnerStatus.Level.DEVICE_OWNER && ProductTraits.isPhone) {
                DiagLog.i("$TAG owner ready: default Home is not supported by this ROM; skipped")
            }
            false
        }
        // Safe mode disables third-party apps, which would bypass uninstall protection. The
        // standard owner restriction blocks entering it; it is device-wide, so only the device
        // owner path applies it, and a vendor refusal is logged with its real outcome.
        val safeBootBlocked = if (level == OwnerStatus.Level.DEVICE_OWNER) {
            try {
                OwnerStatus.setSafeBootBlocked(this, true)
                OwnerStatus.read(this).safeBootBlocked == true
            } catch (t: Throwable) {
                DiagLog.e("$TAG owner is set but safe boot blocking failed", t)
                false
            }
        } else {
            false
        }
        DiagLog.i(
            "$TAG owner ready level=$level uninstallBlocked=$blocked " +
                "safeBootBlocked=$safeBootBlocked " +
                "keepAliveRestored=$keepAliveRestored powerTileRemoved=$powerTileRemoved " +
                "homePinned=$homePinned",
        )
        publish(phase, lastAccounts, lastUsers, true, blocked)
        return true
    }

    private fun logAccountDetails(accounts: AccountCounts) {
        if (accounts.total <= 0 || accounts.details.isEmpty()) return
        val details = accounts.details.joinToString(", ")
        if (details == lastAccountDetails) return
        lastAccountDetails = details
        OwnerBridgeStatus.appendEvent(
            this,
            getString(R.string.ownerbridge_log_accounts, accounts.total, details),
        )
        if (accounts.blockingApps.isNotEmpty()) {
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.ownerbridge_log_account_guidance),
            )
        }
    }

    private fun logCommandResult(label: String, result: ShizukuOwnerClient.ShellResult?) {
        val output = result?.combined?.trim().orEmpty()
        val detail = if (output.isEmpty()) {
            getString(R.string.ownerbridge_log_no_output)
        } else {
            output
        }
        OwnerBridgeStatus.appendEvent(
            this,
            getString(
                R.string.ownerbridge_log_command,
                label,
                result?.exitCode ?: -1,
                detail,
            ),
        )
    }

    private fun publish(
        phase: OwnerBridgeStatus.Phase,
        accounts: Int?,
        users: Int?,
        shizukuAvailable: Boolean,
        uninstallBlocked: Boolean?,
    ) {
        OwnerBridgeStatus.write(
            this,
            phase,
            accounts,
            users,
            shizukuAvailable,
            uninstallBlocked,
        )
        if (phase != lastLoggedPhase ||
            accounts != lastLoggedAccounts ||
            users != lastLoggedUsers
        ) {
            OwnerBridgeStatus.appendEvent(
                this,
                textFor(phase, accounts, users, shizukuAvailable),
            )
            lastLoggedPhase = phase
            lastLoggedAccounts = accounts
            lastLoggedUsers = users
        }
        if (phase == OwnerBridgeStatus.Phase.WAITING_SHIZUKU ||
            phase == OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT ||
            phase == OwnerBridgeStatus.Phase.USER_CONFLICT ||
            phase == OwnerBridgeStatus.Phase.ATTEMPTING ||
            phase == OwnerBridgeStatus.Phase.REMOVING_APP
        ) {
            updateNotification(phase, accounts, users, shizukuAvailable)
        }
    }

    private fun updateNotification(
        phase: OwnerBridgeStatus.Phase,
        accounts: Int?,
        users: Int?,
        shizukuAvailable: Boolean,
    ) {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(
                NOTIFICATION_ID,
                buildNotification(phase, accounts, users, shizukuAvailable),
            )
        }.onFailure { DiagLog.e("$TAG notification update failed", it) }
    }

    private fun buildNotification(
        phase: OwnerBridgeStatus.Phase,
        accounts: Int?,
        users: Int?,
        shizukuAvailable: Boolean,
    ): android.app.Notification {
        ensureChannel()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val open = PendingIntent.getActivity(
            this,
            1,
            Intent(this, UninstallProtectionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            flags,
        )
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, OwnerProvisioningService::class.java).setAction(ACTION_STOP),
            flags,
        )
        val text = textFor(phase, accounts, users, shizukuAvailable)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ownerbridge)
            .setContentTitle(getString(R.string.ownerbridge_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.ownerbridge_stop), stop)
            .build()
    }

    private fun textFor(
        phase: OwnerBridgeStatus.Phase,
        accounts: Int?,
        users: Int?,
        shizukuAvailable: Boolean,
    ): String = when (phase) {
        OwnerBridgeStatus.Phase.WAITING_SHIZUKU -> getString(R.string.ownerbridge_waiting_shizuku)
        OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT -> accounts?.let {
            getString(R.string.ownerbridge_waiting_accounts, it)
        } ?: getString(R.string.ownerbridge_waiting_accounts_unknown)
        OwnerBridgeStatus.Phase.USER_CONFLICT -> users?.let {
            getString(R.string.ownerbridge_waiting_users, it)
        } ?: getString(R.string.ownerbridge_waiting_users_unknown)
        OwnerBridgeStatus.Phase.OWNER_CONFLICT -> getString(R.string.ownerbridge_owner_conflict)
        OwnerBridgeStatus.Phase.ATTEMPTING -> getString(R.string.ownerbridge_attempting)
        OwnerBridgeStatus.Phase.REMOVING_APP -> getString(R.string.ownerbridge_removing_app)
        OwnerBridgeStatus.Phase.DEVICE_OWNER -> getString(R.string.ownerbridge_device_owner)
        OwnerBridgeStatus.Phase.PROFILE_OWNER -> getString(R.string.ownerbridge_profile_owner)
        OwnerBridgeStatus.Phase.FAILED -> getString(R.string.ownerbridge_failed)
        OwnerBridgeStatus.Phase.TIMEOUT -> getString(R.string.ownerbridge_timeout)
        OwnerBridgeStatus.Phase.STOPPED -> getString(R.string.ownerbridge_stopped)
        OwnerBridgeStatus.Phase.IDLE -> getString(R.string.ownerbridge_title)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.ownerbridge_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    private data class AccountRow(val name: String, val type: String)

    private data class AccountCounts(
        val total: Int,
        val own: Int,
        val details: List<String>,
        val blockingApps: List<OwnerBridgeStatus.BlockingApp>,
    )

    /**
     * Counts the Account { ... } rows in `dumpsys account`. Returns null when the
     * output has no account list at all; "Accounts: 0" is a valid zero.
     *
     * The names and types are kept only for the on-device diagnostic log shown
     * to the parent; the account settings screen remains the place where an
     * account is removed.
     */
    private fun discoverAuthenticatorPackages(): Map<String, String> {
        val result = mutableMapOf<String, String>()
        try {
            val services = packageManager.queryIntentServices(
                Intent(AccountManager.ACTION_AUTHENTICATOR_INTENT),
                PackageManager.GET_META_DATA,
            )
            for (service in services) {
                val info = service.serviceInfo ?: continue
                val parser = runCatching {
                    info.loadXmlMetaData(
                        packageManager,
                        AccountManager.AUTHENTICATOR_META_DATA_NAME,
                    )
                }.getOrNull() ?: continue
                try {
                    val type = parser.getAttributeValue(null, "accountType")
                        ?: parser.getAttributeValue(ANDROID_NS, "accountType")
                    if (!type.isNullOrBlank()) {
                        result.putIfAbsent(type.trim(), info.packageName)
                    }
                } finally {
                    runCatching { parser.close() }
                }
            }
        } catch (t: Throwable) {
            DiagLog.e("$TAG authenticator service discovery failed", t)
        }
        return result
    }

    private fun installedPackage(name: String): Boolean =
        runCatching { packageManager.getApplicationInfo(name, 0) }.isSuccess

    private fun ownerPackageFor(
        type: String,
        authenticators: Map<String, String>,
    ): String? {
        authenticators[type]?.let { return it }
        discoveredAuthenticators[type]?.let { return it }
        // Some shared accounts use the package name itself as the type.
        if (type.contains('.') && installedPackage(type)) return type
        knownAccountTypePackages[type]?.firstOrNull { installedPackage(it) }?.let { return it }
        return null
    }

    private fun parseAccounts(output: String): AccountCounts? {
        if (!output.contains("Accounts:")) return null
        val authenticators = Regex(
            "AuthenticatorDescription \\{type=([^,}]+)\\}, ComponentInfo\\{([^/]+)/",
        ).findAll(output).associate { it.groupValues[1].trim() to it.groupValues[2].trim() }
        val rows = Regex("Account \\{name=([^,]+), type=([^}]+)\\}")
            .findAll(output)
            .map { AccountRow(it.groupValues[1].trim(), it.groupValues[2].trim()) }
            .toList()
        val total = Regex("Accounts:\\s*(\\d+)").find(output)?.groupValues?.get(1)?.toIntOrNull()
            ?: rows.size
        val own = rows.count {
            it.type == packageName || ownerPackageFor(it.type, authenticators) == packageName
        }
        val details = rows.map { row ->
            val ownerPackage = ownerPackageFor(row.type, authenticators)
            if (ownerPackage != null && ownerPackage != row.type) {
                "${row.name} (${row.type} -> $ownerPackage)"
            } else {
                "${row.name} (${row.type})"
            }
        }
        val blockingApps = rows.mapNotNull { row ->
            val ownerPackage = ownerPackageFor(row.type, authenticators)
            if (row.type == packageName || ownerPackage == packageName) return@mapNotNull null
            if (ownerPackage.isNullOrBlank()) {
                OwnerBridgeStatus.BlockingApp(
                    packageName = "",
                    accountName = row.name,
                    accountType = row.type,
                    label = row.type,
                    removable = false,
                )
            } else {
                val info = runCatching {
                    packageManager.getApplicationInfo(ownerPackage, 0)
                }.getOrNull()
                val system = info != null &&
                    (info.flags and (ApplicationInfo.FLAG_SYSTEM or
                        ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                val label = info?.let {
                    packageManager.getApplicationLabel(it).toString()
                } ?: ownerPackage
                OwnerBridgeStatus.BlockingApp(
                    packageName = ownerPackage,
                    accountName = row.name,
                    accountType = row.type,
                    label = label,
                    removable = info != null,
                    restorable = system,
                )
            }
        }
        return AccountCounts(total, own, details, blockingApps)
    }

    companion object {
        private const val TAG = "OwnerBridge"
        private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        private const val POLL_MS = 3_000L
        private const val COMMON_READY_WAIT_MS = 15_000L
        private const val TIMEOUT_MS = 60 * 60 * 1000L
        private const val AUTO_TIMEOUT_MS = 2 * 60 * 1000L
        private const val LEVEL_WAIT_MS = 1_500L
        private const val NOTIFICATION_ID = 0x0B01
        private const val CHANNEL_ID = "ownerbridge"

        const val ACTION_START = "app.orchard.tv.ownerbridge.action.START"
        const val ACTION_STOP = "app.orchard.tv.ownerbridge.action.STOP"
        const val ACTION_REMOVE_APP = "app.orchard.tv.ownerbridge.action.REMOVE_APP"
        const val ACTION_GRANT_COMMON = "app.orchard.tv.ownerbridge.action.GRANT_COMMON"
        const val EXTRA_FORCE = "force"
        const val EXTRA_AUTO = "auto"
        const val EXTRA_PACKAGE = "package"

        /** Starts the one-shot worker from the in-app status page. */
        fun start(context: Context) {
            val intent = Intent(context, OwnerProvisioningService::class.java)
                .setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Starts one bounded automatic attempt after Shizuku becomes ready. Account/user
         * conflicts are reported and stop immediately instead of waiting an hour; explicit
         * exit suppression and catalog checks still apply inside the service.
         */
        fun startAuto(context: Context) {
            val intent = Intent(context, OwnerProvisioningService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_AUTO, true)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Layer 1: grants the shell-level permissions without acquiring an owner role. */
        fun startCommon(context: Context) {
            val intent = Intent(context, OwnerProvisioningService::class.java)
                .setAction(ACTION_GRANT_COMMON)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Requests removal of one detected blocking app; the service validates it again. */
        fun requestRemoveApp(context: Context, packageName: String) {
            val intent = Intent(context, OwnerProvisioningService::class.java)
                .setAction(ACTION_REMOVE_APP)
                .putExtra(EXTRA_PACKAGE, packageName)
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Stops the worker. This is a plain startService: the caller is the
         * foreground exit action, and the service does not call startForeground
         * on the STOP path. If it is not running, Android creates it only to
         * process the stop and immediately shuts it down.
         */
        fun stop(context: Context) {
            val intent = Intent(context, OwnerProvisioningService::class.java)
                .setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}