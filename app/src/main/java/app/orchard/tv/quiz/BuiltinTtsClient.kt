package app.orchard.tv.quiz

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone's own system speech engine ("内置语音").
 *
 * Ported from the guardian app's VoiceAssistant, which proved out a long-lived
 * TextToSpeech instance that survives engine restarts. The reliability bits
 * kept here: every call is serialized on the main looper, the engine is
 * initialized lazily, a failed init is retried with exponential backoff, and
 * two consecutive speak errors tear the engine down and rebuild it. The
 * guardian's alarm-stream volume raising is deliberately left out: quiz
 * narration follows the media volume like every other quiz sound.
 *
 * One utterance is active at a time; a new speak replaces the previous one
 * (QUEUE_FLUSH) and finishing is guarded so a stale callback cannot complete
 * the same utterance twice. The caller is told exactly what happened through
 * [speak]'s callbacks; this class never substitutes another TTS source when
 * the engine fails to initialize, has no language data, or reports an error.
 */
internal object BuiltinTtsClient {
    private const val TAG = "QuizTtsBuiltin"

    /** After two consecutive errors the engine connection is treated as dead. */
    private const val MAX_CONSECUTIVE_ERRORS = 2
    private const val MAX_RECOVERY_BACKOFF_MS = 60_000L

    /**
     * A queued utterance may not wait forever for engine init: fail it so the
     * quiz pages can show their retry hint instead of a stuck speaking icon.
     */
    private const val PENDING_TTL_MS = 8_000L

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var engine: TextToSpeech? = null
    private var initializing = false
    private var ready = false
    private var consecutiveErrors = 0
    private var recoveryBackoffMs = 1_000L
    private var utteranceSeq = 0L

    /** Distinguishes the live engine's init callback from a replaced one. */
    private var initToken = 0
    private var pending: Utterance? = null
    private var active: Utterance? = null

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private class Utterance(
        val text: String,
        val locale: Locale,
        val onDone: () -> Unit,
        val onError: (Throwable?) -> Unit,
    ) {
        val finished = AtomicBoolean(false)
    }

