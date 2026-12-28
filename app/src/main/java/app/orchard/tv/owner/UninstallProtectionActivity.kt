package app.orchard.tv.owner

import android.accounts.AccountManager
import android.accounts.OnAccountsUpdateListener
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.guard.GuardSetup
import app.orchard.tv.guard.GuardStatusEvaluator
import app.orchard.tv.guard.RevivalSync
import app.orchard.tv.phone.guard.PhoneDebuggingGuard
import app.orchard.tv.phone.guard.PhoneDebuggingPrompt
import app.orchard.tv.phone.guard.PhonePermissionChecks
import app.orchard.tv.policy.PolicyProduct
import app.orchard.tv.system.escapeAsBack
import app.orchard.tv.system.pressForLift
import app.orchard.tv.ui.components.UhdCanvas
import app.orchard.tv.ui.owner.UninstallProtectionTvScreen
import app.orchard.tv.ui.theme.canvasDensity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The full-screen uninstall-protection page.
 *
 * The page deliberately shows only three account types: the keep-alive account owned by this
 * app, the phone maker's system account, and ordinary user accounts. The last two are read and
 * changed on the device's own settings screens; this page never invents counts or statuses for
 * accounts Android 8+ hides from the app.
 */
class UninstallProtectionActivity : ComponentActivity() {
    private val state = MutableStateFlow(UninstallProtectionUiState())
    private val refreshMutex = Mutex()
    private var refreshJob: Job? = null
    private var autoUninstallTried = false
    private var autoSafeBootTried = false
    private var consecutiveReadFailures = 0
    private var readFailureNote: UninstallProtectionNote? = null
    private var vendorCenterAwaitingResume = false
    private var vendorCenterLeftScreen = false
    private var vendorCenterLeftAt = 0L
    private var pendingSystemAccountsFallback = false
    private var autoStartPinned = false
    private var autoStartSuppressed = false
    private var lastOwnerBridgeReady: Boolean? = null
    private var lastOwnerServiceStartAt = 0L
    private var lastBlockingAppsSignature: String? = null
    private var debugPromptShowing = false
    private var logExpanded = false

    private data class ProtectionRead(
        val snapshot: OwnerStatus.Snapshot,
        val removalUnsupported: Boolean,
        val bridgeReady: Boolean?,
        val bridgePhase: OwnerBridgeStatus.Phase?,
        val bridgeAccounts: Int?,
        val bridgeUsers: Int?,
        val bridgeEvents: List<String>,
        val bridgeBlockingApps: List<OwnerBridgeStatus.BlockingApp>,
        val debuggingClosed: Boolean?,
        val otherRequiredReady: Boolean,
    )

