package app.orchard.tv.owner

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persisted state of the optional Shizuku owner bridge.
 *
 * This lives in the main source set so the status heartbeat can read it without
 * depending on the phone / guard-only bridge classes. The bridge writes it from
 * its foreground service; a build without the bridge simply has no values here.
 */
object OwnerBridgeStatus {
    private const val TAG = "OwnerBridgeStatus"
    const val PREFS = "ownerbridge"

    const val KEY_PHASE = "phase"
    const val KEY_ACCOUNTS = "accounts"
    const val KEY_USERS = "users"
    const val KEY_SHIZUKU = "shizuku"
    const val KEY_BLOCKED = "uninstall_blocked"
    const val KEY_UPDATED_AT = "updated_at"
    const val KEY_EVENTS = "events"
    const val KEY_BLOCKING_APPS = "blocking_apps"
    const val KEY_REMOVED_BLOCKING_APPS = "removed_blocking_apps"
    const val KEY_AUTO_START_SUPPRESSED = "auto_start_suppressed"
    private const val KEY_DEBUG_CLOSE_PROMPT_SHOWN = "debug_close_prompt_shown"

    private const val MAX_EVENTS = 160
    private const val MAX_EVENT_LINE = 600
    private val eventLock = Any()
    private val removedAppsLock = Any()
    private val PACKAGE_NAME = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

    fun isValidPackageName(packageName: String): Boolean = PACKAGE_NAME.matches(packageName)

    enum class Phase {
        IDLE,
        WAITING_SHIZUKU,
        ACCOUNT_CONFLICT,
        USER_CONFLICT,
        OWNER_CONFLICT,
        ATTEMPTING,
        REMOVING_APP,
        DEVICE_OWNER,
        PROFILE_OWNER,
        FAILED,
        TIMEOUT,
        STOPPED,
    }

    data class Snapshot(
        val phase: Phase?,
        val accounts: Int?,
        val users: Int?,
        val shizukuAvailable: Boolean?,
        val uninstallBlocked: Boolean?,
        val updatedAt: Long?,
    )

    /**
     * One account that blocks device/profile owner setup, together with the app
     * that owns its authenticator (when `dumpsys account` exposes one). The
     * uninstall action is offered for installed apps, including preinstalled system
     * apps; [restorable] marks system apps whose package can be brought back with
     * `cmd package install-existing --user 0 <package>` after a user-scoped uninstall.
     */
    data class BlockingApp(
        val packageName: String,
        val accountName: String,
        val accountType: String,
        val label: String,
        val removable: Boolean,
        val restorable: Boolean = false,
    )

    /**
     * A preinstalled blocking app uninstalled for user 0 while acquiring the owner
     * role. The system image still holds the package, so it can be restored before
     * the owner protection is cleared when the user uninstalls PlanYourTV.
     */
    data class RemovedBlockingApp(
        val packageName: String,
        val label: String,
        val removedAt: Long,
    )

