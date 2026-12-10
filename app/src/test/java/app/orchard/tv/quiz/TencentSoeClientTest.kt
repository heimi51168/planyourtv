package app.orchard.tv.quiz

import com.planyourtv.quiz.ReadAloudScoreRequest
import com.planyourtv.quiz.ReadAloudScoreResult
import com.planyourtv.quiz.ScoreFailureKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A device without a saved scoring key must fail before any socket is opened;
 * the read-aloud page then tells the parent to configure it instead of showing
 * a network error or a wrong answer.
 */
class TencentSoeClientTest {
    @Test
    fun anUnconfiguredDeviceIsRejectedWithoutTouchingTheNetwork() {
        val client = TencentSoeClient(credentials = { null })

        val result = runBlocking {
            client.score(
                ReadAloudScoreRequest(
                    wav = ByteArray(64),
                    refText = "apple",
                    maxRecordSec = 8,
                    requestId = "unit-test",
                ),
            )
        }

        val failed = result as ReadAloudScoreResult.Failed
        assertEquals(ScoreFailureKind.NOT_CONFIGURED, failed.kind)
        assertFalse(failed.retryable)
    }
}