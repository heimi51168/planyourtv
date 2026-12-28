package app.orchard.tv.phone.compat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import app.orchard.tv.system.DiagLog
import com.planyourtv.policy.GuardStatus
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicyUiState

/**
 * Keeps the phone's quick-settings panel to a fixed allowlist.
 *
 * Every skin in scope is an AOSP fork that persists its quick-settings list in
 * [SETTING_KEY]. Removing a tile's token there removes the live tile immediately (measured on
 * ColorOS 14, OPPO Pad, 2026-12-06; the OnePlus 9 / ColorOS 14 test device reports the same key
 * and token names). The phone build keeps only the tiles the product allows and removes every
 * other token, including the vendor super-power-save tile. On ColorOS the brightness and volume
 * controls are panel sliders rather than tiles; this guard does not touch them.
 *
 * The quick-settings editor can add a removed tile back, so [GuardForegroundService] re-applies
 * this on every settings change and on a periodic sweep. The editor itself and the settings gear
 * are SystemUI, not tiles; this guard cannot hide those entries.
 *
 * The super-power matcher below remains the readable signal for [PowerSaveGuard]'s status row.
 * Normal power-save tokens are not special: if they are not on the allowlist they are removed
 * like any other tile.
 *
 * Android 14 annotates the key `@Readable(maxTargetSdk = 33)`: both the Settings helper and
 * SettingsProvider reject callers targeting 34+ (only system, platform-signed and test-only apps
 * are exempt). The phone flavor therefore targets 33 in app/build.gradle.kts. Reads go straight
 * to the settings provider so the read-back after a write is not served from the framework cache.
 * Writes have no such restriction and still use the normal WRITE_SECURE_SETTINGS-protected write.
 */
object QsTileGuard {
    const val SETTING_KEY = "sysui_qs_tiles"

    /** Tiles the system may add automatically (ColorOS keeps `cast` here). */
    const val AUTO_SETTING_KEY = "qs_auto_tiles"

    private const val TAG = "QsTileGuard"
    private const val DEFAULT_TOKEN = "default"

    /**
     * Huawei's QSTileHost.loadTileSpecs expands a literal `default` token from this
     * Settings.System key (or from a resource when the key is empty). Reading the key lets the
     * guard inspect the effective list; it is never written.
     */
    private const val HUAWEI_DEFAULT_KEY = "def_cust_tile"

    private const val PREFS = "qs_tile_guard"
    private const val PREF_REMOVED_ONCE = "removed_once"
    private const val PREF_LAST_TOKENS = "last_removed_tokens"
    private const val PREF_WHITELIST_REMOVED_ONCE = "whitelist_removed_once"
    private const val PREF_WHITELIST_LAST_TOKENS = "whitelist_last_removed_tokens"
    private const val PREF_SAVED_ORIGINALS = "saved_originals"
    private const val PREF_ORIG_QS_PRESENT = "orig_qs_present"
    private const val PREF_ORIG_QS_VALUE = "orig_qs_value"
    private const val PREF_ORIG_AUTO_PRESENT = "orig_auto_present"
    private const val PREF_ORIG_AUTO_VALUE = "orig_auto_value"
    private const val PREF_OWNER_REMOVED_QS = "owner_removed_qs"
    private const val PREF_OWNER_REMOVED_AUTO = "owner_removed_auto"

    /** Normalized aliases that do not carry a `sav` fragment and therefore need an exact match. */
    private val EXACT_NORMALIZED = setOf(
        "superpowersave", // ColorOS 14 (OPPO Pad, measured 2026-12-06)
        "superpower", // EMUI / MagicOS SuperPowerModeTile
        "superpowermode", // newer Huawei naming around HWSYSTEMMANAGER_START_SUPER_POWERMODE
    )

    /**
     * The tiles the phone's quick-settings panel may show. Everything else is removed.
     * Brightness and volume are normally sliders; the extra aliases cover ROMs that expose them
     * as tiles as well.
     */
    private val ALLOWED_TOKENS = setOf(
        "wifi",
        "bt", "bluetooth",
        // vivo OriginOS names the mobile-data tile `cellular`. Its SystemUI adds the tile back
        // immediately after a write, so removing it made both sides rewrite the list about three
        // times a second -- seen as the panel flashing on vivo 53 (2026-12-20). It is the same
        // mobile-data tile the other aliases allow, so keep it instead of fighting.
        "cell", "mobile", "mobile_data", "cellular",
        "flashlight",
        "location",
        "airplane", "airplane_mode",
        "rotation", "rotate",
        "screenshot",
        "brightness",
        // vivo uses `vibrate_mode` for the ring/vibrate tile and also re-adds it after a write.
        "sound", "volume", "volume_panel", "vibrate", "vibrate_mode",
    )

