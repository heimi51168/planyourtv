package app.orchard.tv.quiz

import com.planyourtv.policy.quiz.PinyinSpan
import com.planyourtv.policy.quiz.QuizItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Option pinyin is aligned by index with [QuizItem.options]. The display
 * shuffle must move the annotation with its option, or a child would read the
 * pinyin of a different answer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class QuizOptionPinyinShuffleTest {
    @Test
    fun shuffleKeepsEveryAnnotationWithItsOption() {
        val item = annotatedItem()

        val shuffled = requireNotNull(QuizChallenge.shuffleOptions(listOf(item)).single())

        assertEquals(3, shuffled.options.size)
        assertEquals(3, shuffled.optionPinyin.size)
        assertEquals(3, shuffled.optionOrder.size)
        shuffled.options.indices.forEach { display ->
            val published = shuffled.optionOrder[display]
            assertEquals(item.options[published], shuffled.options[display])
            assertEquals(
                item.optionPinyin[published],
                shuffled.optionPinyin[display],
            )
            assertEquals(
                READING[shuffled.options[display]],
                shuffled.optionPinyin[display].single().pinyin,
            )
        }
        // The published answer still maps to the displayed option.
        assertTrue(shuffled.answerIndex in shuffled.options.indices)
        assertEquals("八", shuffled.options[shuffled.answerIndex])
    }

    @Test
    fun shuffleDropsAnnotationsThatDoNotMatchTheOptionCount() {
        val item = annotatedItem().copy(
            optionPinyin = listOf(listOf(PinyinSpan(0, "sān"))),
        )

        val shuffled = requireNotNull(QuizChallenge.shuffleOptions(listOf(item)).single())

        assertTrue(shuffled.optionPinyin.isEmpty())
        assertEquals(3, shuffled.options.size)
    }

    private fun annotatedItem(): QuizItem = QuizItem(
        questionId = "pinyin-0001",
        prompt = "选出三",
        options = listOf("三", "五", "八"),
        answerIndex = 2,
        promptPinyin = listOf(PinyinSpan(2, "sān")),
        optionPinyin = listOf(
            listOf(PinyinSpan(0, "sān")),
            listOf(PinyinSpan(0, "wǔ")),
            listOf(PinyinSpan(0, "bā")),
        ),
    )

    private companion object {
        val READING = mapOf("三" to "sān", "五" to "wǔ", "八" to "bā")
    }
}