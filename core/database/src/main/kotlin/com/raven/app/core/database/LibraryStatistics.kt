package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

data class LibrarySiteStats(
    val site: SiteId,
    val watches: Int,
    val duration: Long,
    val watchesCompleted: Int,
    val reads: Int,
    val pages: Int,
    val readsCompleted: Int,
    val favorites: Int,
    val downloads: Int,
    val bytes: Long,
)

data class LibraryStatistics(
    val hasData: Boolean = false,
    val shelves: Int = 0,
    val sites: List<LibrarySiteStats> = emptyList(),
    val days: Map<Long, Int> = emptyMap(),
    val kinds: Map<Pair<SiteId, String>, Int> = emptyMap(),
    val tagKeys: List<String> = emptyList(),
)

private val statsQuery by lazy {
    checkNotNull(RustParsers.request(570, { int(1) }) { text() }) { "Library statistics SQL unavailable" }
}

fun RustConnectionTransactionRunner.observeLibraryStatistics(
    policy: PrivateLibraryVisibility,
    cutoff: Long?,
    chartStart: Long,
): Flow<LibraryStatistics> {
    if (policy.restoring) return flowOf(LibraryStatistics())
    val hidden = RavenTypeConverters().fromStringList(policy.hiddenSiteIds.map { it.value })
    val params = listOf(cutoff ?: Long.MIN_VALUE, if (policy.revealPrivate) 1 else 0, hidden, chartStart)
    return observeTables(
        setOf("watch_progress", "reading_progress", "favorites", "download_items", "shelves", "shelf_items", "media_tag_cache"),
    ) {
        val rows = readLocked { it.query(statsQuery, params) }
        decodeStatistics(rows)
    }
}

private data class StatRow(val site: String, val key: String, val count: Int, val amount: Long, val completed: Int)

private fun decodeStatistics(rows: List<List<Any?>>): LibraryStatistics {
    val sections = rows.groupBy({ it[0] as String }) {
        StatRow(it[1] as String, it[2] as String, (it[3] as Long).toInt(), it[4] as Long, (it[5] as Long).toInt())
    }
    val meta = sections.getValue("meta").single()
    val sites = sections["site"].orEmpty().groupBy { it.site }.map { (id, entries) ->
        val sources = entries.associateBy { it.key }
        val watch = sources["watch"]
        val read = sources["read"]
        val download = sources["download"]
        LibrarySiteStats(
            SiteId.of(id), watch?.count ?: 0, watch?.amount ?: 0L, watch?.completed ?: 0,
            read?.count ?: 0, read?.amount?.toInt() ?: 0, read?.completed ?: 0,
            sources["favorite"]?.count ?: 0, download?.count ?: 0, download?.amount ?: 0L,
        )
    }
    return LibraryStatistics(
        hasData = meta.count != 0,
        shelves = meta.amount.toInt(),
        sites = sites,
        days = sections["day"].orEmpty().associate { it.amount to it.count },
        kinds = sections["kind"].orEmpty().associate { (SiteId.of(it.site) to it.key) to it.count },
        tagKeys = sections["tag"].orEmpty().map { "${it.site}:${it.key}" },
    )
}
