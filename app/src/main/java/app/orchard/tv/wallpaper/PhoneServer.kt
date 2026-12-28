package app.orchard.tv.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.content.getSystemService
import app.orchard.tv.apps.AppCatalog
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.AppNames
import app.orchard.tv.apps.CustomIcons
import app.orchard.tv.apps.IconLibrary
import app.orchard.tv.apps.SourceDevice
import app.orchard.tv.apps.SourceLooks
import app.orchard.tv.apps.TileArtFactory
import app.orchard.tv.BuildConfig
import app.orchard.tv.ProductTraits
import com.planyourtv.web.KidsWallAdmin
import com.planyourtv.web.TvDisplayName
import com.planyourtv.web.ParentWebAdmin
import com.planyourtv.web.QuizWebAdmin
import app.orchard.tv.policy.ParentWallpaperSoundSettings
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.KidsLock
import app.orchard.tv.settings.Restricted
import app.orchard.tv.settings.RestrictedKind
import app.orchard.tv.settings.RestrictedRules
import app.orchard.tv.guard.HomeGuardService
import app.orchard.tv.guard.KidsWatch
import android.os.SystemClock
import app.orchard.tv.system.Diagnostics
import app.orchard.tv.system.currentNetwork
import app.orchard.tv.settings.FocusStyle
import app.orchard.tv.weather.Weather
import androidx.core.graphics.createBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import kotlin.math.roundToInt

/**
 * The page a phone opens after scanning the TV's QR code: choose a wallpaper and the screensaver,
 * send photos, give an app's tile a picture of one's own, and name the weather's city. Choosing
 * pictures or typing a place with a remote is slow; with a phone it is not.
 *
 * It listens on the local network while Aerial runs (see [listen]), and every address carries a
 * random token shown only on the TV (the QR code and the address under it), so another device on
 * the network cannot use it by guessing. The token stays the same from one start to the next.
 *
 * The port is 8790 unless another app, commonly Aerial, already owns it; [listen] then tries a
 * fallback, and the QR code carries the port that was actually bound.
 */
