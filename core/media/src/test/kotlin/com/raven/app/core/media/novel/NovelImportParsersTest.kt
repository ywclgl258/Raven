package com.raven.app.core.media.novel

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelImportParsersTest {

    @Test
    fun `txt decoder strips BOM and handles UTF-16LE`() {
        val utf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "第一章 开端".toByteArray()
        assertEquals("第一章 开端", NovelTextDecoding.decode(utf8))

        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "正文内容".toByteArray(Charsets.UTF_16LE)
        assertEquals("正文内容", NovelTextDecoding.decode(utf16))
        assertFalse(NovelTextDecoding.isNativeDecodableBytes(byteArrayOf()))
        assertFalse(NovelTextDecoding.isNativeDecodableBytes(utf16.copyOf(utf16.size - 1)))
        assertFalse(NovelTextDecoding.isNativeDecodableBytes(byteArrayOf(-1, -2, 0, -40)))
        assertFalse(NovelTextDecoding.isNativeDecodableBytes(byteArrayOf(-2, -1, -36, 0)))
        assertFalse(NovelTextDecoding.isNativeDecodableBytes(utf8 + 0xFF.toByte()))
    }

    @Test
    fun `txt decoder falls back to GB18030 for invalid UTF-8`() {
        val gb = "第一章".toByteArray(charset("GB18030"))
        assertFalse(NovelTextDecoding.isNativeDecodableBytes(gb))
        assertEquals("第一章", NovelTextDecoding.decode(gb))
    }

    @Test
    fun `txt import keeps byte and decoded forms consistent across encodings`() {
        val text = "书名\r\n第一章 标题\r 正文 \n  \n😀\r\n序章\nChapter IV: Then\nPart II\n"
        val expected = NovelImportBook(
            title = "书名",
            chapters = listOf(
                NovelImportChapter("txt-0", "第一章 标题", listOf("正文", "😀")),
                NovelImportChapter("txt-1", "Chapter IV: Then", listOf("Part II")),
            ),
        )
        assertEquals(expected, TxtNovelParser.parse(text))
        val bom = "\uFEFF$text"
        for (encoding in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val bytes = bom.toByteArray(encoding)
            assertTrue(NovelTextDecoding.isNativeDecodableBytes(bytes))
            assertEquals(expected, TxtNovelParser.parseBytes(bytes, "备用"))
        }
        val gb = "序章\n开头\n后记\n结束".toByteArray(charset("GB18030"))
        val imported = TxtNovelParser.parseBytes(gb, "备用")
        assertEquals("备用", imported.title)
        assertEquals(listOf("开头", "结束"), imported.chapters.flatMap { it.paragraphs })
    }

    @Test
    fun `txt chunk boundaries account for supplementary characters and paragraph breaks`() {
        val first = "😀".repeat(3_000)
        val second = "字".repeat(3_000)
        val parsed = TxtNovelParser.parseBytes("$first\n$second".toByteArray(), "备用")
        assertEquals("备用", parsed.title)
        assertEquals(listOf(first.take(40), second.take(40)), parsed.chapters.map { it.title })
        assertEquals(listOf(first, second), parsed.chapters.flatMap { it.paragraphs })
    }

    @Test
    fun `epub drops markup and truncates only after decoding entities`() {
        val text = "<head><title>skip</title></head><p>A&amp;B&nbsp;&#x41;&mdash;&#x1F600;</p>" +
            "<script>skip</script><div>a<b>b</b><br>c</div><p>&amp;#39; &amp;nbsp; &#x110000; &amp;#65;</p>"
        val expected = listOf("A&B A—😀", "ab", "c", "' &nbsp; &#x110000; A")
        assertEquals(expected, NovelHtmlTextExtractor.extract(text))
        assertEquals(expected, NovelHtmlTextExtractor.extractChapter(text.toByteArray()))
        val full = "A".repeat(NovelImportLimits.MAX_PARAGRAPH_CHARS)
        val lines = NovelImportLimits.MAX_CHAPTER_CHARS / full.length
        val html = "<p>${full}B</p>".repeat(lines + 1)
        assertEquals(List(lines) { full }, NovelHtmlTextExtractor.extractChapter(html.toByteArray()))
        val legacy = "<head>书名</head>$html".toByteArray(charset("GB18030"))
        assertFalse(NovelTextDecoding.isNativeDecodableBytes(legacy))
        assertEquals(List(lines) { full }, NovelHtmlTextExtractor.extractChapter(legacy))
    }

    @Test
    fun `txt parser splits on chapter headings`() {
        val raw = """
            测试小说
            第一章 开端
            这是第一段。

            这是第二段。

            第二章 发展
            新的内容。
        """.trimIndent()
        val book = TxtNovelParser.parse(raw)
        assertEquals(2, book.chapters.size)
        assertEquals("第一章 开端", book.chapters[0].title)
        assertEquals(listOf("这是第一段。", "这是第二段。"), book.chapters[0].paragraphs)
        assertEquals("第二章 发展", book.chapters[1].title)
    }

    @Test
    fun `txt parser falls back to fixed chunks when no headings exist`() {
        val raw = "没有章节标题的连续正文。".repeat(NovelImportLimits.TXT_FALLBACK_CHUNK_CHARS / 4)
        val book = TxtNovelParser.parse(raw, fallbackTitle = "fallback")
        assertTrue(book.chapters.size >= 2)
        assertTrue(book.chapters.all { it.paragraphs.isNotEmpty() })
        assertEquals("fallback", book.title)
    }

    @Test
    fun `epub parser reads container opf spine and xhtml paragraphs`() {
        val epub = buildEpub(
            opfPath = "OEBPS/content.opf",
            title = "测试书",
            author = "作者甲",
            chapters = listOf(
                "OEBPS/text/ch1.xhtml" to "<html><body><h1>第一章</h1><p>正文&amp;一。</p><p>正文二。</p></body></html>",
                "OEBPS/text/ch2.xhtml" to "<html><body><p>第二章正文。</p><script>bad()</script></body></html>",
            ),
        )
        val book = EpubNovelParser().parse(epub.inputStream())
        assertEquals("测试书", book.title)
        assertEquals("作者甲", book.author)
        assertEquals(2, book.chapters.size)
        assertEquals(listOf("第一章", "正文&一。", "正文二。"), book.chapters[0].paragraphs)
        assertEquals(listOf("第二章正文。"), book.chapters[1].paragraphs)
    }

    @Test
    fun `epub parser ignores traversal entries outside the archive`() {
        val epub = buildEpub(
            opfPath = "content.opf",
            title = "边界书",
            author = "",
            chapters = listOf("text/ch1.xhtml" to "<html><body><p>安全正文。</p></body></html>"),
            extraEntries = listOf("../escape.txt" to "evil", "text/../../evil.xhtml" to "<p>evil</p>"),
        )
        val book = EpubNovelParser().parse(epub.inputStream())
        assertEquals(1, book.chapters.size)
        assertEquals(listOf("安全正文。"), book.chapters[0].paragraphs)
    }

    @Test
    fun `epub refuses truncated directories missing opf oversized entries and unsafe metadata`() {
        val good = buildEpub("content.opf", "book", "", listOf("chapter.xhtml" to "<p>Hello</p>"))
        fun reject(bytes: ByteArray, message: String) {
            val error = runCatching { EpubNovelParser().parse(bytes.inputStream()) }.exceptionOrNull()
            assertTrue("Expected $message, got $error", error?.message?.contains(message) == true)
        }
        reject(good.copyOf(good.size - 22), "ZIP")
        fun withContainer(xml: String): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("META-INF/container.xml"))
                zip.write(xml.toByteArray())
            }
            return out.toByteArray()
        }
        val container = """<container><rootfiles><rootfile full-path="missing.opf"/></rootfiles></container>"""
        reject(withContainer(container), "OPF")
        reject(withContainer(" ".repeat(1024) + """<!DOCTYPE x [<!ENTITY e SYSTEM "file:///bad">]>""" + container), "DOCTYPE")
        reject(buildEpub("content.opf", "book", "", listOf("chapter.xhtml" to "<p>ok</p>"),
            listOf("unused" to "x".repeat(NovelImportLimits.MAX_ENTRY_BYTES.toInt() + 1))), "超过上限")
    }

    @Test
    fun `epub parser rejects an archive without container`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("random.txt"))
            zip.write("noise".toByteArray())
            zip.closeEntry()
        }
        val error = runCatching { EpubNovelParser().parse(out.toByteArray().inputStream()) }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error?.message?.contains("container") == true)
    }

    private fun buildEpub(
        opfPath: String,
        title: String,
        author: String,
        chapters: List<Pair<String, String>>,
        extraEntries: List<Pair<String, String>> = emptyList(),
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun write(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            write(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0"><rootfiles>
                   <rootfile full-path="$opfPath" media-type="application/oebps-package+xml"/>
                   </rootfiles></container>""".trimIndent(),
            )
            val items = chapters.mapIndexed { index, (href, _) ->
                """<item id="c$index" href="${href.removePrefix(opfPath.substringBeforeLast('/') + "/")}" media-type="application/xhtml+xml"/>"""
            }.joinToString("")
            val itemrefs = chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" }
            write(
                opfPath,
                """<?xml version="1.0"?><package><metadata>
                   <dc:title>$title</dc:title><dc:creator>$author</dc:creator>
                   </metadata><manifest>$items</manifest><spine>$itemrefs</spine></package>""".trimIndent(),
            )
            chapters.forEach { (href, body) -> write(href, body) }
            extraEntries.forEach { (href, body) -> write(href, body) }
        }
        return out.toByteArray()
    }
}
