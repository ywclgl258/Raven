package com.raven.app.core.common

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.RavenBackupPayload
import java.io.Closeable
import java.security.SecureRandom
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream

/**
 * Owns one immutable authenticated document. Reading a page does not advance a shared cursor.
 * A caller dropping a preview must close it, including on cancellation or replacement.
 */
class NativeBackupPreview private constructor(
    private val key: ByteArray,
    val metadata: RavenBackupPayload,
    private val sections: Set<String>,
) : Closeable {
    private var closed = false

    private fun pages(name: String): Sequence<RavenBackupPayload> = sequence {
        if (name !in sections) return@sequence
        var offset = 0
        do {
            val (next, json) = checkNotNull(request("PAGE", { text(name); int(offset) }) {
                int() to bytes()
            }) { "备份预览已失效，请重新导入" }
            val page = decode(json)
            require(next == 0 || next > offset)
            yield(page)
            offset = next
        } while (offset != 0)
    }

    /** Explicit whole-payload access for clients of the original preview API. */
    fun materialize(): RavenBackupPayload {
        fun <T> rows(name: String, read: (RavenBackupPayload) -> List<T>): List<T> =
            pages(name).flatMap(read).toList()
        return metadata.copy(
            watchProgress = rows("watchProgress", RavenBackupPayload::watchProgress),
            readingProgress = rows("readingProgress", RavenBackupPayload::readingProgress),
            favorites = rows("favorites", RavenBackupPayload::favorites),
            shelves = rows("shelves", RavenBackupPayload::shelves),
            shelfItems = rows("shelfItems", RavenBackupPayload::shelfItems),
            smartShelves = rows("smartShelves", RavenBackupPayload::smartShelves),
            pageBookmarks = rows("pageBookmarks", RavenBackupPayload::pageBookmarks),
            timeBookmarks = rows("timeBookmarks", RavenBackupPayload::timeBookmarks),
            imageFavorites = rows("imageFavorites", RavenBackupPayload::imageFavorites),
            tagSubscriptions = rows("tagSubscriptions", RavenBackupPayload::tagSubscriptions),
            seriesFollows = rows("seriesFollows", RavenBackupPayload::seriesFollows),
            savedSearches = rows("savedSearches", RavenBackupPayload::savedSearches),
            updateInbox = rows("updateInbox", RavenBackupPayload::updateInbox),
            blockedTerms = rows("blockedTerms", RavenBackupPayload::blockedTerms),
            searchHistory = rows("searchHistory", RavenBackupPayload::searchHistory),
            playbackPreferences = rows("playbackPreferences", RavenBackupPayload::playbackPreferences),
            readerPreferences = rows("readerPreferences", RavenBackupPayload::readerPreferences),
            customTagTranslations = rows("customTagTranslations", RavenBackupPayload::customTagTranslations),
            novelAnnotations = rows("novelAnnotations", RavenBackupPayload::novelAnnotations),
            readingSessions = rows("readingSessions", RavenBackupPayload::readingSessions),
        )
    }

    /** Called inside the transaction that also rebuilds the index and writes the restore journal. */
    fun mergeInto(connection: Int, now: Long): Map<Int, Int> =
        checkNotNull(request("MERGE", { int(connection); long(now) }) {
            buildMap { repeat(count(8)) { put(int(), int()) } }
        }) { "原生备份恢复失败，预览已过期或数据无效" }

    private fun <T> request(
        action: String,
        write: RustParsers.Packet.() -> Unit,
        read: RustParsers.Frame.() -> T,
    ): T? {
        return RustParsers.cryptoRequest(778, {
            text(action)
            // Never block UI teardown on a long SQLite merge. Rust retains the
            // document while a call is in flight, independently of this ticket.
            synchronized(this@NativeBackupPreview) {
                check(!closed) { "备份预览已释放" }
                bytes(key)
            }
            write()
        }, read)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        release(key)
    }

    companion object {
        private val random = SecureRandom()
        private val json = Json { ignoreUnknownKeys = true }

        @OptIn(ExperimentalSerializationApi::class)
        private fun decode(data: ByteArray): RavenBackupPayload = try {
            json.decodeFromStream(RavenBackupPayload.serializer(), data.inputStream())
        } finally {
            data.fill(0)
        }

        private fun release(key: ByteArray) {
            try {
                val released = RustParsers.cryptoRequest(778, { text("CLOSE"); bytes(key) }) { flag() }
                if (released != true) RavenLog.w("BackupPreview", "Unable to release native preview")
            } finally {
                key.fill(0)
            }
        }

        private class Opened(
            val format: Int,
            val metadata: ByteArray,
            val sections: Set<String>,
        )

        /** Transfer ownership only when the complete registry validation has succeeded. */
        fun <T> open(
            write: RustParsers.Packet.() -> Unit,
            onError: (Int) -> Nothing,
            validate: (Int, RavenBackupPayload, (String) -> Sequence<RavenBackupPayload>) -> T,
        ): Pair<NativeBackupPreview, T> {
            val key = ByteArray(16).also(random::nextBytes)
            var transferred = false
            try {
                val frame = RustParsers.cryptoRequest(778, {
                    text("OPEN")
                    bytes(key)
                    write()
                }) {
                    if (flag()) Opened(int(), bytes(), buildSet { repeat(count(4)) { add(text()) } })
                    else Opened(-int(), byteArrayOf(), emptySet())
                }
                if (frame == null) onError(0)
                if (frame.format < 0) onError(-frame.format)
                val preview = NativeBackupPreview(key, decode(frame.metadata), frame.sections)
                val pending = frame.sections.toMutableSet()
                val result = validate(frame.format, preview.metadata) { name ->
                    sequence {
                        yieldAll(preview.pages(name))
                        pending.remove(name)
                    }
                }
                require(pending.isEmpty()) { "Unvalidated backup collections" }
                return (preview to result).also { transferred = true }
            } finally {
                if (!transferred) release(key)
            }
        }
    }
}