class PhoneServer private constructor(
    private val context: Context,
    private val token: String,
    port: Int,
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val prefix = "/$token"
        val uri = session.uri
        if (!uri.startsWith(prefix)) return text(Response.Status.NOT_FOUND, "Not found")
        val path = uri.removePrefix(prefix).ifEmpty { "/" }
        // The parent center's status shows this as "last phone access". Loopback requests are
        // the TV's own health probe, and other pages are not the parent page.
        if (isTrackedParentPath(path) && !isLoopbackHost(session.remoteIpAddress)) {
            lastParentAccessAt = System.currentTimeMillis()
        }
        // The children wallpaper service is deliberately independent of the parent center: it
        // has its own per-scan session and no parent PIN, so it must be dispatched before the
        // parent pages and before the kids-mode PIN gate below.
        KidsWallAdmin.handle(context, session, path)?.let { return it }
        // The quiz page has its own one-time pairing secret and parent PIN; it is
        // not the general wallpaper page and cannot change any other setting.
        ParentWebAdmin.handle(context, session, path)?.let { return it }
        QuizWebAdmin.handle(context, session, path)?.let { return it }
        return runCatching {
            if (session.method == Method.POST && badOrigin(session)) {
                return text(Response.Status.FORBIDDEN, "Forbidden")
            }
            // In Kids and Elders mode the page changes nothing without the parental PIN: anyone on
            // the network with the address (a child with a phone) could otherwise undo the mode.
            // The page sends it with each change once it is entered (header X-Aerial-Pin).
            // Turning the TV off undoes nothing, and is what a parent away from it may want most.
            if (session.method == Method.POST && path != "/api/kids/unlock" && path != "/api/power/off" && (Restricted.active || path.startsWith("/api/kids/")) &&
                path != "/api/kids/start" && !pinOk(session.headers["x-aerial-pin"])
            ) return json(state().put("saved", false).put("kidsLocked", true))
            when {
                path == "/" -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page())
                path == "/setup" -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", setupPage())
                session.method == Method.POST && path == "/api/kids/unlock" -> {
                    val ok = pinOk(form(session)["pin"])
                    json(state().put("saved", ok).put("pinRight", ok))
                }
                session.method == Method.POST && path == "/api/kids/allow" -> {
                    val minutes = form(session)["minutes"]?.toIntOrNull()
                    onMain { Restricted.allow(minutes?.takeIf { it > 0 }); KidsWatch.poke() }
                    json(state().put("saved", true))
                }
                session.method == Method.POST && path == "/api/kids/config" -> kidsConfig(form(session))
                session.method == Method.POST && path == "/api/kids/leave" -> {
                    onMain { Restricted.suspend(); KidsWatch.poke() }
                    json(state().put("saved", true))
                }
                session.method == Method.POST && path == "/api/kids/start" -> {
                    val can = Restricted.enabled && Restricted.allowed.isNotEmpty()
                    if (can) onMain { Restricted.start(); KidsWatch.poke() }
                    json(state().put("saved", can))
                }
                path == "/api/state" -> json(state())
                // What the parent shell may know about this TV after the QR is gone. Read-only
                // and free of any setting; a TV built before this route answers 404 and the
                // shell keeps its own default name.
                session.method == Method.GET && path == "/api/tv-info" -> json(tvInfo())
                path == "/api/diagnostics" -> text(Response.Status.OK, Diagnostics.report(context))
                path.startsWith("/thumb/") -> thumb(session, path.removePrefix("/thumb/"))
                session.method == Method.POST && path == "/api/wallpaper" -> {
                    val id = form(session)["id"].orEmpty()
                    onMain { Wallpapers.select(id) }
                    json(state())
                }
                // Turn the TV off from the phone (issue #1615): standby through the guard, as the
                // power key; where the guard cannot, the page does not offer it ("canSleep").
                session.method == Method.POST && path == "/api/power/off" -> {
                    json(state().put("saved", HomeGuardService.sleep("phone page")))
                }
                session.method == Method.POST && path == "/api/screensaver" -> {
                    val mode = ScreensaverMode.of(form(session)["mode"])
                    onMain { Wallpapers.chooseScreensaver(mode) }
                    json(state())
                }
                session.method == Method.POST && path == "/api/setting" -> {
                    // The few on/off settings the phone page shows, as Personalize does.
                    val f = form(session)
                    val on = f["on"] == "1"
                    val known = when (f["key"]) {
                        "wallpaperAlwaysMoves" -> { onMain { AerialSettings.chooseWallpaperAlwaysMoves(on) }; true }
                        // The product's own switch, under the one above; it follows the same
                        // page and stays off the child desktop and the screensaver.
                        "parentWallpaperSound" -> ParentWallpaperSoundSettings.setEnabled(on)
                        "showWeather" -> { onMain { AerialSettings.chooseShowWeather(on) }; true }
                        "screensaverClock" -> { onMain { AerialSettings.chooseScreensaverClock(on) }; true }
                        "screensaverCaption" -> { onMain { AerialSettings.chooseScreensaverCaption(on) }; true }
                        else -> false
                    }
                    json(state().put("saved", known))
                }
                session.method == Method.POST && path == "/api/focus" -> {
                    val style = FocusStyle.of(form(session)["style"])
                    onMain { AerialSettings.chooseFocusStyle(style) }
                    json(state())
                }
                session.method == Method.POST && path == "/api/delete" -> {
                    val id = form(session)["id"].orEmpty()
                    onMain { Wallpapers.deletePhoto(id) }
                    json(state())
                }
                session.method == Method.POST && path == "/api/upload" -> upload(session)
                session.method == Method.POST && path == "/api/videos/send" -> video(session)
                session.method == Method.POST && path == "/api/videos/delete" -> {
                    val removed = ScreensaverVideos.delete(context, form(session)["id"].orEmpty())
                    if (removed) onMain { Wallpapers.videosChanged() }
                    json(state().put("removed", removed))
                }
                path.startsWith("/tile/") -> tile(path.removePrefix("/tile/"), own = session.parameters["art"]?.firstOrNull() == "own")
                path.startsWith("/library/") -> libraryPicture(path.removePrefix("/library/"), session.parameters["c"]?.firstOrNull())
                session.method == Method.POST && path == "/api/icon" -> icon(session)
                session.method == Method.POST && path == "/api/source/name" -> {
                    val f = form(session)
                    val source = AppCatalog.pinnedSources.firstOrNull { it.key == f["app"] }?.source
                    // On the main thread before answering, so the state sent back has the new name.
                    if (source != null) onMain { SourceLooks.rename(source.id, f["name"]) }
                    json(state())
                }
                session.method == Method.POST && path == "/api/app/name" -> {
                    val f = form(session)
                    val key = f["app"].orEmpty()
                    val source = AppCatalog.pinnedSources.firstOrNull { it.key == key }?.source
                    // On the main thread before answering, so the state sent back has the new name.
                    val saved = when {
                        source != null -> { onMain { SourceLooks.rename(source.id, f["name"]) }; true }
                        AppCatalog.loaded.any { it.key == key } -> { onMain { AppNames.rename(key, f["name"]) }; true }
                        else -> false
                    }
                    json(state().put("saved", saved))
                }
                session.method == Method.POST && path == "/api/layout" -> layout(form(session))
                session.method == Method.POST && path == "/api/source/device" -> {
                    val f = form(session)
                    val source = AppCatalog.pinnedSources.firstOrNull { it.key == f["app"] }?.source
                    // As from the tile's menu: a device names the tile after it, "" goes back to the plain input.
                    if (source != null) onMain { SourceLooks.chooseDevice(source.id, SourceDevice.of(f["device"])) }
                    json(state().put("saved", source != null))
                }
                session.method == Method.POST && path == "/api/source/pin" -> {
                    val f = form(session)
                    val id = f["id"].orEmpty()
                    val pinned = f["pinned"] == "1"
                    // Read the known source and apply the move in one main-thread step: a member
                    // switch must not leave the validation on the outgoing layout.
                    val saved = runBlocking(Dispatchers.Main) {
                        val pin = AppCatalog.pinSource ?: return@runBlocking false
                        if (AppCatalog.sources.none { it.id == id }) return@runBlocking false
                        pin(id, pinned)
                        true
                    }
                    json(state().put("saved", saved))
                }
                session.method == Method.POST && path == "/api/folder/name" -> {
                    val f = form(session)
                    val id = f["id"].orEmpty()
                    val name = f["name"].orEmpty().trim().take(FOLDER_NAME_MAX)
                    // Folder ids repeat in each member's store; validate and rename atomically
                    // against the layout that is active now, not the one the page was drawn on.
                    val saved = runBlocking(Dispatchers.Main) {
                        val rename = AppCatalog.renameFolder ?: return@runBlocking false
                        val known = AppCatalog.folders.any { it.folder?.id == id }
                        if (!known || name.isEmpty()) return@runBlocking false
                        rename(id, name)
                        true
                    }
                    json(state().put("saved", saved))
                }
                path == "/api/library/all" -> json(libraryCatalog())
                session.method == Method.POST && path == "/api/icon/pick" -> {
                    // One of the library's pictures or the app's own art for one app; either
                    // replaces a picture sent from the phone.
                    val f = form(session)
                    val pkg = f["app"].orEmpty()
                    val pick = when (f["pick"]) {
                        "library" -> IconLibrary.Pick.Library
                        "own" -> IconLibrary.Pick.Own
                        else -> null
                    }
                    val choice = f["choice"]?.takeIf { it.isNotEmpty() }
                    // Another app's picture, picked from the whole library (issue #1486).
                    val from = f["from"]?.takeIf { it.isNotEmpty() && it != pkg }
                    val ok = installed(pkg) && pick != null && when {
                        pick != IconLibrary.Pick.Library -> true
                        from != null -> choice != null && IconLibrary.catalog()[from].orEmpty().any { it.id == choice }
                        else -> IconLibrary.choices(pkg).any { choice == null || it.id == choice }
                    }
                    // A borrowed picture is fetched before the pick is kept, so a failed download
                    // leaves the tile as it was rather than on a picture that is not there.
                    if (ok && from != null) {
                        val picture = IconLibrary.catalog()[from].orEmpty().first { it.id == choice }
                        if (!IconLibrary.fetch(picture)) return@runCatching json(state().put("saved", false))
                    }
                    if (ok) {
                        CustomIcons.clear(pkg)
                        // Kept even for the library, which most apps use anyway: a firmware app
                        // drawn as Aerial's own tile takes it only when picked.
                        IconLibrary.choose(pkg, pick, choice, from)
                        runBlocking(Dispatchers.Main) { CustomIcons.changed(); IconLibrary.changed() }
                    }
                    json(state().put("saved", ok))
                }
                session.method == Method.POST && path == "/api/icon/reset" -> {
                    val pkg = form(session)["app"].orEmpty()
                    if (installed(pkg)) { CustomIcons.clear(pkg); onMain { CustomIcons.changed() } }
                    json(state())
                }
                session.method == Method.POST && path == "/api/weather/city" -> {
                    val name = form(session)["name"].orEmpty()
                    val found = name.isNotBlank() && runBlocking(Dispatchers.Main) { Weather.choose(name) }
                    json(state().put("found", found))
                }
                session.method == Method.POST && path == "/api/weather/auto" -> {
                    onMain { Weather.useNetworkLocation() }
                    json(state())
                }
                else -> text(Response.Status.NOT_FOUND, "Not found")
            }
        }.getOrElse {
            Log.w(TAG, "request failed", it)
            text(Response.Status.INTERNAL_ERROR, "error")
        }
    }

    /**
     * The TV's own check that the parent route answers. A raw socket is deliberate: targetSdk 34
     * blocks cleartext HTTP for java.net.HttpURLConnection except for configured domains, and
     * the TV build has no loopback exception (only the phone flavor does, for its in-app
     * wallpaper WebView); a one-shot GET needs none of HttpURLConnection's machinery anyway.
     * The Host header is required by ParentWebAdmin's same-origin check.
     */
    internal fun probeParentWeb(): Boolean = runCatching {
        val port = listeningPort
        if (port !in 1..65535) return false
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, port), PROBE_TIMEOUT_MS)
            socket.soTimeout = PROBE_TIMEOUT_MS
            val request = "GET /$token/api/parent/gate HTTP/1.0\r\n" +
                "Host: $LOOPBACK:$port\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            val statusLine = socket.getInputStream().bufferedReader(Charsets.US_ASCII).use { it.readLine() }.orEmpty()
            statusLine.split(' ').getOrNull(1) == "200"
        }
    }.getOrDefault(false)

    private fun page(): String = context.assets.open("web/index.html").bufferedReader().use { it.readText() }
        .replace("{{DEVICE}}", escapeHtml(Build.MODEL.replace("_", " ")))

    /** The TV's name for the parent shell, plus plain device facts; never any setting. */
    private fun tvInfo(): JSONObject = JSONObject()
        .put("name", TvDisplayName.of(context))
        .put("manufacturer", Build.MANUFACTURER?.trim().orEmpty())
        .put("model", Build.MODEL?.trim().orEmpty())
        .put("appVersion", BuildConfig.VERSION_NAME)

    /** The page behind Status Check's QR: the standard install command and an AI-agent prompt. */
    private fun setupPage(): String = context.assets.open("web/setup.html").bufferedReader().use { it.readText() }

    private fun state(): JSONObject {
        val list = JSONArray()
        val selected = Wallpapers.selectedId
        Wallpapers.items.forEach { w ->
            list.put(JSONObject().put("id", w.id).put("kind", w.kind.name.lowercase()).put("title", w.title).put("caption", w.caption ?: ""))
        }
        return JSONObject()
            .put("selected", selected)
            .put("latestDaily", Wallpapers.LATEST_DAILY)
            .put("rotatePhotos", Wallpapers.ROTATE_PHOTOS)
            .put("screensaver", Wallpapers.screensaver.key)
            .put("canSleep", HomeGuardService.canSleep)
            .put("screensaverFollows", Wallpapers.screensaverFollows)
            // The community snapshot ships no film catalogue: the page hides that screensaver.
            .put("aerial", Aerials.available(context))
            .put("videos", JSONArray().apply {
                ScreensaverVideos.all(context).forEach { put(JSONObject().put("id", it.id).put("name", it.name)) }
            })
            .put("videoRoom", ScreensaverVideos.room(context))
            .put("focusStyle", AerialSettings.focusStyle.key)
            .put("kids", kidsState())
            .put("wallpaperAlwaysMoves", AerialSettings.wallpaperAlwaysMoves)
            .put("parentWallpaperSound", ParentWallpaperSoundSettings.isEnabled())
            .put("showWeather", AerialSettings.showWeather)
            .put("screensaverClock", AerialSettings.screensaverClock)
            .put("screensaverCaption", AerialSettings.screensaverCaption)
            .put("wallpapers", list)
            .put("apps", JSONArray().apply {
                // Pinned inputs first, then apps by the name Home shows. [default] is the name a
                // blank one goes back to; [name] is the one typed on this page, if any.
                val apps = AppCatalog.loaded.map { it to (AppNames.of(it.key) ?: it.label) }.sortedBy { it.second }
                AppCatalog.pinnedSources.forEach { a ->
                    val src = a.source ?: return@forEach
                    // An input's label as Home will show it once it has arranged the new look.
                    val look = SourceLooks.of(src.id)
                    val label = look?.let { it.name ?: it.device?.let { d -> context.getString(d.label) } } ?: src.label
                    // The stamp makes the phone fetch the tile again once its picture changes.
                    put(JSONObject().put("key", a.key).put("label", label).put("default", src.label).put("custom", CustomIcons.has(a.key)).put("stamp", CustomIcons.stamp(a.key))
                        .put("source", true).put("port", src.label).put("name", look?.name ?: "").put("device", look?.device?.key ?: "").put("look", look.hashCode()))
                }
                apps.forEach { (a, label) ->
                    // [icon] is where the tile's picture comes from now; [library] whether the icon
                    // library has one for this app, which the phone can pick instead.
                    val icon = when {
                        CustomIcons.has(a.key) -> "custom"
                        IconLibrary.has(a.key) && AppCatalog.usesLibrary(a.key) -> "library"
                        else -> "own"
                    }
                    put(JSONObject().put("key", a.key).put("label", label).put("default", a.label).put("name", AppNames.of(a.key) ?: "")
                        .put("custom", CustomIcons.has(a.key)).put("library", IconLibrary.has(a.key)).put("icon", icon)
                        .put("choices", libraryChoices(a.key, icon == "library"))
                        .put("stamp", CustomIcons.stamp(a.key) + IconLibrary.stamp(a.key) + icon.hashCode()))
                }
            })
            .put("layout", layoutState())
            .put("devices", JSONArray().apply { SourceDevice.entries.forEach { put(JSONObject().put("key", it.key).put("label", context.getString(it.label))) } })
            .put("inputs", JSONArray().apply {
                // Every input Home knows of, for pinning to Home from the phone.
                AppCatalog.sources.forEach { src ->
                    val look = SourceLooks.of(src.id)
                    put(JSONObject().put("id", src.id).put("port", src.label).put("device", src.deviceName ?: "")
                        .put("name", look?.let { it.name ?: it.device?.let { d -> context.getString(d.label) } } ?: "")
                        .put("pinned", src.id in AerialSettings.pinnedSources))
                }
            })
            .put("folders", JSONArray().apply {
                AppCatalog.folders.forEach { e ->
                    val f = e.folder ?: return@forEach
                    put(JSONObject().put("id", f.id).put("key", e.key).put("name", f.name).put("count", f.apps.size).put("stamp", e.art.hashCode()))
                }
            })
            .put("weather", JSONObject().apply {
                put("place", Weather.place ?: "")
                put("chosen", Weather.chosen)
                Weather.now?.let { put("celsius", it.celsius); put("kind", it.kind.name.lowercase()); put("day", it.day) }
            })
    }

    /** Home in order, each folder's apps and the hidden apps, by the names Home shows. */
    private fun layoutState(): JSONObject {
        fun tile(e: AppEntry) = JSONObject().put("key", e.key).put("label", e.label)
            .put("kind", when { e.folder != null -> "folder"; e.source != null -> "source"; else -> "app" })
            // Folder and input art changes without a picture from the phone (contents, chosen
            // device), an app's with the icon library too.
            .put("stamp", if (e.folder != null || e.source != null) e.art.hashCode().toLong() else CustomIcons.stamp(e.key) + IconLibrary.stamp(e.key))
            .apply { e.folder?.let { put("id", it.id) }; e.source?.let { put("port", it.label) } }
        val folders = JSONObject()
        AppCatalog.folderApps.forEach { (id, apps) -> folders.put(id, JSONArray().apply { apps.forEach { put(tile(it)) } }) }
        // With the parental PIN on, hidden apps stay hidden from here: on the TV, seeing them takes the PIN.
        val locked = AerialSettings.locked
        return JSONObject()
            .put("home", JSONArray().apply { AppCatalog.home.forEach { put(tile(it)) } })
            .put("folders", folders)
            .put("hidden", JSONArray().apply { if (!locked) AppCatalog.hiddenApps.forEach { put(tile(it)) } })
            .put("hiddenCount", AppCatalog.hiddenApps.size)
            .put("columns", AerialSettings.homeColumns)
            .put("locked", locked)
            .put("ready", AppCatalog.layout != null)
    }

    /**
     * One step of arranging Home from the phone: [op] is move, movein, hide, unhide, folder (into
     * [folder], or a new one when it is empty), unfolder or ungroup. Done on the main thread before
     * answering, so the state sent back shows it.
     */
    private fun layout(f: Map<String, String>): Response {
        val key = f["key"].orEmpty()
        val target = f["target"].orEmpty()
        val folder = f["folder"].orEmpty()
        // Validate and apply in one main-thread step. The phone page follows the TV's current
        // environment, and the layout scope changes only while Home arranges on this thread;
        // splitting the two would let a page drawn on the old member write the new member's
        // store when a switch lands in between.
        val saved = runBlocking(Dispatchers.Main) {
            val ops = AppCatalog.layout ?: return@runBlocking false
            val known = (AppCatalog.home + AppCatalog.folderApps.values.flatten() + AppCatalog.hiddenApps)
                .map { it.key }
                .toSet()
            val step: (() -> Unit)? = when (f["op"]) {
                "move" -> if (key in known && target in known) ({ ops.move(key, target) }) else null
                "movein" -> if (key in known && target in known) ({ ops.moveInFolder(key, target) }) else null
                "hide" -> if (key in known) ({ ops.hide(key) }) else null
                "unhide" -> if (key in known && !AerialSettings.locked) ({ ops.unhide(key) }) else null
                "folder" -> if (key in known && !key.startsWith(FOLDER_KEY_PREFIX)) ({ ops.toFolder(key, folder.ifEmpty { null }) }) else null
                "unfolder" -> if (key in known) ({ ops.outOfFolder(key) }) else null
                "ungroup" -> if (folder in AppCatalog.folderApps) ({ ops.ungroup(folder) }) else null
                else -> null
            }
            if (step != null) {
                step()
                true
            } else {
                false
            }
        }
        return json(state().put("saved", saved))
    }

    /** An app on the TV or a pinned input: the only tiles a picture may be sent for. */
    /** An app, a firmware shortcut such as Xiaomi's children's mode (issue #530), or a pinned input. */
    private fun installed(pkg: String) =
        pkg.isNotEmpty() && (AppCatalog.loaded.any { it.key == pkg } || AppCatalog.pinnedSources.any { it.key == pkg })

    /** The tile as Home shows it; with [own], as the app's own art would draw it. */
    private fun tile(pkg: String, own: Boolean = false): Response {
        val app = (AppCatalog.pinnedSources + AppCatalog.loaded + AppCatalog.folders).firstOrNull { it.key == pkg } ?: return text(Response.Status.NOT_FOUND, "")
        // An upload or a pick replies before Home's asynchronous reload has finished. Draw from the
        // saved picture or the pick directly, so the phone cannot cache the old tile under the new
        // versioned URL (a library pick showed the previous picture until the next change).
        val isApp = app.source == null && app.folder == null
        val library = isApp && !own && IconLibrary.has(pkg)
        val picked = when {
            own || !isApp -> null
            else -> CustomIcons.load(pkg) ?: if (library && AppCatalog.usesLibrary(pkg)) IconLibrary.load(pkg) else null
        }
        val bmp = picked ?: run {
            // The app's own art when asked for, or when the library has a picture it does not use.
            val art = if (isApp && (own || library)) AppCatalog.ownArt(context, app) ?: app.art else app.art
            TileArtFactory.flatten(art)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        val bytes = out.toByteArray()
        return newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(bytes), bytes.size.toLong()).apply {
            addHeader("Cache-Control", "no-store")
        }
    }

    /**
     * The icon library's pictures of an app on this TV, the default first: [id], [by] (the source's
     * names: "name" and a name per language) and [on] for the one its tile uses ([inUse]: the tile
     * uses the library at all).
     */
    private fun libraryChoices(pkg: String, inUse: Boolean) = JSONArray().apply {
        val on = IconLibrary.chosen(pkg)?.id
        val borrowed = IconLibrary.borrowed(pkg)
        IconLibrary.choices(pkg).forEach { c ->
            put(JSONObject().put("id", c.id).put("by", IconLibrary.credits.optJSONObject(c.by) ?: JSONObject())
                .put("on", inUse && borrowed == null && c.id == on))
        }
        // Another app's picture given to this one: listed too, with the app it is from.
        borrowed?.let { (from, c) ->
            if (IconLibrary.file(pkg, c.id) == null) return@let
            put(JSONObject().put("id", c.id).put("from", from).put("by", IconLibrary.credits.optJSONObject(c.by) ?: JSONObject())
                .put("on", inUse && c.id == on))
        }
    }

    /**
     * The whole icon library for the phone page's picker (issue #1486): each app's pictures by
     * their place on the website, which the phone loads from there; the TV has only its own apps'.
     */
    private fun libraryCatalog(): JSONObject = JSONObject()
        .put("base", IconLibrary.PICTURES)
        .put("apps", JSONArray().apply {
            IconLibrary.catalog().toSortedMap().forEach { (pkg, choices) ->
                put(JSONObject().put("app", pkg).put("name", IconLibrary.names.optJSONObject(pkg)).put("choices", JSONArray().apply {
                    choices.forEach { put(JSONObject().put("id", it.id).put("p", it.path)) }
                }))
            }
        })

    /** The icon library's picture of an app, as downloaded: [choice]'s, or the one its tile uses. */
    private fun libraryPicture(pkg: String, choice: String?): Response {
        val f = IconLibrary.file(pkg, choice) ?: return text(Response.Status.NOT_FOUND, "")
        val type = if (f.name.endsWith(".png")) "image/png" else "image/jpeg"
        return newFixedLengthResponse(Response.Status.OK, type, f.inputStream(), f.length()).apply {
            addHeader("Cache-Control", "max-age=600")
        }
    }

    private fun icon(session: IHTTPSession): Response {
        if (tooLarge(session)) return text(Response.Status.BAD_REQUEST, "too large")
        val files = HashMap<String, String>()
        session.parseBody(files)
        val pkg = session.parameters["app"]?.firstOrNull().orEmpty()
        if (!installed(pkg)) return text(Response.Status.BAD_REQUEST, "unknown app")
        val f = files.values.map(::File).firstOrNull { it.exists() && it.length() > 0 }
            ?: return text(Response.Status.BAD_REQUEST, "no picture")
        val saved = f.inputStream().use { CustomIcons.save(pkg, it, context.cacheDir) }
        if (saved) onMain { CustomIcons.changed() }
        return json(state().put("saved", saved))
    }

    private fun thumb(session: IHTTPSession, id: String): Response {
        val name = java.net.URLDecoder.decode(id, "UTF-8")
        // On the phone the page previews wallpapers in the screen's own shape (a phone's Home
        // shows the middle of a landscape picture), so it asks for a thumbnail of that ratio.
        val ratio = session.parameters["r"]?.firstOrNull()?.toFloatOrNull()?.takeIf { it.isFinite() }
        val bmp = if (ProductTraits.isPhone && ratio != null) {
            val (w, h) = phoneThumbSize(ratio)
            Wallpapers.thumbnail(name, w, h)
        } else {
            Wallpapers.thumbnail(name)
        } ?: return text(Response.Status.NOT_FOUND, "")
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        val bytes = out.toByteArray()
        return newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(bytes), bytes.size.toLong()).apply {
            addHeader("Cache-Control", "max-age=600")
        }
    }

    private fun upload(session: IHTTPSession): Response {
        if (tooLarge(session)) return text(Response.Status.BAD_REQUEST, "too large")
        val files = HashMap<String, String>()
        session.parseBody(files)
        var added = 0
        // NanoHTTPD stores each part in a temp file; several photos arrive as photo, photo1, photo2...
        files.values.forEach { path ->
            val f = File(path)
            if (f.exists() && f.length() > 0) {
                val id = f.inputStream().use { input ->
                    runBlocking(Dispatchers.Main) {
                        kotlinx.coroutines.withTimeout(30_000L) { Wallpapers.addPhoto(input) }
                    }
                }
                if (id != null) added++
            }
        }
        return json(state().put("added", added))
    }

    /**
     * One film per request, its bytes as the body and its name in the address. Not through
     * [IHTTPSession.parseBody]: that writes the body to the cache, copies the file part out again and
     * maps the whole body into memory, which a 2 GB film on a 32-bit TV cannot afford (#1164).
     */
    private fun video(session: IHTTPSession): Response {
        val length = session.headers["content-length"]?.toLongOrNull() ?: 0L
        val name = session.parameters["name"]?.firstOrNull().orEmpty()
        val saved = ScreensaverVideos.receive(context, session.inputStream, length, name) != null
        if (saved) onMain { Wallpapers.videosChanged() }
        // A refused or broken film leaves unread bytes behind; do not read them as the next request.
        return json(state().put("saved", saved)).apply { if (!saved) closeConnection(true) }
    }

    // NanoHTTPD writes the whole body to the cache before we see it; keep a stray or hostile
    // upload from filling the TV's storage (#57). Chunked or missing Content-Length is rejected.
    private fun tooLarge(session: IHTTPSession, limit: Long = MAX_UPLOAD): Boolean =
        isBodyTooLarge(session.headers, limit)

    private fun badOrigin(session: IHTTPSession): Boolean {
        val origin = session.headers["origin"]?.takeIf { it.isNotBlank() } ?: return false
        val host = session.headers["host"]?.takeIf { it.isNotBlank() } ?: return true
        return !sameOriginHost(origin, host)
    }

    private fun form(session: IHTTPSession): Map<String, String> {
        if (tooLarge(session, MAX_FORM_BODY)) error("form body too large")
        session.parseBody(HashMap())
        return session.parameters.mapValues { it.value.firstOrNull().orEmpty() }
    }

    private fun <T> onMain(block: () -> T): T = runBlocking(Dispatchers.Main) {
        kotlinx.coroutines.withTimeout(MAIN_TIMEOUT_MS) { block() }
    }

    /**
     * The parental PIN, from the phone. Five wrong in a row and none is taken for a minute, so that
     * the 10 000 four-digit PINs cannot be tried from a phone in a few minutes.
     */
    @Synchronized
    private fun pinOk(pin: String?): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (pin.isNullOrEmpty() || now < pinRestUntil) return false
        if (AerialSettings.pinMatches(pin)) { pinMisses = 0; return true }
        if (++pinMisses >= 5) { pinMisses = 0; pinRestUntil = now + 60_000L }
        return false
    }
    private var pinMisses = 0
    private var pinRestUntil = 0L

    /** Kids and Elders mode as the page shows it: on or not, the day's time, a lock. */
    private fun kidsState(): JSONObject {
        val r = Restricted
        val now = System.currentTimeMillis()
        return JSONObject()
            .put("enabled", r.enabled)
            .put("active", r.active)
            .put("kind", r.kind.key)
            .put("pinSet", AerialSettings.pinSet)
            .put("pinArrows", AerialSettings.pinArrows)
            .put("usedMin", r.usage.usedMs / 60_000L)
            .put("limitMin", r.limitToday(now))
            .put("allowUntil", r.usage.allowUntil.takeIf { it > now } ?: 0L)
            .put("lock", when (r.lock) { is KidsLock.Break -> "break"; KidsLock.DayUsed -> "day"; KidsLock.Late -> "late"; null -> "" })
            .put("startMinute", r.rules.startMinute)
            .put("endMinute", r.rules.endMinute)
            // The whole setup, for the page's editor; changing it takes the PIN.
            .put("blockOthers", r.blockOthers)
            .put("guard", HomeGuardService.isRunning)
            .put("weekdayMinutes", r.rules.weekdayMinutes)
            .put("weekendMinutes", r.rules.weekendMinutes)
            .put("breakEvery", r.rules.breakEvery)
            .put("breakMinutes", r.rules.breakMinutes)
            .put("allowed", JSONArray(r.allowed))
            .put("candidates", JSONArray().apply {
                AppCatalog.kidsCandidates.forEach { e ->
                    put(JSONObject().put("key", e.key).put("label", e.label).put("source", e.source != null))
                }
            })
    }

    /**
     * The mode set up from the phone, all at once: who it is for, other apps, any number of
     * minutes, any window, the break, the tiles in order (keys one per line) and on or off.
     * Turned on here it starts at once: the parent is not at the TV. Nothing is kept unless all
     * of it is valid.
     */
    private fun kidsConfig(f: Map<String, String>): Response {
        fun int(key: String, default: Int) = f[key]?.trim()?.toIntOrNull() ?: default
        val current = Restricted.rules
        val rules = RestrictedRules(
            weekdayMinutes = int("weekday", current.weekdayMinutes),
            weekendMinutes = int("weekend", current.weekendMinutes),
            startMinute = int("start", current.startMinute),
            endMinute = int("end", current.endMinute),
            breakEvery = int("breakEvery", current.breakEvery),
            breakMinutes = int("breakMinutes", current.breakMinutes),
        )
        val known = AppCatalog.kidsCandidates.mapTo(HashSet()) { it.key }
        val allowed = f["allowed"]?.split('\n')?.map { it.trim() }?.filter { it in known }?.distinct() ?: Restricted.allowed
        val on = f["enabled"]?.let { it == "1" } ?: Restricted.enabled
        val kind = f["kind"]?.let { RestrictedKind.of(it) } ?: Restricted.kind
        if (!rules.valid || (on && allowed.isEmpty())) return json(state().put("saved", false))
        onMain {
            Restricted.chooseKind(kind)
            f["block"]?.let { Restricted.chooseBlockOthers(it == "1") }
            Restricted.chooseRules(rules)
            Restricted.chooseAllowed(allowed)
            if (on != Restricted.enabled) {
                Restricted.chooseEnabled(on)
                if (on) Restricted.start()
            }
            KidsWatch.poke()
        }
        return json(state().put("saved", true))
    }

    private fun json(o: JSONObject) = newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", o.toString())

    private fun text(status: Response.Status, msg: String) = newFixedLengthResponse(status, "text/plain; charset=utf-8", msg)

    companion object {
        /** The historical phone-page port; [PhonePagePort] tries it first. */
        const val PORT = PhonePagePort.PREFERRED
        private const val TAG = "AerialPhone"
        private const val PREFS = "phone_page"
        private const val PORT_KEY = "port"
        private const val LOOPBACK = "127.0.0.1"
        /** Marks the page as embedded in the phone app's WebView (no browser back button). */
        private const val EMBED_FRAGMENT = "#embed=phone"
        private const val PROBE_TIMEOUT_MS = 1_200
        /** Enough for a batch of phone photos at full size. */
        private const val MAX_UPLOAD = 200L * 1024 * 1024
        private const val MAX_FORM_BODY = 64L * 1024
        private const val MAIN_TIMEOUT_MS = 15_000L
        /** As for an input's name: Home's caption has room for about this much. */
        private const val FOLDER_NAME_MAX = 24
        /** The long side of a phone-page thumbnail in its screen's shape. */
        private const val PHONE_THUMB_LONG = 640
        private const val PHONE_THUMB_MIN_RATIO = 0.3f
        private const val PHONE_THUMB_MAX_RATIO = 3.5f

        /**
         * The size of a phone-page thumbnail for a screen whose width/height ratio is [ratio]:
         * the long side [PHONE_THUMB_LONG], the other side following the ratio. Keeps the
         * shape of what Home draws, so the preview is the part of the picture that shows.
         */
        internal fun phoneThumbSize(ratio: Float): Pair<Int, Int> {
            val r = ratio.coerceIn(PHONE_THUMB_MIN_RATIO, PHONE_THUMB_MAX_RATIO)
            return if (r >= 1f) {
                PHONE_THUMB_LONG to (PHONE_THUMB_LONG / r).roundToInt().coerceIn(1, PHONE_THUMB_LONG)
            } else {
                (PHONE_THUMB_LONG * r).roundToInt().coerceIn(1, PHONE_THUMB_LONG) to PHONE_THUMB_LONG
            }
        }

        internal fun isBodyTooLarge(headers: Map<String, String>, limit: Long = MAX_UPLOAD): Boolean {
            val te = headers["transfer-encoding"].orEmpty()
            if (te.contains("chunked", ignoreCase = true)) return true
            val raw = headers["content-length"] ?: return false
            val len = raw.trim().toLongOrNull() ?: return true
            return len < 0L || len > limit
        }

        internal fun escapeHtml(text: String): String = buildString(text.length) {
            for (ch in text) when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }

        internal fun sameOriginHost(origin: String, host: String): Boolean = runCatching {
            val uri = java.net.URI(origin)
            val originHost = uri.host ?: return false
            val originPort = if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80
            val parts = host.split(':')
            val reqHost = parts[0]
            val reqPort = parts.getOrNull(1)?.toIntOrNull() ?: 80
            originHost.equals(reqHost, ignoreCase = true) && originPort == reqPort
        }.getOrDefault(false)

        @Volatile
        private var running: PhoneServer? = null

        /** Session-only: a reboot is not something the status should claim to remember. */
        @Volatile
        private var lastParentAccessAt = 0L

        @Synchronized
        fun stopServer() {
            running?.let { runCatching { it.stop() } }
            running = null
        }

        /**
         * Listens for as long as Aerial runs, from Home's start (MainActivity.startWork), so a
         * computer can open the page at any time without Personalize open on the TV. On every
         * interface: the address the TV has may change, the page stays the same.
         */
        @Synchronized
        fun listen(context: Context): PhoneServer? {
            running?.let { if (it.isAlive) return it }
            running = null
            val app = context.applicationContext
            return try {
                val token = token(app)
                val saved = savedPort(app)
                for (port in PhonePagePort.candidates(saved)) {
                    val server = PhoneServer(app, token, port)
                    try {
                        server.start(SOCKET_READ_TIMEOUT, true)
                        val bound = server.listeningPort
                        if (bound !in 1..65535) error("invalid phone page port $bound")
                        savePort(app, bound)
                        running = server
                        return server
                    } catch (e: Exception) {
                        runCatching { server.stop() }
                        Log.d(TAG, "phone page port $port unavailable: ${e.message}")
                    }
                }
                Log.w(TAG, "could not listen on any phone page port")
                null
            } catch (e: Exception) {
                Log.w(TAG, "could not listen", e)
                null
            }
        }

        /** The address to put in the QR code, listening first if need be, or null offline. */
        fun start(context: Context): String? {
            val ip = lanAddress(context) ?: return null
            val server = listen(context) ?: return null
            val port = server.listeningPort
            if (port !in 1..65535) return null
            return "http://$ip:$port/${server.token}/"
        }

        /** Why the kids wallpaper page could or could not be opened from the TV. */
        sealed class KidsWallLink {
            data class Ready(val url: String) : KidsWallLink()
            data object NoSubject : KidsWallLink()
            data object NoNetwork : KidsWallLink()
            data object ServerUnavailable : KidsWallLink()
        }

        /**
         * Opens a fresh session for the TV's current child and returns the QR link to it.
         *
         * Call from an IO thread: it may bind the phone-page port and reach the network state.
         * The session binds to that child for its whole life, so switching users on the TV does
         * not retarget a page a phone already has open; scanning again opens another session.
         */
        fun kidsWallLink(context: Context): KidsWallLink {
            val app = context.applicationContext
            val ip = lanAddress(app) ?: return KidsWallLink.NoNetwork
            return kidsWallLinkAt(app, ip)
        }

        /**
         * The same page over loopback, for the phone app's own WebView. It is the device itself
         * asking, so no LAN address is needed; the phone flavor's network security config allows
         * cleartext to 127.0.0.1. The fragment marks the page as embedded so its bar draws a
         * back button that asks the activity to close. Call from an IO thread, as for
         * [kidsWallLink].
         */
        fun kidsWallLoopbackLink(context: Context): KidsWallLink =
            kidsWallLinkAt(context.applicationContext, LOOPBACK, EMBED_FRAGMENT)

        /**
         * The Aerial phone page's wallpaper section over loopback, for the phone shell's own
         * Personalize WebView. `embed=wallpaper` trims the shared page to the wallpaper list
         * (no tabs, header or screensaver blocks); the TV's QR keeps the full page. It needs no
         * LAN address: the phone is the device itself. Call from an IO thread, as for
         * [kidsWallLoopbackLink].
         */
        fun wallpaperLoopbackLink(context: Context): String? {
            val app = context.applicationContext
            val server = listen(app) ?: return null
            val port = server.listeningPort
            if (port !in 1..65535) return null
            return "http://$LOOPBACK:$port/${server.token}/?embed=wallpaper#looks"
        }

        private fun kidsWallLinkAt(app: Context, host: String, fragment: String = ""): KidsWallLink {
            val server = listen(app) ?: return KidsWallLink.ServerUnavailable
            val port = server.listeningPort
            if (port !in 1..65535) return KidsWallLink.ServerUnavailable
            return when (val created = KidsWallAdmin.createSession()) {
                is KidsWallAdmin.CreateResult.Ok ->
                    KidsWallLink.Ready("http://$host:$port/${server.token}/kidswall/${created.sessionId}/$fragment")
                KidsWallAdmin.CreateResult.Unsupported -> KidsWallLink.ServerUnavailable
                KidsWallAdmin.CreateResult.NoSubject -> KidsWallLink.NoSubject
            }
        }

        /**
         * The parent center's service status. Call from an IO thread: it may bind the port and
         * opens a loopback probe. [listen] is idempotent, so a failed startup is retried on the
         * next poll; a live but unresponsive server is only reported, never stopped, because a
         * parent's phone may be using it right now.
         */
        internal fun parentWebStatus(context: Context): PhoneWebStatus {
            val app = context.applicationContext
            val now = System.currentTimeMillis()
            fun result(state: PhoneWebState, address: String? = null) =
                PhoneWebStatus(state, address, lastParentAccessAt, now)

            val server = running?.takeIf { it.isAlive } ?: listen(app)
            val ip = lanAddress(app)
            if (ip == null) return result(if (hasNetwork(app)) PhoneWebState.NO_ADDRESS else PhoneWebState.OFFLINE)
            if (server == null) return result(PhoneWebState.NOT_STARTED)
            val port = server.listeningPort
            if (port !in 1..65535) return result(PhoneWebState.NOT_STARTED)
            // One retry: the first socket can lose a race with a request that is just being served.
            if (!server.probeParentWeb() && !server.probeParentWeb()) return result(PhoneWebState.UNRESPONSIVE)
            return result(PhoneWebState.OK, "$ip:$port")
        }

        private fun hasNetwork(context: Context): Boolean {
            val cm = context.getSystemService<ConnectivityManager>() ?: return false
            val network = cm.currentNetwork() ?: return false
            return cm.getNetworkCapabilities(network) != null
        }

        /** The page a phone opens from the parent-center QR, not the wallpaper or other pages. */
        internal fun isTrackedParentPath(path: String): Boolean =
            path == "/quiz" || path == "/quiz/" || path.startsWith("/api/parent/") ||
                path == "/parent.js" || path == "/parent.css" ||
                path == "/parent-kids-default.jpg" || path == "/parent-avatar"

        /** Unknown and loopback addresses are the TV itself, never a phone. */
        internal fun isLoopbackHost(host: String?): Boolean {
            val h = host?.trim()?.removePrefix("[")?.removeSuffix("]")?.substringBefore('%') ?: return true
            return h == "::1" || h == "0:0:0:0:0:0:0:1" || h == "localhost" || h == "127.0.0.1" ||
                h.startsWith("127.") || h.startsWith("::ffff:127.")
        }

        /**
         * Kept from one start to the next, so the address can be bookmarked on a computer and the
         * phone's tab still works the next day.
         */
        private fun token(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getString("token", null)?.takeIf { it.length == 8 }?.let { return it }
            return newToken().also { prefs.edit().putString("token", it).apply() }
        }

        /** The port that worked last time, kept so a bookmarked address does not move. */
        private fun savedPort(context: Context): Int? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(PORT_KEY, -1)
                .takeIf { it in 1024..65535 }

        private fun savePort(context: Context, port: Int) {
            if (port !in 1024..65535) return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getInt(PORT_KEY, -1) != port) prefs.edit().putInt(PORT_KEY, port).apply()
        }

        private fun newToken(): String {
            val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
            val rnd = SecureRandom()
            return (1..8).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
        }

        fun lanAddress(context: Context): String? {
            val cm = context.getSystemService<ConnectivityManager>() ?: return null
            val current = cm.currentNetwork()
            // Under a proxy app's VPN the default network is the tunnel, whose address the phone
            // cannot reach (Clash and the like use 198.18.0.1; Xiaomi S55, issue #667). The Wi-Fi
            // or Ethernet network under it is still in allNetworks: take its address first.
            val networks = runCatching { cm.allNetworks.toList() }.getOrDefault(emptyList())
            val lan = networks.filter { n ->
                val caps = runCatching { cm.getNetworkCapabilities(n) }.getOrNull() ?: return@filter false
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }.sortedByDescending { it == current }
            return (lan + listOfNotNull(current)).firstNotNullOfOrNull { n ->
                runCatching { cm.getLinkProperties(n) }.getOrNull()?.linkAddresses?.map { it.address }
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress && !isBenchmark(it) }
            }?.hostAddress
        }

        /** 198.18.0.0/15, the range proxy apps put their tunnel in; never a home network. */
        private fun isBenchmark(address: java.net.InetAddress): Boolean {
            val b = address.address
            return b.size == 4 && (b[0].toInt() and 0xff) == 198 && (b[1].toInt() and 0xfe) == 18
        }

        /** A QR code, dark modules on white, each module [scale] pixels square. */
        fun qr(text: String, scale: Int = 8): Bitmap {
            val matrix = QRCodeWriter().encode(
                text, BarcodeFormat.QR_CODE, 0, 0,
                mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
            )
            val n = matrix.width
            val bmp = createBitmap(n * scale, n * scale)
            for (y in 0 until n) for (x in 0 until n) {
                if (matrix[x, y]) for (dy in 0 until scale) for (dx in 0 until scale) bmp.setPixel(x * scale + dx, y * scale + dy, Color.BLACK)
                else for (dy in 0 until scale) for (dx in 0 until scale) bmp.setPixel(x * scale + dx, y * scale + dy, Color.WHITE)
            }
            return bmp
        }
    }
}
