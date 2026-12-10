package app.orchard.tv.parent

import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The two small read/refresh calls the shell makes before showing a saved page.
 *
 * They use the same token-guarded origin as the page itself; no parent PIN is involved. A TV
 * built before these endpoints answers 404, which the caller treats as an explicit older
 * version, not as a reason to invent a name or reuse a stale session.
 */
internal object TvWebClient {
    private const val CONNECT_TIMEOUT_MS = 2_500
    private const val READ_TIMEOUT_MS = 3_500
    private const val MAX_BODY_BYTES = 64 * 1024
    private const val KIDS_WALL_HEADER = "X-Kidswall"

    sealed class TvInfo {
        data class Ok(val name: String) : TvInfo()
        data object Unsupported : TvInfo()
        data object Unavailable : TvInfo()
    }

    sealed class NewSession {
        data class Ok(val url: String) : NewSession()
        data object NoSubject : NewSession()
        data object Unsupported : NewSession()
        data object RateLimited : NewSession()
        data object Failed : NewSession()
    }

    fun tvInfo(pageUrl: String): TvInfo {
        val url = QuizUrl.apiUrl(pageUrl, "api/tv-info") ?: return TvInfo.Unavailable
        val response = request(url, "GET") ?: return TvInfo.Unavailable
        return when (response.status) {
            200 -> parseName(response.body)?.let(TvInfo::Ok) ?: TvInfo.Unavailable
            404, 405 -> TvInfo.Unsupported
            else -> TvInfo.Unavailable
        }
    }

    fun newSession(pageUrl: String): NewSession {
        val url = QuizUrl.apiUrl(pageUrl, "kidswall/new") ?: return NewSession.Failed
        val response = request(url, "POST") ?: return NewSession.Failed
        return when (response.status) {
            200 -> {
                val body = runCatching { JSONObject(response.body) }.getOrNull()
                val sessionId = body?.optString("sessionId").orEmpty()
                val sessionUrl = QuizUrl.sessionUrl(pageUrl, sessionId)
                if (body?.optBoolean("ok", false) == true && sessionUrl != null) {
                    NewSession.Ok(sessionUrl)
                } else {
                    NewSession.Failed
                }
            }
            409 -> NewSession.NoSubject
            404, 405 -> NewSession.Unsupported
            429 -> NewSession.RateLimited
            else -> NewSession.Failed
        }
    }

    private data class Response(val status: Int, val body: String)

    private fun request(url: String, method: String): Response? {
        val connection = runCatching {
            URL(url).openConnection() as HttpURLConnection
        }.getOrNull() ?: return null
        return try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (method == "POST") {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(0)
                connection.setRequestProperty(KIDS_WALL_HEADER, "1")
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            Response(status, readBody(stream))
        } catch (e: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun readBody(stream: InputStream?): String {
        if (stream == null) return ""
        return stream.use { input ->
            val buffer = ByteArray(MAX_BODY_BYTES)
            var offset = 0
            while (offset < buffer.size) {
                val read = input.read(buffer, offset, buffer.size - offset)
                if (read < 0) break
                offset += read
            }
            String(buffer, 0, offset, Charsets.UTF_8)
        }
    }

    private fun parseName(body: String): String? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        return json.optString("name").takeIf { it.isNotBlank() }
    }
}