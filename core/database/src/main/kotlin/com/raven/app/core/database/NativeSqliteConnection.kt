package com.raven.app.core.database

import com.raven.app.core.common.NativeBackupPreview
import com.raven.app.core.common.NativeScheduling
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.converter.RavenMediaTypeConverters
import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.domain.catalogEntry
import com.raven.app.core.database.domain.shelfFilter
import com.raven.app.core.database.mapper.sanitized
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.model.SmartShelfOverview
import com.raven.app.core.database.repository.cachedTags
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import java.io.Closeable

/**
 * P4/P9: JNI handle to the Rust-owned SQLite connection layer (operations 550..566, 568, 569 and 571..573,
 * provided by Android's `libraven_core.so` through the `raven-parsers/sqlite` feature). Responses start
 * with a status flag; SQLite failures surface as [IllegalStateException] with the native
 * message instead of an empty result.
 */
class NativeSqliteConnection private constructor(private val handle: Int) : Closeable {
    fun execute(sql: String, params: List<Any?> = emptyList()): Int =
        outcome(551, { text(sql); writeParams(params) }) { int() }

    fun query(sql: String, params: List<Any?> = emptyList()): List<List<Any?>> =
        outcome(552, { text(sql); writeParams(params) }) {
            List(count(Int.SIZE_BYTES)) {
                List(count(Int.SIZE_BYTES)) { readSqlValue() }
            }
        }

    internal fun <T> queryPage(
        sql: String,
        params: List<Any?>,
        offset: Int,
        map: (List<Any?>) -> T,
    ): Pair<Boolean, List<T>> = outcome(568, {
        text(sql)
        writeParams(params)
        int(offset)
    }) {
        val more = flag()
        more to List(count(Int.SIZE_BYTES)) {
            map(List(count(Int.SIZE_BYTES)) { readSqlValue() })
        }
    }

    private val mediaTypes = RavenMediaTypeConverters()

    private fun RustParsers.Packet.visibility(policy: PrivateLibraryVisibility?) {
        check(policy?.restoring != true)
        flag(policy?.revealPrivate == true)
        strings(policy?.hiddenSiteIds.orEmpty().map { it.value })
    }

    private fun RustParsers.Frame.work(): SmartShelfEntry {
        val site = SiteId(text())
        val media = text()
        val kind = mediaTypes.toMediaKind(text())
        val title = text()
        val url = text()
        val cover = text()
        val status = text().takeIf { it.isNotEmpty() }?.let(mediaTypes::toDownloadStatus)
        return catalogEntry(site, media, kind, title, url, cover, status) { cachedTags { text() } }
    }

    internal fun catalogPage(
        offset: Int,
        policy: PrivateLibraryVisibility?,
    ): Pair<Boolean, List<SmartShelfEntry>> = outcome(571, {
        int(offset)
        visibility(policy)
    }) {
        flag() to List(count(56)) { work() }
    }

    // Legacy tag JSON and oversized frames use the paged catalog with the same rule evaluator.
    // SQL errors always propagate. No partial rule result can be displayed.
    private fun <T> filteredCatalog(
        operation: Int,
        policy: PrivateLibraryVisibility?,
        shelves: List<SmartShelf>,
        now: Long,
        decode: RustParsers.Frame.(SmartShelf, Int) -> T,
    ): List<T>? {
        if (shelves.isEmpty()) return emptyList()
        return RustParsers.request(operation, {
            int(handle)
            visibility(policy)
            int(shelves.size)
            for (shelf in shelves) {
                shelfFilter(shelf, shelf.filterSpec.sanitized(), now, SmartShelfEvaluator.MAX_RESULTS)
            }
        }) {
            if (!flag()) error(text())
            if (!flag()) emptyList()
            else {
                require(count(8) == shelves.size)
                shelves.map { shelf -> decode(shelf, int().also { require(it >= 0) }) }
            }
        }?.takeIf { it.isNotEmpty() }
    }

