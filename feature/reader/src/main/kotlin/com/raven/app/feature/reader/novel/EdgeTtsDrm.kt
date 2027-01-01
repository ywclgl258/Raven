package com.raven.app.feature.reader.novel

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/**
 * Generates Microsoft Edge Read Aloud `Sec-MS-GEC` v2 tokens (`<16 UPPER HEX>-<64 UPPER HEX>`).
 *
 * Uses explicit 32-bit unsigned masking so JVM and Android ART produce identical digests.
 */
internal object EdgeTtsDrm {
    private const val WIN_EPOCH_SECONDS = 11_644_473_600L
    private const val U32_MASK = 0xFFFFFFFFL

    private val sha256Initial = intArrayOf(
        0x6A09E667, 0xBB67AE85.toInt(), 0x3C6EF372, 0xA54FF53A.toInt(),
        0x510E527F, 0x9B05688C.toInt(), 0x1F83D9AB, 0x5BE0CD19,
    )

    private val sha256State = intArrayOf(
        0xFD9FBEA2.toInt(), 0x91243CE7.toInt(), 0xBE499094.toInt(), 0xCD2E1E0A.toInt(),
        0x6C006F49, 0x04BD35AB, 0xFEB0A7E4.toInt(), 0x03EFFBD2,
    )

    private val sha256Schedule = intArrayOf(
        0xEB24BF9E.toInt(), 0x1558691F, 0xA0C09EE2.toInt(), 0x0CFA32BA,
        0xA622EE8C.toInt(), 0xD1DD9491.toInt(), 0xC0DD25A0.toInt(), 0xF9E70AB6.toInt(),
        0xF0C31573.toInt(), 0x7058CE4E, 0x7188E606, 0x00E5AB33,
        0xD258B060.toInt(), 0x72766564,
    )

    private val sha256RoundConstants = intArrayOf(
        0x428A2F98, 0x71374491, 0xB5C0FBCF.toInt(), 0xE9B5DBA5.toInt(),
        0x3956C25B, 0x59F111F1, 0x923F82A4.toInt(), 0xAB1C5ED5.toInt(),
        0xD807AA98.toInt(), 0x12835B01, 0x243185BE, 0x550C7DC3,
        0x72BE5D74, 0x80DEB1FE.toInt(), 0x9BDC06A7.toInt(), 0xC19BF174.toInt(),
        0xE49B69C1.toInt(), 0xEFBE4786.toInt(), 0x0FC19DC6, 0x240CA1CC,
        0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
        0x983E5152.toInt(), 0xA831C66D.toInt(), 0xB00327C8.toInt(), 0xBF597FC7.toInt(),
        0xC6E00BF3.toInt(), 0xD5A79147.toInt(), 0x06CA6351, 0x14292967,
        0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13,
        0x650A7354, 0x766A0ABB, 0x81C2C92E.toInt(), 0x92722C85.toInt(),
        0xA2BFE8A1.toInt(), 0xA81A664B.toInt(), 0xC24B8B70.toInt(), 0xC76C51A3.toInt(),
        0xD192E819.toInt(), 0xD6990624.toInt(), 0xF40E3585.toInt(), 0x106AA070,
        0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5,
        0x391C0CB3, 0x4ED8AA4A, 0x5B9CCA4F, 0x682E6FF3,
        0x748F82EE, 0x78A5636F, 0x84C87814.toInt(), 0x8CC70208.toInt(),
        0x90BEFFFA.toInt(), 0xA4506CEB.toInt(), 0xBEF9A3F7.toInt(), 0xC67178F2.toInt(),
    )

    private const val SHA256_ADJUSTMENT = 0xC9DC06A7.toInt()
    private const val SHA256_SIGMA0_ADJUSTMENT = 0x059C0B80
    private const val SHA256_SIGMA1_ADJUSTMENT = 0x000B92C0

    private val sha256BlockConstants = IntArray(64) { index ->
        if (index == 14) SHA256_ADJUSTMENT else sha256RoundConstants[index]
    }

    private val cs64First = longArrayOf(
        0xE82E91B1L, 0x44DE24C6L, 0x3BEB65BCL, 0xC89C5933L,
        0x8D1EC211L, 0x314EF5D5L, 0xE92491B1L, 0xF0A5B9D5L,
        0x06064CF3L, 0xDA79FA60L, 0xBED20560L, 0x89F9C9F8L,
        0x35FA38C6L, 0xCB49E3C6L,
    )
    private val cs64Second = longArrayOf(
        0xB32700D0L, 0x88DFF51DL, 0x29514038L, 0xB328CBDFL,
        0xD405B4D5L, 0x26E55F3CL, 0x607801C6L, 0x82B2C1FBL,
        0xFA51A3DAL, 0x207CC464L, 0x3C3C74F3L, 0xD2D14B61L,
        0xBB04A2C1L, 0xC5626167L,
    )

