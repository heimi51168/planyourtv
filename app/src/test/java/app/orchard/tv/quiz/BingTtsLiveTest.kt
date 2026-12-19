package app.orchard.tv.quiz

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live smoke test for the Edge Read Aloud client. Inert unless UXB_LIVE_TTS=1 so the
 * normal unit-test run never needs the network:
 *
 *   UXB_LIVE_TTS=1 uxb-build :app:testStandardDebugUnitTest \
 *     --tests 'app.orchard.tv.quiz.BingTtsLiveTest'
 *
 * Verifies the Sec-MS-GEC token, the WebSocket handshake and MP3 assembly against
 * the real service for both language paths and the replacement female voice.
 */
class BingTtsLiveTest {
    @Test
    fun synthesizesChineseAndEnglish() {
        assumeTrue(System.getenv("UXB_LIVE_TTS") == "1")

        val zh = BingTtsClient.synthesize("一年有几季？正确答案是四季。", "zh-CN-XiaoxiaoNeural")
        assertTrue("zh audio should be non-trivial, was ${zh.size}", zh.size > 2_000)
        assertTrue((zh[0].toInt() and 0xFF) == 0xFF)

        val xiaoyi = BingTtsClient.synthesize("第二题，请听题。", "zh-CN-XiaoyiNeural")
        assertTrue("xiaoyi audio should be non-trivial, was ${xiaoyi.size}", xiaoyi.size > 2_000)

        val en = BingTtsClient.synthesize(
            "Please write down the word: banana.",
            "en-US-JennyNeural",
        )
        assertTrue("en audio should be non-trivial, was ${en.size}", en.size > 2_000)
    }
}