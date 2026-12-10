package app.orchard.tv.quiz

import com.planyourtv.policy.quiz.QuizAnswerKind
import com.planyourtv.policy.quiz.QuizDictationText
import com.planyourtv.policy.quiz.QuizPresentation
import com.planyourtv.policy.quiz.QuizSessionCodec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Pins the phone-only read-aloud asset to the session codec contract. The seed
 * importer decodes every item through the same function, so a broken or
 * out-of-schema item must fail here before it can reach a device.
 */
@RunWith(RobolectricTestRunner::class)
class ReadAloudSeedAssetTest {
    @Test
    fun shippedReadAloudAssetDecodesAsReadAloudItems() {
        val context = RuntimeEnvironment.getApplication()
        val raw = context.assets.open("quiz/read_aloud_bank.json")
            .bufferedReader()
            .use { it.readText() }
        val root = JSONObject(raw)
        val items = root.getJSONArray("items")
        assertEquals(1376, items.length())

        val ids = HashSet<String>(items.length())
        var words = 0
        var phrases = 0
        var sentences = 0
        for (index in 0 until items.length()) {
            val encoded = items.getJSONObject(index)
            val item = QuizSessionCodec.decodeItem(encoded.toString())
            assertNotNull("items[$index] failed to decode", item)
            item!!

            assertTrue("duplicate questionId ${item.questionId}", ids.add(item.questionId))
            assertEquals(QuizAnswerKind.READ_ALOUD, item.answerKind)
            assertEquals(QuizPresentation.READ_ALOUD, item.presentation)
            assertTrue("read-aloud item carries options", item.options.isEmpty())
            assertEquals(-1, item.answerIndex)
            assertTrue(item.answerKnown)
            assertTrue(item.answerIndices.isEmpty())
            assertEquals("REVIEW", item.scopeType)
            assertNull(item.scopeUnitNo)
            assertEquals("ENGLISH", item.scopeSubject)
            assertTrue(item.scopeTextbook in setOf("PEP", "RENJIAO"))
            assertTrue(requireNotNull(item.scopeGrade) in 3..9)
            assertTrue(requireNotNull(item.scopeSemester) in 1..2)

            val spec = requireNotNull(item.readAloud)
            assertEquals("en", spec.language)
            assertEquals(90, spec.passScore)
            assertEquals(
                "items[$index] wordPhonetics not aligned",
                QuizDictationText.letterWordCount(item.prompt),
                spec.wordPhonetics.size,
            )
            assertTrue("items[$index] has a blank word phonetic",
                spec.wordPhonetics.all { it.isNotBlank() })
            assertTrue(item.timeLimitSec >= spec.maxRecordSec + 2)
            assertTrue(item.recommendedTimeSec >= spec.maxRecordSec + 2)
            when (spec.maxRecordSec) {
                8 -> {
                    words++
                    assertEquals("easy", item.difficulty)
                }
                12 -> {
                    phrases++
                    assertEquals("medium", item.difficulty)
                }
                18 -> {
                    sentences++
                    assertEquals("hard", item.difficulty)
                }
                else -> throw AssertionError(
                    "items[$index] has unexpected maxRecordSec ${spec.maxRecordSec}",
                )
            }
        }
        assertEquals(893, words)
        assertEquals(126, phrases)
        assertEquals(357, sentences)

        val counts = root.getJSONObject("counts")
        assertEquals(1376, counts.getInt("total"))
        assertEquals(893, counts.getInt("word"))
        assertEquals(126, counts.getInt("phrase"))
        assertEquals(357, counts.getInt("sentence"))
    }
}