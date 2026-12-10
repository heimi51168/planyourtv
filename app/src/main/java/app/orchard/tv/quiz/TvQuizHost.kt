package app.orchard.tv.quiz

import app.orchard.tv.ProductTraits
import app.orchard.tv.policy.PolicyModeCoordinator
import com.planyourtv.policy.PolicyMode
import com.planyourtv.quiz.QuizHost
import com.planyourtv.web.QuizAccess

/**
 * TV shell seams for the shared quiz layer: the coordinator owns the mode, and the parent
 * page session lives in [QuizAccess].
 */
object TvQuizHost : QuizHost {
    override fun mode(): PolicyMode = PolicyModeCoordinator.mode

    override fun parentPageInUse(): Boolean = QuizAccess.hasActiveSession()

    override fun cloudQuizSyncing(): Boolean = QuizConfigDocumentSync.syncing

    /** The phone flavor records and scores read-aloud; standard/guard TV builds do not. */
    override fun readAloudSupported(): Boolean = ProductTraits.isPhone
}