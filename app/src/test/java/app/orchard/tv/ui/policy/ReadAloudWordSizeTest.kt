package app.orchard.tv.ui.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Read-aloud prompt sizing: phones keep the shipped width ladder, a tablet
 * only enlarges single words and short phrases, sentences stay unchanged.
 * The tablet size is capped by the card width so a long word cannot spill.
 */
class ReadAloudWordSizeTest {

    @Test
    fun phoneKeepsTheShippedWidthLadder() {
        assertEquals(32f, readAloudWordSizeSp(1, false, 412f, 2f), 0.01f)
        assertEquals(40f, readAloudWordSizeSp(1, false, 600f, 2f), 0.01f)
        assertEquals(48f, readAloudWordSizeSp(1, false, 915f, 2f), 0.01f)
        assertEquals(56f, readAloudWordSizeSp(1, false, 1200f, 2f), 0.01f)
    }

    @Test
    fun tabletWordAndPhraseGrowPastThePhoneLadder() {
        assertEquals(120f, readAloudWordSizeSp(1, true, 800f, 2f), 0.01f)
        assertEquals(96f, readAloudWordSizeSp(2, true, 800f, 2f), 0.01f)
        assertEquals(96f, readAloudWordSizeSp(3, true, 800f, 2f), 0.01f)
    }

    @Test
    fun tabletSentenceKeepsTheExistingSize() {
        assertEquals(48f, readAloudWordSizeSp(5, true, 800f, 2f), 0.01f)
        assertEquals(56f, readAloudWordSizeSp(7, true, 1200f, 2f), 0.01f)
    }

    @Test
    fun tabletLongWordShrinksInsteadOfOverflowing() {
        val widthDp = 800f
        val widthPerSp = 40f
        val size = readAloudWordSizeSp(1, true, widthDp, widthPerSp)

        assertEquals(19.2f, size, 0.01f)
        assertTrue(size * widthPerSp <= widthDp * 0.96f + 0.01f)
    }
}