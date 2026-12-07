package com.raven.app.core.media.storage

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Copies and checks download files. The caller commits the root switch after verification. */
internal suspend fun migrateStorageFiles(
    source: StorageLayout,
    destination: StorageLayout,
    createDestination: () -> Unit,
    copyVideos: suspend () -> Unit,
    isCompleteComicBook: (File) -> Boolean,
    readSidecar: (File) -> DiskSidecarRecord?,
    noteSharedGallery: (String) -> Unit,
    onProgress: (Long, Long, String) -> Unit,
): StorageMigrationResult {
    val checkActive = currentCoroutineContext()::ensureActive
    check(source.root.canonicalPath != destination.root.canonicalPath) { "来源目录与目标目录相同" }
    for (layout in listOf(source, destination)) {
        for (dir in listOf(layout.videoMetaDir, layout.videoCacheDir) + layout.mediaOfflineDirs) {
            ensureConfined(layout.root, dir)
        }
    }
    createDestination()

    val comics = collectFiles(source.comicsDir, source.root, checkActive)
    val plan = planComics(comics, source, destination, isCompleteComicBook, checkActive)
    // Audio and novel offline folders are copied verbatim; their per-item sidecars live inside.
    val extraOffline = listOf(source.audioDir to destination.audioDir, source.novelDir to destination.novelDir)
        .flatMap { (fromDir, toDir) ->
            collectFiles(fromDir, source.root, checkActive).map { it to File(toDir, it.relativeTo(fromDir).path) }
        }
    val files = collectFiles(source.videoMetaDir, source.root, checkActive)
        .map { it to File(destination.videoMetaDir, it.relativeTo(source.videoMetaDir).path) } +
        comics.filterNot { preservesComic(it, source.comicsDir, plan.preserved, readSidecar) }
            .map { it to File(destination.comicsDir, it.relativeTo(source.comicsDir).path) } +
        extraOffline
    files.forEach { (from, to) ->
        ensureConfined(source.root, from)
        ensureConfined(destination.root, to)
    }

    // Media3 spans are owned and copied by the video cache owner.
    copyVideos()
    checkActive()
    plan.completedDestinations.forEach { deleteCompletionMarker(it) }

    val totalBytes = files.sumOf { it.first.length() }
    var doneBytes = 0L
    var copied = 0
    var skipped = 0
    // Publish completion markers only after all payloads have been verified.
    for ((from, to) in files.sortedBy { it.first.name == "complete" }) {
        checkActive()
        ensureConfined(source.root, from)
        ensureConfined(destination.root, to)
        doneBytes += from.length()
        onProgress(doneBytes, totalBytes, from.name)
        checkActive()
        if (filesIdentical(from, to, checkActive)) skipped++
        else {
            copyVerified(from, to, destination.root, checkActive)
            copied++
        }
    }

    verifyCompletedBooks(plan.completedDestinations, isCompleteComicBook)
    plan.bookFolders.forEach { noteSharedGallery(it.replace(File.separatorChar, '/')) }
    checkActive()
    val mb = doneBytes / (1024L * 1024L)
    return StorageMigrationResult(
        copiedFiles = copied,
        skippedFiles = skipped,
        totalBytes = doneBytes,
        pendingLocation = StorageLocation.SHARED,
        summary = "已复制并校验 $copied 个文件（跳过 $skipped 个），共 $mb MB；" +
            "视频缓存由下载缓存自查，重启后生效，应用内原文件保留",
    )
}

private data class ComicMigrationPlan(
    val bookFolders: List<String>,
    val preserved: Set<String>,
    val completedDestinations: List<File>,
)

private fun planComics(
    comicFiles: List<File>,
    source: StorageLayout,
    destination: StorageLayout,
    isCompleteComicBook: (File) -> Boolean,
    checkActive: () -> Unit,
): ComicMigrationPlan {
    val bookFolders = comicFiles.mapNotNull { file ->
        val parts = file.relativeTo(source.comicsDir).path.split(File.separatorChar)
        if (parts.size < 3) null else "${parts[0]}${File.separator}${parts[1]}"
    }.distinct()
    val preserved = mutableSetOf<String>()
    val completeCopies = mutableListOf<File>()
    for (relative in bookFolders) {
        checkActive()
        val from = File(source.comicsDir, relative)
        val to = File(destination.comicsDir, relative)
        ensureConfined(destination.root, to)
        val destFiles = collectFiles(to, destination.root, checkActive)
        when {
            isCompleteComicBook(to) -> preserved += relative
            isCompleteComicBook(from) -> completeCopies += to
            destFiles.isNotEmpty() -> checkCompatiblePartial(from, to, source.root, destFiles, checkActive, relative)
        }
    }
    return ComicMigrationPlan(bookFolders, preserved, completeCopies)
}

