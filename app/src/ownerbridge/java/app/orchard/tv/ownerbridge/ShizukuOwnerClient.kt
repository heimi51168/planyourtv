package app.orchard.tv.ownerbridge

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import app.orchard.tv.system.DiagLog
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * The Shizuku client used only for the one-time owner setup.
 *
 * The embedded server is started from the computer with tools/start_shizuku.sh.
 * The patched server treats this application id as the manager and auto-grants
 * the permission request, so no Shizuku UI is involved.
 */
object ShizukuOwnerClient {
    private const val TAG = "OwnerBridge"
    private const val REQUEST_CODE = 0x0B01
    private const val PERMISSION_WAIT_MS = 4_000L

    data class ShellResult(
        val command: String,
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
    ) {
        val ok: Boolean get() = exitCode == 0
        val combined: String get() = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n").trim()
    }

    fun available(): Boolean =
        try {
            Shizuku.pingBinder()
        } catch (t: Throwable) {
            DiagLog.i("$TAG shizuku ping failed: ${t.message}")
            false
        }

    fun permitted(): Boolean {
        if (!available()) return false
        return try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            DiagLog.i("$TAG shizuku permission check failed: ${t.message}")
            false
        }
    }

    /**
     * Requests the permission once and waits for the patched server to auto-grant it.
     * Returns true only when the binder is alive and the permission is actually granted.
     */
    fun ensureReady(waitMs: Long = PERMISSION_WAIT_MS): Boolean {
        if (permitted()) return true
        if (!available()) return false
        try {
            Shizuku.requestPermission(REQUEST_CODE)
        } catch (t: Throwable) {
            DiagLog.e("$TAG shizuku permission request failed", t)
            return false
        }
        val deadline = SystemClock.elapsedRealtime() + waitMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (permitted()) return true
            try {
                Thread.sleep(150)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return permitted()
            }
        }
        return permitted()
    }

    fun exec(command: String): ShellResult? {
        val binder = try {
            Shizuku.getBinder()
        } catch (t: Throwable) {
            DiagLog.e("$TAG shizuku binder unavailable", t)
            null
        } ?: return null

        return try {
            val service = IShizukuService.Stub.asInterface(binder) ?: return null
            val remote = service.newProcess(arrayOf("sh", "-c", command), null, null)
            val stdout = read(remote.inputStream)
            val stderr = read(remote.errorStream)
            val exit = remote.waitFor()
            ShellResult(command, exit, stdout, stderr)
        } catch (t: Throwable) {
            DiagLog.e("$TAG shizuku command failed: $command", t)
            null
        }
    }

    private fun read(descriptor: ParcelFileDescriptor?): String {
        if (descriptor == null) return ""
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            BufferedReader(InputStreamReader(input)).use { it.readText() }
        }
    }
}