package app.orchard.tv.guard

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.orchard.tv.MainActivity
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.compat.QsTileGuard
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.system.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * The phone shell's foreground anchor.
 *
 * A phone kills a plain background process freely; with the accessibility service alone the guard
 * was gone after a swipe from recents with no restart for up to 30 minutes (Honor NDL-W09,
 * Android 16, 2026-12-02). A foreground service keeps the process at foreground priority and
 * START_STICKY asks the system to bring it back after a kill.
 *
 * Phones only: TV flavors never start it ([ensureStarted] returns for them), and the service is
 * declared in src/phone/AndroidManifest.xml alone.
 */
class GuardForegroundService : Service() {
    private val enforceHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var modeJob: Job? = null
    private var lastChildModeActive: Boolean? = null
    /**
     * Last status-bar state this process set, for API 23-33 where the read-back
     * [DevicePolicyManager.isStatusBarDisabled] does not exist (it arrived in API 34). The owner
     * is the only writer, so this local copy is enough to avoid re-setting the policy on every
     * sweep; on 34+ the system value is read instead.
     */
    private var statusBarPolicyApplied: Boolean? = null

    /**
     * Re-applies the quick-settings policy while the process is alive. The content observer is
     * the prompt path (the editor writes the setting and the tile disappears seconds later); the
     * periodic sweep covers a missed or coalesced callback and a settings provider restart. Both
     * paths follow the current child-guard state, so leaving child mode restores the panel.
     */
    private val periodicEnforce = object : Runnable {
        override fun run() {
            applyCurrentTilePolicy("periodic")
            enforceHandler.postDelayed(this, TILE_GUARD_INTERVAL_MS)
        }
    }

    private val enforceOnChange = Runnable {
        applyCurrentTilePolicy("settings-change")
    }