private fun checkCompatiblePartial(
    from: File, to: File, sourceRoot: File, destFiles: List<File>, checkActive: () -> Unit, relative: String,
) {
    val srcNames = collectFiles(from, sourceRoot, checkActive).map { it.relativeTo(from).path }.toSet()
    val compatible = destFiles.all { file ->
        val path = file.relativeTo(to).path
        path in srcNames && filesIdentical(File(from, path), file, checkActive)
    }
    check(compatible) { "同一图集存在冲突的未完成副本，已停止迁移并保留两边文件：$relative" }
}

private fun preservesComic(
    file: File, comicsDir: File, preserved: Set<String>, readSidecar: (File) -> DiskSidecarRecord?,
): Boolean {
    val relative = file.relativeTo(comicsDir).path
    if (preserved.any { relative.startsWith(it + File.separator) }) return true
    if (file.parentFile != comicsDir || file.extension != "json") return false
    val sidecar = readSidecar(file)?.takeIf { it.kind != DownloadKind.VIDEO } ?: return false
    val key = "${sidecar.siteId.value}${File.separator}${StorageRootManager.sha256Hex(sidecar.mediaId)}"
    return key in preserved
}

private fun ensureConfined(root: File, file: File) {
    val base = root.canonicalPath
    val target = file.canonicalPath
    check(target == base || target.startsWith(base + File.separator)) { "迁移路径超出允许范围：${file.path}" }
}

private fun collectFiles(dir: File, root: File, checkActive: () -> Unit): List<File> {
    if (!dir.exists()) return emptyList()
    ensureConfined(root, dir)
    return dir.walkTopDown()
        .onEnter {
            checkActive()
            ensureConfined(root, it)
            true
        }
        .onFail { _, error -> throw error }
        .filter { file ->
            checkActive()
            ensureConfined(root, file)
            file.isFile
        }
        .toList()
}

private fun filesIdentical(first: File, second: File, checkActive: () -> Unit): Boolean =
    second.isFile && first.length() == second.length() &&
        digestFile(first, checkActive).contentEquals(digestFile(second, checkActive))

private fun digestFile(file: File, checkActive: () -> Unit, output: OutputStream? = null): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
            output?.write(buffer, 0, count)
        }
    }
    return digest.digest()
}

private fun copyVerified(from: File, to: File, destinationRoot: File, checkActive: () -> Unit) {
    val parent = checkNotNull(to.parentFile)
    val temp = File(parent, "${to.name}.importing")
    ensureConfined(destinationRoot, temp)
    try {
        check(parent.mkdirs() || parent.isDirectory) { "无法创建目录：${parent.path}" }
        val sourceDigest = temp.outputStream().use { digestFile(from, checkActive, it) }
        val verifiedTemp = digestFile(temp, checkActive)
        check(temp.length() == from.length() && sourceDigest.contentEquals(verifiedTemp)) { "${from.name} SHA-256 校验不一致" }
        checkActive()
        AtomicFiles.publish(temp, to)
    } catch (error: IOException) {
        throw IOException("${from.name} 复制失败，下载位置未切换：${error.message}", error)
    } finally {
        suspendRunCatching { temp.delete() || !temp.exists() }
            .onSuccess { if (!it) RavenLog.w("StorageMigration", "Unable to remove partial migration file") }
            .onFailure { RavenLog.w("StorageMigration", "Unable to remove partial migration file", it) }
    }
}

private fun deleteCompletionMarker(book: File) {
    val marker = File(book, "complete")
    check(!marker.exists() || marker.delete()) { "无法清理旧图集完成标记" }
}

private fun verifyCompletedBooks(books: List<File>, isCompleteComicBook: (File) -> Boolean) {
    val invalid = books.filterNot(isCompleteComicBook)
    invalid.forEach(::deleteCompletionMarker)
    check(invalid.isEmpty()) { "迁移后的图集完整性校验未通过，下载位置未切换" }
}
