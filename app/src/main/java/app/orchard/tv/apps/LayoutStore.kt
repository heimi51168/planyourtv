package app.orchard.tv.apps

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** A folder on Home, as on tvOS: a tile in the grid that opens to show the apps put in it. */
data class Folder(val id: String, val name: String, val apps: List<String>) {
    val key: String get() = FOLDER_KEY_PREFIX + id
}

const val FOLDER_KEY_PREFIX = "folder:"

/** PHONE-SEAM: how many apps the pad dock starts with before the user drags more in. */
private const val PadDefaultDockSlots = 4

/** What Home shows: its tiles in order (apps and folders), each folder's apps, and the hidden apps. */
class Arrangement(
    val home: List<AppEntry>,
    val folders: Map<String, List<AppEntry>>,
    val hidden: List<AppEntry>,
    /**
     * PHONE-SEAM: the visible fixed-dock keys in dock order (always the leading tiles of [home]
     * on a phone / pad). Empty on TV, where the first row of [home] remains the dock row.
     */
    val dockKeys: List<String> = emptyList(),
    /**
     * PHONE-SEAM: the unified phone / pad grid cell of every visible non-dock key (dedicated
     * included: folders). Cells are sparse (gaps allowed) and linear from the clock page on:
     * cell 0 is the clock page's first allowed slot, the slots of the clock page follow, and
     * every app page after it is a block of `pageSize` cells (the page size is the renderer's:
     * 20 on a phone, 24 on a pad). Empty on TV.
     */
    val cells: Map<String, Int> = emptyMap(),
)

/**
 * The user's arrangement, keyed by package name: tile order, folders and hidden apps. A folder
 * holds its place in the order by its key; an app in a folder is not in the order itself.
 */
