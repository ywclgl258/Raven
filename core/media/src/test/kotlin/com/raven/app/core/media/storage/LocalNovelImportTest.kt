package com.raven.app.core.media.storage

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelContentBlock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalNovelImportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun catalog(root: java.io.File) = LocalLibraryCatalog(root, { 1_000L }, requireAndroidImageDecoder = false, metadataDao = null)

    @Test
    fun `txt import writes novel chapters readable through the local novel source`() = runTest {
        val root = tempFolder.newFolder("novel-library")
        val catalog = catalog(root)
        val importer = LocalNovelImporter(catalog) { 1_000L }
        val text = "第一章 开端\n第一段。\n\n第二段。\n\n第二章 发展\n新的内容。"
        val book = importer.importTxt("测试小说", ByteArrayInputStream(text.toByteArray())) { }

        assertEquals(MediaKind.NOVEL, book.kind)
        assertEquals(2, book.files.size)
        assertTrue(catalog.isNovelComplete(book.id))
        assertTrue(catalog.hasComicManifest(book.id).not())

        val store = LocalNovelStore(catalog)
        val source = store.asSource(book.id)
        assertNotNull(source)
        val detail = source!!.loadNovelDetail(LocalLibraryImporter.buildLocalUri(book.id))
        assertEquals(2, detail.volumes.single().chapters.size)
        assertEquals("第一章 开端", detail.volumes.single().chapters[0].title)

        val chapter = source.loadChapterContent(store.chapterUrl(book.id, 0))
        assertEquals(listOf("第一段。", "第二段。"), chapter.blocks.map { (it as NovelContentBlock.Paragraph).text })
        assertNull(chapter.prevChapterUrl)
        assertEquals(store.chapterUrl(book.id, 1), chapter.nextChapterUrl)
        assertEquals("1", source.loadChapterContent(store.chapterUrl(book.id, 1)).chapterId)
    }

    @Test
    fun `epub import stores cover and resolves chapters by index url`() = runTest {
        val root = tempFolder.newFolder("epub-library")
        val catalog = catalog(root)
        val importer = LocalNovelImporter(catalog) { 1_000L }
        val book = importer.importEpub("", ByteArrayInputStream(sampleEpub())) { }

        assertEquals(MediaKind.NOVEL, book.kind)
        assertEquals("封面书", book.title)
        assertTrue(book.thumbFileName.startsWith("cover."))
        assertNotNull(catalog.thumbnailFile(book.id))

        val source = LocalNovelStore(catalog).asSource(book.id)!!
        val chapter = source.loadChapterContent("ravenlocal://${book.id}/0")
        assertEquals(listOf("第一章", "正文一。"), chapter.blocks.map { (it as NovelContentBlock.Paragraph).text })
    }

    @Test
    fun `epub cancellation after a staged chapter leaves no partial novel`() = runTest {
        val root = tempFolder.newFolder("epub-cancel")
        val importer = LocalNovelImporter(catalog(root)) { 1_000L }
        val cancelled = kotlinx.coroutines.CancellationException("cancelled after first chapter")
        val result = runCatching {
            importer.importEpub("", sampleEpub().inputStream()) { message ->
                if (message.contains("1 章")) throw cancelled
            }
        }
        assertTrue(result.exceptionOrNull() === cancelled)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `local novel urls round-trip through the library uri parser`() {
        val id = "a".repeat(64)
        val store = LocalNovelStore(catalog(tempFolder.newFolder("empty")))
        val url = store.chapterUrl(id, 3)
        assertEquals(id, LocalLibraryImporter.parseLocalBookId(url))
        assertNull(LocalLibraryImporter.parseLocalBookId("ravenlocal://not-a-hash/1"))
    }

    private fun sampleEpub(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun write(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            write(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container><rootfiles>
                   <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                   </rootfiles></container>""".trimIndent(),
            )
            write(
                "OEBPS/content.opf",
                """<?xml version="1.0"?><package><metadata>
                   <dc:title>封面书</dc:title><dc:creator>作者乙</dc:creator>
                   </metadata><manifest>
                   <item id="c0" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                   <item id="cover" href="images/cover.jpg" properties="cover-image"/>
                   </manifest><spine><itemref idref="c0"/></spine></package>""".trimIndent(),
            )
            write("OEBPS/text/ch1.xhtml", "<html><body><h1>第一章</h1><p>正文一。</p></body></html>")
            zip.putNextEntry(ZipEntry("OEBPS/images/cover.jpg"))
            zip.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            zip.closeEntry()
        }
        return out.toByteArray()
    }
}
