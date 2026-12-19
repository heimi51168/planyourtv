package app.orchard.tv.quiz

/**
 * Sec-MS-GEC token generation for the Edge Read Aloud speech endpoint.
 *
 * Ported 1:1 from edge-tts 7.4.2 `drm.py` (`generate_sec_ms_gec_v2`). The token is derived
 * from the current time floored to a 5-minute window plus a fixed client token, hashed with
 * a modified SHA-256 variant and a custom CS64 mix. The digest is NOT the standard SHA-256,
 * so this must stay a faithful port; the fixed-timestamp vectors in `BingTtsDrmTest` pin it.
 *
 * If Microsoft starts rejecting tokens, check edge-tts for an updated `drm.py` and port the
 * delta here. Nothing here reads the network and nothing is logged.
 */
internal object BingTtsDrm {
    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val WIN_EPOCH_SECONDS = 11_644_473_600L
    private const val S_TO_TICKS = 10_000_000L
    private const val WINDOW_SECONDS = 300L
    private const val MASK = 0xFFFF_FFFFL

    private val SHA256_INITIAL = longArrayOf(
        0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL,
        0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L,
    )
    private val SHA256_STATE = longArrayOf(
        0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL,
        0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L,
    )
    private val SHA256_SCHEDULE = longArrayOf(
        0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL,
        0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L, 0xF9E70AB6L,
        0xF0C31573L, 0x7058CE4EL, 0x7188E606L, 0x00E5AB33L,
        0xD258B060L, 0x72766564L,
    )
    private val SHA256_ROUND_CONSTANTS = longArrayOf(
        0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L,
        0x3956C25BL, 0x59F111F1L, 0x923F82A4L, 0xAB1C5ED5L,
        0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L,
        0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L,
        0xE49B69C1L, 0xEFBE4786L, 0x0FC19DC6L, 0x240CA1CCL,
        0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
        0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L,
        0xC6E00BF3L, 0xD5A79147L, 0x06CA6351L, 0x14292967L,
        0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L,
        0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L,
        0xA2BFE8A1L, 0xA81A664BL, 0xC24B8B70L, 0xC76C51A3L,
        0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
        0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L,
        0x391C0CB3L, 0x4ED8AA4AL, 0x5B9CCA4FL, 0x682E6FF3L,
        0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L,
        0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L,
    )
    private const val SHA256_ADJUSTMENT = 0xC9DC06A7L
    private const val SIGMA0_ADJUSTMENT = 0x059C0B80L
    private const val SIGMA1_ADJUSTMENT = 0x000B92C0L

    private val SHA256_BLOCK_CONSTANTS: LongArray =
        SHA256_ROUND_CONSTANTS.copyOf().also { it[14] = SHA256_ADJUSTMENT }

    /** CS64 coefficient/offset pairs, interleaved. */
    private val CS64_COEFFICIENTS = longArrayOf(
        0xE82E91B1L, 0xB32700D0L,
        0x44DE24C6L, 0x88DFF51DL,
        0x3BEB65BCL, 0x29514038L,
        0xC89C5933L, 0xB328CBDFL,
        0x8D1EC211L, 0xD405B4D5L,
        0x314EF5D5L, 0x26E55F3CL,
        0xE92491B1L, 0x607801C6L,
        0xF0A5B9D5L, 0x82B2C1FBL,
        0x06064CF3L, 0xFA51A3DAL,
        0xDA79FA60L, 0x207CC464L,
        0xBED20560L, 0x3C3C74F3L,
        0x89F9C9F8L, 0xD2D14B61L,
        0x35FA38C6L, 0xBB04A2C1L,
        0xCB49E3C6L, 0xC5626167L,
    )
    private const val CS64_FACTOR = 0x82893933L
    private const val CS64_ADJUSTMENT0 = 0xF2F90B1AL
    private const val CS64_ADJUSTMENT1 = 0x0B1A0000L

    /**
     * Returns the current `Sec-MS-GEC` token: `<16 hex CS64>-<64 hex digest>`.
     * [unixMs] is injectable so tests can pin fixed vectors.
     */
    fun generateSecMsGecV2(unixMs: Long = System.currentTimeMillis()): String {
        val ticks = ((unixMs / 1000L + WIN_EPOCH_SECONDS) / WINDOW_SECONDS * WINDOW_SECONDS) *
            S_TO_TICKS
        val data = (ticks.toString() + TRUSTED_CLIENT_TOKEN).toByteArray(Charsets.US_ASCII)
        val digest = sha256Variant(data)
        val cs64 = cs64Digest(data, digest)
        return leHex(cs64[0]) + leHex(cs64[1]) + "-" + hexUpper(digest)
    }

