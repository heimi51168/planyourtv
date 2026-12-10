package app.orchard.tv.quiz

import app.orchard.tv.ui.policy.phoneticBreakdown
import app.orchard.tv.ui.policy.readAloudPhonemeHints
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Pins the 发音小技巧 derivation to the shipped bank: every phonetic must
 * tokenize with the curated IPA table, so a new item can never silently drop
 * its tips on the feedback page.
 */
@RunWith(RobolectricTestRunner::class)
class ReadAloudTipsTest {
    @Test
    fun tokenizerSplitsDiphthongsAndSkipsMarks() {
        assertEquals(listOf("ð", "e", "n"), phoneticBreakdown("/ðen/").tokens)
        assertTrue(phoneticBreakdown("/ðen/").unknown.isEmpty())

        assertEquals(
            listOf("ɡ", "r", "æ", "n", "m", "ɑː"),
            phoneticBreakdown("/'ɡrænmɑː/").tokens,
        )
        assertEquals(
            listOf("k", "ə", "n", "æ"),
            phoneticBreakdown("/kən, kæn/").tokens,
        )
        assertTrue(phoneticBreakdown("/ɪə(r)/").tokens.containsAll(listOf("ɪə", "r")))
    }

    @Test
    fun hintsArePrioritizedAndCapped() {
        val hints = readAloudPhonemeHints("/ðen/")
        assertEquals(3, hints.size)
        assertTrue(hints.first().startsWith("ð"))

        val single = readAloudPhonemeHints("/e/")
        assertEquals(1, single.size)
    }

    @Test
    fun shippedBankHasNoUnmappedPhoneticSymbols() {
        val context = RuntimeEnvironment.getApplication()
        val raw = context.assets.open("quiz/read_aloud_bank.json")
            .bufferedReader()
            .use { it.readText() }
        val items = JSONObject(raw).getJSONArray("items")

        var blank = 0
        var scored = 0
        for (index in 0 until items.length()) {
            val encoded = items.getJSONObject(index)
            val phonetic = encoded.getJSONObject("readAloud").optString("phonetic", "")
            if (phonetic.isBlank()) {
                blank++
                continue
            }
            scored++
            val breakdown = phoneticBreakdown(phonetic)
            assertTrue(
                "items[$index] ${encoded.getString("prompt")} has unmapped IPA " +
                    "${breakdown.unknown} in $phonetic",
                breakdown.unknown.isEmpty(),
            )
            assertTrue(
                "items[$index] ${encoded.getString("prompt")} produced no tips",
                readAloudPhonemeHints(phonetic).isNotEmpty(),
            )
        }
        // Words and phrases keep a sentence-level phonetic for tips. MEDIUM
        // phrases and HARD sentences carry per-word phonetics instead; their
        // sentence-level phonetic stays empty, so no tips are expected.
        assertEquals(401, blank)
        assertEquals(975, scored)
    }
}