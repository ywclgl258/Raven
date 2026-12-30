package com.raven.app.shared.bridge

import android.content.Context
import android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
import android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.raven_core.CoreFfiException

private fun denied(block: () -> Unit) {
    try {
        block()
        error("unexpected document access")
    } catch (e: CoreFfiException) {
        check(e.message?.contains("content://") != true)
    }
}

// API 24/25 reject this provider's same-UID persistable grant. SystemBookPickerTest
// exercises a real cross-UID grant on those devices.
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class AndroidDocumentGrantTest {
    @Test
    fun persistedDocumentReader() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val phase = InstrumentationRegistry.getArguments().getString("documentPhase")
        verifyDocumentReader(instrumentation.targetContext, phase)
        if (phase != null) {
            instrumentation.sendStatus(2, Bundle().apply { putString("ravenDocumentProcess", "$phase/${android.os.Process.myPid()}") })
        }
    }
}

private suspend fun verifyDocumentReader(context: Context, phase: String?) {
    check(phase == null || phase == "write" || phase == "reopen")
    val root = context.cacheDir.resolve("document-contract")
    val authority = "${context.packageName}.books"
    val tree = DocumentsContract.buildTreeDocumentUri(authority, "folder")
    val archive = DocumentsContract.buildDocumentUri(authority, "archive")
    val broken = DocumentsContract.buildDocumentUri(authority, "broken")
    val resolver = context.contentResolver
    val read = FLAG_GRANT_READ_URI_PERMISSION
    val second = pixel + byteArrayOf(0)
    fun grant(uri: Uri) {
        val prefix = if (uri == tree) FLAG_GRANT_PREFIX_URI_PERMISSION else 0
        context.grantUriPermission(context.packageName, uri, read or FLAG_GRANT_PERSISTABLE_URI_PERMISSION or prefix)
    }
    fun has(uri: Uri) = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    fun bridge() = RavenCoreBridge.open(root.resolve("book.db").absolutePath).apply { enableLocalDocuments(resolver) }
    fun RavenCoreBridge.open(fav: FavoriteRecordModel) = openFavorite(fav.siteId, fav.kind, fav.targetId)
    fun RavenCoreBridge.remove(fav: FavoriteRecordModel) = deleteFavorite(fav.siteId, fav.kind, fav.targetId)

    var keep = false
    try {
        if (phase != "reopen") {
            check(root.mkdir())
            root.resolve("10.png").writeBytes(second)
            root.resolve("2.png").writeBytes(pixel)
            root.resolve("broken.png").writeText("invalid")
            ZipOutputStream(root.resolve("RavenReader.cbz").outputStream()).use { zip ->
                for (name in listOf("10.png", "2.png")) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(root.resolve(name).readBytes())
                    zip.closeEntry()
                }
            }
            listOf(tree, archive, broken).forEach(::grant)
            resolver.takePersistableUriPermission(archive, read)
            bridge().use { first ->
                denied { first.importLocalBook(broken.toString()) }
                check(!has(broken) && first.listFavorites().isEmpty())
                val folder = first.importLocalBook(tree.toString())
                check(has(tree) && folder.url == "ravenlocal://${folder.targetId}")
                check(first.importLocalBook(tree.toString()) == folder)
                first.open(folder).use { work ->
                    val pages = checkNotNull(work.book)
                    check(pages.pageCount == 2 && pages.readPage(0).contentEquals(pixel))
                    check(first.openReader(work).saveProgress(1))
                }
                first.importLocalBook(archive.toString())
                check(first.listFavorites().size == 2)
            }
            if (phase == "write") {
                keep = true
                return
            }
        }
        check(has(tree) && has(archive))
        bridge().use { next ->
            val items = next.listFavorites()
            val folder = items.single { it.title == "RavenFolder" }
            val cbz = items.single { it.title == "RavenReader.cbz" }
            next.open(cbz).use { work ->
                val pages = checkNotNull(work.book)
                check(pages.pageCount == 2 && pages.readPage(1).contentEquals(second))
                check(pages.readPage(0).contentEquals(pixel))
            }
            next.remove(cbz)
            check(has(archive)) // A grant predating this import must survive removal.
            next.open(folder).use { work ->
                val pages = checkNotNull(work.book)
                val content = next.openReader(work)
                check(content.resumeIndex == 1 && pages.readPage(1).contentEquals(second))
                resolver.releasePersistableUriPermission(tree, read)
                check(!has(tree))
                denied { pages.readPage(0) }
                denied { next.open(folder).close() }
            }
            grant(tree)
            check(next.importLocalBook(tree.toString()) == folder)
            next.open(folder).use { work -> check(next.openReader(work).resumeIndex == 1) }
            next.remove(folder)
            check(!has(tree) && next.listFavorites().isEmpty())
            check(root.resolve("2.png").readBytes().contentEquals(pixel))
            check(next.listPlugins().isEmpty())
        }
    } finally {
        if (!keep) {
            for (uri in listOf(tree, archive, broken)) {
                if (has(uri)) resolver.releasePersistableUriPermission(uri, read)
                context.revokeUriPermission(uri, read)
            }
            check(root.deleteRecursively())
        }
    }
}
