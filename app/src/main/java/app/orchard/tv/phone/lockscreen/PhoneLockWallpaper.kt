package app.orchard.tv.phone.lockscreen

import android.app.WallpaperManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import app.orchard.tv.ProductTraits
import app.orchard.tv.system.DiagLog
import app.orchard.tv.wallpaper.Wallpapers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sets the phone's system lock-screen wallpaper to Bing's daily photo in its 9:16 portrait cut
 * (`_1080x1920.jpg`), once per daily date. Only the lock screen is changed
 * (`WallpaperManager.FLAG_LOCK`); the home/system wallpaper is left alone.
 *
 * The daily photo is the only source: there is no manual choice on the phone, and an unchanged
 * date is a no-op. Failures are logged and never replaced with another picture. Phone only; the
 * TV flavors keep their own screensaver and never call this.
 */
object PhoneLockWallpaper {
    private const val TAG = "PhoneLockWallpaper"
    private const val PREFS = "phone_lock_wallpaper"
    private const val KEY_DATE = "applied_date"
    private const val KEY_LOCK_ID = "lock_wallpaper_id"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)

    /** Last date tried in this process, so a failure is not retried on every resume. */
    @Volatile private var attemptedDate: String? = null

    /** Applies the newest Bing daily portrait when the date is new. Safe to call from main. */
    fun sync(context: Context) {
        if (!ProductTraits.isPhone) return
        val app = context.applicationContext
        val portrait = Wallpapers.lockPortrait() ?: return
        val (date, file) = portrait
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_DATE, null) == date) return
        if (attemptedDate == date) return
        if (!inFlight.compareAndSet(false, true)) return
        attemptedDate = date
        scope.launch {
            try {
                applyLockWallpaper(app, date, file)
            } finally {
                inFlight.set(false)
            }
        }
    }

    private fun applyLockWallpaper(app: Context, date: String, file: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            Log.w(TAG, "lock-screen wallpaper needs Android 7.0 (API 24); skipped")
            return
        }
        if (!isPortraitPicture(file)) {
            Log.e(TAG, "lock portrait is not a readable portrait picture: ${file.name} (${file.length()} bytes)")
            DiagLog.i("$TAG: lock portrait rejected: ${file.name} (${file.length()} bytes)")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val manager = WallpaperManager.getInstance(app)
            val id = try {
                file.inputStream().use { input ->
                    manager.setStream(input, null, false, WallpaperManager.FLAG_LOCK)
                }
            } catch (error: Exception) {
                Log.w(TAG, "could not set lock wallpaper for $date", error)
                DiagLog.e("$TAG: could not set lock wallpaper for $date", error)
                return
            }
            val lockedId = runCatching { manager.getWallpaperId(WallpaperManager.FLAG_LOCK) }.getOrDefault(-1)
            Log.i(TAG, "lock wallpaper set: date=$date id=$id lockedId=$lockedId")
            DiagLog.i("$TAG: lock wallpaper set date=$date id=$id lockedId=$lockedId")
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                putString(KEY_DATE, date)
                putInt(KEY_LOCK_ID, lockedId)
            }
        }
    }

    /** Bing's 9:16 cut is 1080x1920; reject anything that is not a readable portrait image. */
    private fun isPortraitPicture(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        return try {
            file.inputStream().use { input -> BitmapFactory.decodeStream(input, null, bounds) }
            bounds.outWidth >= 1080 && bounds.outHeight > bounds.outWidth
        } catch (error: Exception) {
            false
        }
    }
}
