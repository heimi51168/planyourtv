package app.orchard.tv.quiz

import android.content.Context
import app.orchard.tv.ProductTraits
import app.orchard.tv.policy.PolicyModeCoordinator
import com.planyourtv.policy.PolicyMode
import com.planyourtv.quiz.QuizHost
import com.planyourtv.quiz.QuizSpeechSource
import com.planyourtv.web.QuizAccess

/** Pure rule for the shell default source; pinned by tests without touching PackageManager. */
internal fun defaultSpeechSourceFor(phone: Boolean, engineInstalled: Boolean): QuizSpeechSource =
    if (phone && engineInstalled) QuizSpeechSource.BUILTIN else QuizSpeechSource.BING

/**
 * TV shell seams for the shared quiz layer: the coordinator owns the mode, and the parent
 * page session lives in [QuizAccess].
 */
object TvQuizHost : QuizHost {
    /** The app context captured at install, needed to check for a phone system speech engine. */
    @Volatile
    private var appContext: Context? = null

    /** Captures the application context for the phone default-voice capability check. */
    fun install(context: Context) {
        appContext = context.applicationContext
    }

    override fun mode(): PolicyMode = PolicyModeCoordinator.mode

    override fun parentPageInUse(): Boolean = QuizAccess.hasActiveSession()

    override fun cloudQuizSyncing(): Boolean = QuizConfigDocumentSync.syncing

    /** The phone flavor records and scores read-aloud; standard/guard TV builds do not. */
    override fun readAloudSupported(): Boolean = ProductTraits.isPhone

    /**
     * Phone builds default local quiz speech to the phone's own system engine when one is
     * installed (offline, stable). Without an engine, or on every TV build, keep Bing.
     */
    override fun defaultSpeechSource(): QuizSpeechSource {
        if (!ProductTraits.isPhone) return QuizSpeechSource.BING
        val context = appContext ?: return QuizSpeechSource.BING
        return defaultSpeechSourceFor(
            phone = true,
            engineInstalled = BuiltinTtsClient.engineInstalled(context),
        )
    }
}