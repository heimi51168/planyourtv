package app.orchard.tv.ui.policy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.ProductTraits
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import com.planyourtv.policy.quiz.QuizDictationText

/**
 * Read-aloud word pairing copied from the dictation question: every word owns
 * its phonetic underneath, the words wrap between pairs, and the word/hint
 * sizes follow the window width. This serves both the answering page (the
 * phonetic is the reading hint before recording) and the feedback page.
 *
 * A word without data simply has no hint. The block never falls back to the
 * sentence-level phonetic, never shows "暂无音标", and never moves a reading
 * under an arbitrary word.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadAloudWordPairs(
    prompt: String,
    phonetic: String,
    wordPhonetics: List<String>,
    modifier: Modifier = Modifier,
    wordColor: Color = Palette.Label,
    // The read-aloud question card centers its prompt on every phone/tablet
    // orientation; the feedback page keeps the shipped start-aligned block.
    center: Boolean = false,
    // A centered phone prompt fills the card like a flashcard; the feedback
    // page keeps the original width ladder. A tablet already fits its own
    // sizing branch.
    fillPhone: Boolean = false,
) {
    val words = remember(prompt) {
        prompt.trim().split(WHITESPACE).filter { it.isNotEmpty() }
    }
    if (words.isEmpty()) return
    val slots = remember(prompt) { QuizDictationText.slots(prompt) }
    val hints = remember(prompt, phonetic, wordPhonetics) {
        QuizDictationText.wordHints(slots, phonetic, wordPhonetics)
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // Phone portrait keeps one pair compact enough to read; a phone in
        // landscape and a pad get progressively larger words and readings.
        // The pair block itself wraps, so all three orientations share one rule.
        // A tablet reuses this exact renderer but may grow a single word or a
        // short phrase past the phone ladder; sentences keep the ladder
        // unchanged (2026-12-10 user rule).
        val isPad = ProductTraits.isPhone && phoneIsTablet()
        val wordWidthsPerSp = remember(words, measurer, density) {
            words.map { word ->
                measurer.measure(
                    AnnotatedString(word),
                    style = Type.Headline.copy(fontSize = 100.sp),
                    softWrap = false,
                    maxLines = 1,
                ).size.width / density.density / 100f
            }
        }
        val widestWordWidthPerSp = wordWidthsPerSp.maxOrNull() ?: 0f
        val lineWidthPerSp = wordWidthsPerSp.sum()
        val wordSize = readAloudWordSizeSp(
            wordCount = words.size,
            isPad = isPad,
            maxWidthDp = maxWidth.value,
            widestWordWidthPerSp = widestWordWidthPerSp,
            fillPhone = fillPhone,
            lineWidthPerSp = lineWidthPerSp,
        ).sp
        val hintSize = (wordSize.value * 0.60f).coerceIn(20f, 36f).sp
        val wordStyle = Type.Headline.copy(fontSize = wordSize, color = wordColor)
        val hintStyle = Type.Body.copy(
            fontSize = hintSize,
            color = Palette.Orange,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (center) {
                Arrangement.spacedBy(PairGapDp.dp, Alignment.CenterHorizontally)
            } else {
                Arrangement.spacedBy(PairGapDp.dp)
            },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            words.forEachIndexed { index, word ->
                // In the centered prompt each pair centers its reading under
                // the word; the feedback block keeps the shipped left edge.
                Column(
                    horizontalAlignment = if (center) {
                        Alignment.CenterHorizontally
                    } else {
                        Alignment.Start
                    },
                ) {
                    BasicText(
                        word,
                        style = wordStyle,
                        softWrap = false,
                        maxLines = 1,
                    )
                    val hint = hints.getOrNull(index)?.takeIf { it.isNotBlank() }
                    if (hint != null) {
                        Spacer(Modifier.height(2.dp))
                        BasicText(
                            hint,
                            style = hintStyle,
                            maxLines = 2,
                        )
                    }
                }
            }
        }
    }
}

private val WHITESPACE = Regex("\\s+")

/** Gap between prompt word pairs; shared by the FlowRow and the phone fit. */
private const val PairGapDp = 18f

/** A centered phone prompt grows a single word or short phrase like a flashcard. */
private const val PhoneWordMaxSp = 72f
private const val PhonePhraseMaxSp = 52f
private const val PhoneMinSp = 24f
private const val PhoneWidthSafety = 0.96f

/** A tablet's read-aloud ceilings: a single word may grow past the phone ladder. */
private const val PadWordMaxSp = 120f
private const val PadPhraseMaxSp = 96f
private const val PadMinSp = 24f
private const val PadPhraseWordLimit = 3
private const val PadWidthSafety = 0.96f

/**
 * Read-aloud word size for the current window. Phones keep the exact width
 * ladder this page shipped with. A tablet only enlarges a single word or a
 * short phrase; a sentence (four or more words) stays on the same ladder.
 * The tablet size is the largest that keeps the widest word inside the card,
 * capped per content kind, so a long word shrinks instead of overflowing.
 * The returned value is sp.
 */
internal fun readAloudWordSizeSp(
    wordCount: Int,
    isPad: Boolean,
    maxWidthDp: Float,
    widestWordWidthPerSp: Float,
    fillPhone: Boolean = false,
    lineWidthPerSp: Float = 0f,
): Float {
    val base = when {
        maxWidthDp >= 1000f -> 56f
        maxWidthDp >= 760f -> 48f
        maxWidthDp >= 560f -> 40f
        else -> 32f
    }
    if (isPad) {
        if (wordCount > PadPhraseWordLimit) return base
        val cap = if (wordCount == 1) PadWordMaxSp else PadPhraseMaxSp
        val fitted = if (maxWidthDp > 0f && widestWordWidthPerSp > 0f) {
            maxWidthDp * PadWidthSafety / widestWordWidthPerSp
        } else {
            cap
        }
        // A pathological long word may need to go below the readable floor; it
        // must still fit rather than spill out of the card.
        return if (fitted >= PadMinSp) minOf(fitted, cap) else fitted
    }
    if (!fillPhone || wordCount > PadPhraseWordLimit) return base
    // Phone portrait: a single word or short phrase is a flashcard, sized so
    // the whole phrase sits on one line inside the card, capped for the
    // content kind. Sentences keep the width ladder above.
    val cap = if (wordCount == 1) PhoneWordMaxSp else PhonePhraseMaxSp
    val widthPerSp = if (wordCount == 1) widestWordWidthPerSp else lineWidthPerSp
    if (maxWidthDp <= 0f || widthPerSp <= 0f) return cap
    val fitted = (maxWidthDp * PhoneWidthSafety - PairGapDp * (wordCount - 1)) / widthPerSp
    return if (fitted >= PhoneMinSp) minOf(fitted, cap) else fitted
}