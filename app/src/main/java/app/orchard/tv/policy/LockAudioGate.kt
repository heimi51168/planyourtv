package app.orchard.tv.policy

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.orchard.tv.ProductTraits
import app.orchard.tv.guard.KidsWatch
import app.orchard.tv.guard.RevivalListener
import app.orchard.tv.phone.compat.PackageRole
import app.orchard.tv.phone.compat.PhonePackageRoles
import app.orchard.tv.policy.phone.PhoneEssentialApps
import app.orchard.tv.settings.Restricted
import app.orchard.tv.system.DiagLog
import com.planyourtv.runtime.LockLaunchPermit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pauses apps that are not allowed to play while the child guard owns the device.
 *
 * TV keeps its original rule: while the lock desktop is in front, pause every other app's media
 * session so the lock film keeps the sound a parent enabled (it is Aerial's own ExoPlayer,
 * without a MediaSession). During the answering round [QuizAudioGate] also calls
 * [pauseOthersNow] so a player that keeps running despite the focus change is paused again for
 * the length of the round.
 *
 * Phone uses the same single implementation with the policy as the authority instead of "Home
 * in front": an active child lock or rule scope pauses every package [PhoneMediaPolicy] does not
 * allow, no matter whether the trigger came from a keyguard media card, the notification shade,
 * a headset button or a background service. Active sessions are watched through
 * [MediaSessionManager.OnActiveSessionsChangedListener] and each controller's playback callback
 * so a play press is paused at once; the one-second tick stays as a fallback. Pausing is retried
 * briefly because some ROMs report MediaSession state late or let a player resume after the
 * first pause.
 *
 * Reading other apps' sessions is the public notification-listener route; the installer enables
 * [RevivalListener] for it. Without that access Android throws and this gate does nothing.
 */
internal object LockAudioGate {
    private const val TICK_MS = 1_000L
    private const val LISTENER_RETRY_MS = 30_000L
    private const val ESSENTIAL_REFRESH_MS = 60_000L
    private const val PAUSE_RETRY_ATTEMPTS = 3
    private const val PAUSE_RETRY_MS = 300L

    private val started = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var app: Context? = null

    /** TV: packages already logged for the current lock. */
    private val logged = HashSet<String>()

    /** Phone: packages already logged while the current policy gate was active. */
    private val phoneLogged = HashSet<String>()
    private var denied = false
    private var phoneDenied = false

    private var essentialPackages: Set<String> = emptySet()
    private var essentialsLoadedAt = 0L
    private var essentialsRefreshAfter = 0L

    private var phoneListenerRegistered = false
    private var phoneListenerDeniedLogged = false
    private var phoneListenerRetryAt = 0L
    private val phoneCallbacks = HashMap<MediaSession.Token, ControllerEntry>()

    private data class ControllerEntry(
        val controller: MediaController,
        val callback: MediaController.Callback,
    )

    private data class PhoneGateSnapshot(
        val active: Boolean,
        val lockScreen: Boolean,
        val policyEnabled: Boolean,
        val restrictedLock: Boolean,
    )

