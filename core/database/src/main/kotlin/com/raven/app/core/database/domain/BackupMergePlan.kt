package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId

// RustParsers.request and the native V1 dispatcher both cap ordinary packets at 2 MiB.
internal const val MAX_DATABASE_PACKET_BYTES = 2 shl 20

/** Allocate equality tokens for one collection. Keys and hash values stay inside the VM. */
internal class BackupKeys<K> {
    private val keys = HashMap<K, Int>()
    operator fun get(key: K): Int = keys.getOrPut(key) { keys.size }
}

internal fun <T> RustParsers.Frame.source(rows: List<T>): T {
    val index = int()
    require(index in rows.indices)
    return rows[index]
}

internal fun RustParsers.Packet.optionalTimestamp(time: Long?) {
    flag(time != null)
    if (time != null) long(time)
}

internal fun RustParsers.Frame.optionalTimestamp(): Long? = if (flag()) long() else null

/** Select the latest entry per key. Only incoming entries win ties. */
internal fun <T> mergeRecentBySite(
    local: List<T>,
    incoming: List<T>,
    limit: Int,
    site: (T) -> SiteId,
    key: (T) -> String,
    stamp: (T) -> Long,
): List<T> {
    if (local.isEmpty() && incoming.isEmpty()) return emptyList()
    val rows = local + incoming
    if (12L + 16L * rows.size <= MAX_DATABASE_PACKET_BYTES) {
        return checkNotNull(RustParsers.request(60, {
            val keys = BackupKeys<String>()
            val sites = BackupKeys<SiteId>()
            int(limit)
            int(local.size)
            int(rows.size)
            for (row in rows) {
                int(keys[key(row)])
                int(sites[site(row)])
                long(stamp(row))
            }
        }) { indices(rows.size).map(rows::get) }) { "Rust recent records merge (op 60) unavailable" }
    }

    val byKey = linkedMapOf<String, T>()
    rows.forEachIndexed { index, row ->
        val id = key(row)
        val previous = byKey[id]
        if (previous == null || stamp(row).isNewerThan(stamp(previous), index >= local.size)) {
            byKey[id] = row
        }
    }
    return byKey.values.groupBy(site).values
        .flatMap { group -> group.sortedByDescending(stamp).take(limit) }
        .sortedByDescending(stamp)
}

/** The three optional text fields are represented by presence bits and source indices. */
internal fun <T> nativeBookmarks(
    local: List<T>,
    incoming: List<T>,
    valid: (T) -> Boolean,
    key: (T) -> String,
    createdAt: (T) -> Long,
    fields: (T) -> Int,
    extent: (T) -> Long,
    combine: (T, T, T, T, Long) -> T,
): List<T>? {
    val first = local.filter(valid)
    val rows = first + incoming.filter(valid)
    if (rows.isEmpty()) return emptyList()
    if (12L + 24L * rows.size > MAX_DATABASE_PACKET_BYTES) return null
    return checkNotNull(RustParsers.request(67, {
        val keys = BackupKeys<String>()
        int(rows.size)
        int(first.size)
        int(rows.size)
        for (row in rows) {
            int(keys[key(row)])
            long(createdAt(row))
            int(fields(row))
            long(extent(row))
        }
    }) {
        buildList<T> {
            while (hasRemaining()) add(combine(source(rows), source(rows), source(rows), source(rows), long()))
        }
    }) { "Rust bookmark merge (op 67) unavailable" }
}

internal fun presentFields(first: String?, second: String?, third: String? = null): Int =
    (if (first.isNullOrBlank()) 0 else 1) or
        (if (second.isNullOrBlank()) 0 else 2) or
        (if (third.isNullOrBlank()) 0 else 4)
