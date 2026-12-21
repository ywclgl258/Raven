package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the CopyManga light-novel text decoder. No network, no Android runtime.
 */
class CopynovelTextDecoderTest {

    @Test
    fun `volume index preserves server chapter offsets and strict decoding`() {
        for (text in listOf("", "\uFEFF", "\uFEFF  首\r\n\n\uFEFF内\r末\n", "\n\n", "🦉&#65;\r\n尾")) {
            val bytes = text.toByteArray()
            val expected = CopynovelTextDecoder.splitLinesPreservingEmpty(CopynovelTextDecoder.decode(bytes, "UTF-8"))
            assertEquals(expected, CopynovelTextDecoder.volumeLines(bytes, "utf8"))
            if (RustParsers.available && bytes.isNotEmpty()) {
                val lines = requireNotNull(CopynovelTextDecoder.nativeVolumeLines(bytes))
                assertEquals(expected, lines)
                assertEquals(expected.takeLast(1), lines.subList(lines.lastIndex, lines.size))
            }
        }
        assertThrows(SiteException.ParseError::class.java) {
            CopynovelTextDecoder.volumeLines(byteArrayOf(0xc3.toByte()), "UTF-8")
        }
    }

    @Test
    fun `strips only a leading BOM and preserves surrounding whitespace and blank lines`() {
        val bytes = "\uFEFF  first\r\n\r\n\uFEFFinner\n\nlast  ".toByteArray(Charsets.UTF_8)

        val decoded = CopynovelTextDecoder.decode(bytes, "UTF-8")

        assertEquals("  first\r\n\r\n\uFEFFinner\n\nlast  ", decoded)
        assertTrue("trailing spaces must survive for exact line indices", decoded.endsWith("  "))
    }

    @Test
    fun `accepts every documented encoding alias strictly`() {
        val gbkBytes = "中文\r\n第二行".toByteArray(Charset.forName("GBK"))
        listOf("GBK", "gbk", "GB2312", "CP936", "gb-18030", "GB18030").forEach { encoding ->
            val decoded = if (encoding.contains("18030")) {
                CopynovelTextDecoder.decode(byteArrayOf(0x90.toByte(), 0x30, 0x81.toByte(), 0x30), encoding)
            } else {
                CopynovelTextDecoder.decode(gbkBytes, encoding)
            }
            if (encoding.contains("18030")) {
                assertEquals(String(Character.toChars(0x10000)), decoded)
            } else {
                assertEquals("中文\r\n第二行", decoded)
            }
        }
    }

    @Test
    fun `rejects unsupported encodings with a site parse error`() {
        val error = assertThrows(SiteException.ParseError::class.java) {
            CopynovelTextDecoder.decode("abc".toByteArray(), "BIG5")
        }
        assertTrue(error.message.orEmpty().contains("不支持的正文编码"))
        assertEquals(com.raven.app.core.model.SiteId.COPYNOVEL, error.siteId)
    }

    @Test
    fun `rejects truncated multi-byte input instead of silently replacing it`() {
        assertThrows(SiteException.ParseError::class.java) {
            CopynovelTextDecoder.decode(byteArrayOf(0xC3.toByte()), "UTF-8")
        }
    }

    @Test
    fun `splitLinesPreservingEmpty keeps every separator variant and the trailing empty line`() {
        assertEquals(
            listOf("a", "b", "c", "d", ""),
            CopynovelTextDecoder.splitLinesPreservingEmpty("a\r\nb\rc\nd\n"),
        )
        assertEquals(listOf(""), CopynovelTextDecoder.splitLinesPreservingEmpty(""))
        assertEquals(listOf("no-break"), CopynovelTextDecoder.splitLinesPreservingEmpty("no-break"))
    }

    @Test
    fun `decodes numeric character references once without touching invalid or unsafe code points`() {
        assertEquals("AB", CopynovelTextDecoder.decodeCharacterReferences("&#65;&#x42;"))
        assertEquals("C", CopynovelTextDecoder.decodeCharacterReferences("&#X43;"))
        assertEquals("㺢㹢", CopynovelTextDecoder.decodeCharacterReferences("&#16034;&#x3e62;"))
        assertEquals(String(Character.toChars(0x10000)), CopynovelTextDecoder.decodeCharacterReferences("&#x10000;"))
        assertEquals(String(Character.toChars(0x10FFFF)), CopynovelTextDecoder.decodeCharacterReferences("&#x10FFFF;"))

        // Invalid, control, surrogate, separator and out-of-range references stay verbatim.
        listOf("&#", "&#;", "&#xZZ;", "&#0;", "&#x1F;", "&#127;", "&#xD800;", "&#x2028;", "&#x110000;", "&#9999999999;")
            .forEach { raw -> assertEquals(raw, CopynovelTextDecoder.decodeCharacterReferences(raw)) }

        // Plain text (including a literal ampersand without "#") is returned unchanged.
        assertEquals("plain & text", CopynovelTextDecoder.decodeCharacterReferences("plain & text"))
        assertEquals("&amp; A", CopynovelTextDecoder.decodeCharacterReferences("&amp; &#65;"))
    }

    @Test
    fun `stripVolumePrefix removes only a real duplicated volume prefix`() {
        assertEquals("序章", CopynovelTextDecoder.stripVolumePrefix("第七卷 冒险者 序章", "第七卷 冒险者"))
        // Punctuation separators are validated for the prefix match but kept in the remainder.
        assertEquals("：序章", CopynovelTextDecoder.stripVolumePrefix("第七卷：序章", "第七卷"))
        assertEquals("·序章", CopynovelTextDecoder.stripVolumePrefix("第七卷·序章", "第七卷"))
        assertEquals("・序章", CopynovelTextDecoder.stripVolumePrefix("第七卷・序章", "第七卷"))
        assertEquals("序章", CopynovelTextDecoder.stripVolumePrefix("  序章  ", "第七卷"))
        // Equal, unrelated, or suffix-shaped names are preserved.
        assertEquals("第七卷", CopynovelTextDecoder.stripVolumePrefix("第七卷", "第七卷"))
        assertEquals("第八卷 序章", CopynovelTextDecoder.stripVolumePrefix("第八卷 序章", "第七卷"))
        assertEquals("序章", CopynovelTextDecoder.stripVolumePrefix("序章", "第七卷 冒险者"))
    }
}
