package com.planyourtv.quiz

import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.TvStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The default local speech source is a shell capability: TV keeps Bing, the phone shell picks
 * its on-device system voice when the host reports one. A saved parent choice always wins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class QuizSpeechDefaultSourceTest {
    private val speechKey = "quiz.speechSettings"
    private val noticeKey = "quiz.speechNoticeVersion"

    private object PhoneBuiltinHost : QuizHost {
        override fun mode(): PolicyMode = PolicyMode.LOCAL
        override fun parentPageInUse(): Boolean = false
        override fun defaultSpeechSource(): QuizSpeechSource = QuizSpeechSource.BUILTIN
    }

    @Before
    fun setUp() {
        TvStore.init(RuntimeEnvironment.getApplication())
        TvStore.remove(speechKey)
        TvStore.remove(noticeKey)
        TvStore.sync()
        QuizHostHolder.install(QuizTestHost)
    }

    @After
    fun tearDown() {
        QuizHostHolder.install(QuizTestHost)
        TvStore.remove(speechKey)
        TvStore.remove(noticeKey)
        TvStore.sync()
    }

    @Test
    fun tvHostKeepsBingAndNeedsTheNotice() {
        val settings = QuizSessionStore.loadSpeechSettings()
        assertEquals(QuizSpeechSource.BING, settings.source)
        assertTrue(settings.active)
        assertTrue(QuizSessionStore.speechConsentNeeded())
    }

    @Test
    fun phoneHostDefaultsToBuiltinWithoutASavedRecord() {
        QuizHostHolder.install(PhoneBuiltinHost)
        val settings = QuizSessionStore.loadSpeechSettings()
        assertEquals(QuizSpeechSource.BUILTIN, settings.source)
        assertTrue(settings.active)
        assertFalse(QuizSessionStore.speechConsentNeeded())
    }

    @Test
    fun savedChoiceWinsOverThePhoneDefault() {
        QuizHostHolder.install(PhoneBuiltinHost)
        QuizSessionStore.saveSpeechSettings(QuizSpeechSettings(source = QuizSpeechSource.BING))
        assertEquals(QuizSpeechSource.BING, QuizSessionStore.loadSpeechSettings().source)
        assertTrue(QuizSessionStore.speechConsentNeeded())

        QuizSessionStore.saveSpeechSettings(QuizSpeechSettings(source = QuizSpeechSource.DEEPSEEK))
        assertEquals(QuizSpeechSource.DEEPSEEK, QuizSessionStore.loadSpeechSettings().source)
    }

    @Test
    fun legacyRecordWithoutSourceFollowsThePhoneDefault() {
        QuizHostHolder.install(PhoneBuiltinHost)
        val legacy = JSONObject()
            .put("initialized", true)
            .put("enabled", true)
            .put("readPrompt", true)
            .put("readOptions", true)
            .put("readAnswer", true)
        TvStore.putString(speechKey, legacy.toString())
        assertEquals(QuizSpeechSource.BUILTIN, QuizSessionStore.loadSpeechSettings().source)
    }

    @Test
    fun unknownSourceInARecordFallsBackToTheShellDefault() {
        QuizHostHolder.install(PhoneBuiltinHost)
        TvStore.putString(speechKey, JSONObject().put("source", "other").toString())
        assertEquals(QuizSpeechSource.BUILTIN, QuizSessionStore.loadSpeechSettings().source)
    }
}