    private const val CS64_FACTOR = 0x82893933L
    private const val CS64_ADJUSTMENT0 = 0xF2F90B1AL
    private const val CS64_ADJUSTMENT1 = 0x0B1A0000L

    private fun rotr32(value: Int, shift: Int): Int =
        (value ushr shift) or (value shl (32 - shift))

    private fun rol16(value: Long): Long {
        val v = value and U32_MASK
        return ((v shl 16) or (v ushr 16)) and U32_MASK
    }

    private fun sigma0(value: Int): Int =
        rotr32(value, 7) xor rotr32(value, 18) xor (value ushr 3)

    private fun sigma1(value: Int): Int =
        rotr32(value, 17) xor rotr32(value, 19) xor (value ushr 10)

    private fun expandSchedule(words: IntArray, firstWord: Int = 16) {
        for (i in firstWord until 64) {
            words[i] = sigma1(words[i - 2]) + words[i - 7] + sigma0(words[i - 15]) + words[i - 16]
        }
    }

    private fun sha256Rounds(state: IntArray, words: IntArray, firstRound: Int = 0): IntArray {
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        val constants = if (firstRound == 14) sha256BlockConstants else sha256RoundConstants
        for (i in firstRound until 64) {
            val bigSigma1 = rotr32(e, 6) xor rotr32(e, 11) xor rotr32(e, 25)
            val ch = g xor (e and (f xor g))
            val t1 = h + bigSigma1 + ch + constants[i] + words[i]
            val bigSigma0 = rotr32(a, 2) xor rotr32(a, 13) xor rotr32(a, 22)
            val maj = (a and b) or (c and (a or b))
            val t2 = bigSigma0 + maj
            h = g
            g = f
            f = e
            e = d + t1
            d = c
            c = b
            b = a
            a = t1 + t2
        }
        return intArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun sha256Init(head7: ByteArray): IntArray {
        val words = IntArray(64)
        words[14] = ((head7[0].toInt() and 0xFF) shl 16) or
            ((head7[1].toInt() and 0xFF) shl 8) or
            (head7[2].toInt() and 0xFF)
        words[15] = ((head7[3].toInt() and 0xFF) shl 24) or
            ((head7[4].toInt() and 0xFF) shl 16) or
            ((head7[5].toInt() and 0xFF) shl 8) or
            (head7[6].toInt() and 0xFF)
        for (i in 16 until 30) {
            var value = sha256Schedule[i - 16]
            if (i - 2 >= 14) {
                val s1 = sigma1(words[i - 2])
                value += if (i == 16) (s1 xor SHA256_SIGMA1_ADJUSTMENT) else s1
            }
            if (i - 7 >= 14) {
                value += words[i - 7]
            }
            if (i - 15 >= 14) {
                val s0 = sigma0(words[i - 15])
                value += if (i == 29) (s0 xor SHA256_SIGMA0_ADJUSTMENT) else s0
            }
            words[i] = value
        }
        words[30] = sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14] +
            SHA256_ADJUSTMENT - sha256RoundConstants[14]
        expandSchedule(words, firstWord = 31)
        val working = sha256Rounds(sha256State, words, firstRound = 14)
        return IntArray(8) { i -> sha256Initial[i] + working[i] }
    }

