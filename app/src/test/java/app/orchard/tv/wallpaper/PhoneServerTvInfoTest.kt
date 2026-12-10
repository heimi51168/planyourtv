package app.orchard.tv.wallpaper

import android.content.Context
import app.orchard.tv.policy.web.TvWebHost
import com.planyourtv.web.ParentWebAccess
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Pins the small identity route the parent shell reads after the QR code is gone: behind the
 * page token, GET only, and answered with the TV's name plus plain device facts. A request
 * without the token gets the same 404 as every other unknown address.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneServerTvInfoTest {
    @Test
    fun servesTheTvNameBehindThePageToken() {
        val context = RuntimeEnvironment.getApplication()
        // The shared web admin answers every request behind the token and refuses to run
        // without its host; the app wires it before the server starts.
        ParentWebAccess.install(context, TvWebHost())
        val prefs = context.getSharedPreferences("phone_page", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val server = requireNotNull(PhoneServer.listen(context)) { "phone page did not start" }
        try {
            val token = requireNotNull(prefs.getString("token", null))
            val response = get(server.listeningPort, "/$token/api/tv-info")

            assertTrue(response, response.startsWith("HTTP/1.1 200"))
            val body = JSONObject(response.substringAfter("\r\n\r\n"))
            assertTrue(body.getString("name").isNotBlank())
            assertTrue(body.has("manufacturer"))
            assertTrue(body.has("model"))
            assertTrue(body.has("appVersion"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun refusesTheRouteWithoutThePageToken() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("phone_page", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val server = requireNotNull(PhoneServer.listen(context)) { "phone page did not start" }
        try {
            val response = get(server.listeningPort, "/api/tv-info")

            assertTrue(response.startsWith("HTTP/1.1 404"))
        } finally {
            server.stop()
        }
    }

    private fun get(port: Int, path: String): String {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 2_000
            val request = "GET $path HTTP/1.0\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            return socket.getInputStream().bufferedReader().use { it.readText() }
        }
    }
}