    private val phoneSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        onPhoneActiveSessionsChanged(controllers)
    }

    private val tick = object : Runnable {
        override fun run() {
            poll()
            handler.postDelayed(this, TICK_MS)
        }
    }

    fun install(context: Context) {
        if (!started.compareAndSet(false, true)) return
        app = context.applicationContext
        if (ProductTraits.isPhone) {
            handler.post { refreshEssentialsIfDue(context.applicationContext) }
        }
        handler.postDelayed(tick, TICK_MS)
    }

    /**
     * Phone only: called when [RevivalListener] connects (or reconnects). The media-session
     * listener needs that notification-listener credential, so re-register it and scan once.
     */
    fun onNotificationAccessReady() {
        if (!ProductTraits.isPhone) return
        val context = app ?: return
        handler.post {
            unregisterPhoneListener(context)
            phoneListenerRetryAt = 0L
            phoneListenerDeniedLogged = false
            ensurePhoneListener(context)
            pollPhone(context)
        }
    }

    private fun poll() {
        val context = app ?: return
        if (ProductTraits.isPhone) {
            pollPhone(context)
            return
        }
        // MainActivity is the lock desktop. It is not in front while a study app opened from the
        // lock is, so that app's own sound is left alone.
        val locked = KidsWatch.homeInFront &&
            (Restricted.lock != null || PolicyModeCoordinator.isLockScreen())
        if (!locked) {
            logged.clear()
            return
        }
        pauseOtherSessions(context, "lock-audio")
    }

    private fun pollPhone(context: Context) {
        val snapshot = phoneGateSnapshot()
        if (!snapshot.active) {
            phoneLogged.clear()
            return
        }
        refreshEssentialsIfDue(context)
        ensurePhoneListener(context)
        val controllers = getPhoneActiveSessions(context) ?: return
        syncPhoneControllerCallbacks(controllers)
        enforcePhoneControllers(context, controllers, snapshot, fromEvent = false)
    }

    private fun phoneGateSnapshot(): PhoneGateSnapshot {
        val policyLock = PolicyModeCoordinator.isLockScreen()
        val policyEnabled = PolicyModeCoordinator.isEnabled()
        val restrictedLock = Restricted.lock != null
        return PhoneGateSnapshot(
            active = policyLock || policyEnabled || restrictedLock,
            lockScreen = policyLock,
            policyEnabled = policyEnabled,
            restrictedLock = restrictedLock,
        )
    }

    private fun phoneShouldPause(context: Context, pkg: String, snapshot: PhoneGateSnapshot): Boolean {
        if (pkg == context.packageName) return false
        if (!snapshot.lockScreen && !snapshot.policyEnabled && snapshot.restrictedLock) {
            // Aerial's own Kids / Elders lock on a phone install: every other player used to be
            // paused while Home was in front; keep that without requiring Home in front.
            return true
        }
        val state = PolicyModeCoordinator.state.value
        val blocked = snapshot.policyEnabled && !snapshot.lockScreen &&
            PolicyModeCoordinator.shouldBlock(context, pkg)
        return PhoneMediaPolicy.shouldPause(
            packageName = pkg,
            ownPackage = context.packageName,
            lockScreen = snapshot.lockScreen,
            policyEnabled = snapshot.policyEnabled,
            blockedInScope = blocked,
            unlimitedPackages = state.unlimitedPackages,
            foregroundPermitted = LockLaunchPermit.allowsForeground(pkg),
            essential = pkg in essentialPackages,
        )
    }

    private fun enforcePhoneControllers(
        context: Context,
        controllers: List<MediaController>?,
        snapshot: PhoneGateSnapshot = phoneGateSnapshot(),
        fromEvent: Boolean = false,
    ) {
        if (!snapshot.active) {
            phoneLogged.clear()
            return
        }
        for (controller in controllers.orEmpty()) {
            val pkg = controller.packageName ?: continue
            if (pkg == context.packageName) continue
            if (!isPlayingState(controller.playbackState?.state)) continue
            enforcePhoneController(context, controller, pkg, snapshot, fromEvent)
        }
    }

    private fun enforcePhoneController(
        context: Context,
        controller: MediaController,
        pkg: String,
        snapshot: PhoneGateSnapshot,
        fromEvent: Boolean,
    ) {
        if (!phoneShouldPause(context, pkg, snapshot)) {
            phoneLogged.remove(pkg)
            return
        }
        val first = phoneLogged.add(pkg)
        val sent = runCatching { controller.transportControls.pause() }
        if (sent.isSuccess) {
            if (first) DiagLog.i("lock-audio: paused $pkg")
        } else if (first) {
            DiagLog.i("lock-audio: pause failed $pkg (${sent.exceptionOrNull()?.javaClass?.simpleName})")
        }
        if (sent.isSuccess && (fromEvent || first)) schedulePhonePauseRetries(controller, pkg)
    }

    private fun schedulePhonePauseRetries(controller: MediaController, pkg: String) {
        for (i in 1 until PAUSE_RETRY_ATTEMPTS) {
            handler.postDelayed({
                val context = app ?: return@postDelayed
                if (!ProductTraits.isPhone) return@postDelayed
                if (!phoneShouldPause(context, pkg, phoneGateSnapshot())) return@postDelayed
                runCatching { controller.transportControls.pause() }
            }, i * PAUSE_RETRY_MS)
        }
    }

    private fun onPhoneActiveSessionsChanged(controllers: List<MediaController>?) {
        val context = app ?: return
        if (!ProductTraits.isPhone) return
        clearPhoneControllerCallbacks()
        syncPhoneControllerCallbacks(controllers)
        val snapshot = phoneGateSnapshot()
        if (!snapshot.active) {
            phoneLogged.clear()
            return
        }
        refreshEssentialsIfDue(context)
        enforcePhoneControllers(context, controllers, snapshot, fromEvent = true)
    }

    private fun onPhonePlaybackState(controller: MediaController, state: PlaybackState?) {
        if (!isPlayingState(state?.state)) return
        val context = app ?: return
        if (!ProductTraits.isPhone) return
        val pkg = controller.packageName ?: return
        if (pkg == context.packageName) return
        val snapshot = phoneGateSnapshot()
        if (!snapshot.active) {
            phoneLogged.clear()
            return
        }
        refreshEssentialsIfDue(context)
        enforcePhoneController(context, controller, pkg, snapshot, fromEvent = true)
    }

    private fun isPlayingState(state: Int?): Boolean =
        state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

    private fun syncPhoneControllerCallbacks(controllers: List<MediaController>?) {
        val seen = HashSet<MediaSession.Token>()
        for (controller in controllers.orEmpty()) {
            val token: MediaSession.Token = controller.sessionToken ?: continue
            seen.add(token)
            if (phoneCallbacks.containsKey(token)) continue
            val tracked = controller
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    onPhonePlaybackState(tracked, state)
                }
            }
            if (runCatching { tracked.registerCallback(callback, handler) }.isSuccess) {
                phoneCallbacks[token] = ControllerEntry(tracked, callback)
            }
        }
        val gone = phoneCallbacks.keys.filter { it !in seen }
        for (token in gone) {
            phoneCallbacks.remove(token)?.let { entry ->
                runCatching { entry.controller.unregisterCallback(entry.callback) }
            }
        }
    }

    private fun clearPhoneControllerCallbacks() {
        phoneCallbacks.values.forEach { entry ->
            runCatching { entry.controller.unregisterCallback(entry.callback) }
        }
        phoneCallbacks.clear()
    }

    private fun ensurePhoneListener(context: Context) {
        if (phoneListenerRegistered) return
        val now = SystemClock.elapsedRealtime()
        if (now < phoneListenerRetryAt) return
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(context, RevivalListener::class.java)
        try {
            manager.addOnActiveSessionsChangedListener(phoneSessionsListener, component, handler)
            phoneListenerRegistered = true
            phoneListenerRetryAt = 0L
            phoneListenerDeniedLogged = false
        } catch (e: Exception) {
            phoneListenerRetryAt = now + LISTENER_RETRY_MS
            if (!phoneListenerDeniedLogged) {
                phoneListenerDeniedLogged = true
                DiagLog.i("lock-audio: media session listener unavailable (${e.javaClass.simpleName})")
            }
        }
    }

    private fun unregisterPhoneListener(context: Context) {
        if (phoneListenerRegistered) {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            if (manager != null) {
                runCatching { manager.removeOnActiveSessionsChangedListener(phoneSessionsListener) }
            }
            phoneListenerRegistered = false
        }
        clearPhoneControllerCallbacks()
    }

    private fun getPhoneActiveSessions(context: Context): List<MediaController>? {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        return try {
            val sessions = manager.getActiveSessions(ComponentName(context, RevivalListener::class.java))
            phoneDenied = false
            sessions
        } catch (e: Exception) {
            if (!phoneDenied) {
                phoneDenied = true
                DiagLog.i("lock-audio: session access failed (${e.javaClass.simpleName})")
            }
            null
        }
    }

    private fun refreshEssentialsIfDue(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (essentialsLoadedAt != 0L && now < essentialsRefreshAfter) return
        essentialsLoadedAt = now
        essentialsRefreshAfter = now + ESSENTIAL_REFRESH_MS
        val resolved = runCatching {
            PhoneEssentialApps.packages(context) +
                PhonePackageRoles.roles(context, PackageRole.BOUNDARY_EXCLUDED)
        }.getOrElse { error ->
            DiagLog.e("lock-audio: essential package lookup failed", error)
            return
        }
        essentialPackages = resolved
    }

    /**
     * Pauses other apps' active media sessions even when the lock desktop is not the current
     * branch. [QuizAudioGate] calls this when a round starts, and on a short tick afterwards,
     * because some players resume after the first pause.
     */
    fun pauseOthersNow(context: Context, tag: String) {
        pauseOtherSessions(context.applicationContext, tag)
    }

    private fun pauseOtherSessions(context: Context, tag: String) {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val sessions = try {
            manager.getActiveSessions(ComponentName(context, RevivalListener::class.java))
        } catch (e: Exception) {
            // The installer grants RevivalListener notification access; a sideloaded install may
            // not, and getActiveSessions throws instead of returning an empty list.
            if (!denied) {
                denied = true
                DiagLog.i("$tag: session access failed (${e.javaClass.simpleName})")
            }
            return
        }
        denied = false
        for (controller in sessions) {
            if (controller.packageName == context.packageName) continue
            val state = controller.playbackState?.state ?: continue
            if (state != PlaybackState.STATE_PLAYING && state != PlaybackState.STATE_BUFFERING) continue
            val paused = runCatching { controller.transportControls.pause() }.isSuccess
            if (paused && logged.add(controller.packageName)) {
                DiagLog.i("$tag: paused ${controller.packageName}")
            }
        }
    }
}
