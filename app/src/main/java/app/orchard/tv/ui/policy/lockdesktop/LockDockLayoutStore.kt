package app.orchard.tv.ui.policy.lockdesktop

import android.content.Context
import androidx.core.content.edit
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.apps.Folder
import org.json.JSONArray
import org.json.JSONObject

/** One slot in the child desktop's saved order: a policy app or a folder tile. */
internal sealed interface LockLayoutSlot {
    val key: String

    data class App(override val key: String) : LockLayoutSlot

    data class FolderSlot(val folder: Folder) : LockLayoutSlot {
        override val key: String get() = folder.key
    }
}

/** The child desktop's saved order, before the policy decides which apps are visible. */
internal data class LockLayoutArrangement(
    val home: List<LockLayoutSlot>,
    val folders: Map<String, Folder>,
)

/**
 * One tile the child desktop can draw. [folder] is null for an app; a folder tile carries the
 * folder's children that are visible to the current learner.
 */
internal data class VisibleLockSlot(
    val key: String,
    val folder: Folder?,
    val visibleChildren: List<String>,
)

/**
 * The child desktop's own arrangement, keyed by package name. It mirrors the phone rules of
 * [app.orchard.tv.apps.LayoutStore] (a folder left with one app dissolves), but keeps its data in
 * a separate [PREFS_NAME] partition so the parent's Home layout is never read or written here.
 *
 * Fixed lock-screen actions never enter this store. Seeding is the policy's current app order,
 * which is also the order the child desktop has always shown; new apps are appended and unknown
 * or temporarily hidden keys keep their place.
 */