    /**
     * Custom tiles are stored as `custom(package/.Class)`. Only the screen recorder is allowed;
     * the other vendor tiles (link, cast, eye comfort, share screen, TV, ...) are removed.
     */
    private val ALLOWED_CUSTOM_PACKAGES = setOf("com.oplus.screenrecorder")

    @Volatile
    private var warnedNoPermission = false

    @Volatile
    private var lastFailure: String? = null

    /**
     * Some ROMs (MagicOS 10 on Honor NDL-W09, measured 2026-12-21) write their own tile list
     * back right after an external write. Without a pause the observer and SystemUI rewrite each
     * other several times a second and the tile still never leaves. After three such round trips
     * the guard stops for a minute; the periodic sweep tries again when the backoff ends.
     */
    @Volatile
    private var rewriteBackoffUntil = 0L
    private var lastSuperRemovalAt = 0L
    private var lastSuperRemoved: Set<String> = emptySet()
    private var rapidSuperRemovals = 0

    fun isSuperPowerSaveToken(token: String): Boolean {
        val raw = token.trim().lowercase()
        if (raw.isEmpty() || raw == DEFAULT_TOKEN) return false
        val normalized = raw.filter { it.isLetterOrDigit() }
        if (normalized.isEmpty()) return false
        if (normalized in EXACT_NORMALIZED) return true
        val effort = normalized.contains("super") ||
            normalized.contains("ultra") ||
            normalized.contains("extreme")
        val power = normalized.contains("power") || normalized.contains("battery")
        val saving = normalized.contains("sav")
        return effort && power && saving
    }

    /**
     * True when [token] is one of the tiles the phone's quick-settings panel may show.
     * A literal `default` is not allowed by itself; [readList] expands it first.
     */
    fun isAllowedToken(token: String): Boolean {
        val raw = token.trim()
        if (raw.isEmpty() || raw == DEFAULT_TOKEN) return false
        if (raw.lowercase() in ALLOWED_TOKENS) return true
        if (!raw.startsWith("custom(", ignoreCase = true) || !raw.endsWith(")")) return false
        val inner = raw.substring("custom(".length, raw.length - 1)
        val pkg = inner.substringBefore('/').trim().lowercase()
        if (pkg.isEmpty()) return false
        if (pkg in ALLOWED_CUSTOM_PACKAGES) return true
        return pkg.contains("screenrecorder")
    }

