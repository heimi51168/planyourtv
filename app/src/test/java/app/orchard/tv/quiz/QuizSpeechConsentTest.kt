package app.orchard.tv.quiz

import com.planyourtv.policy.TvStore
import com.planyourtv.quiz.*
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class QuizSpeechConsentTest {
    private val speechKey = "quiz.speechSettings"
    private val noticeKey = "quiz.speechNoticeVersion"

    @Before
    fun setUp() {
        TvStore.init(RuntimeEnvironment.getApplication())
        TvStore.remove(speechKey)
        TvStore.remove(noticeKey)
        TvStore.sync()
    }

    @Test
    fun freshInstallNeedsTheNoticeBecauseBingIsOnByDefault() {
        assertFalse(QuizSessionStore.speechNoticeAccepted())
        assertTrue(QuizSessionStore.speechConsentNeeded())
    }

    @Test
    fun acceptingTheNoticeStopsAskingOnLaterEnables() {
        QuizSessionStore.acceptSpeechNotice()
        assertTrue(QuizSessionStore.speechNoticeAccepted())
        assertFalse(QuizSessionStore.speechConsentNeeded())
    }

    @Test
    fun aSavedDeepSeekChoiceNeedsNoBingNotice() {
        QuizSessionStore.saveSpeechSettings(
            QuizSpeechSettings(source = QuizSpeechSource.DEEPSEEK),
        )
        assertFalse(QuizSessionStore.speechNoticeAccepted())
        assertFalse(QuizSessionStore.speechConsentNeeded())
    }

    @Test
    fun automaticReadingOffStillNeedsTheBingNoticeForManualReads() {
        // The TV's read icon can replay a page even after automatic reading was
        // stopped, and that replay sends the same text to Bing.
        QuizSessionStore.saveSpeechSettings(QuizSpeechSettings(enabled = false))
        assertFalse(QuizSessionStore.speechNoticeAccepted())
        assertTrue(QuizSessionStore.speechConsentNeeded())
    }

    @Test
    fun lastToggleWinsAndPausedReadingStillAllowsManualReplay() {
        assertTrue(QuizSessionStore.loadSpeechSettings().enabled)

        // Stop on the quiz page: later pages stay silent, but the read icon can
        // still replay the current page.
        assertTrue(QuizSessionStore.setSpeechAutoRead(false))
        val paused = QuizSessionStore.loadSpeechSettings()
        assertFalse(paused.enabled)
        assertFalse(paused.active)
        assertTrue(paused.manualActive)

        // Read is the last toggle: later pages resume automatic reading.
        assertTrue(QuizSessionStore.setSpeechAutoRead(true))
        assertTrue(QuizSessionStore.loadSpeechSettings().enabled)
    }

    @Test
    fun allContentPartsOffNeedsNoBingNotice() {
        QuizSessionStore.saveSpeechSettings(
            QuizSpeechSettings(readPrompt = false, readOptions = false, readAnswer = false),
        )
        assertFalse(QuizSessionStore.speechConsentNeeded())
    }

    @Test
    fun anUninitializedRecordReadsNothingSoNeedsNoNotice() {
        QuizSessionStore.saveSpeechSettings(QuizSpeechSettings(initialized = false))
        assertFalse(QuizSessionStore.speechConsentNeeded())
    }
}