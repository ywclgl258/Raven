package com.raven.app.shared.bridge

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException

// Two silent black frames, generated from lavfi color, 32x32 at 2 fps, H.264 baseline.
private val clip = Base64.decode(
    "AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAAIZnJlZQAAACNtZGF0AAAADWWIhAU8mKAAP78nXXgAAAAGQZo4" +
        "CXlgAAADBm1vb3YAAABsbXZoZAAAAAAAAAAAAAAAAAAAA+gAAAPoAAEAAAEAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAA" +
        "AQAAAAAAAAAAAAAAAAAAQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAIAAAJVdHJhawAAAFx0a2hkAAAAAwAAAAAA" +
        "AAAAAAAAAQAAAAAAAAPoAAAAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAQAAAAAAAAAAAAAAAAAAQAAAAAAgAAAA" +
        "IAAAAAAAJGVkdHMAAAAcZWxzdAAAAAAAAAABAAAD6AAAAAAAAQAAAAABzW1kaWEAAAAgbWRoZAAAAAAAAAAAAAAAAAAAQAAA" +
        "AEAAVcQAAAAAAC1oZGxyAAAAAAAAAAB2aWRlAAAAAAAAAAAAAAAAVmlkZW9IYW5kbGVyAAAAAXhtaW5mAAAAFHZtaGQAAAAB" +
        "AAAAAAAAAAAAAAAkZGluZgAAABxkcmVmAAAAAAAAAAEAAAAMdXJsIAAAAAEAAAE4c3RibAAAALhzdHNkAAAAAAAAAAEAAACo" +
        "YXZjMQAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAgACAASAAAAEgAAAAAAAAAAQxMYXZjIGxpYngyNjQAAAAAAAAAAAAAAAAA" +
        "AAAAAAAAABj//wAAAC5hdmNDAULACv/hABZnQsAK2QlsBEAAAAMAQAAAAwEDxImSAQAFaMuDyyAAAAAQcGFzcAAAAAEAAAAB" +
        "AAAAFGJ0cnQAAAAAAAAA2AAAAAAAAAAYc3R0cwAAAAAAAAABAAAAAgAAIAAAAAAUc3RzcwAAAAAAAAABAAAAAQAAABxzdHNj" +
        "AAAAAAAAAAEAAAABAAAAAgAAAAEAAAAcc3RzegAAAAAAAAAAAAAAAgAAABEAAAAKAAAAFHN0Y28AAAAAAAAAAQAAADAAAAA9" +
        "dWR0YQAAADVtZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAAAhpbHN0",
)

internal val pixel = Base64.decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
)

internal fun rejected(reason: String, action: () -> Unit) {
    try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        check(e.message?.contains(reason) == true) { "Unexpected rejection: $e" }
        return
    }
    error("Missing rejection for $reason")
}