    internal fun shelfOverviews(
        policy: PrivateLibraryVisibility?,
        shelves: List<SmartShelf>,
        now: Long,
    ): List<SmartShelfOverview>? = filteredCatalog(572, policy, shelves, now) { shelf, total ->
        val size = count(Int.SIZE_BYTES)
        require(size <= minOf(3, total))
        SmartShelfOverview(shelf, total, List(size) { text() })
    }

    internal fun shelfEntries(
        policy: PrivateLibraryVisibility?,
        shelf: SmartShelf,
        now: Long,
    ): List<SmartShelfEntry>? = filteredCatalog(573, policy, listOf(shelf), now) { _, total ->
        val size = count(56)
        require(size == minOf(SmartShelfEvaluator.MAX_RESULTS, total))
        List(size) { work() }
    }?.single()

    fun takeCommittedChanges(): List<String> =
        outcome(554, {}) { List(count(Int.SIZE_BYTES)) { text() } }

    fun snapshotTo(path: String) {
        outcome(555, { text(path) }) {}
    }

    fun integrityCheck(): String = outcome(556, {}) { text() }

    /** P4 schema bootstrap / upgrade (op 566): create fresh v20 schema or migrate 1..20 -> 20. */
    fun bootstrapSchema(): String = outcome(566, {}) { text() }

    /** Only valid on the connection held by runWithoutFtsTriggers. */
    internal fun mergePrepared(preview: NativeBackupPreview, now: Long): Map<Int, Int> =
        preview.mergeInto(handle, now)

    internal fun saveFileStep(job: Long, now: Long): Boolean =
        NativeScheduling.saveFile(job, handle, now)

    internal fun mergeBackupRows(
        change: Change,
        total: Int,
        offset: Int,
        rows: List<Array<Any?>>,
        now: Long,
        shelfItems: Int,
    ): Int = checkNotNull(
        RustParsers.cryptoRequest(777, {
            int(handle)
            int(change.operation)
            int(total)
            int(offset)
            if (change == Change.RestoreShelf) {
                long(now)
                int(shelfItems)
            }
            int(rows.size)
            rows.forEach { row ->
                require(row.size == change.columns)
                writeParams(row.asList())
            }
        }) {
            check(flag()) { "Native restore rejected $change" }
            int()
        },
    ) { "Failed to merge $change at offset $offset" }

    fun walCheckpointTruncate(): Triple<Int, Int, Int> =
        outcome(557, {}) { Triple(int(), int(), int()) }

    /**
     * Reads `preference_values` rows for [scope] (optionally one [key]); op 560. An empty
     * [scope] reads every row across scopes (the key name is the full preference name).
     */
    fun readPreferences(scope: String, key: String? = null): List<NativePreferenceValue> =
        outcome(
            560,
            {
                text(scope)
                int(if (key == null) 0 else 1)
                if (key != null) text(key)
            },
        ) {
            List(count(Int.SIZE_BYTES)) { NativePreferenceValue(text(), text(), text(), long()) }
        }

    /** Upserts one `preference_values` row; op 561. */
    fun writePreference(
        scope: String,
        key: String,
        type: String,
        value: String,
        updatedAt: Long,
    ) {
        outcome(561, {
            text(scope)
            text(key)
            text(type)
            text(value)
            long(updatedAt)
        }) {}
    }

    /**
     * Deletes one `preference_values` row (op 563); returns the number of rows removed (0 when
     * the key was absent).
     */
    fun deletePreference(scope: String, key: String): Int =
        outcome(563, { text(scope); text(key) }) { int() }

    /**
     * Atomically applies [upserts] and expected [deletes] in one transaction; op 564. Every
     * write and every delete must affect exactly one row, otherwise the whole batch rolls back.
     */
    fun applyPreferences(
        upserts: List<NativePreferenceImport>,
        deletes: List<NativePreferenceDelete>,
    ): Int =
        outcome(564, {
            int(upserts.size)
            upserts.forEach { entry ->
                text(entry.scope)
                text(entry.key)
                text(entry.type)
                text(entry.value)
                long(entry.updatedAt)
            }
            int(deletes.size)
            deletes.forEach { entry ->
                text(entry.scope)
                text(entry.key)
            }
        }) { int() }

