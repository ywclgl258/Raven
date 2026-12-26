package com.raven.app.core.media.storage

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.novel.NovelHtmlTextExtractor
import java.io.File
import java.io.InputStream

/** SAF streams may be pipes. Keep only a bounded, seekable compressed copy in app cache. */
internal inline fun <T> withIndexedArchive(
    input: InputStream,
    maxBytes: Long,
    checkActive: () -> Unit,
    block: (File) -> T,
): T {
    val archive = File.createTempFile("raven-import-", ".zip")
    try {
        input.use {
            archive.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var bytes = 0L
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytes += count
                    // Allow for ZIP headers, the central directory and DEFLATE overhead.
                    check(bytes <= maxBytes + (32L shl 20)) { "压缩包体积超过上限" }
                    output.write(buffer, 0, count)
                }
            }
        }
        checkActive()
        return block(archive)
    } finally {
        if (!archive.delete() && archive.exists()) RavenLog.w("IndexedArchive", "Unable to remove cached archive")
    }
}

internal fun <T : Any> File.archiveOperation(
    op: Int,
    fields: RustParsers.Packet.() -> Unit = {},
    read: RustParsers.Frame.() -> T,
): T = checkNotNull(RustParsers.request(op, {
    text(absolutePath)
    fields()
}) {
    check(flag()) { text() }
    read()
}) { "无法读取压缩包（Rust $op）" }

internal fun RustParsers.Frame.archiveEntry() = IndexedEntry(text(), long(), long())

internal class IndexedEntry(val name: String, private val offset: Long, val size: Long) {
    fun extract(archive: File, target: File) {
        archive.archiveOperation(747, { request(target, false) }) { check(!flag()) }
    }

    fun paragraphs(archive: File): List<String> = withTemporaryEntry(archive) { legacy ->
        archive.archiveOperation(747, { request(legacy, true) }) {
            if (flag()) buildList { while (hasRemaining()) add(text()) }
            else NovelHtmlTextExtractor.extractChapter(legacy.readBytes())
        }
    }

    fun <T> read(archive: File, block: (File) -> T): T = withTemporaryEntry(archive) { temp ->
        extract(archive, temp)
        block(temp)
    }

    private fun RustParsers.Packet.request(target: File, chapter: Boolean) {
        text(name)
        long(offset)
        long(size)
        text(target.absolutePath)
        flag(chapter)
    }

    private inline fun <T> withTemporaryEntry(archive: File, block: (File) -> T): T {
        val temp = File(archive.parentFile, "${archive.name}.entry")
        try {
            return block(temp)
        } finally {
            if (temp.exists() && !temp.delete()) RavenLog.w("IndexedArchive", "Unable to remove cached entry")
        }
    }
}