    /**
     * Whether the device has any system speech engine installed. This is the
     * parent page's availability gate; it does not check language data, which
     * can only be learned from the engine itself at speak time.
     */
    fun engineInstalled(context: Context): Boolean = try {
        context.packageManager
            .queryIntentServices(
                Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE),
                0,
            )
            .isNotEmpty()
    } catch (e: Exception) {
        Log.w(TAG, "tts engine query failed: ${e.javaClass.simpleName}")
        false
    }

    /**
     * Speaks [text] with [locale], replacing anything currently playing. The
     * engine is initialized on demand; [onDone] or [onError] fires exactly
     * once for this call, on the main thread.
     */
    fun speak(
        context: Context,
        text: String,
        locale: Locale,
        onDone: () -> Unit,
        onError: (Throwable?) -> Unit,
    ) {
        if (text.isBlank()) {
            onDone()
            return
        }
        appContext = context.applicationContext
        val utterance = Utterance(text, locale, onDone, onError)
        main.post {
            // A reading that is still queued for engine init is superseded by
            // this one, exactly like an active reading would be.
            pending?.let {
                pending = null
                finish(it, IOException("tts utterance superseded"))
            }
            if (ready && engine != null) {
                speakNow(utterance)
            } else {
                pending = utterance
                ensureInit()
                main.postDelayed({ expirePending(utterance) }, PENDING_TTL_MS)
            }
        }
    }

    /** Stops the queued or active utterance and completes it with an error. */
    fun stop() {
        main.post {
            pending?.let {
                pending = null
                finish(it, IOException("tts stopped"))
            }
            active?.let { finish(it, IOException("tts stopped")) }
            runCatching { engine?.stop() }
        }
    }

    private fun expirePending(utterance: Utterance) {
        if (pending !== utterance) return
        pending = null
        Log.w(TAG, "engine init timed out with an utterance queued")
        finish(utterance, IOException("tts init timeout"))
    }

    private fun ensureInit() {
        if (ready || initializing) return
        val ctx = appContext ?: return
        initializing = true
        // Drop any old engine first so a rebuild never leaks a connection.
        runCatching { engine?.shutdown() }
        engine = null
        ready = false
        val token = ++initToken
        Log.i(TAG, "starting tts engine init")
        try {
            engine = TextToSpeech(ctx.applicationContext) { status ->
                main.post { onInitResult(token, status) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "tts engine start failed: ${e.javaClass.simpleName}")
            initializing = false
            scheduleRecovery()
        }
    }

    private fun onInitResult(token: Int, status: Int) {
        // A callback from an engine that has already been replaced must not
        // decide the new engine's state.
        if (token != initToken) return
        initializing = false
        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "tts engine init failed: $status")
            scheduleRecovery()
            return
        }
        val tts = engine
        if (tts == null) {
            scheduleRecovery()
            return
        }
        runCatching { tts.setAudioAttributes(audioAttributes) }
        ready = true
        consecutiveErrors = 0
        recoveryBackoffMs = 1_000L
        Log.i(TAG, "tts engine ready")
        val queued = pending
        pending = null
        if (queued != null) speakNow(queued)
    }

    private fun scheduleRecovery() {
        val delay = recoveryBackoffMs
        recoveryBackoffMs = (recoveryBackoffMs * 2).coerceAtMost(MAX_RECOVERY_BACKOFF_MS)
        Log.w(TAG, "retrying tts engine init in ${delay}ms")
        main.postDelayed({
            if (!ready && !initializing) ensureInit()
        }, delay)
    }

    private fun speakNow(utterance: Utterance) {
        val tts = engine
        if (!ready || tts == null) {
            pending = utterance
            ensureInit()
            main.postDelayed({ expirePending(utterance) }, PENDING_TTL_MS)
            return
        }
        active?.let { finish(it, IOException("tts utterance interrupted")) }
        selectLanguage(tts, utterance.locale)
        active = utterance
        val id = "quiz_${++utteranceSeq}"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            // The engine keeps one listener for the whole session, so a late
            // callback for a flushed utterance must not complete this one.
            override fun onDone(utteranceId: String?) {
                if (utteranceId != id) return
                main.post {
                    consecutiveErrors = 0
                    finish(utterance, null)
                }
            }

            override fun onError(utteranceId: String?) {
                if (utteranceId != id) return
                main.post {
                    noteSpeakError()
                    finish(utterance, IOException("tts speak error"))
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != id) return
                main.post {
                    noteSpeakError()
                    finish(utterance, IOException("tts speak error $errorCode"))
                }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                // The engine stopped without a matching onDone: an explicit
                // stop() already completes the utterance itself, so this only
                // matters when the platform ends it on its own.
                if (utteranceId != id) return
                main.post { finish(utterance, IOException("tts stopped by engine")) }
            }
        })
        val result = try {
            tts.speak(utterance.text, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (e: Exception) {
            Log.w(TAG, "speak threw: ${e.javaClass.simpleName}")
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR) {
            Log.w(TAG, "speak returned ERROR")
            noteSpeakError()
            finish(utterance, IOException("tts speak rejected"))
        }
    }

    /**
     * Selects [requested] on the engine as closely as the engine allows.
     *
     * When the country variant is missing (zh_CN vs zh, en_US vs en) the
     * language-only locale is set on the same engine. Some engines report
     * [TextToSpeech.LANG_MISSING_DATA] for a language they can still speak by
     * default — LenovoTTS on the TB350FU returns it for both zh_CN and zh yet
     * synthesizes Chinese normally, and the guardian app has always ignored
     * the result. So the return value is best-effort: speaking continues on
     * the engine's own default voice, and a genuinely unusable engine surfaces
     * through speak()'s error callback instead of blocking here. This never
     * changes the TTS source or the language requested; only the engine's
     * data report is distrusted.
     */
    private fun selectLanguage(tts: TextToSpeech, requested: Locale) {
        fun available(result: Int) =
            result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED
        val exact = runCatching { tts.setLanguage(requested) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (available(exact)) return
        val languageOnly = Locale(requested.language)
        val fallback = runCatching { tts.setLanguage(languageOnly) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (available(fallback)) {
            Log.i(TAG, "using language-only voice for $requested")
            return
        }
        Log.w(
            TAG,
            "engine reports no data for $requested (exact=$exact, language=$fallback); speaking anyway",
        )
    }

    /** Completes [utterance] exactly once, on the main thread. */
    private fun finish(utterance: Utterance, error: Throwable?) {
        if (!utterance.finished.compareAndSet(false, true)) return
        if (active === utterance) active = null
        if (error == null) utterance.onDone() else utterance.onError(error)
    }

    /**
     * Counts a speak failure; two in a row mean the engine connection is dead,
     * so the next reading starts from a fresh engine.
     */
    private fun noteSpeakError() {
        consecutiveErrors++
        Log.w(TAG, "consecutive speak errors: $consecutiveErrors/$MAX_CONSECUTIVE_ERRORS")
        if (consecutiveErrors < MAX_CONSECUTIVE_ERRORS) return
        Log.w(TAG, "rebuilding tts engine after repeated errors")
        ready = false
        // Abandon any init still in flight so the rebuild below can start.
        initToken++
        initializing = false
        runCatching { engine?.shutdown() }
        engine = null
        consecutiveErrors = 0
        ensureInit()
    }
}