internal class LockDockLayoutStore(
    context: Context,
    prefsName: String = PREFS_NAME,
) {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private var folders: Map<String, Folder> = readFolders(prefs.getString(KEY_FOLDERS, null))
    private var order: List<String> = readOrder(prefs.getString(KEY_ORDER, null), folders)
    private var initialized = prefs.getBoolean(KEY_INITIALIZED, false)

    /**
     * Seeds the child desktop in the policy's own order on first use, then only appends apps that
     * have never been seen. Keys that are no longer in [seedKeys] are kept so a temporarily hidden
     * app returns to its old place.
     */
    fun arrange(seedKeys: List<String>): LockLayoutArrangement {
        val seed = seedKeys
            .filter { it.isNotBlank() && !it.startsWith(FOLDER_KEY_PREFIX) }
            .distinct()
        var changed = false
        // An empty seed is the policy still loading, not a child desktop with nothing on it:
        // seeding it would fix that empty order and append everything later in arrival order.
        if (!initialized && seed.isNotEmpty()) {
            order = seed
            initialized = true
            changed = true
        }
        val known = order.toHashSet().apply { folders.values.forEach { addAll(it.apps) } }
        val fresh = seed.filter { it !in known }
        if (fresh.isNotEmpty()) {
            order = order + fresh
            changed = true
        }
        if (changed) save()
        return current()
    }

    /** The saved order, including folder tiles whose contents may currently be filtered out. */
    fun current(): LockLayoutArrangement {
        val held = heldKeys()
        val home = order.mapNotNull { key ->
            folderOf(key)?.let(LockLayoutSlot::FolderSlot)
                ?: key.takeIf { it !in held }?.let(LockLayoutSlot::App)
        }
        return LockLayoutArrangement(home, folders)
    }

    /**
     * The tiles to draw for [visibleKeys]. An app key is visible only at the top level and not
     * held by a folder; a folder is drawn when at least one of its children is visible. A folder
     * with no visible children keeps its data and returns once one becomes visible again.
     */
    fun visibleHome(visibleKeys: Set<String>): List<VisibleLockSlot> {
        val held = heldKeys()
        return order.mapNotNull { key ->
            val folder = folderOf(key)
            if (folder != null) {
                val children = folder.apps.filter { it in visibleKeys }
                if (children.isEmpty()) null
                else VisibleLockSlot(key, folder, children)
            } else if (key in visibleKeys && key !in held) {
                VisibleLockSlot(key, null, emptyList())
            } else {
                null
            }
        }
    }

    /** Folders in their tile order. */
    fun folders(): List<Folder> = order.mapNotNull(::folderOf)

    /** The folder [key] is inside, if any. */
    fun folderHolding(key: String): Folder? = folders.values.firstOrNull { key in it.apps }

    /**
     * Puts [key] into folder [id], at its end, or into a new folder named [newName] that takes the
     * app's place on the desktop. Returns the folder's id.
     */
    fun putInFolder(key: String, id: String?, newName: String): String {
        val destination = id?.let(folders::get)
        if (destination != null && key in destination.apps) return destination.id
        val list = order.toMutableList()
        val at = list.indexOf(key).takeIf { it >= 0 }
            ?: folderHolding(key)?.let { list.indexOf(it.key) + 1 }?.takeIf { it > 0 }
            ?: list.size
        takeOut(key, list)
        val folder = id?.let(folders::get)
        val into = if (folder != null) {
            folder.copy(apps = folder.apps + key)
        } else {
            Folder(nextFolderId(), newName, listOf(key)).also {
                list.add(at.coerceAtMost(list.size), it.key)
            }
        }
        folders = folders + (into.id to into)
        dropEmpty(list)
        order = list
        save()
        return into.id
    }

    /**
     * Drops [dragged] onto [target]: into the folder [target] is inside, or into a new folder
     * named [newName] that holds both and takes the target's place, target first. A folder tile
     * is never nested. Returns the folder's id, or null when the drop means nothing.
     */
    fun mergeInto(dragged: String, target: String, newName: String): String? {
        if (dragged == target || folderOf(dragged) != null || folderHolding(dragged) != null) return null
        folderOf(target)?.let { return putInFolder(dragged, it.id, newName) }
        if (target.startsWith(FOLDER_KEY_PREFIX) || target !in order || dragged !in order) return null
        val list = order.toMutableList()
        takeOut(dragged, list)
        val at = list.indexOf(target)
        if (at < 0) return null
        val folder = Folder(nextFolderId(), newName, listOf(target, dragged))
        folders = folders + (folder.id to folder)
        list[at] = folder.key
        dropEmpty(list)
        order = list
        save()
        return folder.id
    }

    /**
     * Takes [key] out of its folder and puts it in [target]'s slot, shifting the target and the
     * ones after it. With a null [target] it joins the end. A drop on the source folder's own
     * tile means nothing. Returns whether the desktop changed.
     */
    fun moveOutOfFolder(key: String, target: String?): Boolean {
        val folder = folderHolding(key) ?: return false
        if (target == folder.key) return false
        if (target != null && target !in order) return false
        val list = order.toMutableList()
        takeOut(key, list)
        val at = if (target == null) list.size else list.indexOf(target)
        if (at < 0) return false
        list.add(at.coerceIn(0, list.size), key)
        dropEmpty(list)
        order = list
        save()
        return true
    }

    /**
     * Drops a folder-held [key] onto [target]: into the folder [target] is inside, or into a new
     * folder named [newName] that holds both and takes the target's place, target first. The
     * source folder follows the phone rule (one app left dissolves it). Returns the folder's id,
     * or null when the drop means nothing.
     */
    fun mergeOutOfFolder(key: String, target: String, newName: String): String? {
        val holder = folderHolding(key) ?: return null
        if (target == holder.key || target == key || target !in order) return null
        folderOf(target)?.let { return putInFolder(key, it.id, newName) }
        val list = order.toMutableList()
        takeOut(key, list)
        val at = list.indexOf(target)
        if (at < 0) return null
        val folder = Folder(nextFolderId(), newName, listOf(target, key))
        folders = folders + (folder.id to folder)
        list[at] = folder.key
        dropEmpty(list)
        order = list
        save()
        return folder.id
    }

    /**
     * Takes [key] out of its folder and places it just after the folder. The phone rule applies:
     * a folder left with one app dissolves and that app takes the folder's slot.
     */
    fun takeOutOfFolder(key: String) {
        val folder = folderHolding(key) ?: return
        val list = order.toMutableList()
        list.remove(key)
        val at = list.indexOf(folder.key)
        val left = folder.apps - key
        val insertAt = when {
            left.isEmpty() -> {
                if (at >= 0) list.removeAt(at)
                if (at >= 0) at else list.size
            }
            left.size == 1 -> {
                if (at >= 0) list[at] = left.single() else list.add(left.single())
                if (at >= 0) at + 1 else list.size
            }
            else -> if (at >= 0) at + 1 else list.size
        }
        list.add(insertAt.coerceIn(0, list.size), key)
        folders = if (left.size <= 1) folders - folder.id else folders + (folder.id to folder.copy(apps = left))
        dropEmpty(list)
        order = list
        save()
    }

    fun renameFolder(id: String, name: String) {
        val folder = folders[id] ?: return
        folders = folders + (id to folder.copy(name = name))
        save()
    }

    /** Ungroups folder [id]: its apps take its place, in the folder's order. */
    fun ungroup(id: String) {
        val folder = folders[id] ?: return
        val list = order.toMutableList()
        val at = list.indexOf(folder.key)
        list.remove(folder.key)
        list.addAll(if (at >= 0) at else list.size, folder.apps.filter { it !in list })
        folders = folders - id
        order = list
        save()
    }

    /**
     * Moves [key] onto the slot of [target], shifting the ones in between, the way the desktop
     * reflows its grid while an app is being moved.
     */
    fun move(key: String, target: String) {
        if (key == target) return
        val list = order.toMutableList()
        val from = list.indexOf(key)
        val to = list.indexOf(target)
        if (from < 0 || to < 0) return
        list.removeAt(from)
        val insertAt = list.indexOf(target).let { if (from < to) it + 1 else it }
        list.add(insertAt, key)
        order = list
        save()
    }

    private fun heldKeys(): Set<String> = HashSet<String>().apply {
        folders.values.forEach { addAll(it.apps) }
    }

    private fun folderOf(key: String): Folder? =
        if (key.startsWith(FOLDER_KEY_PREFIX)) folders[key.removePrefix(FOLDER_KEY_PREFIX)] else null

    private fun nextFolderId(): String =
        ((folders.keys.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()

    /**
     * Removes [key] from [list] and from whatever folder holds it. A folder left with a single
     * app gives that app the folder's place, as the phone does.
     */
    private fun takeOut(key: String, list: MutableList<String>) {
        list.remove(key)
        val holder = folderHolding(key) ?: return
        val left = holder.apps - key
        if (left.size == 1) {
            val at = list.indexOf(holder.key)
            if (at >= 0) list[at] = left.single() else list.add(left.single())
            folders = folders - holder.id
        } else {
            folders = folders + (holder.id to holder.copy(apps = left))
        }
    }

    /** A folder whose last app left goes away, tile and all. */
    private fun dropEmpty(list: MutableList<String>) {
        val empty = folders.values.filter { it.apps.isEmpty() }
        empty.forEach { list.remove(it.key) }
        folders = folders - empty.map { it.id }.toSet()
    }

    private fun save() = prefs.edit {
        putString(KEY_ORDER, order.joinToString(","))
        putString(KEY_FOLDERS, JSONArray().apply {
            folders.values.forEach { folder ->
                put(
                    JSONObject()
                        .put("id", folder.id)
                        .put("name", folder.name)
                        .put("apps", JSONArray(folder.apps)),
                )
            }
        }.toString())
        putBoolean(KEY_INITIALIZED, true)
    }

    private fun readOrder(json: String?, folders: Map<String, Folder>): List<String> {
        val keys = json?.split(',')?.filter { it.isNotBlank() }?.distinct() ?: return emptyList()
        return keys.filter { key ->
            !key.startsWith(FOLDER_KEY_PREFIX) || folders.containsKey(key.removePrefix(FOLDER_KEY_PREFIX))
        }
    }

    private fun readFolders(json: String?): Map<String, Folder> = runCatching {
        val array = JSONArray(json ?: return@runCatching emptyMap())
        (0 until array.length()).associate { index ->
            val objectValue = array.getJSONObject(index)
            val apps = objectValue.getJSONArray("apps").let { array ->
                (0 until array.length()).map(array::getString).distinct()
            }
            val id = objectValue.getString("id")
            id to Folder(id, objectValue.getString("name"), apps)
        }
    }.getOrDefault(emptyMap())

    companion object {
        const val PREFS_NAME = "policy_child_desktop"

        private const val KEY_ORDER = "order"
        private const val KEY_FOLDERS = "folders"
        private const val KEY_INITIALIZED = "initialized"
    }
}