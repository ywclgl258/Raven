package com.raven.app.core.media.reader

import com.raven.app.core.model.GalleryPage
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Regression tests for the batched `links.json` download index. The legacy path re-read/re-wrote
 * the whole index once per page; the session must merge in memory and publish exactly once.
 */
class DownloadLinkSessionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }
    private fun folder(): File = tempFolder.newFolder("book-${System.nanoTime()}")
    private fun linksFile(folder: File) = File(folder, "links.json")
    private fun page(index: Int, url: String = "https://img/$index.jpg") = GalleryPage(index = index, pageUrl = url)

    @Test
    fun `flush publishes one merged index preserving existing links and download quality`() {
        val folder = folder()
        writePageIndex(folder, KnownPageLinks(mapOf(1 to "p1"), downloadQuality = "original"), json)

        val session = DownloadLinkSession(folder, json)
        session.remember(page(2))
        session.remember(page(3))
        session.flush()

        val index = readPageIndex(folder, json)
        assertEquals(mapOf(1 to "p1", 2 to "https://img/2.jpg", 3 to "https://img/3.jpg"), index.links)
        assertEquals("original", index.downloadQuality)
    }

    @Test
    fun `a clean session flush is a no-op and does not rewrite the file`() {
        val folder = folder()
        val session = DownloadLinkSession(folder, json)
        session.remember(page(2))
        session.flush()

        // If a second flush rewrote the file, the sentinel would be replaced.
        linksFile(folder).writeText("""{"links":{"9":"sentinel"}}""")
        session.flush()

        assertEquals("""{"links":{"9":"sentinel"}}""", linksFile(folder).readText())
    }

    @Test
    fun `duplicate remembers collapse and a changed url for the same page wins`() {
        val folder = folder()
        val session = DownloadLinkSession(folder, json)

        session.remember(page(2, "https://img/a.jpg"))
        session.remember(page(2, "https://img/a.jpg"))
        session.remember(page(2, "https://img/b.jpg"))
        session.flush()

        assertEquals(mapOf(2 to "https://img/b.jpg"), readPageIndex(folder, json).links)
    }

    @Test
    fun `subsequent batches accumulate instead of dropping earlier pages`() {
        val folder = folder()
        val session = DownloadLinkSession(folder, json)

        session.remember(page(1))
        session.flush()
        session.remember(page(2))
        session.flush()

        assertEquals(setOf(1, 2), readPageIndex(folder, json).links.keys)
    }

    @Test
    fun `an empty session never creates a links file`() {
        val folder = folder()
        val session = DownloadLinkSession(folder, json)

        session.flush()

        assertFalse(linksFile(folder).exists())
    }

    @Test
    fun `read accessors expose the loaded quality and links without re-reading the disk`() {
        val folder = folder()
        writePageIndex(folder, KnownPageLinks(mapOf(1 to "p1"), downloadQuality = "original"), json)
        val session = DownloadLinkSession(folder, json)

        assertEquals("original", session.quality)
        assertEquals("p1", session.link(1))
        assertEquals(null, session.link(2))

        session.remember(page(2))
        assertEquals("https://img/2.jpg", session.link(2))

        // Simulate the disk copy being replaced: the session must not silently re-read it.
        linksFile(folder).writeText("""{"links":{"1":"changed-on-disk"}}""")
        assertEquals("p1", session.link(1))
        assertEquals("original", session.quality)
    }

    @Test
    fun `concurrent remembers from many workers are all retained`() {
        val folder = folder()
        val session = DownloadLinkSession(folder, json)
        val workers = 8
        val perWorker = 50
        val start = CountDownLatch(1)
        val done = CountDownLatch(workers)
        repeat(workers) { worker ->
            Thread {
                start.await()
                repeat(perWorker) { offset ->
                    val index = worker * perWorker + offset + 1
                    session.remember(page(index))
                }
                done.countDown()
            }.start()
        }
        start.countDown()
        done.await()
        session.flush()

        val links = readPageIndex(folder, json).links
        assertEquals(workers * perWorker, links.size)
        assertTrue((1..workers * perWorker).all { it in links })
    }
}