    fun read(context: Context): Snapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val phase = prefs.getString(KEY_PHASE, null)?.let {
            runCatching { Phase.valueOf(it) }.getOrNull()
        }
        return Snapshot(
            phase = phase,
            accounts = if (prefs.contains(KEY_ACCOUNTS)) prefs.getInt(KEY_ACCOUNTS, -1) else null,
            users = if (prefs.contains(KEY_USERS)) prefs.getInt(KEY_USERS, -1) else null,
            shizukuAvailable = if (prefs.contains(KEY_SHIZUKU)) prefs.getBoolean(KEY_SHIZUKU, false) else null,
            uninstallBlocked = if (prefs.contains(KEY_BLOCKED)) prefs.getBoolean(KEY_BLOCKED, false) else null,
            updatedAt = if (prefs.contains(KEY_UPDATED_AT)) prefs.getLong(KEY_UPDATED_AT, 0L) else null,
        )
    }

    fun write(
        context: Context,
        phase: Phase,
        accounts: Int?,
        users: Int?,
        shizukuAvailable: Boolean,
        uninstallBlocked: Boolean?,
    ) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PHASE, phase.name)
            .putBoolean(KEY_SHIZUKU, shizukuAvailable)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
        if (accounts != null) editor.putInt(KEY_ACCOUNTS, accounts) else editor.remove(KEY_ACCOUNTS)
        if (users != null) editor.putInt(KEY_USERS, users) else editor.remove(KEY_USERS)
        if (uninstallBlocked != null) {
            editor.putBoolean(KEY_BLOCKED, uninstallBlocked)
        } else {
            editor.remove(KEY_BLOCKED)
        }
        editor.apply()
    }

    /**
     * Appends one diagnostic event for the uninstall-protection page.
     *
     * Events are kept as timestamped lines in the same preferences file. The
     * service writes phase changes and raw dpm output here; the page polls this
     * while it is resumed, so a parent can see why an attempt stopped without
     * needing adb logcat.
     */
    fun appendEvent(context: Context, message: String) {
        val text = message.trim()
        if (text.isEmpty()) return
        synchronized(eventLock) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            val lines = (prefs.getString(KEY_EVENTS, "") ?: "")
                .lineSequence()
                .filter { it.isNotBlank() }
                .toMutableList()
            text.replace("\r\n", "\n")
                .split('\n')
                .asSequence()
                .map { it.trimEnd().take(MAX_EVENT_LINE) }
                .filter { it.isNotBlank() }
                .forEach { lines.add("$stamp $it") }
            while (lines.size > MAX_EVENTS) lines.removeAt(0)
            prefs.edit().putString(KEY_EVENTS, lines.joinToString("\n")).apply()
        }
    }

    /** Oldest first, newest last. */
    fun readEvents(context: Context): List<String> =
        synchronized(eventLock) {
            (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_EVENTS, "") ?: "")
                .lineSequence()
                .filter { it.isNotBlank() }
                .toList()
        }

    fun clearEvents(context: Context) {
        synchronized(eventLock) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_EVENTS)
                .apply()
        }
    }

    /**
     * Persists an explicit "leave owner mode" choice across page and process restarts.
     *
     * The page auto-starts the owner worker whenever the helper is ready and no owner
     * exists. Without this flag an exit would be undone the next time the page is
     * recreated, which is exactly what makes "退出防卸载" look unreliable.
     */
    fun setAutoStartSuppressed(context: Context, suppressed: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_START_SUPPRESSED, suppressed)
            .apply()
    }

    fun isAutoStartSuppressed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_START_SUPPRESSED, false)

    /** Whether the device-owner USB-debugging prompt was already shown for this owner grant. */
    fun isDebugClosePromptShown(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEBUG_CLOSE_PROMPT_SHOWN, false)

    fun setDebugClosePromptShown(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_DEBUG_CLOSE_PROMPT_SHOWN, true)
            .apply()
    }

    fun clearDebugClosePrompt(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DEBUG_CLOSE_PROMPT_SHOWN, false)) {
            prefs.edit().putBoolean(KEY_DEBUG_CLOSE_PROMPT_SHOWN, false).apply()
        }
    }

    fun writeBlockingApps(context: Context, apps: List<BlockingApp>) {
        val array = JSONArray()
        apps.forEach { app ->
            array.put(
                JSONObject()
                    .put("package", app.packageName)
                    .put("name", app.accountName)
                    .put("type", app.accountType)
                    .put("label", app.label)
                    .put("removable", app.removable)
                    .put("restorable", app.restorable),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BLOCKING_APPS, array.toString())
            .apply()
    }

    fun readBlockingApps(context: Context): List<BlockingApp> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BLOCKING_APPS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val packageName = item.optString("package")
                    val accountName = item.optString("name")
                    val accountType = item.optString("type")
                    if (accountType.isBlank()) continue
                    add(
                        BlockingApp(
                            packageName = packageName,
                            accountName = accountName,
                            accountType = accountType,
                            label = item.optString("label").ifBlank {
                                packageName.ifBlank { accountType }
                            },
                            removable = item.optBoolean("removable", false),
                            restorable = item.optBoolean("restorable", false),
                        ),
                    )
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "could not read the blocking-app cache", t)
            emptyList()
        }
    }

    fun recordRemovedBlockingApp(
        context: Context,
        packageName: String,
        label: String,
        removedAt: Long,
    ) {
        if (!isValidPackageName(packageName)) {
            Log.e(TAG, "refusing to record an invalid removed package name")
            return
        }
        synchronized(removedAppsLock) {
            val current = readRemovedBlockingAppsLocked(context)
            val updated = current.filterNot { it.packageName == packageName } +
                RemovedBlockingApp(
                    packageName = packageName,
                    label = label.ifBlank { packageName },
                    removedAt = removedAt,
                )
            writeRemovedBlockingAppsLocked(context, updated)
        }
    }

    fun removeRemovedBlockingApp(context: Context, packageName: String) {
        synchronized(removedAppsLock) {
            val current = readRemovedBlockingAppsLocked(context)
            val updated = current.filterNot { it.packageName == packageName }
            if (updated.size != current.size) {
                writeRemovedBlockingAppsLocked(context, updated)
            }
        }
    }

    fun readRemovedBlockingApps(context: Context): List<RemovedBlockingApp> =
        synchronized(removedAppsLock) { readRemovedBlockingAppsLocked(context) }

    private fun readRemovedBlockingAppsLocked(context: Context): List<RemovedBlockingApp> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_REMOVED_BLOCKING_APPS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val packageName = item.optString("package")
                    if (!isValidPackageName(packageName)) continue
                    add(
                        RemovedBlockingApp(
                            packageName = packageName,
                            label = item.optString("label").ifBlank { packageName },
                            removedAt = item.optLong("removed_at", 0L),
                        ),
                    )
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "could not read the removed blocking-app cache", t)
            emptyList()
        }
    }

    private fun writeRemovedBlockingAppsLocked(
        context: Context,
        apps: List<RemovedBlockingApp>,
    ) {
        val array = JSONArray()
        apps.forEach { app ->
            array.put(
                JSONObject()
                    .put("package", app.packageName)
                    .put("label", app.label)
                    .put("removed_at", app.removedAt),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_REMOVED_BLOCKING_APPS, array.toString())
            .apply()
    }
}