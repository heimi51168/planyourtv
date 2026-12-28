package app.orchard.tv.policy.media

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.orchard.tv.wallpaper.Wallpapers
import app.orchard.tv.wallpaper.dailyIsCurrent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * The child-mode mirror of the parent mode's Bing daily photos.
 *
 * Parent mode already downloads the last eight photos to `filesDir/daily` and keeps them
 * refreshed (midnight, network recovery, Home resume). This store copies those photos into the
 * child media library at the profile frame (1920x1080 on TV, 1080x1920 on phone) so child
 * playback stays a pure local-file read: no network call ever happens on the execution path.
 *
 * The mirror is device-shared, like uploads and official downloads; only the per-subject
 * selection in [PolicyVideoLibrary] is per child. Photos still listed by Bing are kept, and a
 * date referenced by any subject's rotation or intro is kept even after Bing drops it from its
 * eight-item list. A pinned photo is therefore never silently lost.
 *
 * `bing:latest` is virtual: it resolves to the newest mirrored date when it is read, so a
 * rotation that contains it follows the daily photo without rewriting the preference.
 *
 * Every file is published atomically (a staging directory is renamed into place), and a
 * read only trusts an entry whose size, JPEG markers and profile dimensions all match.
 */
object BingWallpaperStore {
    private const val TAG = "BingWallpaperStore"
    const val LATEST = "bing:latest"
    private const val INFO = "info.json"
    private const val IMAGE = "image.jpg"
    private const val INFO_SCHEMA = 1
    private const val PREFIX = "bing:"
    private const val PREFS = "quiz-intro"
    private const val DAILY_FOLDER = "daily"
    private const val STAGING_PREFIX = ".staging-"

    /**
     * A UHD daily photo is already trusted local data fetched over HTTPS by the parent mode.
     * The normalisation itself still checks JPEG markers, dimensions, pixel count, the profile
     * frame and the stored 4 MiB cap. The parent's 1920x1080 photos are far below this.
     */
    private const val MAX_SOURCE_BYTES = 32L * 1024 * 1024

    private val dateRegex = Regex("[0-9]{8}")
    private val idRegex = Regex("bing:([0-9]{8})")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()

    @Volatile private var explicitRefreshing = false
    @Volatile private var mirroring = false
    @Volatile private var lastError: String? = null
    @Volatile private var updatedAtMs = 0L
    @Volatile private var latestDate: String? = null

    /**
     * Bumped when the newest mirrored date changes (a new day's photo arrived, or the store
     * gained its first entry). Child surfaces observe it to re-resolve `bing:latest` and to
     * rebake the default wallpaper, so the daily change reaches a TV that stays on all night.
     */
    var revision by mutableIntStateOf(0)
        private set

    /** One mirrored daily photo: an ID (`bing:<date>`), its metadata and its normalised JPEG. */
    data class Item(
        val id: String,
        val date: String,
        val title: String,
        val caption: String,
        val start: String,
        val file: File,
        val width: Int,
        val height: Int,
        val bytes: Long,
        val downloadedAtMs: Long,
        val sourceModifiedMs: Long,
    )

    fun isBingId(id: String): Boolean = id == LATEST || idRegex.matches(id)

    fun idFor(date: String): String = PREFIX + date

    fun dateOf(id: String): String? = idRegex.matchEntire(id)?.groupValues?.get(1)

    fun root(context: Context): File =
        File(context.filesDir, "policy-videos/bing").apply { mkdirs() }

    /** Every complete mirror, newest first. A half-published entry is never returned. */
    fun items(context: Context): List<Item> = root(context).listFiles().orEmpty()
        .filter { it.isDirectory && dateRegex.matches(it.name) }
        .mapNotNull { readItem(it) }
        .sortedByDescending { it.date }

    fun latest(context: Context): Item? = items(context).firstOrNull()

    /** `bing:latest` resolves to the newest mirrored photo at read time. */
    fun find(context: Context, id: String): Item? {
        if (id == LATEST) return latest(context)
        val date = dateOf(id) ?: return null
        return readItem(File(root(context), date))
    }

    fun latestFile(context: Context): File? = latest(context)?.file

    /**
     * Mirrors anything new or changed in the parent's daily cache. Local work only: no network,
     * no parent refresh. Called from the child wallpaper/default composition and page snapshots.
     */
    fun maybeSync(context: Context) {
        val app = context.applicationContext
        if (syncLock.isLocked) return
        val photos = readablePhotos() ?: return
        if (!needsWork(app, photos)) return
        // Set before the coroutine starts so a snapshot taken right after this call still
        // reports refreshing and the page keeps polling until the mirror is published.
        mirroring = true
        scope.launch {
            try {
                syncLock.withLock {
                    val current = readablePhotos() ?: return@withLock
                    if (!needsWork(app, current)) return@withLock
                    mirrorLocked(app, current, staleCheck = false)
                }
            } finally {
                mirroring = false
            }
        }
    }