    /** [value] without every tile outside the allowlist, or null when nothing changed. */
    fun filterAllowed(value: String): String? {
        val tokens = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.all { isAllowedToken(it) }) return null
        return tokens.filter { isAllowedToken(it) }.joinToString(",")
    }

    /**
     * Whether the phone's panel policy should be active for [state].
     *
     * The allowlist follows the child guard: it is active while child mode owns the device
     * (ENFORCING or STUDY_MODE) and inactive while the parent temporarily unlocked it
     * (PARENT_OVERRIDE) or child mode is off (mode NONE). Null means the policy has not loaded
     * yet; callers leave the list untouched rather than guessing.
     */
    fun childModeActiveOrNull(state: PolicyUiState): Boolean? {
        if (!state.loaded) return null
        if (state.guardState == GuardStatus.PARENT_OVERRIDE) return false
        return when (state.mode) {
            PolicyMode.NONE -> false
            PolicyMode.LOCAL -> true
            // CLOUD before the binding is confirmed is the setup screen, not child mode yet.
            PolicyMode.CLOUD -> state.bound
        }
    }

    fun matchingTokens(value: String): List<String> =
        value.split(',').map { it.trim() }.filter { isSuperPowerSaveToken(it) }

    /** The original tokens minus every matching one, or null when nothing changed. */
    fun strip(value: String): String? {
        val tokens = value.split(',')
        if (tokens.none { isSuperPowerSaveToken(it) }) return null
        return tokens.filterNot { isSuperPowerSaveToken(it) }.joinToString(",")
    }

    /**
     * Expands a literal `default` token with the same list Huawei's QSTileHost would use.
     * Returns null when the value has no default token, or when the defaults are unavailable;
     * the latter is unknown state, never "there is no tile".
     */
    internal fun expandDefaultTokens(value: String, defaults: String?): String? {
        val tokens = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (!tokens.contains(DEFAULT_TOKEN)) return null
        if (defaults.isNullOrBlank()) return null
        val defaultTokens = defaults.split(',').map { it.trim() }
            .filter { it.isNotEmpty() && it != DEFAULT_TOKEN }
        return tokens.flatMap { if (it == DEFAULT_TOKEN) defaultTokens else listOf(it) }
            .joinToString(",")
    }

    /**
     * The raw stored list and the tokens that are actually effective. [tokens] is null when the
     * list contains `default` but the defaults cannot be read.
     */
    data class StoredList(val raw: String, val tokens: List<String>?)

    /** Outcome of one settings-provider query; [Absent] means the row does not exist. */
    internal sealed class SettingRead {
        data class Value(val value: String?) : SettingRead()
        object Absent : SettingRead()
        data class Failed(val reason: String) : SettingRead()
    }

    /**
     * Reads one settings row through the provider. The phone flavor targets 33 because Android
     * 14's `@Readable(maxTargetSdk = 33)` annotation on `sysui_qs_tiles` otherwise makes the
     * provider reject the read; querying directly keeps the read-back after a write out of the
     * framework's settings cache.
     */
    internal fun readSetting(context: Context, uri: Uri, name: String): SettingRead = try {
        context.contentResolver.query(
            uri,
            arrayOf(Settings.NameValueTable.NAME, Settings.NameValueTable.VALUE),
            "${Settings.NameValueTable.NAME}=?",
            arrayOf(name),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) {
                SettingRead.Absent
            } else {
                val valueIndex = cursor.getColumnIndex(Settings.NameValueTable.VALUE)
                if (valueIndex < 0) {
                    SettingRead.Failed("settings provider returned no value column")
                } else {
                    SettingRead.Value(cursor.getString(valueIndex))
                }
            }
        } ?: SettingRead.Failed("settings provider returned no cursor")
    } catch (e: Exception) {
        SettingRead.Failed("${e.javaClass.simpleName}: ${e.message}")
    }

    fun readList(context: Context): StoredList? = readList(context, SETTING_KEY)

    /**
     * The effective list for either quick-settings key. A literal `default` expands through
     * Huawei's def_cust_tile, so a caller that writes the list back does not leave a default
     * token whose tiles it cannot see (MagicOS / EMUI).
     */
    internal fun readList(context: Context, key: String): StoredList? {
        val raw = when (val read = readSetting(context, Settings.Secure.CONTENT_URI, key)) {
            is SettingRead.Value -> read.value
            SettingRead.Absent -> null
            is SettingRead.Failed -> {
                Log.e(TAG, "could not read $key: ${read.reason}")
                return null
            }
        }
        if (raw.isNullOrBlank()) {
            Log.w(TAG, "$key is empty; the effective default list cannot be inspected")
            return null
        }
        if (!raw.split(',').any { it.trim() == DEFAULT_TOKEN }) {
            return StoredList(raw, splitTokens(raw))
        }
        val defaults = when (
            val read = readSetting(context, Settings.System.CONTENT_URI, HUAWEI_DEFAULT_KEY)
        ) {
            is SettingRead.Value -> read.value
            SettingRead.Absent -> null
            is SettingRead.Failed -> {
                Log.e(TAG, "could not read $HUAWEI_DEFAULT_KEY: ${read.reason}")
                null
            }
        }
        val expanded = expandDefaultTokens(raw, defaults)
        if (expanded == null) {
            Log.w(TAG, "$key contains '$DEFAULT_TOKEN' and $HUAWEI_DEFAULT_KEY is unavailable")
            return StoredList(raw, null)
        }
        return StoredList(raw, splitTokens(expanded))
    }

    fun isPermissionGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Applies the allowlist while child mode owns the phone, remembering the panel exactly as it
     * was so [restore] can put it back when the parent temporarily leaves child mode. The writes
     * are normal Settings.Secure writes and need WRITE_SECURE_SETTINGS (granted over ADB by
     * tools/install_phone.sh). No package is hidden or disabled.
     */
    fun enforce(context: Context, source: String): EnforceResult {
        if (!isPermissionGranted(context)) {
            if (!warnedNoPermission) {
                warnedNoPermission = true
                Log.w(TAG, "WRITE_SECURE_SETTINGS is not granted; the tile guard stays inactive")
            }
            return EnforceResult(changed = false, tokens = emptyList(), failure = "no-permission")
        }
        if (!hasSavedOriginals(context) && !captureOriginals(context)) {
            return EnforceResult(changed = false, tokens = emptyList(), failure = "capture-failed")
        }
        val stored = readList(context)
            ?: return EnforceResult(changed = false, tokens = emptyList(), failure = "list-unreadable")
        val tokens = stored.tokens ?: run {
            noteFailure("defaults-unknown", "$SETTING_KEY depends on unknown defaults; no write")
            return EnforceResult(changed = false, tokens = emptyList(), failure = "defaults-unknown")
        }
        val removed = tokens.filterNot { isAllowedToken(it) }
        var changed = false
        if (removed.isNotEmpty()) {
            val cleaned = tokens.filter { isAllowedToken(it) }.joinToString(",")
            val wrote = try {
                Settings.Secure.putString(context.contentResolver, SETTING_KEY, cleaned)
            } catch (e: Exception) {
                noteFailure("write-failed", "could not write $SETTING_KEY: ${e.message}")
                return EnforceResult(changed = false, tokens = removed, failure = "write-failed")
            }
            if (!wrote) {
                noteFailure("write-rejected", "the settings provider rejected the $SETTING_KEY write")
                return EnforceResult(changed = false, tokens = removed, failure = "write-rejected")
            }
            val after = when (val read = readSetting(context, Settings.Secure.CONTENT_URI, SETTING_KEY)) {
                is SettingRead.Value -> read.value
                SettingRead.Absent -> ""
                is SettingRead.Failed -> {
                    noteFailure("readback-failed", "could not read $SETTING_KEY back: ${read.reason}")
                    return EnforceResult(changed = false, tokens = removed, failure = "readback-failed")
                }
            }
            val remaining = splitTokens(after ?: "").filterNot { isAllowedToken(it) }
            if (remaining.isNotEmpty()) {
                noteFailure("readback-mismatch", "tokens ${remaining.joinToString(",")} survived the write")
                return EnforceResult(changed = false, tokens = remaining, failure = "readback-mismatch")
            }
            changed = true
        }
        val auto = filterAutoTiles(context)
        if (auto is AutoResult.Failed) {
            return EnforceResult(changed = changed, tokens = removed + auto.removed, failure = auto.failure)
        }
        val autoRemoved = (auto as? AutoResult.Changed)?.removed.orEmpty()
        if (autoRemoved.isNotEmpty()) changed = true
        if (!changed) {
            lastFailure = null
            return EnforceResult(changed = false, tokens = emptyList(), failure = null)
        }
        lastFailure = null
        val allRemoved = removed + autoRemoved
        val superRemoved = allRemoved.filter { isSuperPowerSaveToken(it) }
        rememberRemoval(context, superRemoved, allRemoved)
        DiagLog.i(
            "QS tile allowlist applied source=$source main=${removed.joinToString(",")} " +
                "auto=${autoRemoved.joinToString(",")} kept=${tokens.count { isAllowedToken(it) }}",
        )
        return EnforceResult(changed = true, tokens = allRemoved, failure = null)
    }

    /**
     * Removes only the vendor super-power-save tokens from both quick-settings lists.
     *
     * This is the post-owner counterpart to [enforce]: it leaves every other tile alone, so it is
     * safe to run while the parent normally uses the phone. The owner worker calls it once after
     * acquiring device/profile owner, and [app.orchard.tv.guard.GuardForegroundService] keeps
     * applying it so the editor cannot add the tile back. The removed tokens are remembered per
     * list so [restoreSuperPowerSaveAfterOwner] can put them back when owner mode ends.
     */
    fun disableSuperPowerSaveForOwner(context: Context, source: String): Boolean {
        if (!isPermissionGranted(context)) {
            if (!warnedNoPermission) {
                warnedNoPermission = true
                Log.w(TAG, "WRITE_SECURE_SETTINGS is not granted; cannot remove the super-power-save tile")
            }
            return false
        }
        if (SystemClock.elapsedRealtime() < rewriteBackoffUntil) return false
        var failed = false
        val removed = mutableSetOf<String>()
        for ((key, prefKey) in listOf(
            SETTING_KEY to PREF_OWNER_REMOVED_QS,
            AUTO_SETTING_KEY to PREF_OWNER_REMOVED_AUTO,
        )) {
            val stored = readList(context, key) ?: continue
            val tokens = stored.tokens
            if (tokens == null) {
                // A literal `default` whose defaults cannot be read: writing the raw list would
                // keep the hidden tiles, so report the state instead of claiming success.
                Log.w(TAG, "$key depends on unknown default tiles; leaving it alone")
                failed = true
                continue
            }
            val superTokens = tokens.filter { isSuperPowerSaveToken(it) }
            if (superTokens.isEmpty()) continue
            val cleaned = tokens.filterNot { isSuperPowerSaveToken(it) }.joinToString(",")
            if (!writeAndVerify(context, key, cleaned)) {
                Log.w(TAG, "could not remove super-power-save tokens from $key")
                failed = true
                continue
            }
            removed += superTokens
            val prefs = prefs(context)
            val existing = prefs.getStringSet(prefKey, emptySet()) ?: emptySet()
            prefs.edit().putStringSet(prefKey, existing + superTokens).apply()
        }
        if (removed.isNotEmpty()) {
            val now = SystemClock.elapsedRealtime()
            val repeated = removed == lastSuperRemoved && now - lastSuperRemovalAt <= 2_000L
            rapidSuperRemovals = if (repeated) rapidSuperRemovals + 1 else 0
            lastSuperRemoved = removed.toSet()
            lastSuperRemovalAt = now
            if (rapidSuperRemovals >= 3) {
                rewriteBackoffUntil = now + 60_000L
                DiagLog.i("super-power-save tile keeps coming back; pausing removal for 60s")
            }
            prefs(context).edit()
                .putBoolean(PREF_REMOVED_ONCE, true)
                .putStringSet(PREF_LAST_TOKENS, removed)
                .apply()
            DiagLog.i(
                "owner super-power-save tile removed source=$source " +
                    "tokens=${removed.joinToString(",")}",
            )
        }
        return !failed
    }

    /**
     * Puts back the tokens removed by [disableSuperPowerSaveForOwner]. Call only after
     * [restore] when child mode is off: child-mode restore writes the panel captured before any
     * guard, then this adds back the super-power-save tokens it removed while the owner was active.
     */
    fun restoreSuperPowerSaveAfterOwner(context: Context, source: String): Boolean {
        if (!isPermissionGranted(context)) return false
        var failed = false
        var restoredAny = false
        for ((key, prefKey) in listOf(
            SETTING_KEY to PREF_OWNER_REMOVED_QS,
            AUTO_SETTING_KEY to PREF_OWNER_REMOVED_AUTO,
        )) {
            val saved = prefs(context).getStringSet(prefKey, emptySet()) ?: emptySet()
            if (saved.isEmpty()) continue
            val raw = when (val read = readSetting(context, Settings.Secure.CONTENT_URI, key)) {
                is SettingRead.Value -> read.value
                SettingRead.Absent -> ""
                is SettingRead.Failed -> {
                    Log.w(TAG, "could not read $key while restoring the super-power-save tile: ${read.reason}")
                    failed = true
                    continue
                }
            }
            val tokens = splitTokens(raw ?: "")
            val missing = saved.filterNot { it in tokens }
            if (missing.isEmpty()) {
                prefs(context).edit().remove(prefKey).apply()
                continue
            }
            val restored = (tokens + missing).joinToString(",")
            if (!writeAndVerify(context, key, restored)) {
                Log.w(TAG, "could not restore super-power-save tokens to $key")
                failed = true
                continue
            }
            restoredAny = true
            prefs(context).edit().remove(prefKey).apply()
        }
        if (!failed) {
            rewriteBackoffUntil = 0L
            rapidSuperRemovals = 0
            lastSuperRemoved = emptySet()
            DiagLog.i("owner super-power-save tile restored source=$source wrote=$restoredAny")
        }
        return !failed
    }

    /**
     * Puts back the exact quick-settings lists captured before the first allowlist write. Only
     * called when the child guard no longer owns the device (parent override or child mode off).
     * The captured state is kept when a write fails so the periodic sweep retries.
     */
    fun restore(context: Context, source: String): RestoreResult {
        if (!isPermissionGranted(context)) {
            return RestoreResult(restored = false, failure = "no-permission")
        }
        val prefs = prefs(context)
        if (!prefs.getBoolean(PREF_SAVED_ORIGINALS, false)) {
            return RestoreResult(restored = false, failure = null)
        }
        var failure: String? = null
        var restoredAny = false
        if (prefs.getBoolean(PREF_ORIG_QS_PRESENT, false)) {
            val original = prefs.getString(PREF_ORIG_QS_VALUE, null)
            if (original != null) {
                if (writeAndVerify(context, SETTING_KEY, original)) {
                    restoredAny = true
                } else {
                    failure = "restore-main-failed"
                }
            }
        }
        if (prefs.getBoolean(PREF_ORIG_AUTO_PRESENT, false)) {
            val original = prefs.getString(PREF_ORIG_AUTO_VALUE, null)
            if (original != null) {
                if (writeAndVerify(context, AUTO_SETTING_KEY, original)) {
                    restoredAny = true
                } else {
                    // Try both lists on every pass: a failure on one must not strand the other.
                    failure = if (failure == null) "restore-auto-failed" else "$failure+restore-auto-failed"
                }
            }
        }
        if (failure != null) {
            noteFailure(failure, "could not restore the quick-settings lists")
            return RestoreResult(restored = false, failure = failure)
        }
        val cleared = prefs.edit()
            .putBoolean(PREF_SAVED_ORIGINALS, false)
            .remove(PREF_ORIG_QS_PRESENT)
            .remove(PREF_ORIG_QS_VALUE)
            .remove(PREF_ORIG_AUTO_PRESENT)
            .remove(PREF_ORIG_AUTO_VALUE)
            .commit()
        if (!cleared) {
            Log.w(TAG, "restored the lists but could not clear the saved originals")
            return RestoreResult(restored = restoredAny, failure = "restore-clear-failed")
        }
        lastFailure = null
        DiagLog.i("QS tile allowlist restored source=$source wrote=$restoredAny")
        return RestoreResult(restored = restoredAny, failure = null)
    }

    fun hasSavedOriginals(context: Context): Boolean =
        prefs(context).getBoolean(PREF_SAVED_ORIGINALS, false)

    private fun captureOriginals(context: Context): Boolean {
        val qs = readSetting(context, Settings.Secure.CONTENT_URI, SETTING_KEY)
        val auto = readSetting(context, Settings.Secure.CONTENT_URI, AUTO_SETTING_KEY)
        if (qs is SettingRead.Failed) {
            noteFailure("capture-main-failed", "could not capture $SETTING_KEY: ${qs.reason}")
            return false
        }
        if (auto is SettingRead.Failed) {
            noteFailure("capture-auto-failed", "could not capture $AUTO_SETTING_KEY: ${auto.reason}")
            return false
        }
        val qsValue = (qs as? SettingRead.Value)?.value
        val autoValue = (auto as? SettingRead.Value)?.value
        val saved = prefs(context).edit()
            .putBoolean(PREF_SAVED_ORIGINALS, true)
            .putBoolean(PREF_ORIG_QS_PRESENT, qsValue != null)
            .putString(PREF_ORIG_QS_VALUE, qsValue)
            .putBoolean(PREF_ORIG_AUTO_PRESENT, autoValue != null)
            .putString(PREF_ORIG_AUTO_VALUE, autoValue)
            .commit()
        if (!saved) {
            noteFailure("capture-write-failed", "could not save the captured quick-settings lists")
            return false
        }
        DiagLog.i("QS tile allowlist captured main=$qsValue auto=$autoValue")
        return true
    }

    private fun filterAutoTiles(context: Context): AutoResult {
        val value = when (
            val read = readSetting(context, Settings.Secure.CONTENT_URI, AUTO_SETTING_KEY)
        ) {
            is SettingRead.Value -> read.value
            SettingRead.Absent -> return AutoResult.Unchanged
            is SettingRead.Failed -> {
                noteFailure("auto-read-failed", "could not read $AUTO_SETTING_KEY: ${read.reason}")
                return AutoResult.Failed("auto-unreadable", emptyList())
            }
        }
        if (value.isNullOrBlank()) return AutoResult.Unchanged
        val removed = splitTokens(value).filterNot { isAllowedToken(it) }
        if (removed.isEmpty()) return AutoResult.Unchanged
        val cleaned = splitTokens(value).filter { isAllowedToken(it) }.joinToString(",")
        val wrote = try {
            Settings.Secure.putString(context.contentResolver, AUTO_SETTING_KEY, cleaned)
        } catch (e: Exception) {
            noteFailure("auto-write-failed", "could not write $AUTO_SETTING_KEY: ${e.message}")
            return AutoResult.Failed("auto-write-failed", removed)
        }
        if (!wrote) {
            noteFailure("auto-write-rejected", "the settings provider rejected the $AUTO_SETTING_KEY write")
            return AutoResult.Failed("auto-write-rejected", removed)
        }
        val after = when (
            val read = readSetting(context, Settings.Secure.CONTENT_URI, AUTO_SETTING_KEY)
        ) {
            is SettingRead.Value -> read.value
            SettingRead.Absent -> ""
            is SettingRead.Failed -> {
                noteFailure("auto-readback-failed", "could not read $AUTO_SETTING_KEY back: ${read.reason}")
                return AutoResult.Failed("auto-readback-failed", removed)
            }
        }
        val remaining = splitTokens(after ?: "").filterNot { isAllowedToken(it) }
        if (remaining.isNotEmpty()) {
            noteFailure("auto-readback-mismatch", "auto tokens ${remaining.joinToString(",")} survived the write")
            return AutoResult.Failed("auto-readback-mismatch", remaining)
        }
        return AutoResult.Changed(removed)
    }

    private fun writeAndVerify(context: Context, key: String, value: String): Boolean {
        val wrote = try {
            Settings.Secure.putString(context.contentResolver, key, value)
        } catch (e: Exception) {
            Log.w(TAG, "could not restore $key: ${e.message}")
            return false
        }
        if (!wrote) {
            Log.w(TAG, "the settings provider rejected the $key restore")
            return false
        }
        return when (val after = readSetting(context, Settings.Secure.CONTENT_URI, key)) {
            is SettingRead.Value -> after.value == value ||
                (value.isEmpty() && after.value.isNullOrEmpty())
            SettingRead.Absent -> value.isEmpty()
            is SettingRead.Failed -> {
                Log.w(TAG, "could not read $key back after restore: ${after.reason}")
                false
            }
        }
    }

    private sealed class AutoResult {
        object Unchanged : AutoResult()
        data class Changed(val removed: List<String>) : AutoResult()
        data class Failed(val failure: String, val removed: List<String>) : AutoResult()
    }

    data class RestoreResult(val restored: Boolean, val failure: String?)

    fun removedBefore(context: Context): Boolean = prefs(context).getBoolean(PREF_REMOVED_ONCE, false)

    fun removedTokens(context: Context): Set<String> =
        prefs(context).getStringSet(PREF_LAST_TOKENS, emptySet()) ?: emptySet()

    /** Whether a tile outside the allowlist was removed at least once (all tiles, not just power). */
    fun whitelistRemovedBefore(context: Context): Boolean =
        prefs(context).getBoolean(PREF_WHITELIST_REMOVED_ONCE, false)

    fun whitelistRemovedTokens(context: Context): Set<String> =
        prefs(context).getStringSet(PREF_WHITELIST_LAST_TOKENS, emptySet()) ?: emptySet()

    private fun splitTokens(value: String): List<String> =
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun rememberRemoval(
        context: Context,
        superTokens: List<String>,
        allRemoved: List<String>,
    ) {
        prefs(context).edit().apply {
            if (superTokens.isNotEmpty()) {
                putBoolean(PREF_REMOVED_ONCE, true)
                putStringSet(PREF_LAST_TOKENS, superTokens.toSet())
            }
            putBoolean(PREF_WHITELIST_REMOVED_ONCE, true)
            putStringSet(PREF_WHITELIST_LAST_TOKENS, allRemoved.toSet())
        }.apply()
    }

    /** Logs a persistent failure once instead of every sweep, and resets on recovery. */
    private fun noteFailure(key: String, message: String) {
        if (lastFailure == key) return
        lastFailure = key
        Log.w(TAG, message)
    }

    data class EnforceResult(val changed: Boolean, val tokens: List<String>, val failure: String?)
}