package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanGalleryPackage
import com.raven.app.feature.settings.lansync.LanSyncErrorCode
import com.raven.app.feature.settings.lansync.LanSyncException
import com.raven.app.feature.settings.lansync.publishLanMediaSidecar
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanMediaPackageValidationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `valid package stages the files selected in the offer`() = runBlocking {
        val source = temporary.newFolder()
        val book = File(source, "book.json").apply { writeText("{}") }
        val page = File(source, "pages/1.png").apply {
            check(parentFile?.mkdir() == true)
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val payload = temporary.newFile()
        val expectedBytes = book.length() + page.length()
        val staged = File(temporary.root, "staged")

        assertTrue(LanGalleryPackage.export(source, payload, expectedBytes, Json))
        LanGalleryPackage.stage(payload, staged, expectedBytes, Json)
        assertArrayEquals(book.readBytes(), File(staged, "book.json").readBytes())
        assertArrayEquals(page.readBytes(), File(staged, "pages/1.png").readBytes())
    }

    @Test fun `a file directory collision fails before staging any pages`() {
        val payload = temporary.newFile()
        val header = """{"files":[{"relativePath":"book.json","sizeBytes":1},
            {"relativePath":"pages","sizeBytes":1},{"relativePath":"pages/2.png","sizeBytes":1}]}""".toByteArray()
        DataOutputStream(payload.outputStream()).use { out ->
            out.write("RVNGAL01".toByteArray(Charsets.US_ASCII))
            out.writeByte(1)
            out.writeInt(header.size)
            out.write(header)
            out.write(byteArrayOf(1, 2, 3))
        }
        val staged = File(temporary.root, "staged")
        val failure = assertThrows(LanSyncException::class.java) {
            runBlocking { LanGalleryPackage.stage(payload, staged, 3L, Json) }
        }
        assertEquals(LanSyncErrorCode.VALIDATION_FAILED, failure.errorCode)
        assertFalse(staged.exists())
    }

    @Test fun `a failed row commit restores the prior sidecar`() {
        val sidecar = temporary.newFile("download.json").apply { writeText("original index") }
        val failure = assertThrows(IOException::class.java) {
            runBlocking {
                publishLanMediaSidecar(sidecar, { sidecar.writeText("new index") }) {
                    throw IOException("record unavailable")
                }
            }
        }
        assertEquals("record unavailable", failure.message)
        assertEquals("original index", sidecar.readText())
        assertEquals(listOf(sidecar), temporary.root.listFiles()?.toList())
    }

    @Test fun `a partial write restores the prior sidecar before retry`() {
        val sidecar = temporary.newFile("download.json").apply { writeText("original index") }
        val failure = assertThrows(IOException::class.java) {
            runBlocking {
                publishLanMediaSidecar(sidecar, {
                    sidecar.writeText("partial index")
                    throw IOException("write interrupted")
                }) { error("must not commit an incomplete write") }
            }
        }

        assertEquals("write interrupted", failure.message)
        assertEquals("original index", sidecar.readText())
        runBlocking {
            publishLanMediaSidecar(sidecar, { sidecar.writeText("complete index") }) {}
        }
        assertEquals("complete index", sidecar.readText())
        assertEquals(listOf(sidecar), temporary.root.listFiles()?.toList())
    }

    @Test fun `a failed row commit removes a newly created sidecar`() {
        val sidecar = File(temporary.root, "download.json")
        assertThrows(IOException::class.java) {
            runBlocking {
                publishLanMediaSidecar(sidecar, { sidecar.writeText("new index") }) {
                    throw IOException("record unavailable")
                }
            }
        }
        assertFalse(sidecar.exists())
        assertEquals(emptyList<File>(), temporary.root.listFiles()?.toList())
    }

    @Test fun `a blocked restore retains the original backup and reports the failure`() {
        val sidecar = temporary.newFile("download.json").apply { writeText("original index") }
        val failure = assertThrows(IOException::class.java) {
            runBlocking {
                publishLanMediaSidecar(sidecar, {
                    check(sidecar.delete() && sidecar.mkdir())
                    File(sidecar, "marker").writeText("leave this directory alone")
                }) { throw IOException("record unavailable") }
            }
        }
        assertEquals("record unavailable", failure.message)
        assertTrue(failure.suppressed.any { it is IOException })
        val backup = temporary.root.listFiles().orEmpty().single { it != sidecar }
        assertEquals("original index", backup.readText())
        assertEquals("leave this directory alone", File(sidecar, "marker").readText())
    }
}
