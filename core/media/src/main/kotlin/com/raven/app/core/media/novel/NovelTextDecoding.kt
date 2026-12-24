package com.raven.app.core.media.novel

import com.raven.app.core.common.log.RavenLog
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Decodes raw novel bytes, honouring BOMs and falling back from UTF-8 to GB18030. */
object NovelTextDecoding {
    private val GB18030: Charset = Charset.forName("GB18030")
    private val UTF16LE: Charset = Charset.forName("UTF-16LE")
    private val UTF16BE: Charset = Charset.forName("UTF-16BE")

    internal fun isNativeDecodableBytes(bytes: ByteArray): Boolean {
        if (bytes.size !in 1..MAX_NATIVE_TEXT_BYTES) return false
        val charset = when {
            bytes.startsWith(0xFF, 0xFE) -> UTF16LE
            bytes.startsWith(0xFE, 0xFF) -> UTF16BE
            else -> Charsets.UTF_8
        }
        // Strict decoders report malformed input, including odd UTF-16 tails and lone surrogates.
        // Discard each block so validation never allocates a second copy of the book.
        val decoder = charset.newDecoder()
        val input = ByteBuffer.wrap(bytes)
        val buffer = CharBuffer.allocate(minOf(bytes.size, 8192))
        while (true) {
            val result = decoder.decode(input, buffer, true)
            if (!result.isOverflow) return result.isUnderflow && !input.hasRemaining()
            buffer.clear()
        }
    }

    fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return when {
            bytes.startsWith(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            bytes.startsWith(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, UTF16LE)
            bytes.startsWith(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, UTF16BE)
            else -> decodeWithoutBom(bytes)
        }.removePrefix("\uFEFF")
    }

    /** Strict UTF-8 first (most files), then GB18030 (common for older Chinese TXT). */
    private fun decodeWithoutBom(bytes: ByteArray): String {
        strictDecode(bytes, Charsets.UTF_8)?.let { return it }
        strictDecode(bytes, GB18030)?.let { return it }
        return String(bytes, Charsets.UTF_8)
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        RavenLog.d("NovelTextDecoding", "Input is not valid ${charset.name()}")
        null
    }

    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { this[it].toInt() and 0xFF == prefix[it] }
}
