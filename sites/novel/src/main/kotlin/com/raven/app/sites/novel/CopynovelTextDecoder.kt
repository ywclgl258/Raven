package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * CopyManga light novel TXT decoder & display normalizer inspired by `caolib/kira`'s `NovelText`
 * and `novel_chapter_display.dart`.
 */
internal object CopynovelTextDecoder {

    private val LINE_BREAK_REGEX = Regex("""\r\n|\n|\r""")
    private val CHAR_REF_REGEX = Regex("""&#(?:([0-9]+)|[xX]([0-9a-fA-F]+));""")

    private fun normalize(encoding: String) = encoding.trim().lowercase().replace("-", "")

    fun volumeLines(bytes: ByteArray, encoding: String): List<String> {
        if (normalize(encoding) == "utf8") nativeVolumeLines(bytes)?.let { return it }
        return splitLinesPreservingEmpty(decode(bytes, encoding))
    }

    /** Native code validates the full UTF-8 volume. Only selected chapter lines become JVM strings. */
    internal fun nativeVolumeLines(bytes: ByteArray): List<String>? = RustParsers.binary(323, bytes) {
        val n = count(2 * Int.SIZE_BYTES)
        if (n == 0) return@binary emptyList<String>()
        require(n in 1..(bytes.size + 1))
        val bounds = IntArray(n * 2)
        var previous = -1
        repeat(n) { row ->
            val start = int()
            val end = int()
            require(start > previous && end in start..bytes.size)
            bounds[2 * row] = start
            bounds[2 * row + 1] = end
            previous = end
        }
        require(previous == bytes.size)
        object : AbstractList<String>() {
            override val size = n
            override fun get(index: Int): String {
                if (index !in indices) throw IndexOutOfBoundsException(index.toString())
                return bytes.decodeToString(bounds[2 * index], bounds[2 * index + 1])
            }
        }
    }?.takeIf { it.isNotEmpty() }

    fun decode(bytes: ByteArray, encoding: String): String {
        val normalized = normalize(encoding)
        val charset: Charset = when (normalized) {
            "utf8" -> Charsets.UTF_8
            "gbk", "gb2312", "cp936" -> runCatching { Charset.forName("GBK") }.getOrElse {
                throw SiteException.ParseError("运行环境不支持 GBK 编码", siteId = SiteId.COPYNOVEL, cause = it)
            }
            "gb18030" -> runCatching { Charset.forName("GB18030") }.getOrElse {
                throw SiteException.ParseError("运行环境不支持 GB18030 编码", siteId = SiteId.COPYNOVEL, cause = it)
            }
            else -> throw SiteException.ParseError("不支持的正文编码：$encoding", siteId = SiteId.COPYNOVEL)
        }
        val decoded = try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            throw SiteException.ParseError(
                message = "轻小说正文解码失败（$encoding）",
                siteId = SiteId.COPYNOVEL,
                cause = e,
            )
        }
        // Only strip a leading BOM; preserve all other leading/trailing whitespace & blank lines
        // so server line indices `[start_lines, end_lines)` stay exact.
        return if (decoded.isNotEmpty() && decoded[0] == '\uFEFF') decoded.substring(1) else decoded
    }

    fun splitLinesPreservingEmpty(text: String): List<String> = text.split(LINE_BREAK_REGEX)

    /**
     * Single-pass numeric HTML character reference decoder (`&#16034;`, `&#x3eA2;`, `&#x20000;`)
     * matching `caolib/kira`: never interprets plain text as HTML or decodes recursively, and
     * leaves control characters / surrogates / invalid values untouched.
     */
    fun decodeCharacterReferences(text: String): String {
        if (!text.contains("&#")) return text
        return CHAR_REF_REGEX.replace(text) { match ->
            val dec = match.groupValues[1]
            val hex = match.groupValues[2]
            val codePoint = if (dec.isNotEmpty()) dec.toIntOrNull(10) else hex.toIntOrNull(16)
            if (codePoint == null || !isSafeCodePoint(codePoint)) {
                match.value
            } else {
                String(Character.toChars(codePoint))
            }
        }
    }

    /**
     * Strips duplicated leading volume title from chapter titles for cleaner UI display
     * (e.g. `"第一卷 序章"` -> `"序章"`), without modifying original directory indices.
     */
    fun stripVolumePrefix(chapterName: String, volumeName: String): String {
        val chapter = chapterName.trim()
        val volume = volumeName.trim()
        if (chapter.isEmpty() || volume.isEmpty() || chapter == volume) return chapter
        if (chapter.length > volume.length &&
            chapter.startsWith(volume) &&
            isSeparator(chapter[volume.length])
        ) {
            return chapter.substring(volume.length).trim()
        }
        return chapter
    }

    private fun isSafeCodePoint(cp: Int): Boolean =
        cp >= 0x20 &&
            cp !in 0x7F..0x9F &&
            cp !in 0xD800..0xDFFF &&
            cp != 0x2028 &&
            cp != 0x2029 &&
            cp <= 0x10FFFF

    private fun isSeparator(ch: Char): Boolean =
        ch.isWhitespace() || ch == '·' || ch == '・' || ch == '：' || ch == ':'
}