    /** Atomically upserts all [entries] in one transaction; returns the row count; op 562. */
    fun importPreferences(entries: List<NativePreferenceImport>): Int =
        outcome(562, {
            int(entries.size)
            entries.forEach { entry ->
                text(entry.scope)
                text(entry.key)
                text(entry.type)
                text(entry.value)
                long(entry.updatedAt)
            }
        }) { int() }

    override fun close() {
        outcome(553, {}) { flag() }
    }

    private inline fun <T> outcome(
        operation: Int,
        crossinline write: RustParsers.Packet.() -> Unit,
        crossinline read: RustParsers.Frame.() -> T,
    ): T {
        val result = RustParsers.request(operation, {
            int(handle)
            write()
        }) {
            if (!flag()) error(text())
            read()
        }
        if (result == null) error("native SQLite connection unavailable for operation $operation")
        return result
    }

    companion object {
        internal fun fromLibraryHandle(handle: Int): NativeSqliteConnection = NativeSqliteConnection(handle)

        fun openInMemory(): NativeSqliteConnection = open("")

        /**
         * Opens a database that must not be Room-owned: a file containing Room's
         * `room_master_table` marker is refused (used for the Rust-only preference database).
         */
        fun open(path: String): NativeSqliteConnection {
            val handle = RustParsers.request(550, { text(path) }) {
                if (!flag()) error(text())
                int()
            }
            if (handle == null) error("native SQLite connection unavailable for operation 550")
            return NativeSqliteConnection(handle)
        }

        /**
         * P4 cutover takeover (op 565): opens a database whose Room connection has been closed
         * and whose exclusive ownership by the Rust connection layer was confirmed by the caller.
         * A Room-owned file is allowed and keeps its `room_master_table` identity row intact so a
         * Room-based read path or rollback still validates it.
         */
        fun openForCutover(path: String): NativeSqliteConnection {
            val handle = RustParsers.request(565, { text(path) }) {
                if (!flag()) error(text())
                int()
            }
            if (handle == null) error("native SQLite connection unavailable for operation 565")
            return NativeSqliteConnection(handle)
        }
    }
}

/** One persisted `preference_values` row (P4 step 5). */
data class NativePreferenceValue(
    val key: String,
    val type: String,
    val value: String,
    val updatedAt: Long,
)

/** One row for [NativeSqliteConnection.importPreferences]. */
data class NativePreferenceImport(
    val scope: String,
    val key: String,
    val type: String,
    val value: String,
    val updatedAt: Long,
)

/** One expected delete for [NativeSqliteConnection.applyPreferences] (op 564). */
data class NativePreferenceDelete(
    val scope: String,
    val key: String,
)

private const val TAG_NULL = 0
private const val TAG_INTEGER = 1
private const val TAG_REAL = 2
private const val TAG_TEXT = 3
private const val TAG_BLOB = 4

private fun RustParsers.Packet.writeParams(params: List<Any?>) {
    int(params.size)
    params.forEach { value ->
        when (value) {
            null -> int(TAG_NULL)
            is Boolean -> {
                int(TAG_INTEGER)
                long(if (value) 1L else 0L)
            }
            is Int -> {
                int(TAG_INTEGER)
                long(value.toLong())
            }
            is Long -> {
                int(TAG_INTEGER)
                long(value)
            }
            is Float -> {
                int(TAG_REAL)
                long(value.toDouble().toRawBits())
            }
            is Double -> {
                int(TAG_REAL)
                long(value.toRawBits())
            }
            is String -> {
                int(TAG_TEXT)
                text(value)
            }
            is ByteArray -> {
                int(TAG_BLOB)
                bytes(value)
            }
            else -> error("unsupported SQLite parameter type ${value::class.simpleName}")
        }
    }
}

private fun RustParsers.Frame.readSqlValue(): Any? = when (int()) {
    TAG_NULL -> null
    TAG_INTEGER -> long()
    TAG_REAL -> Double.fromBits(long())
    TAG_TEXT -> text()
    TAG_BLOB -> bytes()
    else -> error("unknown SQLite value tag")
}
