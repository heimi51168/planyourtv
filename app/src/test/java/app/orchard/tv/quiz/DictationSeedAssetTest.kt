package app.orchard.tv.quiz

import com.planyourtv.policy.quiz.QuizAnswerKind
import com.planyourtv.policy.quiz.QuizDictationText
import com.planyourtv.policy.quiz.QuizPresentation
import com.planyourtv.policy.quiz.QuizSessionCodec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Pins the shared English bank into the TV flavors. Gradle merges the
 * policy-quiz assets into every app flavor; dictation derives its rows from
 * this file on every shell, so a standard/guard build that lost the asset
 * would ship an empty dictation bank while reporting nothing wrong at build
 * time. The phone read-aloud parser is pinned separately in src/testPhone.
 */
@RunWith(RobolectricTestRunner::class)
class DictationSeedAssetTest {
    @Test
    fun everyShellBundlesTheSharedEnglishBank() {
        val context = RuntimeEnvironment.getApplication()
        val raw = context.assets.open("quiz/read_aloud_bank.json")
            .bufferedReader()
            .use { it.readText() }
        val root = JSONObject(raw)
        val items = root.getJSONArray("items")
        assertEquals(1376, items.length())

        var spellable = 0
        for (index in 0 until items.length()) {
            val encoded = items.getJSONObject(index)
            val item = QuizSessionCodec.decodeItem(encoded.toString())
            assertNotNull("items[$index] failed to decode", item)
            item!!
            assertEquals(QuizAnswerKind.READ_ALOUD, item.answerKind)
            assertEquals(QuizPresentation.READ_ALOUD, item.presentation)
            val spec = requireNotNull(item.readAloud)
            assertEquals(
                "items[$index] wordPhonetics not aligned",
                QuizDictationText.letterWordCount(item.prompt),
                spec.wordPhonetics.size,
            )
            assertTrue("items[$index] has a blank word phonetic",
                spec.wordPhonetics.all { it.isNotBlank() })
            if (QuizDictationText.isValidPrompt(item.prompt)) spellable++
        }
        // The derivation imports a row only when it can be spelled on the A-Z
        // keyboard; a non-spellable source row would silently shrink the bank.
        assertEquals(1376, spellable)
    }
}