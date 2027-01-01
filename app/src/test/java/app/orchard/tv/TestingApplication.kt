package app.orchard.tv

import android.app.Application
import app.orchard.tv.quiz.TvQuizHost
import com.planyourtv.quiz.QuizHostHolder

/**
 * Robolectric application for :app unit tests.
 *
 * The shared quiz stores read the mode and parent-page session through [QuizHostHolder].
 * Production installs the TV host in PolicyProduct; tests need the same seam before any
 * store is touched, otherwise the stores fail explicitly with "QuizHost is not installed".
 */
class TestingApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        TvQuizHost.install(this)
        QuizHostHolder.install(TvQuizHost)
    }
}