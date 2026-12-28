package app.orchard.tv.ownerbridge

import android.content.Context
import android.os.Build
import app.orchard.tv.BuildConfig
import app.orchard.tv.system.DiagLog
import java.io.File
import java.util.zip.ZipFile

/**
 * Stages the embedded Shizuku payload in this app's external files directory so
 * the computer needs exactly one shell command to start it:
 *
 *   adb shell sh /sdcard/Android/data/<package>/files/shizuku/start.sh
 *
 * The script itself copies the payload to /data/local/tmp, starts the server,
 * and asks the owner bridge to apply its capabilities (phone-vendors shell
 * capabilities on phone builds, the TV permission set on TV builds, plus one
 * bounded owner attempt). This keeps the Windows / macOS / Linux assistant
 * instructions identical: no unzip, APK pull, ABI detection or
 * platform-specific helper is needed on the computer.
 *
 * Everything comes from the APK's own assets. Builds without the private
 * Shizuku payload simply log that preparation was skipped; nothing else in the
 * app changes.
 */
object OwnerBridgePayload {
    private const val TAG = "OwnerBridge"
    private const val DIR_NAME = "shizuku"
    private const val MARKER = "prepared.txt"

    @Volatile
    private var preparing = false

    fun prepareAsync(context: Context) {
        if (preparing) return
        preparing = true
        val app = context.applicationContext
        Thread(
            {
                try {
                    prepare(app)
                } catch (t: Throwable) {
                    DiagLog.e("$TAG could not stage the Shizuku payload", t)
                } finally {
                    preparing = false
                }
            },
            "shizuku-payload",
        ).apply { isDaemon = true }.start()
    }

    /**
     * Copies the payload and writes start.sh. Returns the directory, or null
     * when this APK has no embedded payload (public source build) or external
     * storage is unavailable. The caller must not treat null as success.
     */
    fun prepare(context: Context): File? {
        val app = context.applicationContext
        val dir = app.getExternalFilesDir(DIR_NAME)
        if (dir == null) {
            DiagLog.i("$TAG external files directory unavailable; Shizuku payload not staged")
            return null
        }
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""
        val daemonizer = daemonizerAsset(app, abi) ?: run {
            DiagLog.i("$TAG no daemonizer asset for $abi; Shizuku payload not staged")
            return null
        }
        val marker = "$abi ${BuildConfig.VERSION_CODE}"
        val manager = File(dir, "shizuku_manager.apk")
        val patch = File(dir, "patch.dex")
        val librish = File(dir, "librish.so")
        val daemon = File(dir, "daemonizer")
        val start = File(dir, "start.sh")
        val markerFile = File(dir, MARKER)
        if (markerFile.isFile &&
            markerFile.readText().trim() == marker &&
            manager.isFile && patch.isFile && librish.isFile && daemon.isFile && start.isFile
        ) {
            return dir
        }

        dir.mkdirs()
        try {
            copyAsset(app, "shizuku_manager.apk", manager)
            copyAsset(app, "patch.dex", patch)
            copyAsset(app, daemonizer, daemon)
            extractLibrish(manager, abi, librish)
        } catch (t: Throwable) {
            DiagLog.e("$TAG Shizuku assets are missing; the payload was not staged", t)
            return null
        }
        start.writeText(startScript(app.packageName))
        start.setExecutable(true, false)
        markerFile.writeText(marker)
        DiagLog.i("$TAG Shizuku payload staged at ${dir.absolutePath} (abi=$abi)")
        return dir
    }

    private fun daemonizerAsset(context: Context, abi: String): String? {
        val assets = context.assets
        val available = runCatching { assets.list("shizuku")?.toSet().orEmpty() }.getOrElse {
            DiagLog.e("$TAG could not list the Shizuku assets", it)
            emptySet()
        }
        if ("daemonizer.$abi" in available) return "daemonizer.$abi"
        // The legacy single asset is the arm64-v8a daemonizer; never use it on 32-bit.
        if (abi == "arm64-v8a" && "daemonizer" in available) return "daemonizer"
        return null
    }

    private fun copyAsset(context: Context, name: String, out: File) {
        context.assets.open("shizuku/$name").use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun extractLibrish(manager: File, abi: String, out: File) {
        ZipFile(manager).use { zip ->
            val entry = zip.getEntry("lib/$abi/librish.so")
                ?: throw IllegalStateException("librish.so for $abi is missing from the server APK")
            zip.getInputStream(entry).use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }

    private fun startScript(pkg: String): String =
        """
        #!/system/bin/sh
        # Deliberately no `set -e`: one rejected adb command must not stop the
        # later, independent commands. Each step reports its own failure.
        PKG=$pkg
        SRC=/sdcard/Android/data/${'$'}PKG/files/shizuku
        TMP=/data/local/tmp/planyourtv_ownerbridge
        fail=0

        warn() { echo "WARN: ${'$'}*" >&2; }

        if [ ! -f "${'$'}SRC/shizuku_manager.apk" ]; then
            echo "Payload missing. Open PlanYourTV once, then run this command again." >&2
            exit 1
        fi

        if pidof shizuku_server >/dev/null 2>&1; then
            echo "Shizuku server is already running."
        else
            # Optional: helps vendor ROMs keep permission grants. A rejection here
            # must not prevent the server from starting.
            settings put global disable_permission_monitoring 1 \
                || warn "disable_permission_monitoring was rejected"
            rm -rf "${'$'}TMP" || warn "could not clean ${'$'}TMP"
            mkdir -p "${'$'}TMP" || fail=1
            if [ "${'$'}fail" -eq 0 ]; then
                for f in shizuku_manager.apk patch.dex librish.so daemonizer; do
                    cp "${'$'}SRC/${'$'}f" "${'$'}TMP/${'$'}f" \
                        || { warn "could not copy ${'$'}f"; fail=1; }
                done
            fi
            if [ "${'$'}fail" -eq 0 ]; then
                chmod 755 "${'$'}TMP/librish.so" "${'$'}TMP/daemonizer" \
                    || warn "chmod was rejected"
                "${'$'}TMP/daemonizer" --apk="${'$'}TMP/shizuku_manager.apk" \
                    --patch="${'$'}TMP/patch.dex" --library="${'$'}TMP" \
                    || { warn "daemonizer returned a non-zero exit"; fail=1; }
            fi
            i=0
            while [ "${'$'}i" -lt 20 ]; do
                pidof shizuku_server >/dev/null 2>&1 && break
                sleep 0.5
                i=$((i + 1))
            done
            if ! pidof shizuku_server >/dev/null 2>&1; then
                warn "shizuku_server did not start"
                fail=1
            fi
        fi

        # Independent of the server result: start the bounded automatic setup
        # (layer 1 permissions/capabilities + one owner attempt). If the server
        # is not up, the app records that explicitly in its diagnostic log.
        am start-foreground-service \
            -n "${'$'}PKG/app.orchard.tv.ownerbridge.OwnerProvisioningService" \
            -a app.orchard.tv.ownerbridge.action.START --ez auto true >/dev/null 2>&1 \
            || warn "the setup service was not started"

        if [ "${'$'}fail" -ne 0 ]; then
            echo "ERROR: Shizuku did not start; check the warnings above." >&2
            exit 1
        fi
        echo "Shizuku is running; the app is applying permissions and the owner attempt."
        """.trimIndent() + "\n"
}