    private val tileObserver = object : ContentObserver(enforceHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            enforceHandler.removeCallbacks(enforceOnChange)
            enforceHandler.postDelayed(enforceOnChange, TILE_GUARD_DEBOUNCE_MS)
        }
    }

    private var tileGuardStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        startForegroundCompat()
        startTileGuard()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Also runs after START_STICKY restarts the process: the notification belongs to this
        // process and has to be posted again.
        startForegroundCompat()
        startTileGuard()
        return START_STICKY
    }

    override fun onDestroy() {
        stopTileGuard()
        serviceScope.cancel()
        running = false
        super.onDestroy()
    }

    private fun startTileGuard() {
        if (tileGuardStarted) return
        tileGuardStarted = true
        for (key in listOf(QsTileGuard.SETTING_KEY, QsTileGuard.AUTO_SETTING_KEY)) {
            runCatching {
                contentResolver.registerContentObserver(
                    Settings.Secure.getUriFor(key),
                    false,
                    tileObserver,
                )
            }.onFailure { DiagLog.e("QS tile observer not registered for $key", it) }
        }
        DiagLog.i(
            "QS tile guard started; saved=${QsTileGuard.hasSavedOriginals(this)} " +
                "superRemovedBefore=${QsTileGuard.removedBefore(this)} " +
                "superTokens=${QsTileGuard.removedTokens(this).joinToString(",")} " +
                "whitelistRemovedBefore=${QsTileGuard.whitelistRemovedBefore(this)} " +
                "whitelistTokens=${QsTileGuard.whitelistRemovedTokens(this).joinToString(",")}",
        )
        applyCurrentTilePolicy("service-start")
        ensureOwnerSafeBootBlocked("service-start")
        if (modeJob == null) {
            modeJob = serviceScope.launch {
                PolicyModeCoordinator.state.collect { state ->
                    val active = QsTileGuard.childModeActiveOrNull(state) ?: return@collect
                    if (active == lastChildModeActive) return@collect
                    lastChildModeActive = active
                    DiagLog.i("QS tile guard childMode=$active source=mode")
                    applyTilePolicy(active, "mode")
                }
            }
        }
        enforceHandler.postDelayed(periodicEnforce, TILE_GUARD_INTERVAL_MS)
    }

    private fun stopTileGuard() {
        if (!tileGuardStarted) return
        tileGuardStarted = false
        enforceHandler.removeCallbacksAndMessages(null)
        modeJob?.cancel()
        modeJob = null
        runCatching { contentResolver.unregisterContentObserver(tileObserver) }
            .onFailure { DiagLog.e("QS tile observer not unregistered", it) }
    }

    /**
     * Re-applies the standard owner safe-boot restriction as soon as the service starts, so
     * an existing device owner (for example after an app update or a reboot) does not stay
     * exposed to safe mode until the protection page is opened. The DPM call needs no Shizuku
     * or shell and the restriction persists after this service stops.
     */
    private fun ensureOwnerSafeBootBlocked(source: String) {
        if (!ProductTraits.isPhone) return
        if (OwnerStatus.level(this) != OwnerStatus.Level.DEVICE_OWNER) return
        if (OwnerStatus.safeBootBlocked(this) == true) return
        runCatching { OwnerStatus.setSafeBootBlocked(this, true) }
            .onSuccess { DiagLog.i("safe boot restriction applied source=$source") }
            .onFailure { DiagLog.e("safe boot restriction failed source=$source", it) }
    }

    private fun applyCurrentTilePolicy(source: String) {
        val active = QsTileGuard.childModeActiveOrNull(PolicyModeCoordinator.state.value) ?: return
        applyTilePolicy(active, source)
    }

    private fun applyTilePolicy(active: Boolean, source: String) {
        applyStatusBarPolicy(active, source)
        if (active) {
            QsTileGuard.enforce(this, source)
            return
        }
        // Parent mode: the child allowlist is not active, but a DO/PO owner still keeps the
        // vendor super-power-save tile out. This is the counterpart of parent_control's
        // post-owner restriction, implemented with the measured QS-token removal.
        QsTileGuard.restore(this, source)
        if (OwnerStatus.level(this) == OwnerStatus.Level.NONE) {
            QsTileGuard.restoreSuperPowerSaveAfterOwner(this, source)
        } else {
            QsTileGuard.disableSuperPowerSaveForOwner(this, source)
        }
    }

    /**
     * The device-owner layer: the whole quick-settings shade is unavailable while the child guard
     * owns the device, and returns for parent use. A DPM call made by this app's own owner role;
     * no Shizuku, shell or background service is involved, so the policy survives Shizuku dying,
     * this process being killed and a reboot. Do/PO only; profile-owner-only devices fall back to
     * the QS-token layer above.
     */
    private fun applyStatusBarPolicy(active: Boolean, source: String) {
        // The phone shell is the only caller (this service is declared in its manifest alone),
        // and a TV has no pull-down shade to take away. Keep the policy phone-only explicitly.
        if (!ProductTraits.isPhone) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (OwnerStatus.level(this) != OwnerStatus.Level.DEVICE_OWNER) return
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { dpm.isStatusBarDisabled() }.getOrNull()
        } else {
            statusBarPolicyApplied
        }
        if (current == active) return
        val ok = runCatching { dpm.setStatusBarDisabled(OwnerStatus.component(this), active) }
            .onFailure { DiagLog.e("status bar policy disabled=$active failed", it) }
            .getOrDefault(false)
        if (ok) statusBarPolicyApplied = active
        DiagLog.i("status bar policy disabled=$active result=$ok previous=$current source=$source")
    }

    private fun startForegroundCompat() {
        // Channels and the Class-based getSystemService exist from Android 8/6; the phone shell
        // still declares minSdk 21, so nothing here may run unguarded below those versions.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.guard_channel_name),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = getString(R.string.guard_channel_description)
                        setShowBadge(false)
                    },
                )
            }
        }
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_guard_notification)
            .setContentTitle(getString(R.string.guard_notification_title))
            .setContentText(getString(R.string.guard_notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "guard_status"
        private const val NOTIFICATION_ID = 0x4755
        private const val TILE_GUARD_INTERVAL_MS = 10_000L
        private const val TILE_GUARD_DEBOUNCE_MS = 300L

        @Volatile
        private var running = false

        /** Same process as the status page, so it reflects the service this process started. */
        fun isRunning(): Boolean = running

        /**
         * Starts the anchor after boot, after an update and whenever the shell is in front. The
         * boot broadcasts and a visible activity are the cases Android allows a background
         * foreground-service start from. A refusal is logged, never replaced with a silent
         * fallback: the status page reads [isRunning] and shows the failure.
         */
        fun ensureStarted(context: Context) {
            if (!ProductTraits.isPhone || running) return
            if (!GuardSetup.isUserUnlocked(context)) return
            // A device owner may grant its own notification permission without a dialog, and the
            // anchor's notification is only visible once that grant is in.
            KeepAlive.grantNotificationsAsOwner(context)
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, GuardForegroundService::class.java))
            }.onFailure { DiagLog.e("guard foreground service not started", it) }
        }

        /** Re-posts the notification after a permission change; the service itself keeps running. */
        fun refresh(context: Context) {
            if (!ProductTraits.isPhone || !running) return
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, GuardForegroundService::class.java))
            }.onFailure { DiagLog.e("guard foreground service not refreshed", it) }
        }
    }
}