    /**
     * Explicit refresh from the personalisation page: asks the parent mode's own Bing source
     * to refresh (the one place allowed to go to the network), then mirrors the result.
     */
    fun refresh(context: Context) {
        val app = context.applicationContext
        // Set before the coroutine starts: the action's own snapshot must report refreshing,
        // otherwise the page would stop polling before the mirror is published.
        explicitRefreshing = true
        scope.launch {
            try {
                syncLock.withLock {
                    if (Wallpapers.isReady()) {
                        // refreshDaily is a suspend function; run it on the main thread because
                        // it updates the parent's Compose state when it finishes.
                        withContext(Dispatchers.Main) {
                            runCatching { Wallpapers.refreshDaily() }.onFailure {
                                Log.w(TAG, "the parent's Bing refresh failed", it)
                            }
                        }
                    }
                    val photos = readablePhotos()
                    if (photos == null) {
                        lastError = "BING_SOURCE_UNAVAILABLE"
                        return@withLock
                    }
                    if (photos.isEmpty()) {
                        lastError = "BING_SOURCE_UNAVAILABLE"
                        return@withLock
                    }
                    mirrorLocked(app, photos, staleCheck = true)
                }
            } finally {
                explicitRefreshing = false
            }
        }
    }

    /** Snapshot for the page: state, refresh progress and the last explicit failure. */
    fun snapshot(context: Context): JSONObject {
        val items = items(context)
        val state = when {
            items.isNotEmpty() -> "READY"
            lastError != null -> "ERROR"
            else -> "EMPTY"
        }
        return JSONObject()
            .put("state", state)
            .put("refreshing", explicitRefreshing || mirroring)
            .put("error", lastError ?: JSONObject.NULL)
            .put("updatedAt", updatedAtMs / 1000L)
            // The date actually on disk, not the revision bookkeeping: a fresh process may
            // already have today's file without having run a mirror yet.
            .put("latest", items.firstOrNull()?.date ?: JSONObject.NULL)
    }

    private fun readablePhotos(): List<Wallpapers.DailyPhoto>? =
        when (val result = Wallpapers.dailyPhotos()) {
            is Wallpapers.DailyPhotoResult.Ok -> result.photos
            is Wallpapers.DailyPhotoResult.NoIndex -> emptyList()
            is Wallpapers.DailyPhotoResult.Error -> {
                Log.w(TAG, "the parent's daily photo index is unreadable", result.cause)
                lastError = "BING_SOURCE_UNAVAILABLE"
                null
            }
        }

    private fun needsWork(context: Context, photos: List<Wallpapers.DailyPhoto>): Boolean =
        photos.any { photo ->
            val existing = readItem(File(root(context), photo.date))
            existing == null ||
                existing.sourceModifiedMs != photo.file.lastModified() ||
                existing.title != photo.title ||
                existing.caption != photo.caption ||
                existing.start != photo.start
        }

    /**
     * Copies / re-normalises every changed photo, prunes what Bing and every subject no longer
     * reference, and bumps [revision] when the newest date changes. Internal for unit tests.
     */
    internal suspend fun mirrorLocked(
        context: Context,
        photos: List<Wallpapers.DailyPhoto>,
        staleCheck: Boolean,
    ) {
        val root = root(context)
        cleanStaging(root)
        val sorted = photos.sortedByDescending { it.date }
        mirroring = true
        var failure: String? = null
        try {
            sorted.forEach { photo ->
                val target = File(root, photo.date)
                val existing = readItem(target)
                val sourceModified = photo.file.lastModified()
                if (existing != null &&
                    existing.sourceModifiedMs == sourceModified &&
                    existing.title == photo.title &&
                    existing.caption == photo.caption &&
                    existing.start == photo.start
                ) {
                    return@forEach
                }
                val published = if (existing != null && existing.sourceModifiedMs == sourceModified) {
                    writeInfo(target, existing, photo)
                } else {
                    publish(context, photo)
                }
                if (!published) {
                    failure = "BING_PREPARE_FAILED"
                    Log.w(TAG, "the Bing photo ${photo.date} could not be mirrored")
                }
            }
            prune(root, sorted.map { it.date }.toSet() + referencedDates(context))
        } catch (error: Exception) {
            failure = "BING_PREPARE_FAILED"
            Log.w(TAG, "the Bing mirror failed", error)
        } finally {
            mirroring = false
            updatedAtMs = System.currentTimeMillis()
        }
        val newest = items(context).firstOrNull()?.date
        if (newest != latestDate) {
            latestDate = newest
            scope.launch(Dispatchers.Main) { revision++ }
        }
        val stale = staleCheck && !dailyIsCurrent(sorted.map { it.start }, System.currentTimeMillis())
        lastError = failure ?: when {
            stale -> "BING_SOURCE_STALE"
            else -> null
        }
    }