class LayoutStore(
    context: Context,
    /**
     * The iPad rule that a folder left with a single app dissolves and that app takes the
     * folder's place on Home. The phone home follows it; the TV keeps a one-app folder until
     * it is ungrouped, exactly as before. Off by default, so the shared data layer keeps its
     * old behaviour for every caller that does not ask for the rule.
     */
    private val dissolveLoneFolder: Boolean = false,
    /**
     * PHONE-SEAM: the apps that lead a first-run arrangement, in this fixed order, and the slot
     * a listed app takes when installed later. Only those two paths read it; an existing saved
     * order is never rewritten, so the user's own moves always win. Empty on TV, where the
     * default comparator alone decides as before.
     */
    private val defaultOrder: List<String> = emptyList(),
    /**
     * PHONE-SEAM: phone shell drawer / fixed dock / unified sparse grid model. The phone and
     * pad stores pass true; TV stores never read or write the dock or cell preferences, so TV
     * layout stays byte-for-byte old.
     */
    private val dockEnabled: Boolean = false,
) {
    private val priority: Map<String, Int> =
        defaultOrder.distinct().withIndex().associate { (index, key) -> key to index }
    private val prefs = context.getSharedPreferences("layout", Context.MODE_PRIVATE)

    private var order: List<String> =
        prefs.getString("order", null)?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
    private var hidden: Set<String> = prefs.getStringSet("hidden", null)?.toSet() ?: emptySet()
    private var folders: Map<String, Folder> = readFolders(prefs.getString("folders", null))
    private var initialized = prefs.getBoolean("initialized", false)
    /** PHONE-SEAM: ordered dock keys (subset of [order]); managed only when [dockEnabled]. */
    private var dock: List<String> =
        prefs.getString("dock", null)?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
    private var dockInitialized = prefs.contains("dock")
    /**
     * PHONE-SEAM: sparse unified grid cells of the non-dock keys (when [dockEnabled]). One
     * linear sequence: the clock page's allowed slots first, then the app pages' page-sized
     * blocks (20 cells on a phone, 24 on a pad).
     * A key with no cell yet (fresh install) takes the first free cell, so a new app fills from
     * the clock page on and overflows to the later pages by itself.
     */
    private var cells: MutableMap<String, Int> = readCells(prefs.getString("cells", null))
    private var cellsInitialized = prefs.contains("cells")
    /**
     * PHONE-SEAM: cells of keys that currently have no visible tile (hidden / uninstalled /
     * empty folder). They keep their place for when they return, but do not reserve a visible
     * grid slot and never block a drop.
     */
    private var parkedCells: MutableMap<String, Int> = readCells(prefs.getString("parkedCells", null))
    /** Keys of [order] without a visible top-level tile right now. */
    private var inactiveKeys: Set<String> = emptySet()
    /** Current desktop grid geometry (clock-page slot count / app-page cell block), set by UI. */
    private var gridHomeCount: Int = 0
    private var gridPageSize: Int = 0
    /** Old install's fixed Home favorites list, only read once to seed the unified cells. */
    private val legacyHome: List<String> = if (dockEnabled) {
        prefs.getString("home", null)?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
    } else emptyList()

    /**
     * Home in the user's order. Newly installed apps join at the end; [folderTile] makes the tile
     * for a folder from the apps in it that are installed and not hidden. A folder with none of
     * those shows no tile, but keeps its apps for when they come back.
     */
    fun arrange(all: List<AppEntry>, folderTile: (Folder, List<AppEntry>) -> AppEntry): Arrangement {
        val byKey = all.associateBy { it.key }
        if (!initialized) {
            order = all.sortedWith(initialComparator()).map { it.key }
            hidden = Defaults.hidden(byKey.keys)
            initialized = true
        }
        val known = order.toHashSet().apply { folders.values.forEach { addAll(it.apps) } }
        val fresh = all.filter { it.key !in known }
        // Keep keys of apps that are only temporarily missing (e.g. updating) so they return in place.
        if (fresh.isNotEmpty()) {
            val next = order.toMutableList()
            fresh.filter { it.key in priority }
                .sortedBy { priority.getValue(it.key) }
                .forEach { insertDefaultApp(next, it.key) }
            next += fresh.filter { it.key !in priority }
                .sortedWith(Defaults.comparator)
                .map { it.key }
            order = next
        }
        val contents = folders.mapValues { (_, f) -> f.apps.mapNotNull(byKey::get).filter { it.key !in hidden } }
        // Only keys with a visible top-level tile occupy cells; hidden, missing or emptied
        // folder keys park their cell so every visible empty slot is a real drop target.
        val activeKeys: Set<String> = buildSet {
            for (key in order) {
                if (key in hidden) continue
                val folder = folderOf(key)
                if (folder != null) {
                    if (contents[folder.id].orEmpty().isNotEmpty()) add(key)
                } else if (key in byKey) {
                    add(key)
                }
            }
        }
        inactiveKeys = (order + folders.values.map { it.key }).toSet() - activeKeys
        fun buildHome(): List<AppEntry> = order.mapNotNull { key ->
            val folder = folderOf(key)
            if (folder != null) contents[folder.id]?.takeIf { it.isNotEmpty() }?.let { folderTile(folder, it) }
            else byKey[key]?.takeIf { key !in hidden }
        }
        if (dockEnabled) {
            if (!dockInitialized) {
                val visibleNow = buildHome().mapTo(HashSet()) { it.key }
                dock = if (defaultOrder.isNotEmpty()) {
                    defaultOrder.take(PadDefaultDockSlots).filter { it in visibleNow }
                } else {
                    // Callers without a hardcoded default order (unit fixtures): the first four
                    // visible tiles keep the old default dock behaviour.
                    buildHome().take(PadDefaultDockSlots).map { it.key }
                }
                dockInitialized = true
            }
            if (!cellsInitialized) {
                // Seed the unified grid from the saved order: the retired fixed Home favorites
                // lead, then everything else in its saved order; from the clock page on, with
                // whatever does not fit flowing onto the app pages.
                val dockSet = dock.toHashSet()
                val orderSet = activeKeys
                val lead = legacyHome.filter { it in orderSet && it !in dockSet }.distinct()
                val leadSet = lead.toHashSet()
                val rest = order.filter { it in activeKeys && it !in dockSet && it !in leadSet }
                cells = (lead + rest).distinct().withIndex().associate { it.value to it.index }.toMutableMap()
                cellsInitialized = true
            }
            syncParkedCells(activeKeys)
            compactEmptyPages()
            normalizeOrder()
        }
        val homeTiles = buildHome()
        save()
        val visibleKeys = homeTiles.mapTo(HashSet()) { it.key }
        val visibleDockKeys = if (dockEnabled) dock.filter { it in visibleKeys } else emptyList()
        val visibleCells = if (dockEnabled) {
            cells.filterKeys { it in visibleKeys }
        } else emptyMap()
        val inAnyOrder = order + folders.values.flatMap { it.apps }
        return Arrangement(
            home = homeTiles,
            folders = contents,
            hidden = inAnyOrder.mapNotNull(byKey::get).filter { it.key in hidden },
            dockKeys = visibleDockKeys,
            cells = visibleCells,
        )
    }

    /** First-run order: [defaultOrder] leads, everything else keeps Aerial's default sort. */
    private fun initialComparator(): Comparator<AppEntry> =
        if (priority.isEmpty()) {
            Defaults.comparator
        } else {
            compareBy<AppEntry> { priority[it.key] ?: Int.MAX_VALUE }.then(Defaults.comparator)
        }

    /**
     * PHONE-SEAM: puts a freshly installed [key] from [defaultOrder] into its fixed slot among
     * the listed apps already on Home, without disturbing the saved order of everything else.
     */
    private fun insertDefaultApp(list: MutableList<String>, key: String) {
        val rank = priority.getValue(key)
        val after = list.indexOfLast { existing ->
            priority[existing]?.let { it < rank } == true
        }
        if (after >= 0) {
            list.add(after + 1, key)
            return
        }
        val before = list.indexOfFirst { existing ->
            priority[existing]?.let { it > rank } == true
        }
        list.add(if (before >= 0) before else 0, key)
    }

    fun folders(): List<Folder> = order.mapNotNull(::folderOf)

    /**
     * The apps behind Home's first [tiles] tiles in the saved order, a folder's apps (those its
     * picture shows) for a folder: what a cold start loads before the rest. Apps not [installed]
     * hold no place, as on Home; a pinned input does. Empty before Home was first arranged.
     */
    fun leading(tiles: Int, installed: Set<String>): Set<String> = buildSet {
        var n = 0
        for (key in order) {
            if (n >= tiles) break
            if (key in hidden) continue
            val folder = folderOf(key)
            if (folder != null) {
                val inside = folder.apps.filter { it !in hidden && it in installed }
                if (inside.isEmpty()) continue
                addAll(inside.take(9))
            } else if (key in installed) add(key)
            else if (!key.startsWith(SOURCE_KEY_PREFIX)) continue
            n++
        }
    }

    /** The folder [key] is in, if any. */
    fun folderHolding(key: String): Folder? = folders.values.firstOrNull { key in it.apps }

    /**
     * Puts [key] into folder [id], at its end, or into a new folder called [newName] that takes
     * the app's place on Home. Returns the folder's id.
     */
    fun putInFolder(key: String, id: String?, newName: String): String {
        val destination = id?.let(folders::get)
        if (destination != null && key in destination.apps) return destination.id
        val list = order.toMutableList()
        // A new folder takes the app's place, or sits beside the folder the app comes from.
        val at = list.indexOf(key).takeIf { it >= 0 }
            ?: folderHolding(key)?.let { list.indexOf(it.key) + 1 }?.takeIf { it > 0 }
            ?: list.size
        takeOut(key, list)
        val folder = id?.let(folders::get)
        val into = if (folder != null) {
            folder.copy(apps = folder.apps + key)
        } else {
            Folder(nextFolderId(), newName, listOf(key)).also { added ->
                list.add(at.coerceAtMost(list.size), added.key)
                if (dockEnabled) {
                    if (key in dock) dock = dock.map { if (it == key) added.key else it }
                    if (key in cells) {
                        val c = cells.remove(key)!!
                        cells[added.key] = c
                    }
                }
            }
        }
        if (folder != null && dockEnabled) {
            dock = dock - key
            cells.remove(key)
        }
        folders = folders + (into.id to into)
        dropEmpty(list)
        order = list
        saveCompacting()
        return into.id
    }

    /**
     * Drops [dragged] onto [target], as the iPad does: into the folder [target] is, or into a
     * new folder called [newName] holding both, which takes the target's place on Home with the
     * target first. A folder tile is only ever reordered, never nested. Returns the folder's id,
     * or null when the drop means nothing.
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
        if (dockEnabled) {
            val next = dock.toMutableList()
            val ti = next.indexOf(target)
            if (ti >= 0) next[ti] = folder.key
            next.remove(dragged)
            dock = next.distinct()
        }
        dropEmpty(list)
        order = list
        saveCompacting()
        return folder.id
    }

    /**
     * PHONE-SEAM: takes [key] out of its folder and puts it on Home in [target]'s slot, shifting
     * the target and the ones after it (AOSP Launcher3's `Folder.onDropCompleted` hands the item
     * to the workspace view under the drop). With a null [target] it joins the end of Home. A
     * drop back on the source folder's own tile means nothing. Returns whether Home changed.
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
        saveCompacting()
        return true
    }

    /**
     * PHONE-SEAM: drops the folder-held [key] onto [target] as [mergeInto] does for a Home tile:
     * into the folder [target] is, or into a new folder called [newName] holding both, which takes
     * the target's place with the target first. The source folder follows the usual rules (the
     * phone's one-app dissolve included). Returns the folder's id, or null when the drop means
     * nothing.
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
        if (dockEnabled) {
            val next = dock.toMutableList()
            val ti = next.indexOf(target)
            if (ti >= 0) next[ti] = folder.key
            dock = next.distinct()
        }
        dropEmpty(list)
        order = list
        saveCompacting()
        return folder.id
    }

    /** Takes [key] out of its folder and puts it on Home just after the folder, which dissolves
     * once it has a single app left: that app then takes the folder's place, as on the iPad. */
    fun takeOutOfFolder(key: String) {
        val folder = folderHolding(key) ?: return
        val list = order.toMutableList()
        if (!dissolveLoneFolder) {
            // The TV's rule: the app sits just after its folder, which keeps its place.
            takeOut(key, list)
            val at = list.indexOf(folder.key)
            list.add(if (at >= 0) at + 1 else list.size, key)
            dropEmpty(list)
            order = list
            saveCompacting()
            return
        }
        list.remove(key)
        val at = list.indexOf(folder.key)
        val left = folder.apps - key
        val insertAt = when {
            // The last app out: the folder tile goes and the app takes its place.
            left.isEmpty() -> {
                if (at >= 0) list.removeAt(at)
                if (dockEnabled) {
                    dock = dock - folder.key
                    if (folder.key in cells) {
                        val c = cells.remove(folder.key)!!
                        cells[key] = c
                    }
                }
                if (at >= 0) at else list.size
            }
            // One app left: the folder dissolves, that app takes its slot and the app leaving follows it.
            left.size == 1 -> {
                val remaining = left.single()
                if (at >= 0) list[at] = remaining else list.add(remaining)
                if (dockEnabled) {
                    if (folder.key in dock) dock = dock.map { if (it == folder.key) remaining else it }
                    if (folder.key in cells) {
                        val c = cells.remove(folder.key)!!
                        cells[remaining] = c
                    }
                }
                if (at >= 0) at + 1 else list.size
            }
            // The folder stays; the app leaving sits just after it.
            else -> if (at >= 0) at + 1 else list.size
        }
        list.add(insertAt.coerceIn(0, list.size), key)
        folders = if (left.size <= 1) folders - folder.id else folders + (folder.id to folder.copy(apps = left))
        dropEmpty(list)
        order = list
        saveCompacting()
    }

    /** Moves [key] onto the slot of [target] inside the folder that holds them both. */
    fun moveInFolder(key: String, target: String) {
        if (key == target) return
        val folder = folderHolding(key)?.takeIf { target in it.apps } ?: return
        val list = folder.apps.toMutableList()
        val from = list.indexOf(key)
        val to = list.indexOf(target)
        list.removeAt(from)
        list.add(list.indexOf(target).let { if (from < to) it + 1 else it }, key)
        folders = folders + (folder.id to folder.copy(apps = list))
        save()
    }

    fun renameFolder(id: String, name: String) {
        val folder = folders[id] ?: return
        folders = folders + (id to folder.copy(name = name))
        save()
    }

    /** Ungroups folder [id]: its apps take its place on Home, in the folder's order. */
    fun ungroup(id: String) {
        val folder = folders[id] ?: return
        val list = order.toMutableList()
        val at = list.indexOf(folder.key)
        list.remove(folder.key)
        list.addAll(if (at >= 0) at else list.size, folder.apps.filter { it !in list })
        if (dockEnabled) {
            val di = dock.indexOf(folder.key)
            if (di >= 0) {
                val first = folder.apps.firstOrNull { it !in hidden } ?: folder.apps.firstOrNull()
                dock = dock.toMutableList().apply {
                    if (first != null) set(di, first) else removeAt(di)
                }
            }
        }
        folders = folders - id
        order = list
        saveCompacting()
    }

    private fun folderOf(key: String): Folder? =
        if (key.startsWith(FOLDER_KEY_PREFIX)) folders[key.removePrefix(FOLDER_KEY_PREFIX)] else null

    private fun nextFolderId(): String =
        ((folders.keys.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()

    /**
     * Removes [key] from Home's [list] and from whatever folder holds it. With
     * [dissolveLoneFolder], a folder left with a single app gives that app the folder's place,
     * as the iPad dissolves a folder down to one.
     */
    private fun takeOut(key: String, list: MutableList<String>) {
        list.remove(key)
        val holder = folderHolding(key) ?: return
        val left = holder.apps - key
        if (dissolveLoneFolder && left.size == 1) {
            val remaining = left.single()
            val at = list.indexOf(holder.key)
            if (at >= 0) list[at] = remaining else list.add(remaining)
            if (dockEnabled && holder.key in dock) dock = dock.map { if (it == holder.key) remaining else it }
            folders = folders - holder.id
        } else {
            folders = folders + (holder.id to holder.copy(apps = left))
        }
    }

    /** A folder whose last app left goes away, tile and all. */
    private fun dropEmpty(list: MutableList<String>) {
        val empty = folders.values.filter { it.apps.isEmpty() }
        empty.forEach { list.remove(it.key) }
        if (dockEnabled && empty.isNotEmpty()) {
            val gone = empty.mapTo(HashSet()) { it.key }
            dock = dock.filterNot { it in gone }
        }
        folders = folders - empty.map { it.id }.toSet()
    }

    fun hide(key: String) {
        if (dockEnabled) cells.remove(key)?.let { parkedCells[key] = it }
        hidden = hidden + key
        if (dockEnabled) dock = dock - key
        save()
    }
    fun unhide(key: String) { hidden = hidden - key; save() }

    /**
     * Moves [key] onto the slot of [target] among the visible tiles, shifting the ones in between,
     * the way tvOS reflows its grid while an app is being moved.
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
        saveCompacting()
    }

    private fun save() {
        normalizeOrder()
        prefs.edit {
            putString("order", order.joinToString(","))
            putStringSet("hidden", hidden)
            putString("folders", JSONArray().apply {
                folders.values.forEach { f ->
                    put(JSONObject().put("id", f.id).put("name", f.name).put("apps", JSONArray(f.apps)))
                }
            }.toString())
            if (dockEnabled) {
                putString("dock", dock.joinToString(","))
                putString("cells", JSONObject().apply {
                    cells.forEach { (key, cell) -> put(key, cell) }
                }.toString())
                putString("parkedCells", JSONObject().apply {
                    parkedCells.forEach { (key, cell) -> put(key, cell) }
                }.toString())
            }
            putBoolean("initialized", true)
        }
    }

    /**
     * Legacy ordered-list operations (menu / TV-style moves) keep their old list semantics: the
     * list order they produce is written back into the sparse cells, in sequence.
     */
    private fun saveCompacting() {
        syncCellsFromOrder()
        save()
    }

    private fun syncCellsFromOrder() {
        if (!dockEnabled) return
        val dockSet = dock.toHashSet()
        val gridKeys = order.filter { it !in dockSet && it !in inactiveKeys && it !in hidden }.distinct()
        cells = gridKeys.withIndex().associate { it.value to it.index }.toMutableMap()
        cellsInitialized = true
    }

    /**
     * Phone / pad desktop geometry: [homeCount] = the clock page's allowed slot count and
     * [pageSize] = one app page's cell block (20 on a phone, 24 on a pad). Returns true when it changed,
     * so the caller can re-arrange and compact empty pages against the new geometry.
     */
    fun setGridGeometry(homeCount: Int, pageSize: Int): Boolean {
        if (!dockEnabled || homeCount <= 0 || pageSize <= 0) return false
        if (gridHomeCount == homeCount && gridPageSize == pageSize) return false
        gridHomeCount = homeCount
        gridPageSize = pageSize
        return true
    }

    /**
     * Deletes empty app pages: any page after the clock page with zero visible cells is dropped
     * and the later pages shift left to fill it, so a sparse grid stays valid without holes
     * (gaps inside a page are preserved). Runs at every arrangement once geometry is known.
     */
    private fun compactEmptyPages() {
        val home = gridHomeCount
        val size = gridPageSize
        if (!dockEnabled || home <= 0 || size <= 0) return
        val oldPages = cells.values.asSequence()
            .filter { it >= home }
            .map { (it - home) / size }
            .distinct()
            .sorted()
            .toList()
        if (oldPages.isEmpty()) return
        val pageMap = HashMap<Int, Int>(oldPages.size)
        oldPages.forEachIndexed { index, page -> pageMap[page] = index }
        val next = HashMap<String, Int>(cells.size)
        var changed = false
        for ((key, cell) in cells) {
            if (cell < home) {
                next[key] = cell
                continue
            }
            val local = (cell - home) % size
            val newCell = home + pageMap.getValue((cell - home) / size) * size + local
            if (newCell != cell) changed = true
            next[key] = newCell
        }
        if (changed) cells = next.toMutableMap()
    }

    /** Parks cells of keys with no visible tile and restores parked cells for ones back. */
    private fun syncParkedCells(activeKeys: Set<String>) {
        val dockSet = dock.toHashSet()
        for (key in cells.keys.toList()) {
            if (key !in activeKeys) {
                parkedCells[key] = cells.remove(key)!!
            }
        }
        val used = cells.values.toHashSet()
        for (key in activeKeys) {
            if (key in dockSet || key in cells) {
                parkedCells.remove(key)
                continue
            }
            val parked = parkedCells.remove(key) ?: continue
            if (parked >= 0 && used.add(parked)) cells[key] = parked
        }
    }

    /**
     * PHONE-SEAM: keeps [order] normalized as `dock keys + the unified grid in cell order`.
     * Every non-dock key has a unique cell: an existing valid cell is kept (gaps included), a
     * key without one takes the first free cell from the clock page on. New apps therefore fill
     * the clock page first and spill onto the app pages after it.
     */
    private fun normalizeOrder() {
        if (!dockEnabled) return
        dock = dock.distinct().filter { it in order.toHashSet() }
        val dockSet = dock.toHashSet()
        val gridKeys = order.filter { it !in dockSet && it !in inactiveKeys && it !in hidden }.distinct()
        val next = LinkedHashMap<String, Int>()
        val used = HashSet<Int>()
        for (key in gridKeys) {
            val cell = cells[key]
            if (cell != null && cell >= 0 && used.add(cell)) next[key] = cell
        }
        for (key in gridKeys) {
            if (key in next) continue
            var cell = 0
            while (cell in used) cell++
            used.add(cell)
            next[key] = cell
        }
        cells = next
        cellsInitialized = true
        val grid = gridKeys.sortedBy { next.getValue(it) }
        val inactiveOrder = order.filter { it in inactiveKeys && it !in dockSet }.distinct()
        val base = if (grid.isEmpty()) dock else dock + grid
        order = base + inactiveOrder
    }

    // -----------------------------------------------------------------------------------------
    // PHONE-SEAM: independent fixed dock + unified sparse grid (only when [dockEnabled]).
    // -----------------------------------------------------------------------------------------

    /** Visible dock keys in dock order (what `arrange` last reported). */
    fun dockKeys(): List<String> = if (dockEnabled) dock.toList() else emptyList()

    /** Adds [key] to the end of the dock (no-op when missing or already docked); leaves the grid. */
    fun addToDock(key: String): Boolean {
        if (!dockEnabled || key in dock || key !in order) return false
        cells.remove(key)
        dock = dock + key
        save()
        return true
    }

    /**
     * PHONE-SEAM: inserts [key] into the dock before the app at [beforeIndex] (0..app-slot count),
     * shifting the dock apps after it right; a grid app leaves its cell free instead of swapping
     * with a dock app. [beforeIndex] is counted among dock apps (fixed action cards are not in
     * the store).
     */
    fun insertIntoDock(key: String, beforeIndex: Int): Boolean {
        if (!dockEnabled || key !in order || folderHolding(key) != null) return false
        val list = dock.toMutableList()
        val from = list.indexOf(key)
        if (from < 0) cells.remove(key)
        if (from >= 0) list.removeAt(from)
        list.add(beforeIndex.coerceIn(0, list.size), key)
        if (from >= 0 && list == dock) return true
        dock = list
        save()
        return true
    }

    /** PHONE-SEAM: the dock-reorder form of [insertIntoDock] for a tile already in the dock. */
    fun moveInDockTo(key: String, beforeIndex: Int): Boolean {
        if (!dockEnabled) return false
        val from = dock.indexOf(key)
        if (from < 0) return false
        val list = dock.toMutableList()
        list.removeAt(from)
        list.add(beforeIndex.coerceIn(0, list.size), key)
        if (list == dock) return false
        dock = list
        save()
        return true
    }

    /** PHONE-SEAM: takes the folder-held [key] out and inserts it into the dock at [beforeIndex]. */
    fun insertOutOfFolderIntoDock(key: String, beforeIndex: Int): Boolean {
        if (!dockEnabled || folderHolding(key) == null) return false
        removeFromFolderForDrop(key)
        if (key !in order) order = order + key
        cells.remove(key)
        val list = dock.toMutableList()
        val from = list.indexOf(key)
        if (from >= 0) list.removeAt(from)
        list.add(beforeIndex.coerceIn(0, list.size), key)
        dock = list
        save()
        return true
    }

    /** Reorders [key] next to [targetKey] inside the dock. */
    fun moveInDock(key: String, targetKey: String): Boolean {
        if (!dockEnabled || key == targetKey) return false
        val from = dock.indexOf(key)
        val to = dock.indexOf(targetKey)
        if (from < 0 || to < 0) return false
        val list = dock.toMutableList()
        list.removeAt(from)
        val at = list.indexOf(targetKey)
        list.add(if (from < to) at + 1 else at, key)
        dock = list
        save()
        return true
    }

    /** PHONE-SEAM: puts grid tile [gridKey] into the dock slot [dockKey] holds; the old dock tile takes its cell. */
    fun swapIntoDock(gridKey: String, dockKey: String): Boolean {
        if (!dockEnabled || gridKey == dockKey || gridKey in dock) return false
        val di = dock.indexOf(dockKey)
        if (di < 0 || gridKey !in order) return false
        val oldCell = cells.remove(gridKey) ?: return false
        cells[dockKey] = oldCell
        dock = dock.toMutableList().apply { set(di, gridKey) }
        save()
        return true
    }

    /** PHONE-SEAM: takes dock tile [key] out of the dock and puts it into the grid cell just after [targetKey]'s. */
    fun moveOutOfDockTo(key: String, targetKey: String): Boolean {
        if (!dockEnabled || key == targetKey) return false
        val di = dock.indexOf(key)
        if (di < 0 || targetKey in dock || targetKey !in order) return false
        val targetCell = cells[targetKey] ?: return false
        dock = dock.toMutableList().apply { removeAt(di) }
        val shifted = HashMap<String, Int>(cells.size + 1)
        for ((k, c) in cells) if (k != key && c > targetCell) shifted[k] = c + 1
        for ((k, c) in cells) if (k != key && c <= targetCell) shifted[k] = c
        shifted[key] = targetCell + 1
        cells = shifted
        save()
        return true
    }

    /** PHONE-SEAM: takes dock tile [key] out of the dock and appends it to the grid's end. */
    fun moveOutOfDockToEnd(key: String): Boolean {
        if (!dockEnabled) return false
        val di = dock.indexOf(key)
        if (di < 0) return false
        dock = dock.toMutableList().apply { removeAt(di) }
        cells.remove(key)
        val end = (cells.values.maxOrNull() ?: -1) + 1
        cells[key] = end
        save()
        return true
    }

    /** PHONE-SEAM: replaces dock tile [dockKey] with the folder-held [key]; the old dock tile returns to the grid. */
    fun swapOutOfFolderIntoDock(key: String, dockKey: String): Boolean {
        if (!dockEnabled) return false
        val holder = folderHolding(key) ?: return false
        if (holder.key == dockKey) return false
        val at = dock.indexOf(dockKey)
        if (at < 0) return false
        removeFromFolderForDrop(key)
        if (key !in order) order = order + key
        cells.remove(dockKey)
        cells.remove(key)
        dock = dock.toMutableList().apply { set(at, key) }
        save()
        return true
    }

    /** PHONE-SEAM: takes folder-held [key] out of its folder and adds it to the end of the dock. */
    fun moveOutOfFolderToDock(key: String): Boolean {
        if (!dockEnabled || folderHolding(key) == null) return false
        removeFromFolderForDrop(key)
        if (key !in order) order = order + key
        cells.remove(key)
        dock = (dock - key) + key
        save()
        return true
    }

    // -----------------------------------------------------------------------------------------
    // PHONE-SEAM: sparse cell drag operations (gap-preserving; shared by the parent Home and
    // every child surface, which all talk to the same store).
    // -----------------------------------------------------------------------------------------

    private fun occupantAtCell(cell: Int): String? =
        cells.entries.firstOrNull { it.value == cell }?.key

    /**
     * PHONE-SEAM: applies an explicit insertion plan to a copy of [base] (the grid cells without
     * the dragged [key]) and checks every moved occupant, destination and the target cell. The
     * plan is computed by the UI from the real page slots ([PhoneLayout.planGridInsert]); the
     * store only applies the exact cell moves, never re-derives the clock cutout or page shape.
     * Returns null when the plan does not fit, so the caller can refuse without mutating.
     */
    private fun applyMovesToCopy(
        base: Map<String, Int>,
        targetCell: Int,
        moves: Map<Int, Int>,
        allowMissingFrom: Boolean = false,
    ): MutableMap<String, Int>? {
        if (targetCell < 0) return null
        val cellToKey = HashMap<Int, String>(base.size)
        for ((key, cell) in base) {
            if (cell < 0 || cellToKey.put(cell, key) != null) return null
        }
        val moving = HashMap<String, Int>()
        val movingFromCells = HashSet<Int>(moves.size)
        val destinations = HashSet<Int>(moves.size)
        for ((from, to) in moves) {
            if (from < 0 || to < 0 || from == to) return null
            if (!destinations.add(to)) return null
            val occupant = cellToKey[from]
            if (occupant == null) {
                if (!allowMissingFrom) return null
                continue
            }
            moving[occupant] = to
            movingFromCells += from
        }
        for ((_, to) in moves) {
            if (to in cellToKey && to !in movingFromCells) return null
        }
        val next = HashMap(base)
        for (occupant in moving.keys) next.remove(occupant)
        for ((occupant, to) in moving) {
            if (next.containsValue(to)) return null
            next[occupant] = to
        }
        if (next.values.any { it == targetCell }) return null
        if (next.values.toSet().size != next.size) return null
        return next
    }

    /**
     * PHONE-SEAM: puts [key] at grid [cell] by inserting it: [moves] (from [planGridInsert])
     * shifts the existing occupants along the legal-slot chain to open a gap, and a dock key
     * leaves the dock without swapping its slot for the target's tile. No occupant is pushed to
     * another page and an unplanned occupied target is refused.
     */
    fun dropOnCell(key: String, cell: Int, moves: Map<Int, Int> = emptyMap()): Boolean {
        if (!dockEnabled || cell < 0 || key !in order || folderHolding(key) != null) return false
        if (key in dock) {
            val di = dock.indexOf(key)
            if (di < 0) return false
            val next = applyMovesToCopy(cells, cell, moves) ?: return false
            next[key] = cell
            dock = dock.toMutableList().apply { removeAt(di) }
            cells = next
            save()
            return true
        }
        val old = cells[key] ?: return false
        if (old == cell && moves.isEmpty()) return true
        val base = HashMap(cells)
        base.remove(key)
        val next = applyMovesToCopy(base, cell, moves) ?: return false
        next[key] = cell
        cells = next
        save()
        return true
    }

    /**
     * PHONE-SEAM: puts [key] in the dock: with [targetDockKey] it takes that dock slot and the
     * old dock tile takes the dragged tile's cell; with null it appends when the caller has room.
     */
    fun dropOnDock(key: String, targetDockKey: String?): Boolean {
        if (!dockEnabled || key !in order || folderHolding(key) != null) return false
        if (targetDockKey == null) {
            if (key in dock) return false
            cells.remove(key)
            dock = (dock - key) + key
            save()
            return true
        }
        if (key == targetDockKey) return false
        val di = dock.indexOf(targetDockKey)
        if (di < 0) return false
        if (key in dock) return moveInDock(key, targetDockKey)
        val oldCell = cells.remove(key) ?: return false
        cells[targetDockKey] = oldCell
        dock = dock.toMutableList().apply { set(di, key) }
        save()
        return true
    }

    /**
     * PHONE-SEAM: puts the folder-held [key] into grid [cell] by the same insertion plan as
     * [dropOnCell]. The plan is validated against the grid before the folder is touched, so a
     * full page or mismatched plan refuses atomically; a dissolving folder's remaining app
     * keeps its cell through the shift unless it itself moves along the plan.
     */
    fun dropOutOfFolderOnCell(key: String, cell: Int, moves: Map<Int, Int> = emptyMap()): Boolean {
        if (!dockEnabled || cell < 0 || folderHolding(key) == null) return false
        if (applyMovesToCopy(cells, cell, moves) == null) return false
        val oldOrder = order
        val oldFolders = folders
        val oldDock = dock
        val oldCells = cells
        removeFromFolderForDrop(key)
        if (key !in order) order = order + key
        val base = HashMap(cells)
        base.remove(key)
        val next = applyMovesToCopy(base, cell, moves, allowMissingFrom = true)
        if (next == null) {
            order = oldOrder
            folders = oldFolders
            dock = oldDock
            cells = oldCells
            return false
        }
        next[key] = cell
        cells = next
        save()
        return true
    }

    /** PHONE-SEAM: puts the folder-held [key] in the dock (slot [targetDockKey], or appended when null). */
    fun dropOutOfFolderToDock(key: String, targetDockKey: String?): Boolean {
        if (!dockEnabled) return false
        val holder = folderHolding(key) ?: return false
        if (targetDockKey == null) {
            removeFromFolderForDrop(key)
            if (key !in order) order = order + key
            cells.remove(key)
            dock = (dock - key) + key
            save()
            return true
        }
        if (key == targetDockKey || holder.key == targetDockKey) return false
        val di = dock.indexOf(targetDockKey)
        if (di < 0) return false
        removeFromFolderForDrop(key)
        if (key !in order) order = order + key
        cells.remove(targetDockKey)
        cells.remove(key)
        dock = dock.toMutableList().apply { set(di, key) }
        save()
        return true
    }

    /**
     * PHONE-SEAM: drops [key] onto [targetKey], into the folder [targetKey] is or into a new
     * folder named [newName] holding both at the target's cell (the target first). Gaps around
     * the two keys stay untouched. Returns the folder's id, or null when the drop means nothing.
     */
    fun mergeAt(key: String, targetKey: String, newName: String): String? {
        if (!dockEnabled || key == targetKey) return null
        if (key.startsWith(FOLDER_KEY_PREFIX)) return null
        val holder = folderHolding(key)
        if (targetKey.startsWith(FOLDER_KEY_PREFIX)) {
            val targetFolder = folderOf(targetKey) ?: return null
            if (holder?.id == targetFolder.id) return targetFolder.id
            return moveKeyIntoFolder(key, targetFolder.id)
        }
        if (targetKey !in order || folderHolding(targetKey) != null) return null
        if (holder?.key == targetKey) return null
        val targetCell = cells[targetKey]
        val targetDock = dock.indexOf(targetKey)
        if (holder != null) {
            removeFromFolderForDrop(key)
        } else {
            order = order - key
            cells.remove(key)
            dock = dock - key
        }
        val folder = Folder(nextFolderId(), newName, listOf(targetKey, key))
        folders = folders + (folder.id to folder)
        order = order.map { if (it == targetKey) folder.key else it }
        if (targetDock >= 0) dock = dock.toMutableList().apply { set(targetDock, folder.key) }
        if (targetCell != null) {
            cells.remove(targetKey)
            cells[folder.key] = targetCell
        }
        save()
        return folder.id
    }

    /**
     * PHONE-SEAM: drops the folder-held [key] onto [targetKey] as [mergeAt] does; the source
     * folder keeps its cell unless it dissolves down to one app.
     */
    fun mergeOutOfFolderAt(key: String, targetKey: String, newName: String): String? {
        if (!dockEnabled) return null
        val holder = folderHolding(key) ?: return null
        if (targetKey == key || targetKey == holder.key) return null
        if (targetKey.startsWith(FOLDER_KEY_PREFIX)) {
            val targetFolder = folderOf(targetKey) ?: return null
            if (targetFolder.id == holder.id) return null
            return moveKeyIntoFolder(key, targetFolder.id)
        }
        if (targetKey !in order || folderHolding(targetKey) != null) return null
        val targetCell = cells[targetKey]
        val targetDock = dock.indexOf(targetKey)
        removeFromFolderForDrop(key)
        val folder = Folder(nextFolderId(), newName, listOf(targetKey, key))
        folders = folders + (folder.id to folder)
        order = order.map { if (it == targetKey) folder.key else it }
        if (targetDock >= 0) dock = dock.toMutableList().apply { set(targetDock, folder.key) }
        if (targetCell != null) {
            cells.remove(targetKey)
            cells[folder.key] = targetCell
        }
        save()
        return folder.id
    }

    /** Removes [key] from its folder (applying the dissolve rule) and appends it to [folderId]. */
    private fun moveKeyIntoFolder(key: String, folderId: String): String? {
        val dest = folders[folderId] ?: return null
        if (key in dest.apps) return dest.id
        val holder = folderHolding(key)
        if (holder != null) {
            if (holder.id == folderId) return dest.id
            removeFromFolderForDrop(key)
        } else {
            if (key in order) order = order - key
            cells.remove(key)
            dock = dock - key
        }
        val current = folders.getValue(folderId)
        folders = folders + (folderId to current.copy(apps = current.apps + key))
        save()
        return folderId
    }

    /**
     * PHONE-SEAM: removes [key] from whichever folder holds it for a cell-based drop. A folder
     * left with one app dissolves (the phone rule): that app takes the folder's cell or dock
     * slot. A folder left empty goes away, tile and all.
     */
    private fun removeFromFolderForDrop(key: String): String? {
        val folder = folderHolding(key) ?: return null
        val left = folder.apps - key
        val folderKey = folder.key
        when {
            left.isEmpty() -> {
                folders = folders - folder.id
                dock = dock - folderKey
                order = order - folderKey
                cells.remove(folderKey)
            }
            dissolveLoneFolder && left.size == 1 -> {
                val remaining = left.single()
                folders = folders - folder.id
                val folderCell = cells.remove(folderKey)
                val di = dock.indexOf(folderKey)
                order = order.map { if (it == folderKey) remaining else it }
                if (folderCell != null) cells[remaining] = folderCell
                if (di >= 0) dock = dock.toMutableList().apply { set(di, remaining) }
            }
            else -> folders = folders + (folder.id to folder.copy(apps = left))
        }
        return folderKey
    }

    private fun readFolders(json: String?): Map<String, Folder> = runCatching {
        val array = JSONArray(json ?: return@runCatching emptyMap())
        (0 until array.length()).associate { i ->
            val o = array.getJSONObject(i)
            val apps = o.getJSONArray("apps").let { a -> (0 until a.length()).map(a::getString) }
            o.getString("id") to Folder(o.getString("id"), o.getString("name"), apps)
        }
    }.getOrDefault(emptyMap())

    private fun readCells(json: String?): MutableMap<String, Int> = runCatching {
        val obj = JSONObject(json ?: return@runCatching mutableMapOf<String, Int>())
        val out = HashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out[key] = obj.getInt(key)
        }
        out
    }.getOrDefault(HashMap())
}

/** First-run arrangement: streaming apps first, the TV's own utilities last. */
private object Defaults {
    private val preferred = listOf(
        "com.ktcp.video",                  // 云视听极光
        "com.gitvdemo.video",              // 银河奇异果
        "com.cibn.tv",                     // CIBN 酷喵
        "com.hunantv.license",             // 芒果 TV
        "com.xiaodianshi.tv.yst",          // 云视听小电视
        "com.netflix.ninja",
        "com.google.android.youtube.tv",
        "com.apple.atve.androidtv.appletv",
        "com.disney.disneyplus",
        "com.amazon.amazonvideo.livingroom",
        "com.hbo.hbonow",
        "com.spotify.tv.android",
        "com.mitv.mivideoplayer",
        "com.quark.yun.tv",
    )

    private val utilities = listOf(
        "com.xiaomi.mitv.settings",
        "com.android.tv.settings",
        "com.xiaomi.mitv.tvmanager",
        "com.mitv.tvhome",
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
    )

    val comparator = compareBy<AppEntry>(
        { preferred.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } },
        { if (it.key in utilities || it.key.startsWith("com.android.")) 1 else 0 },
        { utilities.indexOf(it.key) },
        { it.label.lowercase() },
    )

    fun hidden(installed: Set<String>): Set<String> = buildSet {
        // Xiaomi's own settings app covers everything AOSP settings does, and more.
        if ("com.xiaomi.mitv.settings" in installed) add("com.android.tv.settings")
    }
}
