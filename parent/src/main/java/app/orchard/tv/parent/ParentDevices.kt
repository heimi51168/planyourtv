package app.orchard.tv.parent

import org.json.JSONArray
import org.json.JSONObject

/**
 * One phone bookmark for a TV page.
 *
 * [key] is `<token>:<type>`, not the TV's IP or port. DHCP can move a TV to a new address; the
 * token survives, so a re-scan updates this row instead of creating a duplicate. A TV has one
 * entry per page type (Parent Center, Aerial Personalize, kids-wall Personalize), all sharing
 * the same device name.
 *
 * [autoName] is true while [name] came from the TV (or from the app's "TV N" fallback) and may
 * be refreshed; a name the user typed is never overwritten by the TV.
 */
internal data class PairedDevice(
    val token: String,
    val type: PageType,
    val name: String,
    val url: String,
    val autoName: Boolean,
    val lastUsedAt: Long,
) {
    val key: String get() = ParentDevices.entryKey(token, type)
}

internal data class DeviceSnapshot(
    val devices: List<PairedDevice>,
    val currentKey: String?,
) {
    /** The selected entry, falling back to the most recently used one. */
    fun current(): PairedDevice? = devices.firstOrNull { it.key == currentKey }
        ?: devices.maxByOrNull { it.lastUsedAt }

    /** Persists the fallback above, so the stored current key is always real. */
    fun normalized(): DeviceSnapshot = copy(currentKey = current()?.key)
}

/**
 * Phone-local device bookkeeping. There is no account and no cloud: the list is a JSON string in
 * SharedPreferences, and each TV's login state stays in that origin's WebView storage.
 */
internal object ParentDevices {
    const val MAX_NAME_LENGTH = 24
    private const val STORAGE_VERSION = 2
    private const val KEY_VERSION = "version"
    private const val KEY_CURRENT = "current"
    private const val KEY_DEVICES = "devices"
    private const val KEY_TOKEN = "token"
    private const val KEY_TYPE = "type"
    private const val KEY_NAME = "name"
    private const val KEY_URL = "url"
    private const val KEY_AUTO_NAME = "autoName"
    private const val KEY_LAST_USED = "lastUsed"

    /** The stable storage key for one page of one TV. */
    fun entryKey(token: String, type: PageType): String = "$token:${type.storageKey}"

    /**
     * Reads the device list and migrates the single address saved by shell 1.1 and older. A
     * malformed list falls back to the legacy address rather than discarding the user's only
     * link to the TV.
     */
    fun load(stored: String?, legacyUrl: String?, defaultName: String): DeviceSnapshot {
        val decoded = decode(stored)
        if (decoded.devices.isNotEmpty()) return decoded.normalized()

        val migrated = legacyUrl?.let { raw ->
            val target = QuizUrl.classify(raw) ?: return@let null
            PairedDevice(
                token = target.token,
                type = target.type,
                name = normalizeName(defaultName) ?: target.token,
                url = target.url,
                autoName = true,
                lastUsedAt = System.currentTimeMillis(),
            )
        } ?: return DeviceSnapshot(emptyList(), null)
        return DeviceSnapshot(listOf(migrated), migrated.key)
    }