    private fun sha256Digest(data: ByteArray): ByteArray {
        val totalLength = 57 + data.size
        val tail = data.copyOfRange(7, data.size)
        val padZeros = (55 - totalLength) % 64
        val zeroCount = if (padZeros < 0) padZeros + 64 else padZeros
        val padded = ByteArray(tail.size + 1 + zeroCount + 8)
        System.arraycopy(tail, 0, padded, 0, tail.size)
        padded[tail.size] = 0x80.toByte()
        val bitLen = totalLength.toLong() * 8L
        val buf = ByteBuffer.wrap(padded).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(padded.size - 8, (bitLen ushr 32).toInt())
        buf.putInt(padded.size - 4, bitLen.toInt())

        var state = sha256Init(data.copyOfRange(0, 7))
        val words = IntArray(64)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                words[i] = buf.getInt(offset + i * 4)
            }
            expandSchedule(words)
            val working = sha256Rounds(state, words)
            for (i in 0 until 8) {
                state[i] = state[i] + working[i]
            }
            offset += 64
        }

        val out = ByteArray(32)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        for (i in 0 until 8) {
            outBuf.putInt(i * 4, state[i])
        }
        return out
    }

    private fun wordsLe4Even(data: ByteArray): LongArray {
        val pad = (-data.size) % 4
        val padCount = if (pad < 0) pad + 4 else pad
        val padded = data.copyOf(data.size + padCount)
        if (padded.isEmpty()) return LongArray(0)
        val buf = ByteBuffer.wrap(padded).order(ByteOrder.LITTLE_ENDIAN)
        val count = padded.size / 4
        val evenCount = if (count % 2 == 1) count + 1 else count
        return LongArray(evenCount) { index ->
            if (index < count) buf.getInt(index * 4).toLong() and U32_MASK else 0L
        }
    }

    private fun cs64Digest(data: ByteArray, digest: ByteArray): Pair<Int, Int> {
        val digestBuf = ByteBuffer.wrap(digest).order(ByteOrder.LITTLE_ENDIAN)
        val keyA = ((digestBuf.getInt(0).toLong() and U32_MASK) or 1L) and U32_MASK
        val keyB = ((digestBuf.getInt(4).toLong() and U32_MASK) or 1L) and U32_MASK
        val factor0 = (keyA * CS64_FACTOR) and U32_MASK
        val factor1 = (keyB * CS64_FACTOR) and U32_MASK

        val prefixed = ByteArray(data.size + 1)
        System.arraycopy(data, 0, prefixed, 1, data.size)
        val words = wordsLe4Even(prefixed)

        val totalTerms = cs64First.size + words.size
        val terms = LongArray(totalTerms)
        val offsets = LongArray(totalTerms)
        for (i in cs64First.indices) {
            terms[i] = (cs64First[i] * if (i % 2 == 0) factor0 else factor1) and U32_MASK
            offsets[i] = cs64Second[i]
        }
        for (i in words.indices) {
            val word = words[i]
            var term = (word * if (i % 2 == 0) keyA else keyB) and U32_MASK
            var offset = (rol16(word) * if (i % 2 == 0) 0xEF0569FBL else 0xC31713DBL) and U32_MASK
            if (i == 0) {
                term = (term + CS64_ADJUSTMENT0 * factor0) and U32_MASK
                offset = (offset + CS64_ADJUSTMENT1) and U32_MASK
            }
            terms[cs64First.size + i] = term
            offsets[cs64First.size + i] = offset
        }

        var swapAcc = 0L
        var swapLast = 0L
        var state = 0L
        var acc = 0L
        var i = 0
        while (i < totalTerms) {
            val x = terms[i]
            val y = terms[i + 1]

            var t = rol16((offsets[i] + x) and U32_MASK)
            var q = (t * 0x76F50F34L) and U32_MASK
            swapAcc = (swapAcc + ((rol16(q) * 0xC3EFEA97L + q) and U32_MASK)) and U32_MASK

            t = rol16((offsets[i + 1] + y) and U32_MASK)
            q = (t * 0x1881CE3CL) and U32_MASK
            swapLast = (rol16(q) * 0x35BD1EC9L + q) and U32_MASK
            swapAcc = (swapAcc + swapLast) and U32_MASK

            state = (state * keyA + x) and U32_MASK
            state = (rol16(state) * 0xCF98B111L) and U32_MASK
            state = (rol16(state) * 0x87085B9FL) and U32_MASK
            state = (rol16(state) * 0x12CEB96DL) and U32_MASK
            state = (rol16(state) * 0x257E1D83L) and U32_MASK
            acc = (acc + state) and U32_MASK

            t = (state * keyB + y) and U32_MASK
            t = (rol16(t) * 0xA27416F5L) and U32_MASK
            t = (rol16(t) * 0xD38396FFL) and U32_MASK
            state = (rol16((rol16(t) * 0x7C932B89L) and U32_MASK) * 0xBFA49F69L) and U32_MASK
            acc = (acc + state) and U32_MASK
            i += 2
        }

        return ((swapLast xor state) and U32_MASK).toInt() to ((swapAcc xor acc) and U32_MASK).toInt()
    }

    private fun toUpperHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        val hex = "0123456789ABCDEF"
        for (byte in bytes) {
            val v = byte.toInt() and 0xFF
            append(hex[v ushr 4])
            append(hex[v and 0x0F])
        }
    }

    fun generateSecMsGecV2(
        utcNowMillis: Long,
        trustedClientToken: String,
        clockSkewSeconds: Double = 0.0,
    ): String {
        val unixSeconds = utcNowMillis / 1000.0 + clockSkewSeconds
        var ticks = unixSeconds + WIN_EPOCH_SECONDS
        ticks -= ticks % 300.0
        val ticks100ns = (ticks * 1e7).roundToLong()
        val data = "$ticks100ns$trustedClientToken".toByteArray(Charsets.US_ASCII)
        val digest = sha256Digest(data)
        val (w0, w1) = cs64Digest(data, digest)
        val cs64Bytes = ByteArray(8)
        ByteBuffer.wrap(cs64Bytes).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0, w0)
            .putInt(4, w1)
        return "${toUpperHex(cs64Bytes)}-${toUpperHex(digest)}"
    }
}
