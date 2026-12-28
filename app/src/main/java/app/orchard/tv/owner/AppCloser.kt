package app.orchard.tv.owner

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.orchard.tv.system.DiagLog
import java.util.concurrent.Executors

/**
 * Closes another app through Device Owner.
 *
 * Uses the suspend toggle proven in the parent-control app: suspend the package and
 * immediately unsuspend it. The suspend transition finishes its activities and tasks, and the
 * immediate unsuspend leaves the package launchable again instead of force-stopped, so a
 * caller can close an app without locking it out.
 *
 * Reusable entry points:
 *   - [close] runs synchronously off the main thread and returns a [Result].
 *   - [closeAsync] posts the work to a private worker and does not block the caller.
 *
 * Safety checks (own package, critical system packages, the current default Home, packages
 * without a launcher entry) and rate limits (per package 5 s, global 1 s, at most 5 in 30 s)
 * are built in. Failures are logged with the package and reason, never hidden.
 */
object AppCloser {
    private const val TAG = "AppCloser"

    enum class Result {
        CLOSED,
        NOT_DEVICE_OWNER,
        PROTECTED,
        RATE_LIMITED,
        FAILED,
        UNSUPPORTED,
    }

    private val DENY_LIST = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.dialer",
        "com.android.incallui",
        "com.android.server.telecom",
        "com.android.settings",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.android.inputdevices",
        "com.android.nfc",
        "com.android.cellbroadcastreceiver",
        "com.google.android.apps.nexuslauncher",
        "com.miui.home",
        "com.oppo.launcher",
        "com.vivo.launcher",
        "com.bbk.launcher2",
        "com.huawei.android.launcher",
        "com.hihonor.android.launcher",
        "com.coloros.launcher",
        "com.oneplus.launcher",
        "com.realme.launcher",
        "com.samsung.android.app.spage",
    )

    private const val PER_PKG_COOLDOWN_MS = 5_000L
    private const val GLOBAL_MIN_INTERVAL_MS = 1_000L
    private const val WINDOW_MAX_KILLS = 5
    private const val WINDOW_DURATION_MS = 30_000L

    private val lock = Any()
    private val lastKillTime = HashMap<String, Long>()
    private val killHistory = ArrayDeque<Long>()

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AerialAppCloser").apply { isDaemon = true }
    }

    /** True when the app holds Device Owner and [close] can run. */
    fun isAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            OwnerStatus.level(context) == OwnerStatus.Level.DEVICE_OWNER

    /**
     * True for packages [close] refuses to touch: this app, critical system packages, the
     * current default Home and packages without a launcher entry.
     */
    fun isProtected(context: Context, packageName: String): Boolean {
        if (packageName == context.packageName || packageName in DENY_LIST) return true
        val home = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName
        if (packageName == home) return true
        return context.packageManager.getLaunchIntentForPackage(packageName) == null &&
            context.packageManager.getLeanbackLaunchIntentForPackage(packageName) == null
    }

    /**
     * Closes [packageName] with the Device Owner suspend toggle. Blocking binder work: call
     * off the main thread, or use [closeAsync] from UI code.
     */
    fun close(context: Context, packageName: String, reason: String): Result {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            Log.w(TAG, "close refused: package suspension requires Android 7.0+ (package=$packageName)")
            return Result.UNSUPPORTED
        }
        if (!isAvailable(app)) {
            Log.w(TAG, "close refused: device owner missing (package=$packageName reason=$reason)")
            return Result.NOT_DEVICE_OWNER
        }
        if (packageName.isBlank() || isProtected(app, packageName)) {
            Log.w(TAG, "close refused: protected package=$packageName reason=$reason")
            return Result.PROTECTED
        }
        val now = SystemClock.elapsedRealtime()
        if (!acceptRateLimit(packageName, now)) {
            Log.d(TAG, "close rate limited: package=$packageName reason=$reason")
            return Result.RATE_LIMITED
        }
        val dpm = app.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        if (dpm == null) {
            Log.e(TAG, "close failed: device policy service missing (package=$packageName)")
            return Result.FAILED
        }
        val admin = ComponentName(app, OwnerAdminReceiver::class.java)
        var failure: String? = null
        try {
            val notSuspended = dpm.setPackagesSuspended(admin, arrayOf(packageName), true)
            if (packageName in notSuspended) {
                failure = "suspend rejected by package manager"
            }
        } catch (e: Throwable) {
            failure = e.message ?: e.javaClass.simpleName
        } finally {
            // Always restore launchability: leaving a package suspended would turn a close into
            // a persistent block that only an explicit unsuspend could undo.
            try {
                val notResumed = dpm.setPackagesSuspended(admin, arrayOf(packageName), false)
                if (packageName in notResumed) {
                    failure = failure ?: "unsuspend rejected by package manager"
                }
            } catch (e: Throwable) {
                failure = failure ?: (e.message ?: e.javaClass.simpleName)
            }
        }
        try {
            val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (activityManager == null) {
                failure = failure ?: "activity manager missing"
            } else {
                activityManager.killBackgroundProcesses(packageName)
            }
        } catch (e: Throwable) {
            failure = failure ?: (e.message ?: e.javaClass.simpleName)
        }
        if (failure != null) {
            Log.e(TAG, "close failed: package=$packageName reason=$reason detail=$failure")
            DiagLog.i("AppCloser close failed: $packageName ($reason): $failure")
            return Result.FAILED
        }
        Log.i(TAG, "closed package=$packageName reason=$reason")
        DiagLog.i("AppCloser closed $packageName ($reason)")
        return Result.CLOSED
    }

    /** Fire-and-forget [close] on a private worker; [onResult] runs on the main thread. */
    fun closeAsync(
        context: Context,
        packageName: String,
        reason: String,
        onResult: ((Result) -> Unit)? = null,
    ) {
        val app = context.applicationContext
        executor.execute {
            val result = close(app, packageName, reason)
            if (onResult != null) {
                Handler(Looper.getMainLooper()).post { onResult(result) }
            }
        }
    }

    private fun acceptRateLimit(packageName: String, now: Long): Boolean {
        synchronized(lock) {
            val last = lastKillTime[packageName]
            if (last != null && now - last < PER_PKG_COOLDOWN_MS) return false
            while (killHistory.isNotEmpty() && now - killHistory.first() > WINDOW_DURATION_MS) {
                killHistory.removeFirst()
            }
            if (killHistory.isNotEmpty() && now - killHistory.last() < GLOBAL_MIN_INTERVAL_MS) return false
            if (killHistory.size >= WINDOW_MAX_KILLS) return false
            killHistory.addLast(now)
            lastKillTime[packageName] = now
            return true
        }
    }
}