    /** The downTime of the last Escape press seen here; a lift without one gets its press back. */
    private var escapeDownAt = Long.MIN_VALUE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // An explicit exit from owner mode survives page and process restarts;
        // otherwise reopening this page would silently undo it.
        autoStartSuppressed = OwnerBridgeStatus.isAutoStartSuppressed(this)
        prepareWindow()
        if (ProductTraits.isPhone) bindPhone() else setTvContent()
        observeStatus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A physical keyboard's Escape plays the remote's Back; the input method takes its press
        // and leaves the lift here alone, so a lone lift gets its press dispatched before it.
        val escaping = event.keyCode == KeyEvent.KEYCODE_ESCAPE
        if (escaping && event.action == KeyEvent.ACTION_DOWN) escapeDownAt = event.downTime
        val back = event.escapeAsBack()
        if (escaping && event.action == KeyEvent.ACTION_UP && escapeDownAt != event.downTime) {
            super.dispatchKeyEvent(back.pressForLift())
        }
        return super.dispatchKeyEvent(back)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            autoStartPinned = true
            refresh()
            // Returning from system settings must re-read the debugging switches even when the
            // owner snapshot itself did not change.
            renderDebugCard(state.value)
        }
    }

    override fun onPause() {
        super.onPause()
        if (vendorCenterAwaitingResume) {
            vendorCenterLeftScreen = true
            vendorCenterLeftAt = SystemClock.elapsedRealtime()
        }
    }

    override fun onResume() {
        super.onResume()
        // Returning from the account settings screen is the main retry moment.
        autoStartPinned = true
        if (!vendorCenterAwaitingResume || !vendorCenterLeftScreen) return
        val elapsed = SystemClock.elapsedRealtime() - vendorCenterLeftAt
        vendorCenterAwaitingResume = false
        vendorCenterLeftScreen = false
        if (elapsed < VENDOR_CENTER_BOUNCE_MS) {
            // Honor's JumpCenterFromSdkActivity and similar vendor bridges finish themselves
            // immediately when no account is signed in. A person cannot leave and come back this
            // fast, so the vendor screen never stayed up; open the system account page instead
            // and tell the parent, rather than leaving the tap without any visible result.
            Log.i(
                TAG,
                "vendor account center closed after ${elapsed}ms; " +
                    "opening the system account page for manual verification",
            )
            pendingSystemAccountsFallback = true
            runPendingSystemAccountsFallback()
        }
    }

    private fun prepareWindow() {
        if (ProductTraits.isPhone) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            WindowCompat.setDecorFitsSystemWindows(window, true)
            // Light status/navigation icons exist from Android 6 and 8 respectively. Older
            // phones keep the system-settings look with a dark bar and white icons instead of
            // drawing white icons on the light page background.
            val lightStatus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
            val lightNavigation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = lightStatus
                isAppearanceLightNavigationBars = lightNavigation
            }
            window.statusBarColor = ContextCompat.getColor(
                this,
                if (lightStatus) R.color.up_background else R.color.up_system_bar_dark,
            )
            window.navigationBarColor = ContextCompat.getColor(
                this,
                if (lightNavigation) R.color.up_background else R.color.up_system_bar_dark,
            )
            return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun bindPhone() {
        setContentView(R.layout.activity_uninstall_protection)
        findViewById<ImageButton>(R.id.upBack).setOnClickListener { finish() }
        findViewById<LinearLayout>(R.id.upRowOwnerAuto).setOnClickListener {
            startOwnerSetupManually()
        }
        findViewById<LinearLayout>(R.id.upRowKeepAlive).setOnClickListener {
            onKeepAliveRowClicked()
        }
        findViewById<LinearLayout>(R.id.upRowDebug).setOnClickListener { onDebugRowClicked() }
        findViewById<LinearLayout>(R.id.upRowSystem).setOnClickListener { openVendorAccounts() }
        findViewById<LinearLayout>(R.id.upRowUser).setOnClickListener { openSystemAccounts() }
        findViewById<LinearLayout>(R.id.upRowFindDevice).setOnClickListener {
            openFindDeviceSettings()
        }
        findViewById<LinearLayout>(R.id.upRowRetryUninstall).setOnClickListener { applyUninstall() }
        findViewById<TextView>(R.id.upHeaderExit).setOnClickListener { requestExit() }
        findViewById<TextView>(R.id.upOwnerAutoHelp).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setOnClickListener { showAdbHelperDialog() }
        }
        findViewById<LinearLayout>(R.id.upRowLogToggle).setOnClickListener {
            logExpanded = !logExpanded
            renderLog(state.value)
        }
        // Huawei/HarmonyOS cannot open the vendor account center or the hidden "Users & accounts"
        // dashboard from a third-party app. Say so per row instead of promising a screen that
        // only lands on WLAN or About; the ordinary-user row uses the measured USER_SETTINGS
        // route on Huawei and keeps its direct hint when that destination is available.
        if (AccountSettings.needsManualAccountSteps(this)) {
            val manualHint = getString(R.string.uninstall_user_accounts_hint_manual)
            findViewById<TextView>(R.id.upSystemHint).text = manualHint
        }
        if (AccountSettings.needsManualUserAccountSteps(this)) {
            findViewById<TextView>(R.id.upUserHint).text =
                getString(R.string.uninstall_user_accounts_hint_manual)
        }
        lifecycleScope.launch {
            state.collect { renderPhone(it) }
        }
    }

    private fun setTvContent() {
        val content: @Composable () -> Unit = {
            val ui by state.collectAsState()
            val base = LocalDensity.current
            val canvas = Density(
                density = canvasDensity(resources.displayMetrics),
                fontScale = base.fontScale,
            )
            CompositionLocalProvider(LocalDensity provides canvas) {
                UninstallProtectionTvScreen(
                    state = ui,
                    modifier = Modifier.fillMaxSize(),
                    onBack = ::finish,
                    onKeepAliveChange = ::setKeepAlive,
                    onStartOwnerSetup = ::startOwnerSetupManually,
                    onOpenSystemAccounts = ::openTvSystemSettings,
                    onOpenUserAccounts = ::openSystemAccounts,
                    onApplyUninstall = ::applyUninstall,
                    onRemoveBlockingApp = ::requestRemoveBlockingApp,
                    onOpenApp = ::openApp,
                    onCloseDebugging = ::disableDebugging,
                    onExit = { exitProtection() },
                )
            }
        }
        val scale = UhdCanvas.scale(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && scale > 1f) {
            setContentView(
                UhdCanvas.host(
                    this,
                    ComposeView(this).apply { setContent(content = content) },
                    scale,
                ),
            )
        } else {
            setContent(content = content)
        }
    }

    /**
     * Watches for owner and account changes while the page is visible. The device-owner
     * broadcasts and the account listener react immediately; the periodic read is the safety net
     * for changes that are not broadcast (vendor settings pages, ADB, home guard changes).
     */
    private fun observeStatus() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        refresh()
                    }
                }
                val filter = IntentFilter().apply {
                    addAction(DevicePolicyManager.ACTION_DEVICE_OWNER_CHANGED)
                    addAction(DevicePolicyManager.ACTION_PROFILE_OWNER_CHANGED)
                }
                var receiverRegistered = false
                try {
                    ContextCompat.registerReceiver(
                        this@UninstallProtectionActivity,
                        receiver,
                        filter,
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    receiverRegistered = true
                } catch (error: Throwable) {
                    Log.e(TAG, "could not register the owner-change receiver", error)
                }
                val accountManager = AccountManager.get(this@UninstallProtectionActivity)
                val accountListener = OnAccountsUpdateListener {
                    // The account list changed (for example the parent just removed a
                    // conflicting account); retry as soon as a helper is available.
                    autoStartPinned = true
                    refresh()
                }
                var accountListenerRegistered = false
                try {
                    accountManager.addOnAccountsUpdatedListener(
                        accountListener,
                        Handler(Looper.getMainLooper()),
                        false,
                    )
                    accountListenerRegistered = true
                } catch (error: Throwable) {
                    Log.e(TAG, "could not register the account-change listener", error)
                }
                try {
                    refresh()
                    while (true) {
                        delay(
                            if (ProductTraits.isPhone) PHONE_POLL_INTERVAL_MS
                            else TV_POLL_INTERVAL_MS,
                        )
                        refresh()
                    }
                } finally {
                    if (receiverRegistered) {
                        unregisterReceiver(receiver)
                    }
                    if (accountListenerRegistered) {
                        accountManager.removeOnAccountsUpdatedListener(accountListener)
                    }
                }
            }
        }
    }

    private fun refresh(manual: Boolean = false) {
        if (state.value.busy) return
        if (manual) {
            readFailureNote = null
            state.update { it.copy(checking = true, note = null) }
        } else if (state.value.snapshot == null && !state.value.checking) {
            state.update { it.copy(checking = true) }
        }
        if (refreshJob?.isActive == true) return
        refreshJob = lifecycleScope.launch {
            refreshMutex.withLock {
                if (state.value.busy) return@withLock
                readStatusOnce()
            }
        }
    }

    private suspend fun readStatusOnce() {
        val result = try {
            Result.success(
                withContext(Dispatchers.IO) {
                    val context = this@UninstallProtectionActivity
                    val bridge = OwnerBridgeStatus.read(context)
                    val snapshot = OwnerStatus.read(context)
                    val phone = ProductTraits.isPhone
                    val health = GuardHealth.read(context)
                    ProtectionRead(
                        snapshot = snapshot,
                        removalUnsupported = OwnerStatus.removalUnsupported(context),
                        bridgeReady = OwnerBridgeProbe.shizukuReadyOrNull(),
                        bridgePhase = bridge.phase,
                        bridgeAccounts = bridge.accounts,
                        bridgeUsers = bridge.users,
                        bridgeEvents = OwnerBridgeStatus.readEvents(context),
                        bridgeBlockingApps = OwnerBridgeStatus.readBlockingApps(context),
                        debuggingClosed = PhoneDebuggingGuard.read(context).closed,
                        otherRequiredReady = GuardStatusEvaluator.otherRequiredReady(
                            phone = phone,
                            health = health,
                            ownerLevel = snapshot.level,
                            installAllowed = if (phone) {
                                PhonePermissionChecks.installAllowed(context)
                            } else {
                                null
                            },
                            micGranted = if (phone) {
                                PhonePermissionChecks.micGranted(context)
                            } else {
                                null
                            },
                        ),
                    )
                },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(error)
        }
        result.onSuccess { read ->
            consecutiveReadFailures = 0
            val failureNote = readFailureNote
            readFailureNote = null
            state.update { old ->
                val failureNoteShowing = failureNote != null && old.note === failureNote
                val unchanged = old.snapshot == read.snapshot &&
                    old.removalUnsupported == read.removalUnsupported &&
                    old.ownerBridgeReady == read.bridgeReady &&
                    old.ownerBridgePhase == read.bridgePhase &&
                    old.ownerBridgeAccounts == read.bridgeAccounts &&
                    old.ownerBridgeUsers == read.bridgeUsers &&
                    old.ownerBridgeEvents == read.bridgeEvents &&
                    old.ownerBlockingApps == read.bridgeBlockingApps &&
                    old.debuggingClosed == read.debuggingClosed &&
                    old.otherRequiredReady == read.otherRequiredReady &&
                    !old.checking &&
                    !failureNoteShowing
                if (unchanged) {
                    old
                } else {
                    old.copy(
                        snapshot = read.snapshot,
                        removalUnsupported = read.removalUnsupported,
                        checking = false,
                        note = if (failureNoteShowing) null else old.note,
                        ownerBridgeReady = read.bridgeReady,
                        ownerBridgePhase = read.bridgePhase,
                        ownerBridgeAccounts = read.bridgeAccounts,
                        ownerBridgeUsers = read.bridgeUsers,
                        ownerBridgeEvents = read.bridgeEvents,
                        ownerBlockingApps = read.bridgeBlockingApps,
                        debuggingClosed = read.debuggingClosed,
                        otherRequiredReady = read.otherRequiredReady,
                    )
                }
            }
            autoApplyUninstallIfNeeded(read.snapshot)
            maybeShowDebugClosePrompt(read.snapshot, read.otherRequiredReady)
            val becameReady = read.bridgeReady == true && lastOwnerBridgeReady != true
            lastOwnerBridgeReady = read.bridgeReady
            // A helper started after this page was opened is also a retry signal,
            // unless the user explicitly left owner mode. That choice is kept in
            // OwnerBridgeStatus and must not be cleared by a helper restart.
            if (autoStartPinned || becameReady) {
                autoStartPinned = false
                maybeStartOwnerProvisioning(read)
            }
        }.onFailure { error ->
            Log.e(TAG, "could not read the uninstall-protection status", error)
            consecutiveReadFailures++
            val shouldShow = state.value.snapshot == null ||
                state.value.checking ||
                consecutiveReadFailures == 2
            if (shouldShow) {
                val note = UninstallProtectionNote(
                    getString(R.string.super_control_read_failed),
                    warning = true,
                )
                readFailureNote = note
                state.update { it.copy(checking = false, note = note) }
            } else {
                state.update { it.copy(checking = false) }
            }
        }
    }

    /**
     * After device owner is granted, offers to turn USB/wireless debugging off once. ADB is
     * never closed automatically so screen mirroring/recording keeps working; the card below
     * remains the manual entry when the parent chooses to close later. Profile owner never
     * gets this prompt.
     */
    private fun maybeShowDebugClosePrompt(
        snapshot: OwnerStatus.Snapshot,
        otherRequiredReady: Boolean,
    ) {
        if (!ProductTraits.isPhone) return
        if (snapshot.level != OwnerStatus.Level.DEVICE_OWNER) {
            OwnerBridgeStatus.clearDebugClosePrompt(this)
            return
        }
        if (debugPromptShowing || state.value.busy || isFinishing || isDestroyed) return
        val alreadyShown = OwnerBridgeStatus.isDebugClosePromptShown(this)
        val closed = PhoneDebuggingGuard.read(this).closed
        if (!PhoneDebuggingPrompt.shouldShow(
                snapshot.level,
                closed,
                alreadyShown,
                otherRequiredReady,
            )
        ) {
            return
        }
        OwnerBridgeStatus.setDebugClosePromptShown(this)
        debugPromptShowing = true
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_debug_prompt_title)
            .setMessage(R.string.uninstall_debug_prompt_message)
            .setNegativeButton(R.string.uninstall_debug_prompt_later, null)
            .setPositiveButton(R.string.uninstall_debug_prompt_close) { _, _ ->
                disableDebugging()
            }
            .create()
        dialog.setOnDismissListener { debugPromptShowing = false }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(ContextCompat.getColor(this, R.color.up_danger))
    }

    private fun startOwnerSetupManually() {
        if (state.value.busy) return
        val snapshot = state.value.snapshot
        if (snapshot != null && isProtectionActive(snapshot.level)) return
        val phase = state.value.ownerBridgePhase
        if (phase == OwnerBridgeStatus.Phase.WAITING_SHIZUKU ||
            phase == OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT ||
            phase == OwnerBridgeStatus.Phase.USER_CONFLICT ||
            phase == OwnerBridgeStatus.Phase.OWNER_CONFLICT ||
            phase == OwnerBridgeStatus.Phase.ATTEMPTING ||
            phase == OwnerBridgeStatus.Phase.REMOVING_APP
        ) {
            return
        }
        // A manual tap is the user's request to run setup now, including after an
        // earlier exit had persisted the "paused" choice.
        autoStartSuppressed = false
        OwnerBridgeStatus.setAutoStartSuppressed(this, false)
        lastOwnerServiceStartAt = SystemClock.elapsedRealtime()
        if (!OwnerBridgeProbe.startProvisioning(this)) {
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.uninstall_owner_auto_start_failed, "service unavailable"),
            )
        }
        refresh(manual = true)
    }

    private fun maybeStartOwnerProvisioning(read: ProtectionRead) {
        if (autoStartSuppressed) return
        if (read.bridgeReady != true) return
        if (isProtectionActive(read.snapshot.level)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastOwnerServiceStartAt < OWNER_SERVICE_START_THROTTLE_MS) return
        lastOwnerServiceStartAt = now
        if (!OwnerBridgeProbe.startProvisioning(this)) {
            OwnerBridgeStatus.appendEvent(
                this,
                getString(R.string.uninstall_owner_auto_start_failed, "service unavailable"),
            )
        }
    }

    private fun autoApplyUninstallIfNeeded(snapshot: OwnerStatus.Snapshot) {
        if (!isProtectionActive(snapshot.level)) {
            autoUninstallTried = false
            autoSafeBootTried = false
            return
        }
        autoApplySafeBootIfNeeded(snapshot)
        if (snapshot.uninstallBlocked) return
        if (autoUninstallTried) return
        autoUninstallTried = true
        runAction(
            success = null,
            failure = getString(R.string.super_control_uninstall_failed),
        ) {
            OwnerStatus.setUninstallBlocked(this, true)
        }
    }

    /** Keeps an existing device owner protected from safe mode, independent of Shizuku. */
    private fun autoApplySafeBootIfNeeded(snapshot: OwnerStatus.Snapshot) {
        if (snapshot.level != OwnerStatus.Level.DEVICE_OWNER) return
        if (snapshot.safeBootBlocked == true) {
            autoSafeBootTried = false
            return
        }
        if (autoSafeBootTried) return
        autoSafeBootTried = true
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    OwnerStatus.setSafeBootBlocked(this@UninstallProtectionActivity, true)
                }
            }
            result.onSuccess {
                Log.i(TAG, "safe boot restriction applied")
                refresh()
            }.onFailure { Log.e(TAG, "could not block safe boot", it) }
        }
    }

    private fun runAction(
        success: String?,
        failure: String,
        onSuccess: (() -> Unit)? = null,
        block: () -> Unit,
    ) {
        if (state.value.busy) return
        readFailureNote = null
        state.update { it.copy(busy = true, note = null) }
        lifecycleScope.launch {
            refreshMutex.withLock {
                val result = try {
                    Result.success(
                        withContext(Dispatchers.IO) {
                            block()
                            Triple(
                                OwnerStatus.read(this@UninstallProtectionActivity),
                                OwnerStatus.removalUnsupported(this@UninstallProtectionActivity),
                                PhoneDebuggingGuard.read(this@UninstallProtectionActivity).closed,
                            )
                        },
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    Result.failure(error)
                }
                result.onSuccess { (snapshot, unsupported, debuggingClosed) ->
                    consecutiveReadFailures = 0
                    state.update {
                        it.copy(
                            snapshot = snapshot,
                            removalUnsupported = unsupported,
                            busy = false,
                            debuggingClosed = debuggingClosed,
                            note = success?.let { text ->
                                UninstallProtectionNote(text, warning = false)
                            },
                        )
                    }
                    autoApplyUninstallIfNeeded(snapshot)
                    onSuccess?.invoke()
                }.onFailure { error ->
                    Log.e(TAG, failure, error)
                    state.update {
                        it.copy(
                            busy = false,
                            note = UninstallProtectionNote(failure, warning = true),
                        )
                    }
                }
            }
        }
    }

    private fun setKeepAlive(enabled: Boolean) {
        val success = getString(
            if (enabled) R.string.super_control_restore_account_done
            else R.string.super_control_remove_account_done,
        )
        val failure = getString(
            if (enabled) R.string.super_control_restore_account_failed
            else R.string.super_control_remove_account_failed,
        )
        runAction(success = success, failure = failure) {
            if (enabled) {
                RevivalSync.restoreAccount(this)
            } else {
                OwnerAccounts.suspendRevivalAccount(this)
            }
        }
    }

    private fun applyUninstall() {
        runAction(
            success = getString(R.string.super_control_uninstall_done),
            failure = getString(R.string.super_control_uninstall_failed),
        ) {
            OwnerStatus.setUninstallBlocked(this, true)
        }
    }

    private fun exitProtection(openUninstallAfter: Boolean = false) {
        if (PolicyProduct.remoteBound()) {
            showBoundExitDialog()
            return
        }
        if (openUninstallAfter) {
            requestUninstallAfterRestore()
            return
        }
        // The user explicitly chose to leave owner mode. Remember that choice
        // across page and process restarts, and stop a running worker before the
        // role is cleared so it cannot re-acquire it in the same breath.
        autoStartSuppressed = true
        OwnerBridgeStatus.setAutoStartSuppressed(this, true)
        OwnerBridgeProbe.stopProvisioning(this)
        runAction(
            success = getString(R.string.super_control_exit_done),
            // Clearing owner does not use the Shizuku helper, so a failure here is a real
            // system refusal, not a missing helper.
            failure = getString(R.string.super_control_exit_failed),
        ) {
            OwnerStatus.clearOwner(this)
        }
    }

    /**
     * Uninstall path: restore preinstalled blocking apps removed during owner setup before
     * clearing the owner role. A restore failure keeps the owner role in place so the parent
     * can retry, and reports which package did not come back.
     */
    private fun requestUninstallAfterRestore() {
        if (state.value.busy) return
        lifecycleScope.launch {
            val restore = try {
                withContext(Dispatchers.IO) {
                    OwnerUninstallFlow.restoreRemovedBlockingApps(this@UninstallProtectionActivity)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Log.e(TAG, "could not restore the removed blocking apps", error)
                AlertDialog.Builder(this@UninstallProtectionActivity)
                    .setTitle(R.string.uninstall_restore_failed_title)
                    .setMessage(R.string.super_control_exit_failed)
                    .setPositiveButton(R.string.uninstall_ok, null)
                    .show()
                return@launch
            }
            val restoreFailure = OwnerUninstallFlow.restoreFailureMessage(
                this@UninstallProtectionActivity,
                restore,
            )
            if (restoreFailure != null) {
                AlertDialog.Builder(this@UninstallProtectionActivity)
                    .setTitle(R.string.uninstall_restore_failed_title)
                    .setMessage(restoreFailure)
                    .setPositiveButton(R.string.uninstall_ok, null)
                    .show()
                return@launch
            }
            autoStartSuppressed = true
            OwnerBridgeStatus.setAutoStartSuppressed(this@UninstallProtectionActivity, true)
            OwnerBridgeProbe.stopProvisioning(this@UninstallProtectionActivity)
            runAction(
                success = getString(R.string.uninstall_self_exit_done),
                // Clearing owner does not use the Shizuku helper, so a failure here is a real
                // system refusal, not a missing helper.
                failure = getString(R.string.super_control_exit_failed),
                onSuccess = { openUninstallPage(packageName) },
            ) {
                OwnerStatus.clearOwner(this@UninstallProtectionActivity)
            }
        }
    }

    /**
 * TV uninstall flow: the Compose dialog already confirmed. A non-owner only needs the system
 * uninstall page; an owner exits protection first (which persists the paused auto-start
 * choice) and then opens the same page.
 */
private fun tvRequestUninstall() {
    if (state.value.busy) return
    val snapshot = state.value.snapshot ?: return
    if (!isOwner(snapshot.level)) {
        openUninstallPage(packageName)
        return
    }
    exitProtection(openUninstallAfter = true)
}

    private fun showOwnerRemovalUnsupportedDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.super_control_exit)
            .setMessage(R.string.super_control_exit_unsupported)
            .setPositiveButton(R.string.uninstall_ok, null)
            .show()
    }

    private fun openSystemAccounts() {
        openAccountEntry(
            failure = getString(R.string.uninstall_open_accounts_failed),
            target = { AccountSettings.openSystemAccounts(this) },
        )
    }

    private fun openTvSystemSettings() {
        openAccountEntry(
            failure = getString(R.string.uninstall_open_accounts_failed),
            openedSettingsNote = getString(R.string.uninstall_accounts_opened_settings_tv),
            target = { AccountSettings.openTvVendorAccountCenter(this) },
        )
    }

    private fun openVendorAccounts() {
        openAccountEntry(
            failure = getString(R.string.super_control_accounts_failed),
            vendorCenter = true,
            target = { AccountSettings.openVendorAccountCenter(this) },
        )
    }

    /**
     * Some phones (vivo / iQOO among them) keep owner setup blocked until Find Device is turned
     * off. The route differs by ROM, so the security settings screen is opened explicitly and a
     * toast names the item; firmware without that screen gets the manual steps instead of a
     * different screen being opened silently.
     */
    private fun openFindDeviceSettings() {
        if (state.value.busy) return
        val security = Intent(Settings.ACTION_SECURITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = packageManager.resolveActivity(security, 0)?.activityInfo
        if (resolved == null || !resolved.exported) {
            Log.i(TAG, "no security settings screen for Find Device; showing manual steps")
            showFindDeviceManualDialog()
            return
        }
        try {
            startActivity(security)
            Toast.makeText(
                this,
                getString(R.string.uninstall_find_device_toast),
                Toast.LENGTH_LONG,
            ).show()
        } catch (t: Throwable) {
            Log.e(TAG, "could not open security settings for Find Device", t)
            showFindDeviceManualDialog()
        }
    }

    private fun showFindDeviceManualDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_find_device_title)
            .setMessage(R.string.uninstall_find_device_message)
            .setPositiveButton(R.string.uninstall_ok, null)
            .show()
    }

    /**
     * Opens one account screen. [vendorCenter] marks the phone maker's account center: it is the
     * only entry that can close itself right after launch (see [onResume]), and only then may the
     * system account page open as a visible, explained fallback. [openedNote] says the child
     * screen that opened is itself the fallback, so the parent knows why.
     */
    private fun openAccountEntry(
        failure: String,
        vendorCenter: Boolean = false,
        openedNote: String? = null,
        openedSettingsNote: String? = null,
        target: () -> AccountSettings.EntryResult,
    ) {
        if (state.value.busy) return
        if (vendorCenter) {
            vendorCenterAwaitingResume = true
            vendorCenterLeftScreen = false
        }
        lifecycleScope.launch {
            state.update { it.copy(busy = true, note = null) }
            val result = withContext(Dispatchers.IO) { target() }
            val note = when (result) {
                AccountSettings.EntryResult.Opened ->
                    openedNote?.let { UninstallProtectionNote(it, warning = true) }
                AccountSettings.EntryResult.OpenedSystemAccounts -> UninstallProtectionNote(
                    getString(R.string.uninstall_no_vendor_accounts),
                    warning = true,
                )
                AccountSettings.EntryResult.OpenedSettings -> UninstallProtectionNote(
                    openedSettingsNote ?: getString(R.string.uninstall_accounts_opened_settings),
                    warning = true,
                )
                AccountSettings.EntryResult.ManualOnly -> null
                is AccountSettings.EntryResult.Failed -> {
                    Log.e(TAG, "account entry failed to open", result.cause)
                    UninstallProtectionNote(failure, warning = true)
                }
            }
            if (vendorCenter && result != AccountSettings.EntryResult.Opened) {
                vendorCenterAwaitingResume = false
                vendorCenterLeftScreen = false
            }
            state.update { it.copy(busy = false, note = note) }
            if (result == AccountSettings.EntryResult.ManualOnly) {
                showManualAccountsDialog()
            }
            runPendingSystemAccountsFallback()
        }
    }

    private fun runPendingSystemAccountsFallback() {
        if (!pendingSystemAccountsFallback || state.value.busy) return
        pendingSystemAccountsFallback = false
        openAccountEntry(
            failure = getString(R.string.uninstall_open_accounts_failed),
            openedNote = getString(R.string.uninstall_no_vendor_accounts),
            target = { AccountSettings.openSystemAccounts(this) },
        )
    }

    private fun onKeepAliveRowClicked() {
        val snapshot = state.value.snapshot ?: return
        if (state.value.busy || !snapshot.accountsReadable) return
        if (keepAliveIsOn(snapshot)) {
            if (isProtectionActive(snapshot.level)) showLockedDialog() else confirmDisableKeepAlive()
        } else {
            setKeepAlive(true)
        }
    }

    private fun onDebugRowClicked() {
        if (state.value.busy) return
        val snapshot = state.value.snapshot ?: return
        if (snapshot.level != OwnerStatus.Level.DEVICE_OWNER) return
        when (PhoneDebuggingGuard.read(this).closed) {
            true -> showDebuggingReenableDialog()
            false -> {
                if (otherRequiredReadyNow()) {
                    confirmDisableDebugging()
                } else {
                    showDebuggingFinishFirstDialog()
                }
            }
            null -> renderDebugCard(state.value)
        }
    }

    private fun otherRequiredReadyNow(): Boolean {
        val snapshot = state.value.snapshot
        val phone = ProductTraits.isPhone
        return GuardStatusEvaluator.otherRequiredReady(
            phone = phone,
            health = GuardHealth.read(this),
            ownerLevel = snapshot?.level,
            installAllowed = if (phone) PhonePermissionChecks.installAllowed(this) else null,
            micGranted = if (phone) PhonePermissionChecks.micGranted(this) else null,
        )
    }

    private fun showDebuggingFinishFirstDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.cc_status_debugging_last_step_title)
            .setMessage(R.string.cc_status_debugging_last_step_message)
            .setPositiveButton(R.string.uninstall_ok, null)
            .show()
    }

    private fun confirmDisableDebugging() {
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_debug_confirm_title)
            .setMessage(R.string.uninstall_debug_confirm_message)
            .setNegativeButton(R.string.uninstall_cancel, null)
            .setPositiveButton(R.string.uninstall_debug_confirm_action) { _, _ ->
                disableDebugging()
            }
            .show()
    }

    private fun disableDebugging() {
        if (!otherRequiredReadyNow()) {
            Log.w(TAG, "close debugging ignored: other required items are not ready")
            if (ProductTraits.isPhone) showDebuggingFinishFirstDialog()
            return
        }
        runAction(
            success = getString(R.string.uninstall_debug_disabled),
            failure = getString(R.string.uninstall_debug_disable_failed),
        ) {
            if (!ProductTraits.isPhone) GuardSetup.setKeepAdb(this, false)
            PhoneDebuggingGuard.close(this)
        }
    }

    private fun showDebuggingReenableDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_debug_reenable_title)
            .setMessage(R.string.uninstall_debug_reenable_message)
            .setPositiveButton(R.string.uninstall_debug_reenable_ok, null)
            .show()
    }

    private fun requestExit() {
        if (state.value.busy) return
        if (PolicyProduct.remoteBound()) {
            showBoundExitDialog()
            return
        }
        val snapshot = state.value.snapshot ?: return
        if (snapshot.level == OwnerStatus.Level.DEVICE_OWNER && state.value.removalUnsupported) {
            showOwnerRemovalUnsupportedDialog()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_exit_title)
            .setMessage(R.string.uninstall_exit_message)
            .setNegativeButton(R.string.uninstall_cancel, null)
            .setPositiveButton(R.string.uninstall_exit_confirm) { _, _ -> exitProtection() }
            .show()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        ?.setTextColor(ContextCompat.getColor(this, R.color.up_danger))
                }
            }
    }

    private fun showBoundExitDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_exit_bound_title)
            .setMessage(R.string.uninstall_exit_bound_message)
            .setPositiveButton(R.string.uninstall_ok, null)
            .show()
    }

    private fun confirmDisableKeepAlive() {
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_disable_keepalive_title)
            .setMessage(R.string.uninstall_disable_keepalive_message)
            .setNegativeButton(R.string.uninstall_cancel, null)
            .setPositiveButton(R.string.uninstall_disable_keepalive_confirm) { _, _ ->
                setKeepAlive(false)
            }
            .show()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        ?.setTextColor(ContextCompat.getColor(this, R.color.up_danger))
                }
            }
    }

    private fun showLockedDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_locked_title)
            .setMessage(R.string.uninstall_locked_message)
            .setPositiveButton(R.string.uninstall_ok, null)
            .show()
    }

    /**
     * Huawei/HarmonyOS hides "Users & accounts" behind a non-exported activity and answers
     * ACTION_SYNC_SETTINGS with HWSettings, which reopens its last page. Shell cannot start
     * the hidden page either, so show the exact manual path instead of the wrong screen.
     */
    private fun showManualAccountsDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.uninstall_accounts_manual_title)
            .setMessage(R.string.uninstall_accounts_manual_message)
            .setPositiveButton(R.string.uninstall_ok, null)
            .show()
    }

    private fun showAdbHelperDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.super_control_adb_helper_help_title)
            .setMessage(R.string.super_control_adb_helper_help_message)
            .setPositiveButton(R.string.uninstall_ok, null)
            .show()
    }

    /**
     * The live owner-setup trace below the account rows. The service writes
     * phase changes and dpm output into OwnerBridgeStatus; this page is already
     * polling once a second, so starting the helper or removing an account is
     * reflected without a manual refresh.
     */
    private fun renderOwnerAutoCard(ui: UninstallProtectionUiState) {
        val card = findViewById<LinearLayout>(R.id.upRowOwnerAuto)
        if (ui.ownerBridgeReady == null) {
            card.visibility = LinearLayout.GONE
            return
        }
        card.visibility = LinearLayout.VISIBLE
        val snapshot = ui.snapshot
        val phase = ui.ownerBridgePhase
        val accounts = ui.ownerBridgeAccounts
        val users = ui.ownerBridgeUsers
        val owner = snapshot != null && PhoneUninstallProtection.isEnabled(snapshot.level)
        val deviceOwnerCopy = Triple(
            getString(R.string.uninstall_owner_auto_device_owner_only),
            getString(R.string.super_control_uninstall_on),
            R.color.up_success,
        )
        val (status, hint, _) = when {
            owner -> deviceOwnerCopy
            ui.ownerBridgeReady != true -> Triple(
                getString(R.string.uninstall_owner_auto_waiting_helper),
                getString(R.string.uninstall_owner_auto_waiting_helper_hint),
                R.color.up_text_secondary,
            )
            phase == OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT -> Triple(
                accounts?.let { getString(R.string.uninstall_owner_auto_accounts, it) }
                    ?: getString(R.string.uninstall_owner_auto_checking),
                getString(R.string.uninstall_owner_auto_accounts_hint),
                R.color.up_warning,
            )
            phase == OwnerBridgeStatus.Phase.USER_CONFLICT -> Triple(
                users?.let { getString(R.string.uninstall_owner_auto_users, it) }
                    ?: getString(R.string.uninstall_owner_auto_checking),
                "",
                R.color.up_warning,
            )
            phase == OwnerBridgeStatus.Phase.OWNER_CONFLICT -> Triple(
                getString(R.string.uninstall_owner_auto_owner_conflict),
                "",
                R.color.up_warning,
            )
            phase == OwnerBridgeStatus.Phase.ATTEMPTING -> Triple(
                getString(R.string.uninstall_owner_auto_attempting),
                getString(R.string.uninstall_owner_auto_attempting_hint),
                R.color.up_success,
            )
            phase == OwnerBridgeStatus.Phase.REMOVING_APP -> Triple(
                getString(R.string.uninstall_owner_auto_removing),
                getString(R.string.uninstall_owner_auto_removing_hint),
                R.color.up_warning,
            )
            phase == OwnerBridgeStatus.Phase.FAILED -> Triple(
                getString(R.string.uninstall_owner_auto_failed),
                getString(R.string.uninstall_owner_auto_failed_hint),
                R.color.up_danger,
            )
            phase == OwnerBridgeStatus.Phase.TIMEOUT -> Triple(
                getString(R.string.uninstall_owner_auto_timeout),
                getString(R.string.uninstall_owner_auto_timeout_hint),
                R.color.up_danger,
            )
            phase == OwnerBridgeStatus.Phase.STOPPED -> Triple(
                getString(R.string.uninstall_owner_auto_stopped),
                getString(R.string.uninstall_owner_auto_stopped_hint),
                R.color.up_text_secondary,
            )
            phase == OwnerBridgeStatus.Phase.WAITING_SHIZUKU ||
                phase == OwnerBridgeStatus.Phase.IDLE ||
                phase == OwnerBridgeStatus.Phase.DEVICE_OWNER ||
                phase == OwnerBridgeStatus.Phase.PROFILE_OWNER ||
                phase == null -> Triple(
                getString(R.string.uninstall_owner_auto_ready),
                getString(R.string.uninstall_owner_auto_ready_hint),
                R.color.up_text_secondary,
            )
            else -> Triple(
                getString(R.string.uninstall_owner_auto_checking),
                getString(R.string.uninstall_owner_auto_ready_hint),
                R.color.up_text_secondary,
            )
        }
        // The whole card is the retry button: it starts setup now, including after
        // an earlier exit had persisted the "paused" choice. It is not clickable
        // while a worker is already running or after Device Owner exists.
        val workerRunning = when (phase) {
            OwnerBridgeStatus.Phase.WAITING_SHIZUKU,
            OwnerBridgeStatus.Phase.ACCOUNT_CONFLICT,
            OwnerBridgeStatus.Phase.USER_CONFLICT,
            OwnerBridgeStatus.Phase.OWNER_CONFLICT,
            OwnerBridgeStatus.Phase.ATTEMPTING,
            OwnerBridgeStatus.Phase.REMOVING_APP -> true
            else -> false
        }
        val canAcquire = !owner && !workerRunning && !ui.busy
        // The whole card stays one large coloured button in both states: warning orange until
        // the owner role is acquired, success green once protection is in place. White text on
        // both fills keeps the same contrast the old blue button had.
        findViewById<TextView>(R.id.upOwnerAutoTitle).text = getString(
            if (owner) {
                R.string.uninstall_owner_auto_title_owner
            } else {
                R.string.uninstall_owner_auto_title
            },
        )
        card.setBackgroundResource(
            if (owner) R.drawable.up_owner_get_bg_success else R.drawable.up_owner_get_bg_warning,
        )
        card.isClickable = canAcquire
        card.isFocusable = canAcquire
        findViewById<TextView>(R.id.upOwnerAutoTitle).setTextColor(Color.WHITE)
        findViewById<TextView>(R.id.upOwnerAutoStatus).apply {
            text = status
            setTextColor(Color.WHITE)
        }
        findViewById<TextView>(R.id.upOwnerAutoHint).apply {
            text = hint
            setTextColor(Color.argb(0xD9, 0xFF, 0xFF, 0xFF))
            visibility = if (hint.isEmpty()) LinearLayout.GONE else LinearLayout.VISIBLE
        }
        findViewById<ImageView>(R.id.upOwnerAutoChevron).apply {
            visibility = if (canAcquire) View.VISIBLE else View.GONE
            setColorFilter(Color.WHITE)
        }
        findViewById<TextView>(R.id.upOwnerAutoHelp).visibility =
            if (owner) View.GONE else View.VISIBLE
    }

    /**
     * The phone debugging card under the owner card: closing USB and wireless debugging
     * keeps an AI assistant or ADB client from reaching the device. The action is one-way,
     * so the card shows a status/action pill instead of a switch: open shows a close action,
     * closed shows a static off badge, and unknown is not tappable. Shown only after device
     * owner is acquired: closing debugging first would block the computer helper from
     * granting device owner.
     */
    private fun renderDebugCard(ui: UninstallProtectionUiState) {
        if (!ProductTraits.isPhone) return
        val card = findViewById<LinearLayout>(R.id.upDebugCard) ?: return
        val deviceOwner = ui.snapshot?.level == OwnerStatus.Level.DEVICE_OWNER
        card.visibility = if (deviceOwner) View.VISIBLE else View.GONE
        if (!deviceOwner) return
        val debug = PhoneDebuggingGuard.read(this)
        val closed = debug.closed
        val warning = closed == false
        card.setBackgroundResource(
            if (warning) R.drawable.up_warning_card_bg else R.drawable.up_card_bg,
        )
        findViewById<TextView>(R.id.upDebugTitle).setTextColor(
            ContextCompat.getColor(
                this,
                if (warning) R.color.up_warning else R.color.up_text_primary,
            ),
        )
        findViewById<TextView>(R.id.upDebugHint).apply {
            text = getString(
                when {
                    closed == true -> R.string.uninstall_debug_hint_on
                    closed == null -> R.string.uninstall_debug_hint_unknown
                    ui.otherRequiredReady -> R.string.uninstall_debug_hint_off
                    else -> R.string.cc_status_debugging_last_hint
                },
            )
            setTextColor(
                ContextCompat.getColor(
                    this@UninstallProtectionActivity,
                    if (warning) R.color.up_warning else R.color.up_text_secondary,
                ),
            )
        }
        val interactive = !ui.busy && closed != null
        findViewById<LinearLayout>(R.id.upRowDebug).apply {
            isEnabled = interactive
            isClickable = interactive
        }
        findViewById<TextView>(R.id.upDebugAction).apply {
            when (closed) {
                true -> {
                    text = getString(R.string.uninstall_debug_state_closed)
                    setBackgroundResource(R.drawable.up_success_pill_bg)
                    setTextColor(ContextCompat.getColor(context, R.color.up_success))
                }
                false -> {
                    text = getString(R.string.uninstall_debug_action_close)
                    setBackgroundResource(R.drawable.up_warning_action_bg)
                    setTextColor(ContextCompat.getColor(context, android.R.color.white))
                }
                null -> {
                    text = getString(R.string.uninstall_debug_state_unknown)
                    setBackgroundResource(R.drawable.up_neutral_pill_bg)
                    setTextColor(ContextCompat.getColor(context, R.color.up_text_secondary))
                }
            }
            alpha = if (ui.busy) 0.4f else 1f
        }
    }

    private fun renderLog(ui: UninstallProtectionUiState) {
        val card = findViewById<LinearLayout>(R.id.upLogCard)
        if (ui.ownerBridgeReady == null) {
            card.visibility = LinearLayout.GONE
            return
        }
        card.visibility = LinearLayout.VISIBLE
        findViewById<TextView>(R.id.upOwnerAutoLog).apply {
            text = if (ui.ownerBridgeEvents.isEmpty()) {
                getString(R.string.uninstall_owner_auto_log_empty)
            } else {
                ui.ownerBridgeEvents.takeLast(OWNER_LOG_LINES).joinToString("\n")
            }
            visibility = if (logExpanded) View.VISIBLE else View.GONE
        }
        findViewById<ImageView>(R.id.upLogChevron).rotation =
            if (logExpanded) 270f else 90f
    }

    /**
     * Shows the apps behind the blocking accounts. Shizuku reads the
     * AuthenticatorDescription mapping, so a shared account that is hidden from
     * the system accounts page still gets an actionable app row here.
     */
    private fun renderOwnerBlockingApps(ui: UninstallProtectionUiState) {
        val details = findViewById<LinearLayout>(R.id.upRowOwnerDetails)
        val title = findViewById<TextView>(R.id.upOwnerAppsTitle)
        val container = findViewById<LinearLayout>(R.id.upOwnerAppRows)
        val hint = findViewById<TextView>(R.id.upOwnerAppsHint)
        val apps = ui.ownerBlockingApps
        if (ui.ownerBridgeReady == null || apps.isEmpty()) {
            details.visibility = View.GONE
            title.visibility = View.GONE
            container.visibility = View.GONE
            hint.visibility = View.GONE
            container.removeAllViews()
            lastBlockingAppsSignature = null
            return
        }
        details.visibility = View.VISIBLE
        title.visibility = View.VISIBLE
        container.visibility = View.VISIBLE
        hint.visibility = View.VISIBLE
        val signature = buildString {
            append(ui.ownerBridgePhase?.name)
            apps.forEach {
                append('|').append(it.packageName).append(',')
                    .append(it.accountName).append(',').append(it.accountType)
                    .append(',').append(it.removable)
            }
        }
        if (signature == lastBlockingAppsSignature) return
        lastBlockingAppsSignature = signature
        container.removeAllViews()
        val groups = apps.groupBy { it.packageName.ifBlank { "type:${it.accountType}" } }
        groups.values.forEachIndexed { index, group ->
            val first = group.first()
            val accounts = group.joinToString("\n") {
                "${it.accountName} (${it.accountType})"
            }
            val label = first.label.ifBlank {
                first.packageName.ifBlank { first.accountType }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            info.addView(
                TextView(this).apply {
                    text = label
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ContextCompat.getColor(this@UninstallProtectionActivity, R.color.up_text_primary))
                },
            )
            val detail = buildString {
                if (first.packageName.isNotBlank()) append(first.packageName)
                if (accounts.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(accounts)
                }
            }
            info.addView(
                TextView(this).apply {
                    text = detail
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(this@UninstallProtectionActivity, R.color.up_text_secondary))
                    setLineSpacing(0f, 1.15f)
                },
            )
            row.addView(
                info,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                setPadding(dp(8), 0, 0, 0)
            }
            if (first.packageName.isNotBlank() && first.removable) {
                actions.addView(actionButton(
                    text = getString(R.string.uninstall_owner_auto_uninstall),
                    danger = true,
                    enabled = ui.ownerBridgePhase != OwnerBridgeStatus.Phase.REMOVING_APP,
                ) { confirmRemoveBlockingApp(first, label, accounts) })
            }
            if (first.packageName.isNotBlank()) {
                actions.addView(actionButton(
                    text = getString(R.string.uninstall_owner_auto_open_app),
                    danger = false,
                ) { openApp(first.packageName) })
            } else {
                actions.addView(
                    TextView(this).apply {
                        text = getString(R.string.uninstall_owner_auto_unknown_app)
                        textSize = 10f
                        setTextColor(ContextCompat.getColor(this@UninstallProtectionActivity, R.color.up_warning))
                    },
                )
            }
            row.addView(actions)
            container.addView(row)
            if (index != groups.size - 1) {
                container.addView(
                    View(this).apply {
                        setBackgroundColor(ContextCompat.getColor(this@UninstallProtectionActivity, R.color.up_divider))
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(1),
                    ),
                )
            }
        }
    }

    private fun actionButton(
        text: String,
        danger: Boolean,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.45f
        setTextColor(
            ContextCompat.getColor(
                this@UninstallProtectionActivity,
                if (danger) R.color.up_danger else R.color.up_text_primary,
            ),
        )
        setBackgroundResource(
            if (danger) R.drawable.up_action_danger_bg else R.drawable.up_action_button_bg,
        )
        setPadding(dp(12), dp(6), dp(12), dp(6))
        minWidth = dp(64)
        minHeight = dp(36)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(5) }
    }

    private fun confirmRemoveBlockingApp(
        app: OwnerBridgeStatus.BlockingApp,
        label: String,
        accounts: String,
    ) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.uninstall_owner_auto_uninstall_title, label))
            .setMessage(
                getString(
                    if (app.restorable) {
                        R.string.uninstall_owner_auto_uninstall_system_message
                    } else {
                        R.string.uninstall_owner_auto_uninstall_message
                    },
                    label,
                    app.packageName,
                    accounts.replace("\n", "，"),
                ),
            )
            .setNegativeButton(R.string.uninstall_cancel, null)
            .setPositiveButton(R.string.uninstall_owner_auto_uninstall) { _, _ ->
                requestRemoveBlockingApp(app.packageName)
            }
            .show()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        ?.setTextColor(ContextCompat.getColor(this, R.color.up_danger))
                }
            }
    }

    private fun requestRemoveBlockingApp(packageName: String) {
        if (OwnerBridgeProbe.removeBlockingApp(this, packageName)) return
        val message = getString(R.string.uninstall_owner_auto_uninstall_failed)
        OwnerBridgeStatus.appendEvent(this, message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    /**
     * Opens the app that owns a blocking account. Some firmware marks a preinstalled app as
     * unremovable but still lets the parent sign out inside it, which is the only safe path
     * for accounts the system accounts page does not expose (Honor / Douyin "aweme").
     */
    private fun openApp(packageName: String) {
        if (packageName.isBlank()) return
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            val message = getString(R.string.uninstall_owner_auto_open_app_failed)
            OwnerBridgeStatus.appendEvent(this, message)
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "could not open $packageName", t)
            val message = getString(R.string.uninstall_owner_auto_open_app_failed)
            OwnerBridgeStatus.appendEvent(this, message)
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Opens the system uninstall confirmation directly. App details can disable its Uninstall
     * button while the app is the current HOME (measured on ColorOS 14, OnePlus 9), which would
     * make the exit-and-remove flow a dead end. ACTION_DELETE keeps the same system confirmation
     * and stays available; a failure is shown explicitly instead of silently reopening details.
     */
    private fun openUninstallPage(packageName: String) {
        if (packageName.isBlank()) return
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "could not open the system uninstall page for $packageName", t)
            Toast.makeText(
                this,
                getString(R.string.uninstall_owner_auto_uninstall_failed),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun renderPhone(ui: UninstallProtectionUiState) {
        val snapshot = ui.snapshot
        val owner = snapshot != null && PhoneUninstallProtection.isEnabled(snapshot.level)
        val status = PhoneUninstallProtection.state(snapshot, ui.checking)
        val statusTitle = when (status) {
            PhoneUninstallProtection.State.CHECKING ->
                getString(R.string.super_control_checking)
            PhoneUninstallProtection.State.READ_FAILED ->
                getString(R.string.super_control_read_failed)
            PhoneUninstallProtection.State.ENABLED ->
                getString(R.string.uninstall_owner_top_on)
            PhoneUninstallProtection.State.DISABLED ->
                getString(R.string.uninstall_owner_top_off)
        }
        val statusHint = when (status) {
            PhoneUninstallProtection.State.ENABLED ->
                getString(R.string.super_control_owner_hint)
            PhoneUninstallProtection.State.DISABLED ->
                getString(R.string.uninstall_owner_top_off_hint)
            else -> ""
        }
        val statusTone = when (status) {
            PhoneUninstallProtection.State.ENABLED -> R.color.up_success
            PhoneUninstallProtection.State.DISABLED -> R.color.up_danger
            else -> R.color.up_text_secondary
        }
        findViewById<TextView>(R.id.upStatusTitle).text = statusTitle
        findViewById<TextView>(R.id.upStatusHint).apply {
            text = statusHint
            visibility = if (statusHint.isEmpty()) LinearLayout.GONE else LinearLayout.VISIBLE
        }
        val extra = when {
            snapshot == null || !owner -> null
            snapshot.uninstallBlocked -> getString(R.string.super_control_uninstall_on)
            else -> getString(R.string.uninstall_uninstall_pending)
        }
        findViewById<TextView>(R.id.upStatusExtra).apply {
            text = extra
            visibility = if (extra == null) LinearLayout.GONE else LinearLayout.VISIBLE
            setTextColor(
                ContextCompat.getColor(this@UninstallProtectionActivity, statusTone),
            )
        }
        findViewById<TextView>(R.id.upStatusTitle).setTextColor(
            ContextCompat.getColor(this, statusTone),
        )
        renderOwnerAutoCard(ui)
        renderDebugCard(ui)
        renderOwnerBlockingApps(ui)
        renderLog(ui)
        // Shizuku builds manage the keep-alive account automatically: the worker
        // removes it only for the dpm attempt and restores it on success or stop.
        // Showing a manual switch there just leaves a way to forget it off.
        val showKeepAliveRow = !OwnerBridgeProbe.hasBridge()
        findViewById<View>(R.id.upRowKeepAlive).visibility =
            if (showKeepAliveRow) View.VISIBLE else View.GONE
        findViewById<View>(R.id.upKeepAliveTopDivider).visibility =
            if (showKeepAliveRow) View.VISIBLE else View.GONE
        findViewById<View>(R.id.upKeepAliveDivider).visibility =
            if (showKeepAliveRow) View.VISIBLE else View.GONE
        // The old sheet refused to hide this warning before setup: on phones whose firmware
        // lacks the telephony provider, enabling device owner makes the app impossible to remove
        // or uninstall. Keep it visible regardless of the current level.
        findViewById<TextView>(R.id.upRemovalWarning).visibility =
            if (ui.removalUnsupported) LinearLayout.VISIBLE else LinearLayout.GONE

        val keepOn = snapshot != null && keepAliveIsOn(snapshot)
        val keepHint = when {
            snapshot == null && ui.checking -> getString(R.string.super_control_checking)
            snapshot == null || !snapshot.accountsReadable ->
                getString(R.string.uninstall_keepalive_unreadable)
            snapshot.revivalSuspended && snapshot.ownAccountCount > 0 ->
                getString(R.string.uninstall_keepalive_abnormal)
            keepOn && owner ->
                getString(R.string.uninstall_keepalive_locked_hint)
            keepOn -> getString(R.string.uninstall_keepalive_on_hint)
            else -> getString(R.string.uninstall_keepalive_off_hint)
        }
        findViewById<TextView>(R.id.upKeepAliveHint).text = keepHint
        val keepInteractive = snapshot != null && snapshot.accountsReadable && !ui.busy
        findViewById<LinearLayout>(R.id.upRowKeepAlive).isEnabled = keepInteractive
        findViewById<UninstallSwitchView>(R.id.upKeepAliveSwitch).apply {
            isChecked = keepOn
            isEnabled = keepInteractive
        }

        findViewById<LinearLayout>(R.id.upRowSystem).isEnabled = !ui.busy
        findViewById<LinearLayout>(R.id.upRowUser).isEnabled = !ui.busy
        findViewById<LinearLayout>(R.id.upRowFindDevice).isEnabled = !ui.busy

        findViewById<TextView>(R.id.upPrepTitle).text = getString(
            if (owner) R.string.uninstall_prep_title_owner else R.string.uninstall_prep_title,
        )
        findViewById<TextView>(R.id.upPrepCount).visibility =
            if (owner) LinearLayout.GONE else LinearLayout.VISIBLE
        findViewById<TextView>(R.id.upPrepSub).text = getString(
            if (owner) R.string.uninstall_owner_footnote_phone else R.string.uninstall_pre_owner_footnote,
        )
        val accountAction = getString(
            if (owner) R.string.uninstall_manage_action else R.string.uninstall_exit_action,
        )
        findViewById<TextView>(R.id.upSystemAction).text = accountAction
        findViewById<TextView>(R.id.upUserAction).text = accountAction

        val retry = owner && snapshot?.uninstallBlocked == false
        // The exit entry lives in the title bar (same danger pill as the status page's
        // uninstall action) so it is visible without scrolling to the bottom of the page.
        findViewById<TextView>(R.id.upHeaderExit).apply {
            visibility = if (owner) LinearLayout.VISIBLE else LinearLayout.GONE
            isEnabled = !ui.busy
            alpha = if (ui.busy) 0.4f else 1f
        }
        findViewById<TextView>(R.id.upMoreTitle).visibility =
            if (retry) LinearLayout.VISIBLE else LinearLayout.GONE
        findViewById<LinearLayout>(R.id.upMoreCard).visibility =
            if (retry) LinearLayout.VISIBLE else LinearLayout.GONE
        findViewById<LinearLayout>(R.id.upRowRetryUninstall).apply {
            visibility = if (retry) LinearLayout.VISIBLE else LinearLayout.GONE
            isEnabled = !ui.busy
        }
        val noteView = findViewById<TextView>(R.id.upNote)
        noteView.apply {
            val note = ui.note
            if (note == null) {
                text = ""
                visibility = LinearLayout.GONE
            } else {
                text = note.text
                setTextColor(
                    ContextCompat.getColor(
                        this@UninstallProtectionActivity,
                        if (note.warning) R.color.up_danger else R.color.up_success,
                    ),
                )
                visibility = LinearLayout.VISIBLE
            }
        }
    }

    private companion object {
        const val TAG = "UninstallProtection"
        const val PHONE_POLL_INTERVAL_MS = 1_000L
        const val TV_POLL_INTERVAL_MS = 2_000L
        const val OWNER_SERVICE_START_THROTTLE_MS = 3_000L
        const val OWNER_LOG_LINES = 12

        /**
         * A vendor account bridge that closes itself (Honor when signed out) does so in well
         * under 100 ms. A person cannot leave the page and return inside this window, so the
         * round trip is treated as "the vendor screen never stayed up".
         */
        const val VENDOR_CENTER_BOUNCE_MS = 600L

        fun isOwner(level: OwnerStatus.Level): Boolean =
            level == OwnerStatus.Level.DEVICE_OWNER || level == OwnerStatus.Level.PROFILE_OWNER

        fun isProtectionActive(level: OwnerStatus.Level): Boolean =
            if (ProductTraits.isPhone) {
                PhoneUninstallProtection.isEnabled(level)
            } else {
                isOwner(level)
            }

        fun keepAliveIsOn(snapshot: OwnerStatus.Snapshot): Boolean =
            !snapshot.revivalSuspended && snapshot.ownAccountCount > 0
    }
}