    private fun rol16(value: Long): Long {
        val v = value and MASK
        return ((v shl 16) or (v ushr 16)) and MASK
    }

    private fun rotr32(value: Long, bits: Int): Long {
        val v = value and MASK
        return ((v ushr bits) or (v shl (32 - bits))) and MASK
    }

    /** SHA-256 small sigma zero: rotr7 ^ rotr18 ^ shr3. */
    private fun sigma0(value: Long): Long =
        rotr32(value, 7) xor rotr32(value, 18) xor ((value and MASK) ushr 3)

    /** SHA-256 small sigma one: rotr17 ^ rotr19 ^ shr10. */
    private fun sigma1(value: Long): Long =
        rotr32(value, 17) xor rotr32(value, 19) xor ((value and MASK) ushr 10)

    private fun expandSchedule(words: LongArray, firstWord: Int) {
        for (index in firstWord until 64) {
            val x = words[index - 2]
            val y = words[index - 15]
            words[index] = (sigma1(x) + words[index - 7] + sigma0(y) + words[index - 16]) and MASK
        }
    }

    /** Classic SHA-256 rounds starting at [firstRound]; the optimized unrolled form in
     * edge-tts is algebraically identical to this loop. */
    private fun rounds(
        state: LongArray,
        words: LongArray,
        firstRound: Int,
        constants: LongArray,
    ): LongArray {
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        for (index in firstRound until 64) {
            val s1 = rotr32(e, 6) xor rotr32(e, 11) xor rotr32(e, 25)
            val ch = g xor (e and (f xor g))
            val t1 = (h + s1 + ch + constants[index] + words[index]) and MASK
            val s0 = rotr32(a, 2) xor rotr32(a, 13) xor rotr32(a, 22)
            val maj = (a and b) or (c and (a or b))
            val t2 = (s0 + maj) and MASK
            h = g
            g = f
            f = e
            e = (d + t1) and MASK
            d = c
            c = b
            b = a
            a = (t1 + t2) and MASK
        }
        return longArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun bigEndianU32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    private fun readLeU32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)

