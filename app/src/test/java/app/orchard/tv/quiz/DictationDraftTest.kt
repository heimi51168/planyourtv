package app.orchard.tv.quiz

import com.planyourtv.policy.quiz.DictationToken
import com.planyourtv.policy.quiz.QuizDictationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the answer page's typing model: one slot per letter in answer order,
 * fixed punctuation never typed, the space key only moving the cursor on a
 * multi-word prompt, and backspace removing the last visible letter even when
 * gaps were skipped.
 */
class DictationDraftTest {
    @Test
    fun slotsIndexOnlyTheLettersAndKeepPunctuationFixed() {
        val draft = DictationDraft("T-shirt")

        assertEquals(1, draft.words.size)
        val tokens = draft.words.single().tokens
        assertEquals(6, tokens.count { it is DictationToken.Letter })
        assertEquals("-", tokens.filterIsInstance<DictationToken.Fixed>().single().text)
        assertEquals(6, draft.letterCount)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), tokens.filterIsInstance<DictationToken.Letter>().map { it.index })
    }

    @Test
    fun typingFillsSlotsInOrderAndBuildsTheSpelling() {
        val draft = DictationDraft("apple").typeLetter('a').typeLetter('p').typeLetter('p')

        assertEquals(3, draft.cursor)
        assertEquals("app", draft.answer())
        assertFalse(draft.isComplete())

        val complete = draft.typeLetter('l').typeLetter('e')
        assertTrue(complete.isComplete())
        assertEquals("apple", complete.answer())
        assertTrue(QuizDictationText.isMatch("apple", complete.answer()))
    }

    @Test
    fun uppercaseIsStoredLowercaseAndDigitsOrPunctuationAreRefused() {
        val draft = DictationDraft("apple")

        assertSame(draft, draft.typeLetter('1'))
        assertSame(draft, draft.typeLetter('-'))
        assertSame(draft, draft.typeLetter(' '))
        val typed = draft.typeLetter('A')
        assertEquals('a', typed.letterAt(0))
        assertEquals("a", typed.answer())
    }

    @Test
    fun typingPastTheLastSlotChangesNothing() {
        var draft = DictationDraft("ab")
        repeat(4) { draft = draft.typeLetter('x') }

        assertEquals(2, draft.cursor)
        assertEquals("xx", draft.answer())
    }

    @Test
    fun backspaceRemovesTheLastVisibleLetterAndParksOnItsSlot() {
        val draft = DictationDraft("apple").typeLetter('a').typeLetter('p').backspace()

        assertEquals(1, draft.cursor)
        assertEquals("a", draft.answer())
        assertNull(draft.letterAt(1))
    }

    @Test
    fun backspaceCrossesASkippedGapToDeleteThePreviousWord() {
        // "ice cream": typing only "i" and jumping leaves slots 1-2 blank, so
        // deleting the first letter of "cream" must find the 'i' behind them.
        var draft = DictationDraft("ice cream")
        draft = draft.typeLetter('i').jumpToNextWord()
        draft = draft.typeLetter('c')
        assertEquals("ic", draft.answer())

        val deleted = draft.backspace()
        assertEquals("i", deleted.answer())
        assertEquals(3, deleted.cursor)
        assertEquals('i', deleted.letterAt(0))

        val crossed = deleted.backspace()
        assertEquals("", crossed.answer())
        assertEquals(0, crossed.cursor)
    }

    @Test
    fun spaceJumpsToTheNextWordOnlyOnMultiWordPrompts() {
        val single = DictationDraft("apple").typeLetter('a')
        assertSame(single, single.jumpToNextWord())

        val phrase = DictationDraft("ice cream").typeLetter('i')
        val jumped = phrase.jumpToNextWord()
        assertEquals(3, jumped.cursor)
        assertEquals("i", jumped.answer())

        // Already at the next word's first slot: no second jump.
        assertSame(jumped, jumped.jumpToNextWord())
    }

    @Test
    fun spaceDoesNothingOnTheLastWordOrAfterTypingEverySlot() {
        var draft = DictationDraft("ice cream")
        draft = draft.typeLetter('i').typeLetter('c').typeLetter('e')
        assertEquals(3, draft.cursor)
        // The cursor auto-advanced into the last word; space has nowhere to go.
        assertSame(draft, draft.jumpToNextWord())

        var full = DictationDraft("ab cd")
        listOf('a', 'b', 'c', 'd').forEach { full = full.typeLetter(it) }
        assertTrue(full.isComplete())
        assertSame(full, full.jumpToNextWord())
    }

    @Test
    fun aCompletedSpellingMatchesRegardlessOfTheInvisibleSpace() {
        var draft = DictationDraft("ice cream")
        draft = draft.typeLetter('i').typeLetter('c').typeLetter('e')
        draft = draft.jumpToNextWord()
        draft = draft.typeLetter('c').typeLetter('r').typeLetter('e').typeLetter('a').typeLetter('m')

        assertEquals("icecream", draft.answer())
        assertTrue(QuizDictationText.isMatch("ice cream", draft.answer()))
        assertFalse(QuizDictationText.isMatch("ice dream", draft.answer()))
    }

    @Test
    fun clearReturnsAnEmptyDraftAndIsIdempotent() {
        val cleared = DictationDraft("apple").typeLetter('a').typeLetter('p').clear()

        assertEquals(0, cleared.cursor)
        assertEquals("", cleared.answer())
        assertFalse(cleared.hasInput())
        assertSame(cleared, cleared.clear())
    }

    @Test
    fun movingTheCaretWalksVisibleSlotsAndNeverJumpsBackwardsAtTheEnd() {
        var draft = DictationDraft("apple")
        listOf('a', 'p', 'p', 'l', 'e').forEach { draft = draft.typeLetter(it) }
        assertEquals(5, draft.cursor)

        // Past the final slot: Right is a no-op, Left lands on the last letter.
        assertSame(draft, draft.moveCursor(1))
        val backOnLine = draft.moveCursor(-1)
        assertEquals(4, backOnLine.cursor)
        // A visible caret clamps normally in both directions.
        assertEquals(0, backOnLine.moveCursor(-99).cursor)
        assertEquals(4, backOnLine.moveCursor(99).cursor)
        assertEquals("apple", backOnLine.moveCursor(-2).answer())
    }

    @Test
    fun tappingASlotParksTheCaretAndTypingOverwritesThatSlot() {
        val typed = DictationDraft("apple").typeLetter('a').typeLetter('p').typeLetter('p')
        val parked = typed.setCursor(1)

        assertEquals(1, parked.cursor)
        assertEquals("app", parked.answer())

        val overwritten = parked.typeLetter('x')
        assertEquals("axp", overwritten.answer())
        assertEquals(2, overwritten.cursor)
    }

    @Test
    fun backspaceFromAParkedCaretDeletesTheLetterBeforeIt() {
        var draft = DictationDraft("apple")
        listOf('a', 'p', 'p', 'l', 'e').forEach { draft = draft.typeLetter(it) }

        val edited = draft.setCursor(3).backspace()
        assertEquals(2, edited.cursor)
        assertEquals("aple", edited.answer())
    }

    @Test
    fun letterIndexInWordResetsAtEveryWordAndIgnoresPunctuation() {
        val draft = DictationDraft("ice cream")

        assertEquals(0, draft.letterIndexInWord(0))
        assertEquals(1, draft.letterIndexInWord(1))
        assertEquals(2, draft.letterIndexInWord(2))
        // "cream" starts on the fourth answer slot and starts its own pitch ladder.
        assertEquals(0, draft.letterIndexInWord(3))
        assertEquals(4, draft.letterIndexInWord(7))
        // A slot the draft does not draw still answers a safe root note.
        assertEquals(0, draft.letterIndexInWord(99))
    }
}