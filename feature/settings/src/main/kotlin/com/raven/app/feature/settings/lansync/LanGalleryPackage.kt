package com.raven.app.feature.settings.lansync

import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
private data class GalleryPackageHeader(val files: List<LanMediaFileEntry> = emptyList())

internal object LanGalleryPackage {
    private const val MAX_FILES = 200_000
    private const val MAX_HEADER_BYTES = 8 * 1024 * 1024
    private const val COPY_BUFFER_BYTES = 64 * 1024
    private val MAGIC = byteArrayOf(
        'R'.code.toByte(), 'V'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
        'A'.code.toByte(), 'L'.code.toByte(), '0'.code.toByte(), '1'.code.toByte(), 1,
    )

    fun bookFolder(siteId: SiteId, mediaId: String, layout: StorageLayout): File =
        File(File(layout.comicsDir, siteId.value), StorageRootManager.sha256Hex(mediaId))

    /** Stable file order, with partials and paths outside the book excluded. */
    fun listFiles(folder: File): List<File>? {
        if (!folder.isDirectory) return null
        val root = runCatching { folder.canonicalFile }.getOrNull() ?: return null
        return folder.walkTopDown()
            .onEnter { dir -> runCatching { dir.canonicalFile.startsWith(root) }.getOrDefault(false) }
            .filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".importing") }
            .filter { file -> runCatching { file.canonicalFile.startsWith(root) }.getOrDefault(false) }
            .take(MAX_FILES + 1)
            .sortedBy { it.relativeTo(folder).path.replace(File.separatorChar, '/') }
            .toList()
            .takeIf { it.size <= MAX_FILES && it.sumOf(File::length) in 1..MAX_MEDIA_BYTES }
    }

    suspend fun export(folder: File, target: File, expectedBytes: Long, json: Json): Boolean {
        if (!File(folder, "book.json").isFile) return false
        val files = listFiles(folder) ?: return false
        val entries = files.map { file ->
            LanMediaFileEntry(file.relativeTo(folder).path.replace(File.separatorChar, '/'), file.length())
        }
        if (expectedBytes != 0L && entries.sumOf { it.sizeBytes } != expectedBytes) return false
        val header = json.encodeToString(GalleryPackageHeader.serializer(), GalleryPackageHeader(entries))
            .toByteArray(Charsets.UTF_8)
        if (header.size !in 1..MAX_HEADER_BYTES) throw IOException("媒体包清单超限")
        val context = currentCoroutineContext()
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        DataOutputStream(target.outputStream().buffered(COPY_BUFFER_BYTES)).use { out ->
            out.write(MAGIC)
            out.writeInt(header.size)
            out.write(header)
            for (file in files) {
                file.inputStream().use { input ->
                    while (true) {
                        context.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
        return true
    }

    suspend fun stage(payload: File, folder: File, expectedBytes: Long, json: Json) {
        payload.inputStream().use { source ->
            val input = DataInputStream(source.buffered(COPY_BUFFER_BYTES))
            try {
                val context = currentCoroutineContext()
                val magic = ByteArray(MAGIC.size).also(input::readFully)
                requireMedia(magic.contentEquals(MAGIC), "图集包标识无效")
                val headerLength = input.readInt()
                requireMedia(headerLength in 1..MAX_HEADER_BYTES, "图集包清单大小无效")
                val size = source.channel.size() - MAGIC.size - Int.SIZE_BYTES - headerLength
                requireMedia(size in 1..MAX_MEDIA_BYTES && (expectedBytes == 0L || size == expectedBytes), "图集包大小与所选条目不符")
                val header = ByteArray(headerLength).also(input::readFully)
                val entries = json.decodeFromString(GalleryPackageHeader.serializer(), header.toString(Charsets.UTF_8)).files
                val targets = validateTargets(entries, folder.canonicalFile, size) { context.ensureActive() }
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                for ((index, target) in targets.withIndex()) {
                    context.ensureActive()
                    val parent = requireNotNull(target.parentFile)
                    if (!parent.mkdirs() && !parent.isDirectory) throw IOException("无法创建图集暂存目录")
                    target.outputStream().use { out ->
                        var remaining = entries[index].sizeBytes
                        while (remaining > 0L) {
                            context.ensureActive()
                            val count = minOf(buffer.size.toLong(), remaining).toInt()
                            input.readFully(buffer, 0, count)
                            out.write(buffer, 0, count)
                            remaining -= count
                        }
                    }
                }
                requireMedia(input.read() == -1, "接收字节数与声明不符")
            } catch (error: EOFException) {
                throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "图集包提前结束", error)
            } catch (error: SerializationException) {
                throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "图集清单无效", error)
            }
        }
    }

    private fun validateTargets(entries: List<LanMediaFileEntry>, root: File, size: Long, checkActive: () -> Unit): List<File> {
        requireMedia(entries.size in 1..MAX_FILES && entries.any { it.relativePath == "book.json" }, "图集清单无效")
        val distinct = HashSet<File>(entries.size)
        var remaining = size
        val files = entries.map { entry ->
            checkActive()
            requireMedia(entry.sizeBytes in 0..remaining, "图集文件大小无效")
            remaining -= entry.sizeBytes
            val path = entry.relativePath
            requireMedia(path.none { it == '\\' || it.isISOControl() } && path.split('/').none { it.isBlank() || it == "." || it == ".." }, "图集文件路径无效")
            val file = File(root, path).canonicalFile
            requireMedia(file.startsWith(root) && distinct.add(file), "图集文件路径无效或重复")
            file
        }
        requireMedia(remaining == 0L, "接收字节数与声明不符")
        for (file in files) {
            var parent = file.parentFile
            while (parent != null && parent != root) {
                requireMedia(parent !in distinct, "图集文件与目录路径冲突")
                parent = parent.parentFile
            }
        }
        return files
    }
}
