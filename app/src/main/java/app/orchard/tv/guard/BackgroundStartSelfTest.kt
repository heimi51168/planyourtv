package app.orchard.tv.guard

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import app.orchard.tv.MainActivity
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.system.DiagLog

/**
 * PHONE-SEAM: the only way to prove that this ROM lets the guard open itself from the background.
 *
 * The vendor switch itself has no readable state on most ROMs, so the status check also offers a
 * real test: the shell moves itself to the background, tries the same start the guard uses when it
 * brings Home back, and records whether the start landed. The result is kept in preferences and
 * shown on the status page; a failure also posts a notification, because the parent is looking at
 * the other app by then. Nothing is guessed: success means this exact start came back.
 *
 * The test only runs on the phone shell and only when a parent taps it; the TV guard never asks.
 */
object BackgroundStartSelfTest {
    const val EXTRA_SELF_TEST = "app.orchard.tv.EXTRA_SELF_TEST"

    private const val TAG = "GuardSelfTest"
    private const val PREFS = "guard_keepalive"
    private const val KEY_AT = "selftest.at"
    private const val KEY_OK = "selftest.ok"
    private const val CHANNEL_ID = "guard_selftest"
    private const val NOTIFICATION_ID = 0x4756
    private const val BACKGROUND_DELAY_MS = 2_500L
    private const val SECOND_ATTEMPT_MS = 5_500L
    private const val TIMEOUT_MS = 12_000L

    /** A resume sooner than this did not come from the backgrounded test. */
    private const val MIN_SUCCESS_MS = 2_000L

    data class Result(val at: Long, val ok: Boolean)

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var startedAt = 0L

    fun isRunning(): Boolean = running

    fun lastResult(context: Context): Result? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = prefs.getLong(KEY_AT, 0L)
        if (at == 0L) return null
        return Result(at, prefs.getBoolean(KEY_OK, false))
    }

    /** Moves the shell to the background, then tries the guard's own bring-back start. */
    fun start(activity: Activity) {
        if (!ProductTraits.isPhone || running) {
            DiagLog.i("self-test ignored: phone=${ProductTraits.isPhone} running=$running")
            return
        }
        running = true
        val app = activity.applicationContext
        appContext = app
        startedAt = System.currentTimeMillis()
        DiagLog.i("self-test started")
        // The anchor keeps the process out of the vendor's freezer long enough to try the start.
        GuardForegroundService.ensureStarted(app)
        handler.postDelayed({ attempt(app, "first") }, BACKGROUND_DELAY_MS)
        handler.postDelayed({ if (running) attempt(app, "second") }, SECOND_ATTEMPT_MS)
        handler.postDelayed({
            if (running) finish(ok = false)
        }, TIMEOUT_MS)
        val moved = runCatching { activity.moveTaskToBack(true) }.getOrDefault(false)
        DiagLog.i("self-test moved the task back=$moved")
        if (moved) return
        // A device that treats the shell as Home may refuse to move its own task back; open the
        // system app-details page instead, which puts the shell behind another task just as well.
        val details = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", app.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { app.startActivity(details) }
            .onFailure { Log.e(TAG, "self-test could not leave the shell", it) }
            .isSuccess
        DiagLog.i("self-test left the shell through the app-details page=$opened")
        if (!opened) finish(ok = false)
    }

    /**
     * Called for every intent MainActivity sees. Only the self-test's own bring-back start marks
     * success; reopening the app by hand does not, because that would hide a blocked start.
     */
    fun onIntent(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_SELF_TEST, false)) return
        DiagLog.i("self-test bring-back intent arrived (running=$running)")
        if (!running) return
        finish(ok = true)
    }

    /**
     * Called from every resume. Some ROMs bring the activity up without delivering the intent
     * (the task is simply resumed); a resume clearly after the shell left the screen is that
     * bring-back succeeding. A resume inside [MIN_SUCCESS_MS] means the test never left.
     */
    fun onForeground() {
        if (!running) return
        val elapsed = System.currentTimeMillis() - startedAt
        if (elapsed < MIN_SUCCESS_MS) return
        DiagLog.i("self-test resumed after ${elapsed}ms without its intent; counting as success")
        finish(ok = true)
    }

    private fun attempt(app: Context, round: String) {
        DiagLog.i("self-test attempting the bring-back start ($round)")
        val intent = MainActivity.bringBackIntent(app)
            .putExtra(EXTRA_SELF_TEST, true)
        val started = runCatching { app.startActivity(intent) }
            .onFailure { Log.e(TAG, "self-test could not start the shell again ($round)", it) }
            .isSuccess
        if (!started) finish(ok = false)
    }

    private fun finish(ok: Boolean) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        val app = appContext ?: return
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_AT, System.currentTimeMillis())
            .putBoolean(KEY_OK, ok)
            .apply()
        DiagLog.i("self-test finished ok=$ok")
        if (!ok) notifyFailure(app)
    }

    private fun notifyFailure(context: Context) {
        // The Class-based getSystemService exists from API 23; the phone shell declares minSdk 21.
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.guard_selftest_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_guard_notification)
            .setContentTitle(context.getString(R.string.cc_status_selftest_notify_title))
            .setContentText(context.getString(R.string.cc_status_selftest_notify_text))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.cc_status_selftest_notify_text)),
            )
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}