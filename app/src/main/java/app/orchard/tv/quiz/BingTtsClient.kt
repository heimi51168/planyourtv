package app.orchard.tv.quiz

import com.planyourtv.quiz.QuizSpeechVoices
import com.planyourtv.quiz.QuizTtsCache
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Keyless Bing speech synthesis over the Edge Read Aloud WebSocket service.
 *
 * This is the same public endpoint the Edge browser extension uses; speech text is
 * never gated on it. The translator `/tfettts` flow this replaced is now rejected
 * for every non-browser client, so the old scrape-token approach was removed.
 *
 * The service requires a `Sec-MS-GEC` v2 token derived from the current time (see
 * [BingTtsDrm]). If the handshake fails and the server sends a `Date` header, the
 * local clock is assumed skewed, the offset is applied and the request is retried
 * once — token validity on cheap TV clocks depends on it.
 *
 * Nothing here logs the question text, token, connection id or response body;
 * exceptions carry a short code only.
 */
internal object BingTtsClient {
    const val DEFAULT_VOICE = QuizSpeechVoices.DEFAULT

    val VOICES: List<QuizSpeechVoices.Voice> get() = QuizSpeechVoices.ALL

    fun voice(id: String?): QuizSpeechVoices.Voice? = QuizSpeechVoices.voice(id)

    /** The stored voice id, or the default when the saved value is unknown. */
    fun normalizeVoice(id: String?): String = QuizSpeechVoices.normalize(id)

    fun namespace(voiceId: String): String = QuizSpeechVoices.namespace(voiceId)

    private const val ENDPOINT =
        "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"

    /** Must match the Chromium major in [USER_AGENT]; see edge-tts `constants.py`. */
    private const val SEC_MS_GEC_VERSION = "2-143.0.3650.75"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"
    private const val ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"
    private const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"
    private const val AUDIO_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
    private const val MAX_AUDIO_BYTES = 2 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val TOTAL_TIMEOUT_MS = 25_000L
    private const val MAX_TEXT_CHARS = 2_000

    private val lock = Any()