    private fun publish(context: Context, photo: Wallpapers.DailyPhoto): Boolean {
        val root = root(context)
        val staging = File(root, "$STAGING_PREFIX${photo.date}-${System.nanoTime()}")
        if (!staging.mkdirs()) return false
        try {
            val image = File(staging, IMAGE)
            when (val result = PolicyImageValidation.normalize(photo.file, image, MAX_SOURCE_BYTES)) {
                is PolicyImageValidation.Result.Rejected -> {
                    Log.w(TAG, "the Bing photo ${photo.date} was rejected: ${result.code}")
                    return false
                }
                is PolicyImageValidation.Result.Ok -> {
                    val info = JSONObject()
                        .put("v", INFO_SCHEMA)
                        .put("id", idFor(photo.date))
                        .put("date", photo.date)
                        .put("title", photo.title)
                        .put("caption", photo.caption)
                        .put("start", photo.start)
                        .put("width", result.width)
                        .put("height", result.height)
                        .put("bytes", result.bytes)
                        .put("downloadedAt", System.currentTimeMillis())
                        .put("sourceModified", photo.file.lastModified())
                    File(staging, INFO).writeText(info.toString())
                }
            }
            return publishDir(staging, File(root, photo.date))
        } catch (error: Exception) {
            Log.w(TAG, "could not prepare the Bing photo ${photo.date}", error)
            return false
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Rewrites only `info.json` for a date whose source bytes did not change. */
    private fun writeInfo(dir: File, existing: Item, photo: Wallpapers.DailyPhoto): Boolean {
        val info = JSONObject()
            .put("v", INFO_SCHEMA)
            .put("id", existing.id)
            .put("date", existing.date)
            .put("title", photo.title)
            .put("caption", photo.caption)
            .put("start", photo.start)
            .put("width", existing.width)
            .put("height", existing.height)
            .put("bytes", existing.bytes)
            .put("downloadedAt", existing.downloadedAtMs)
            .put("sourceModified", existing.sourceModifiedMs)
        val temporary = File(dir, "$INFO.tmp")
        return runCatching {
            temporary.writeText(info.toString())
            temporary.renameTo(File(dir, INFO))
        }.getOrDefault(false).also {
            if (!it) temporary.delete()
        }
    }

    /** Renames a complete staging directory into place; the previous copy is restored on failure. */
    private fun publishDir(staging: File, target: File): Boolean {
        val old = File(target.path + ".old")
        old.deleteRecursively()
        val hadOld = target.exists()
        if (hadOld && !target.renameTo(old)) return false
        if (!staging.renameTo(target)) {
            if (hadOld) old.renameTo(target)
            return false
        }
        old.deleteRecursively()
        return true
    }

    private fun readItem(dir: File): Item? {
        if (!dir.isDirectory || !dateRegex.matches(dir.name)) return null
        val infoFile = File(dir, INFO)
        if (!infoFile.isFile) return null
        val info = runCatching { JSONObject(infoFile.readText()) }.getOrNull() ?: return null
        if (info.optInt("v", 0) != INFO_SCHEMA) return null
        val date = dir.name
        if (info.optString("id") != idFor(date)) return null
        val file = File(dir, IMAGE)
        if (!file.isFile) return null
        val bytes = info.optLong("bytes", -1L)
        if (bytes <= 0L || file.length() != bytes) return null
        if (bytes > PolicyImageValidation.MAX_STORED_BYTES) return null
        if (!PolicyImageValidation.isJpeg(file)) return null
        val width = info.optInt("width", 0)
        val height = info.optInt("height", 0)
        if (width != PolicyMediaProfile.imageWidth || height != PolicyMediaProfile.imageHeight) {
            return null
        }
        return Item(
            id = idFor(date),
            date = date,
            title = info.optString("title"),
            caption = info.optString("caption"),
            start = info.optString("start"),
            file = file,
            width = width,
            height = height,
            bytes = bytes,
            downloadedAtMs = info.optLong("downloadedAt", 0L),
            sourceModifiedMs = info.optLong("sourceModified", 0L),
        )
    }

    /**
     * Drops mirrored dates that Bing no longer lists and no subject references. A broken or
     * absent parent index never reaches this method, so a read failure cannot empty the store.
     */
    private fun prune(root: File, keep: Set<String>) {
        root.listFiles().orEmpty().forEach { file ->
            if (!file.isDirectory) return@forEach
            if (!dateRegex.matches(file.name)) return@forEach
            if (file.name in keep) return@forEach
            if (!file.deleteRecursively()) {
                Log.w(TAG, "could not prune the Bing photo ${file.name}")
            }
        }
    }

    /** Any `bing:<date>` value in the media preferences: roles, legacy ids and playlist JSON. */
    private fun referencedDates(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dates = HashSet<String>()
        prefs.all.values.forEach { value ->
            if (value is String) {
                idRegex.findAll(value).forEach { dates += it.groupValues[1] }
            }
        }
        return dates
    }

    private fun cleanStaging(root: File) {
        root.listFiles().orEmpty().forEach { file ->
            if (file.name.startsWith(STAGING_PREFIX)) file.deleteRecursively()
        }
    }
}