/** Check the same isolated records, binary pages and media URI on desktop and Android. */
internal fun verifyLibraryOpening(
    root: File,
    checkFrame: (String) -> Unit,
    checkPage: (ByteArray) -> Unit,
    withoutReadPermission: ((File, () -> Unit) -> Unit)? = null,
) {
    val path = File(root, "offline.db").absolutePath
    val archive = File(root, "藏书 #42.cbz")
    val movie = File(root, "视频 #42.mp4").apply { writeBytes(clip) }
    val folder = File(root, "book").apply { check(mkdir()) }
    val second = pixel + byteArrayOf(0)
    ZipOutputStream(archive.outputStream()).use { zip ->
        for ((name, data) in listOf("10.png" to second, "2.png" to pixel, "notes.txt" to pixel)) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
    }
    File(folder, "10.png").writeBytes(second)
    File(folder, "2.png").writeBytes(pixel)
    val photo = FavoriteRecordModel("coserslove", "PHOTO", "42", "相册", "https://example.invalid/42", addedAt = 1)
    val video = photo.copy(siteId = "cospie", kind = "video", title = "影像")
    val book = LibraryDownloadModel(
        "book", photo.siteId, photo.targetId, photo.title, "PHOTO", "COMPLETED", 1f,
        true, "PRIVATE", archive.length(), archive.absolutePath,
    )
    val film = book.copy(
        id = "movie", siteId = video.siteId, kind = "VIDEO", title = video.title,
        pinnedKeep = false, sizeBytes = movie.length(), localPath = movie.absolutePath,
    )
    fun RavenCoreBridge.favorite(fav: FavoriteRecordModel) = openFavorite(fav.siteId, fav.kind, fav.targetId)
    RavenCoreBridge.open(path).use { bridge ->
        rejected("记录已移除") { bridge.favorite(photo) }
        bridge.upsertFavorite(photo)
        bridge.upsertFavorite(video)
        bridge.saveLibraryDownload(book.copy(id = "other", mediaId = "43"))
        bridge.favorite(photo).use { check(it.route == WorkRoute.SAVED_INFO && it.url.isEmpty()) }
        bridge.saveLibraryDownload(book)
        bridge.saveLibraryDownload(film.copy(status = "RUNNING", progress = .5f))
        rejected("记录已移除") { bridge.openDownload(film.id) }
        bridge.favorite(video).use { check(it.route == WorkRoute.SAVED_INFO) }
        bridge.changeDownloadStatus(film.id, "COMPLETED", 1f)
        rejected("标识不匹配") { bridge.saveLibraryDownload(film.copy(siteId = photo.siteId)) }
        check(bridge.listPlugins().isEmpty())
    }
    RavenCoreBridge.open(path).use { bridge ->
        check(bridge.listLibraryDownloads().single { it.id == film.id } == film)
        bridge.favorite(photo).use { work ->
            check(work.route == WorkRoute.LOCAL_READER && work.url.isEmpty())
            val pages = checkNotNull(work.book)
            check(pages.pageCount == 2)
            check(pages.readPage(0).contentEquals(pixel))
            check(pages.readPage(1).contentEquals(second))
            checkPage(pages.readPage(0))
            rejected("无法读取") { pages.readPage(2) }
            bridge.setSiteHidden(photo.siteId, true)
            rejected("记录已移除") { pages.readPage(0) }
            rejected("记录已移除") { bridge.favorite(photo) }
            rejected("记录已移除") { bridge.openDownload(book.id) }
            bridge.setSiteHidden(photo.siteId, false)
        }
        bridge.openDownload(book.id).use { check(it.route == WorkRoute.LOCAL_READER) }
        bridge.favorite(video).use { work ->
            check(work.route == WorkRoute.LOCAL_PLAYER && work.book == null)
            check(work.url.startsWith("file:///"))
            check(File(java.net.URI(work.url)).canonicalFile == movie.canonicalFile)
            checkFrame(work.url)
        }
        bridge.openDownload(film.id).use { check(it.route == WorkRoute.LOCAL_PLAYER) }
        withoutReadPermission?.let { deny ->
            deny(movie) {
                rejected("访问权限") { bridge.favorite(video).close() }
                rejected("访问权限") { bridge.openDownload(film.id).close() }
            }
            bridge.favorite(video).use { checkFrame(it.url) }
        }
        check(movie.delete())
        rejected("无法读取") { bridge.favorite(video) }
        movie.writeBytes(clip)
        bridge.favorite(video).use { check(it.route == WorkRoute.LOCAL_PLAYER) }
        bridge.saveLibraryDownload(book.copy(localPath = folder.absolutePath))
        bridge.openDownload(book.id).use { work ->
            val pages = checkNotNull(work.book)
            check(pages.readPage(0).contentEquals(pixel))
            check(pages.readPage(1).contentEquals(second))
        }
        bridge.setSiteHidden(video.siteId, true)
        check(bridge.cleanupCompletedDownloads() == 0)
        bridge.setSiteHidden(video.siteId, false)
        check(bridge.cleanupCompletedDownloads() == 1)
        check(movie.isFile)
        bridge.favorite(video).use { check(it.route == WorkRoute.SAVED_INFO) }
        bridge.deleteFavorite(photo.siteId, photo.kind, photo.targetId)
        rejected("记录已移除") { bridge.favorite(photo) }
        bridge.openDownload(book.id).use { check(it.route == WorkRoute.LOCAL_READER) }
        check(bridge.listPlugins().isEmpty())
    }
}

internal suspend fun verifyReaderProgress(root: File) {
    val db = root.resolve("reader.db").absolutePath
    val folder = root.resolve("pages").apply { check(mkdir()) }
    repeat(4) { index -> folder.resolve("$index.png").writeBytes(pixel) }
    val item = LibraryDownloadModel(
        "reading", "coserslove", "42", "RavenResume", "PHOTO", "COMPLETED", 1f,
        true, "PRIVATE", pixel.size * 4L, folder.absolutePath,
    )
    RavenCoreBridge.open(db).use { bridge ->
        bridge.saveLibraryDownload(item)
        bridge.openDownload(item.id).use { work ->
            val content = bridge.openReader(work)
            check(content.resumeIndex == 0 && content.totalPages == 4 && content.pageUrls.isEmpty())
            check(content.saveProgress(2))
            rejected("越界") { content.saveProgress(4) }
            rejected("越界") { content.saveProgress(-1) }
            bridge.setSiteIncognito(item.siteId, true)
            check(!content.saveProgress(1))
            bridge.setSiteIncognito(item.siteId, false)
            bridge.setGlobalIncognito(true)
            check(!content.saveProgress(0))
            bridge.setGlobalIncognito(false)
            bridge.setSiteHidden(item.siteId, true)
            check(!content.saveProgress(3))
            check(bridge.searchLibrary(item.title, 10).isEmpty())
        }
    }
    RavenCoreBridge.open(db).use { bridge ->
        bridge.setSiteHidden(item.siteId, false)
        bridge.openDownload(item.id).use { work ->
            val content = bridge.openReader(work)
            check(content.resumeIndex == 2)
            check(checkNotNull(work.book).readPage(content.resumeIndex).contentEquals(pixel))
            val hit = bridge.searchLibrary(item.title, 10).single { it.source == "reading_progress" }
            check(hit.pageNumber == 3L && hit.url.isEmpty())
            check(content.saveProgress(3))
        }
        check(bridge.listPlugins().isEmpty())
    }
    check(folder.resolve("3.png").delete())
    check(folder.resolve("2.png").delete())
    RavenCoreBridge.open(db).use { bridge ->
        bridge.openDownload(item.id).use { work ->
            val content = bridge.openReader(work)
            check(content.totalPages == 2 && content.resumeIndex == 1)
        }
    }
}
