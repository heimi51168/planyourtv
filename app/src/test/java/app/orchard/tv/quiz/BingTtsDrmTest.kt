package app.orchard.tv.quiz

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the Sec-MS-GEC v2 port to tokens produced by edge-tts 7.4.2 from the same
 * timestamps. Any drift here means the token no longer matches the service.
 */
class BingTtsDrmTest {
    @Test
    fun matchesEdgeTtsVectors() {
        val cases = mapOf(
            // 2026-01-01T00:00:00Z
            1767225600000L to
                "723A6EBC411B23BB-214991EA6B1E401F3D777A699DDDEE75E29740EA7A5DCD1007366FA1090DD267",
            // 2026-06-15T12:34:56Z
            1781526896000L to
                "0DEC16CAC9AFFB02-D3A77BB26C5DBCC67A40CDFB359E2EA641B136D5ECB66A5F830E09DF905A3D63",
            // 2026-12-17T00:00:00Z
            1797465600000L to
                "667E8C0B48FE9FDC-A78ED25DBE2EB35E0BFEDEC8C667FDC3DDDD350F5908F6A7D7272EDBDDD1E13F",
            // 2026-12-17T00:05:00Z
            1797465900000L to
                "52B574D12E38BBDB-3E0AC22D0AB10B94EC0A95DD4958C8ACD499976CB930A9523686D6FAA1B57CBC",
        )
        for ((unixMs, expected) in cases) {
            assertEquals("token for $unixMs", expected, BingTtsDrm.generateSecMsGecV2(unixMs))
        }
    }

    @Test
    fun floorsToTheFiveMinuteWindow() {
        val start = BingTtsDrm.generateSecMsGecV2(1797465600000L)
        // 00:04:59.999 still belongs to the 00:00 window...
        assertEquals(start, BingTtsDrm.generateSecMsGecV2(1797465899999L))
        // ...while 00:05:00 and 00:07:30.123 share the next one.
        assertEquals(
            BingTtsDrm.generateSecMsGecV2(1797465900000L),
            BingTtsDrm.generateSecMsGecV2(1797466050123L),
        )
        assertEquals(
            "667E8C0B48FE9FDC-A78ED25DBE2EB35E0BFEDEC8C667FDC3DDDD350F5908F6A7D7272EDBDDD1E13F",
            start,
        )
    }

    @Test
    fun tokenShapeIsStable() {
        val token = BingTtsDrm.generateSecMsGecV2(1797465600000L)
        assertEquals(81, token.length)
        assertEquals('-', token[16])
        assertEquals(16, token.substring(0, 16).count { it in "0123456789ABCDEF" })
        assertEquals(64, token.substring(17).count { it in "0123456789ABCDEF" })
    }
}