    fun decode(stored: String?): DeviceSnapshot {
        if (stored.isNullOrBlank()) return DeviceSnapshot(emptyList(), null)
        val root = runCatching { JSONObject(stored) }.getOrNull()
            ?: return DeviceSnapshot(emptyList(), null)
        val version = root.optInt(KEY_VERSION, 1)
        val array = root.optJSONArray(KEY_DEVICES) ?: JSONArray()
        val byKey = LinkedHashMap<String, PairedDevice>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val rawUrl = item.optString(KEY_URL).takeIf { it.isNotBlank() } ?: continue
            // The URL is authoritative: it carries the type, the token and (for the kids-wall
            // Personalize page) the session. A stored type or key that disagrees is ignored
            // instead of trusted.
            val target = QuizUrl.classify(rawUrl) ?: continue
            val name = normalizeName(item.optString(KEY_NAME)) ?: target.token
            val autoName = version >= STORAGE_VERSION && item.optBoolean(KEY_AUTO_NAME, false)
            val lastUsed = item.optLong(KEY_LAST_USED, 0L).coerceAtLeast(0L)
            val device = PairedDevice(
                token = target.token,
                type = target.type,
                name = name,
                url = target.url,
                autoName = autoName,
                lastUsedAt = lastUsed,
            )
            val existing = byKey[device.key]
            if (existing == null || lastUsed >= existing.lastUsedAt) byKey[device.key] = device
        }
        val devices = byKey.values.toList()
        if (devices.isEmpty()) return DeviceSnapshot(emptyList(), null)
        val storedCurrent = root.optString(KEY_CURRENT).takeIf { it.isNotBlank() }
        return DeviceSnapshot(devices, resolveCurrent(devices, storedCurrent))
    }

    fun encode(snapshot: DeviceSnapshot): String {
        val devices = JSONArray()
        snapshot.devices.forEach { device ->
            devices.put(
                JSONObject()
                    .put(KEY_TOKEN, device.token)
                    .put(KEY_TYPE, device.type.storageKey)
                    .put(KEY_NAME, device.name)
                    .put(KEY_URL, device.url)
                    .put(KEY_AUTO_NAME, device.autoName)
                    .put(KEY_LAST_USED, device.lastUsedAt),
            )
        }
        return JSONObject()
            .put(KEY_VERSION, STORAGE_VERSION)
            .put(KEY_CURRENT, snapshot.currentKey ?: JSONObject.NULL)
            .put(KEY_DEVICES, devices)
            .toString()
    }

    /** Trims and collapses whitespace; returns null for an empty or blank name. */
    fun normalizeName(raw: String?): String? {
        val text = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
        if (text.isEmpty()) return null
        val clipped = if (text.codePointCount(0, text.length) <= MAX_NAME_LENGTH) {
            text
        } else {
            text.substring(0, text.offsetByCodePoints(0, MAX_NAME_LENGTH))
        }
        return clipped.trim().takeIf { it.isNotEmpty() }
    }

    /**
     * Adds or moves [device] to the end of the list.
     *
     * - The same compound key is the same page at a new address and is replaced.
     * - The same token with another page type is the TV's sibling entry: it is kept, and its
     *   origin is moved along with the new address so a DHCP change does not strand it.
     * - A different token on the same origin is the same TV after its app data was reset, so the
     *   stale rows are replaced rather than left as unreachable duplicates.
     */
    fun upsert(devices: List<PairedDevice>, device: PairedDevice): List<PairedDevice> {
        val kept = devices.mapNotNull { existing ->
            when {
                existing.key == device.key -> null
                existing.token == device.token -> {
                    val moved = QuizUrl.withOrigin(existing.url, device.url)
                    if (moved == null || moved == existing.url) existing else existing.copy(url = moved)
                }
                QuizUrl.sameOrigin(existing.url, device.url) -> null
                else -> existing
            }
        }
        return kept + device
    }

    /**
     * Applies a user-typed name to every page entry of one TV. The two entries are the same
     * physical device, so renaming one renames both; [PairedDevice.autoName] turns off so a later
     * TV name refresh cannot undo the choice.
     */
    fun rename(devices: List<PairedDevice>, token: String, rawName: String?): List<PairedDevice> {
        val name = normalizeName(rawName) ?: return devices
        return devices.map {
            if (it.token == token) it.copy(name = name, autoName = false) else it
        }
    }

    /**
     * Applies the TV's name to the entries for one token for which [shouldReplace] is true.
     * The activity decides between "this name is still automatic" and "the user renamed it".
     */
    fun applyAutoName(
        devices: List<PairedDevice>,
        token: String,
        rawName: String?,
        shouldReplace: (PairedDevice) -> Boolean,
    ): List<PairedDevice> {
        val name = normalizeName(rawName) ?: return devices
        return devices.map { device ->
            if (device.token == token && shouldReplace(device)) {
                device.copy(name = name, autoName = true)
            } else {
                device
            }
        }
    }

    /** Current device first, then most recently used. */
    fun sorted(devices: List<PairedDevice>, currentKey: String?): List<PairedDevice> =
        devices.sortedWith(
            compareByDescending<PairedDevice> { it.key == currentKey }
                .thenByDescending { it.lastUsedAt }
                .thenBy { it.name },
        )

    /**
     * Shell 1.1 stored the bare token as the current key. Prefer its Parent Center entry; a
     * list holding only the other page types can still select the entry with that token.
     */
    private fun resolveCurrent(devices: List<PairedDevice>, storedCurrent: String?): String? {
        if (storedCurrent != null) {
            val exact = devices.firstOrNull { it.key == storedCurrent }
            if (exact != null) return exact.key
            val byToken = devices.filter { it.token == storedCurrent }
            if (byToken.isNotEmpty()) {
                return (byToken.firstOrNull { it.type == PageType.PARENT }
                    ?: byToken.maxByOrNull { it.lastUsedAt })?.key
            }
        }
        return devices.maxByOrNull { it.lastUsedAt }?.key
    }
}