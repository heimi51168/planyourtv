package app.orchard.tv.policy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import app.orchard.tv.BuildConfig
import app.orchard.tv.ProductTraits
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.owner.OwnerBridgeStatus
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.policy.web.ParentDeviceStatus
import org.json.JSONObject

/**
 * The exact snapshot behind the TV's "Status check" page, serialized for the parent's remote
 * device page. It is attached to the existing five-minute policy heartbeat; this object never
 * sends anything itself, so no new periodic request is introduced.
 *
 * TV and phone shells report different item sets. Inapplicable items are sent as JSON null
 * (never as a guessed false), which lets the remote page hide them instead of showing a
 * misleading red cross. No device identifier (serial, MAC, Android ID, network address) is
 * included; the page only needs permission state plus a compact compatibility diagnostics
 * block (model, Android level, memory, storage, app uptime).
 */
object StatusCheckReport {

    /** Wire schema; the backend stores it and the page ignores items it does not know. */
    private const val SCHEMA = 2

    private const val TAG = "StatusCheckReport"

    fun build(context: Context): JSONObject {
        val health = GuardHealth.read(context)
        val phone = ProductTraits.isPhone
        val owner = OwnerStatus.read(context)
        val bridge = OwnerBridgeStatus.read(context)
        val items = JSONObject().apply {
            put("homeDefault", health.homeDefault ?: JSONObject.NULL)
            put("homeReady", health.homeReady)
            put("guardRunning", health.guardRunning)
            put("accessibilityOn", health.accessibilityOn)
            put("guardListed", health.guardListed)
            // self-heal is WRITE_SECURE_SETTINGS, which only the TV install script grants.
            put("selfHeal", if (phone) JSONObject.NULL else health.selfHeal)
            put("selfHealApplicable", health.selfHealApplicable)
            put("revival", health.revival ?: JSONObject.NULL)
            put("usageAccess", health.usageAccess ?: JSONObject.NULL)
            put("overlay", health.overlay ?: JSONObject.NULL)
            if (phone) {
                put("notifications", health.notifications ?: JSONObject.NULL)
                put("batteryExempt", health.batteryExempt ?: JSONObject.NULL)
                put("foregroundService", health.foregroundService ?: JSONObject.NULL)
                put("navigation", health.navigation?.mode?.name ?: JSONObject.NULL)
                put("microphone", microphoneGranted(context))
            } else {
                // Phone-only seams stay null on the TV flavor.
                put("notifications", JSONObject.NULL)
                put("batteryExempt", JSONObject.NULL)
                put("foregroundService", JSONObject.NULL)
                put("navigation", JSONObject.NULL)
                put("microphone", JSONObject.NULL)
            }
            put("ownerLevel", owner.level.name)
            put("uninstallBlocked", owner.uninstallBlocked)
            // Owner bridge (phone / guard only). A standard TV build has no values here;
            // JSON null tells the remote page the item does not apply instead of guessing.
            put("shizukuAvailable", bridge.shizukuAvailable ?: JSONObject.NULL)
            put("ownerRetryPhase", bridge.phase?.name ?: JSONObject.NULL)
            put("ownerRetryAccounts", bridge.accounts ?: JSONObject.NULL)
            put("ownerRetryUsers", bridge.users ?: JSONObject.NULL)
            put("ownerRetryUninstallBlocked", bridge.uninstallBlocked ?: JSONObject.NULL)
            put("ownerRetryAt", bridge.updatedAt ?: JSONObject.NULL)
        }
        val diagnostics = runCatching { buildDiagnostics(context) }
            .onFailure { Log.e(TAG, "device diagnostics snapshot failed", it) }
            .getOrNull()
        val root = JSONObject()
            .put("schema", SCHEMA)
            .put("deviceKind", if (phone) "PHONE" else "TV")
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("capturedAt", System.currentTimeMillis())
            .put("healthy", health.healthy)
            .put("issues", health.issues)
            .put("coreIssues", health.coreIssues)
            .put("warningIssues", health.warningIssues)
            .put("items", items)
        if (diagnostics != null) {
            root.put("diagnostics", diagnostics)
        }
        return root
    }

    /**
     * The compact subset of [ParentDeviceStatus] needed for remote compatibility triage:
     * device model, Android level, CPU/low-RAM, memory pressure, storage headroom and app
     * uptime. Deliberately excludes identifiers, kernel, security patch, ADB state and heap
     * details to keep the heartbeat payload small.
     */
    private fun buildDiagnostics(context: Context): JSONObject {
        val snapshot = ParentDeviceStatus.snapshot(context)
        val system = snapshot.optJSONObject("system") ?: JSONObject()
        val memory = snapshot.optJSONObject("memory") ?: JSONObject()
        val storage = snapshot.optJSONObject("storage") ?: JSONObject()
        val app = snapshot.optJSONObject("app") ?: JSONObject()
        return JSONObject()
            .put(
                "system",
                JSONObject()
                    .put("manufacturer", system.optString("manufacturer"))
                    .put("model", system.optString("model"))
                    .put("android", system.optString("android"))
                    .put("sdk", system.optInt("sdk"))
                    .put("cores", system.optInt("cores"))
                    .put("lowRamDevice", system.optBoolean("lowRamDevice"))
                    .put("uptimeSeconds", system.optLong("uptimeSeconds")),
            )
            .put(
                "memory",
                JSONObject()
                    .put("totalBytes", memory.optLong("totalBytes"))
                    .put("usedBytes", memory.optLong("usedBytes"))
                    .put("availBytes", memory.optLong("availBytes"))
                    .put("lowMemory", memory.optBoolean("lowMemory")),
            )
            .put(
                "storage",
                JSONObject()
                    .put("totalBytes", storage.optLong("totalBytes"))
                    .put("availBytes", storage.optLong("availBytes")),
            )
            .put(
                "app",
                JSONObject()
                    .put("versionName", app.optString("versionName"))
                    .put("versionCode", app.optLong("versionCode"))
                    .put("processUptimeSeconds", app.optLong("processUptimeSeconds")),
            )
    }

    private fun microphoneGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
}