    /** Precomputes the rounds-0..13 contribution for the first seven bytes. */
    private fun sha256Init(prefix: ByteArray): LongArray {
        val words = LongArray(64)
        words[14] = ((prefix[0].toLong() and 0xFF) shl 16) or
            ((prefix[1].toLong() and 0xFF) shl 8) or
            (prefix[2].toLong() and 0xFF)
        words[15] = bigEndianU32(prefix, 3)
        for (index in 16..29) {
            var value = SHA256_SCHEDULE[index - 16]
            if (index - 2 >= 14) {
                value += if (index == 16) {
                    sigma1(words[index - 2]) xor SIGMA1_ADJUSTMENT
                } else {
                    sigma1(words[index - 2])
                }
            }
            if (index - 7 >= 14) value += words[index - 7]
            if (index - 15 >= 14) {
                value += if (index == 29) {
                    sigma0(words[index - 15]) xor SIGMA0_ADJUSTMENT
                } else {
                    sigma0(words[index - 15])
                }
            }
            words[index] = value and MASK
        }
        words[30] = (
            sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14] +
                SHA256_ADJUSTMENT - SHA256_ROUND_CONSTANTS[14]
            ) and MASK
        expandSchedule(words, 31)
        val working = rounds(SHA256_STATE, words, 14, SHA256_BLOCK_CONSTANTS)
        return LongArray(8) { (SHA256_INITIAL[it] + working[it]) and MASK }
    }

    /** Modified SHA-256 over [data]; NOT equal to the standard digest. */
    private fun sha256Variant(data: ByteArray): ByteArray {
        require(data.size >= 7) { "BING_DRM_SALT" }
        val length = 57 + data.size
        val zeroPad = Math.floorMod(55 - length, 64)
        val bodySize = data.size - 7
        val padded = ByteArray(bodySize + 1 + zeroPad + 8)
        data.copyInto(padded, destinationOffset = 0, startIndex = 7, endIndex = data.size)
        padded[bodySize] = 0x80.toByte()
        val bitLength = length.toLong() * 8
        for (index in 0 until 8) {
            padded[padded.size - 1 - index] = (bitLength ushr (8 * index)).toByte()
        }
        var state = sha256Init(data.copyOfRange(0, 7))
        var offset = 0
        while (offset < padded.size) {
            val words = LongArray(64)
            for (index in 0 until 16) {
                words[index] = bigEndianU32(padded, offset + index * 4)
            }
            expandSchedule(words, 16)
            val working = rounds(state, words, 0, SHA256_ROUND_CONSTANTS)
            state = LongArray(8) { (state[it] + working[it]) and MASK }
            offset += 64
        }
        val out = ByteArray(32)
        for (index in 0 until 8) {
            out[index * 4] = (state[index] ushr 24).toByte()
            out[index * 4 + 1] = (state[index] ushr 16).toByte()
            out[index * 4 + 2] = (state[index] ushr 8).toByte()
            out[index * 4 + 3] = state[index].toByte()
        }
        return out
    }

    /** Little-endian u32 words of `0x00 + data`, zero-padded, even word count. */
    private fun wordsLe4Even(data: ByteArray): LongArray {
        val raw = ByteArray(1 + data.size)
        data.copyInto(raw, destinationOffset = 1)
        val wordCount = (raw.size + 3) / 4
        val words = LongArray(if (wordCount % 2 == 0) wordCount else wordCount + 1)
        val padded = raw.copyOf(wordCount * 4)
        for (index in 0 until wordCount) {
            words[index] = readLeU32(padded, index * 4)
        }
        return words
    }

    private fun cs64Digest(data: ByteArray, digest: ByteArray): LongArray {
        val keyA = readLeU32(digest, 0) or 1L
        val keyB = readLeU32(digest, 4) or 1L
        val factors = longArrayOf((keyA * CS64_FACTOR) and MASK, (keyB * CS64_FACTOR) and MASK)
        val pairCount = CS64_COEFFICIENTS.size / 2
        val words = wordsLe4Even(data)
        val terms = LongArray(pairCount + words.size)
        val offsets = LongArray(pairCount + words.size)
        for (index in 0 until pairCount) {
            terms[index] = (CS64_COEFFICIENTS[index * 2] * factors[index % 2]) and MASK
            offsets[index] = CS64_COEFFICIENTS[index * 2 + 1]
        }
        for ((index, word) in words.withIndex()) {
            val slot = pairCount + index
            var term = word * (if (index % 2 == 0) keyA else keyB)
            var offset = rol16(word) * (if (index % 2 == 0) 0xEF0569FBL else 0xC31713DBL)
            if (index == 0) {
                term += CS64_ADJUSTMENT0 * factors[0]
                offset += CS64_ADJUSTMENT1
            }
            terms[slot] = term and MASK
            offsets[slot] = offset and MASK
        }
        var swapAcc = 0L
        var swapLast = 0L
        var state = 0L
        var acc = 0L
        var index = 0
        while (index < terms.size) {
            val x = terms[index]
            val y = terms[index + 1]
            var t = rol16((offsets[index] + x) and MASK)
            var q = (t * 0x76F50F34L) and MASK
            val mixed = (((rol16(q) * 0xC3EFEA97L) + q) and MASK)
            swapAcc = (swapAcc + mixed) and MASK
            t = rol16((offsets[index + 1] + y) and MASK)
            q = (t * 0x1881CE3CL) and MASK
            swapLast = (rol16(q) * 0x35BD1EC9L + q) and MASK
            swapAcc = (swapAcc + swapLast) and MASK

            state = (state * keyA + x) and MASK
            state = (rol16(state) * 0xCF98B111L) and MASK
            state = (rol16(state) * 0x87085B9FL) and MASK
            state = (rol16(state) * 0x12CEB96DL) and MASK
            state = (rol16(state) * 0x257E1D83L) and MASK
            acc += state
            t = (state * keyB + y) and MASK
            t = (rol16(t) * 0xA27416F5L) and MASK
            t = (rol16(t) * 0xD38396FFL) and MASK
            state = (rol16((rol16(t) * 0x7C932B89L) and MASK) * 0xBFA49F69L) and MASK
            acc = (acc + state) and MASK
            index += 2
        }
        return longArrayOf(swapLast xor state, swapAcc xor acc)
    }

    /** Little-endian byte order of one u32 as 8 uppercase hex chars. */
    private fun leHex(value: Long): String {
        val chars = CharArray(8)
        for (index in 0 until 4) {
            val byte = (value ushr (8 * index)) and 0xFF
            chars[index * 2] = HEX[(byte ushr 4).toInt()]
            chars[index * 2 + 1] = HEX[(byte and 0xF).toInt()]
        }
        return chars.concatToString()
    }

    private fun hexUpper(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (index in bytes.indices) {
            val value = bytes[index].toInt() and 0xFF
            chars[index * 2] = HEX[value ushr 4]
            chars[index * 2 + 1] = HEX[value and 0xF]
        }
        return chars.concatToString()
    }

    private const val HEX = "0123456789ABCDEF"
}