    /** Negative/positive offset applied on top of the local clock for token times. */
    @Volatile private var clockSkewMs = 0L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(TOTAL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    /** Synthesizes [text] into MP3 bytes, or throws a short-coded exception. */
    fun synthesize(text: String, voiceId: String = DEFAULT_VOICE): ByteArray {
        require(text.isNotBlank()) { "BING_TEXT_EMPTY" }
        require(text.length <= MAX_TEXT_CHARS) { "BING_TEXT_TOO_LONG" }
        val voice = voice(voiceId) ?: throw IllegalArgumentException("BING_VOICE_INVALID")
        var retried = false
        while (true) {
            val outcome = attempt(text, voice)
            when (outcome) {
                is Outcome.Audio -> {
                    QuizTtsCache.validateMp3(outcome.bytes)
                    return outcome.bytes
                }
                is Outcome.HandshakeFailed -> {
                    val skew = outcome.serverTimeMs?.let { it - System.currentTimeMillis() }
                    val skewSuspect = outcome.status == 401 || outcome.status == 403
                    if (!retried && skewSuspect && skew != null) {
                        // The Sec-MS-GEC token is time-based; align with the server once.
                        synchronized(lock) { clockSkewMs = skew }
                        retried = true
                        continue
                    }
                    throw IOException(outcome.code)
                }
                is Outcome.Failed -> throw IOException(outcome.code)
            }
        }
    }

    private sealed class Outcome {
        class Audio(val bytes: ByteArray) : Outcome()
        class Failed(val code: String) : Outcome()
        class HandshakeFailed(
            val status: Int,
            val serverTimeMs: Long?,
        ) : Outcome() {
            val code: String get() = "BING_HTTP_$status"
        }
    }

    private fun attempt(text: String, voice: QuizSpeechVoices.Voice): Outcome {
        val connectionId = UUID.randomUUID().toString().replace("-", "")
        val token = BingTtsDrm.generateSecMsGecV2(System.currentTimeMillis() + clockSkewMs)
        val url = "$ENDPOINT?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
            "&ConnectionId=$connectionId" +
            "&Sec-MS-GEC=$token" +
            "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION"
        val request = Request.Builder()
            .url(url)
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Origin", ORIGIN)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("Accept-Encoding", "gzip, deflate, br, zstd")
            .header("Cookie", "muid=" + UUID.randomUUID().toString().replace("-", "").uppercase())
            .build()
        val listener = SynthListener(text, voice)
        val webSocket = client.newWebSocket(request, listener)
        return try {
            if (!listener.latch.await(TOTAL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                webSocket.cancel()
                Outcome.Failed("BING_TIMEOUT")
            } else {
                listener.outcome()
            }
        } finally {
            webSocket.cancel()
        }
    }

    private class SynthListener(
        private val text: String,
        private val voice: QuizSpeechVoices.Voice,
    ) : WebSocketListener() {
        val latch = CountDownLatch(1)

        private val audio = ByteArrayOutputStream()
        @Volatile private var finished: Outcome? = null
        @Volatile private var audioBytes = 0

        fun outcome(): Outcome = finished ?: Outcome.Failed("BING_CLOSED")

        override fun onOpen(webSocket: WebSocket, response: Response) {
            val config = "X-Timestamp:${BingTtsClient.timestamp()}\r\n" +
                "Content-Type:application/json; charset=utf-8\r\n" +
                "Path:speech.config\r\n\r\n" +
                "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":" +
                "{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"}," +
                "\"outputFormat\":\"$AUDIO_FORMAT\"}}}}\r\n"
            val ssml = "X-RequestId:${UUID.randomUUID().toString().replace("-", "")}\r\n" +
                "Content-Type:application/ssml+xml\r\n" +
                "X-Timestamp:${BingTtsClient.timestamp()}Z\r\n" +
                "Path:ssml\r\n\r\n" +
                BingTtsClient.buildSsml(text, voice)
            webSocket.send(config)
            webSocket.send(ssml)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val marker = text.indexOf("\r\n\r\n")
            if (marker < 0) return
            val headers = text.substring(0, marker)
            if (headers.contains("\nPath:turn.end") || headers.startsWith("Path:turn.end")) {
                complete(webSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // Binary frame: two-byte big-endian header length, then headers, then audio.
            if (bytes.size < 2) return
            val headerLength = ((bytes[0].toInt() and 0xFF) shl 8) or
                (bytes[1].toInt() and 0xFF)
            if (headerLength > bytes.size - 2) {
                fail(webSocket, "BING_TURN_FAILED")
                return
            }
            val headers = bytes.substring(2, 2 + headerLength).utf8()
            if (!headers.contains("Path:audio")) return
            val data = bytes.substring(2 + headerLength)
            if (audioBytes + data.size > MAX_AUDIO_BYTES) {
                fail(webSocket, "BING_RESPONSE_TOO_LARGE")
                return
            }
            audioBytes += data.size
            audio.write(data.toByteArray())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            // Only a completed turn.end may count as success; a close without one is a
            // truncated stream and must not be cached and replayed.
            fail(webSocket, "BING_CLOSED")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            fail(webSocket, "BING_CLOSED")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (finished != null) return
            val status = response?.code
            finished = if (status != null) {
                Outcome.HandshakeFailed(
                    status,
                    response.header("Date")?.let { BingTtsClient.parseServerDateMs(it) },
                )
            } else {
                Outcome.Failed("BING_CONNECT")
            }
            latch.countDown()
        }

        private fun complete(webSocket: WebSocket) {
            if (finished != null) return
            val bytes = audio.toByteArray()
            finished = if (bytes.isEmpty()) Outcome.Failed("BING_AUDIO_EMPTY")
            else Outcome.Audio(bytes)
            latch.countDown()
            webSocket.cancel()
        }

        private fun fail(webSocket: WebSocket, code: String) {
            if (finished != null) return
            finished = Outcome.Failed(code)
            latch.countDown()
            webSocket.cancel()
        }
    }

    internal fun buildSsml(text: String, voice: QuizSpeechVoices.Voice): String =
        "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
            "<voice name='${voice.id}'>" +
            "<prosody pitch='+0Hz' rate='-10%' volume='+0%'>" +
            escapeSsml(text) +
            "</prosody></voice></speak>"

    internal fun escapeSsml(text: String): String = buildString(text.length + 16) {
        text.forEach { ch ->
            when {
                ch == '&' -> append("&amp;")
                ch == '<' -> append("&lt;")
                ch == '>' -> append("&gt;")
                ch == '\n' || ch == '\t' -> append(ch)
                ch.code < 0x20 || ch.code == 0x7f -> Unit
                else -> append(ch)
            }
        }
    }

    /** JavaScript-style timestamp used by the service's X-Timestamp headers. */
    internal fun timestamp(now: Long = System.currentTimeMillis()): String {
        val format = SimpleDateFormat(
            "EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'",
            Locale.US,
        )
        format.timeZone = TimeZone.getTimeZone("GMT")
        return format.format(Date(now + clockSkewMs))
    }

    private fun parseServerDateMs(raw: String): Long? = runCatching {
        val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        format.timeZone = TimeZone.getTimeZone("GMT")
        format.parse(raw)?.time
    }.getOrNull()
}