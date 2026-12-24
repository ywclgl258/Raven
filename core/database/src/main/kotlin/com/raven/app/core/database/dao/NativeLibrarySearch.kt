package com.raven.app.core.database.dao

import androidx.sqlite.db.SimpleSQLiteQuery
import com.raven.app.core.common.RustParsers

/** Only the selected positions and bind parameters cross the bridge. Keep the
 * Room projections on the transaction thread throughout both search passes. */
private data class Page(
    val pass: Int,
    val excluded: Int,
    val ceiling: Long,
    val query: SimpleSQLiteQuery?,
)

internal suspend fun RoomLibraryFtsDao.nativeSearch(
    query: String,
    limit: Int,
    hiddenSites: List<String>,
    revealPrivate: Boolean,
): List<LibrarySearchRow>? = nativeLibrarySearch(
    query = query,
    limit = limit,
    hiddenSites = hiddenSites,
    revealPrivate = revealPrivate,
    searchCandidates = ::searchCandidates,
)

internal suspend fun nativeLibrarySearch(
    query: String,
    limit: Int,
    hiddenSites: List<String>,
    revealPrivate: Boolean,
    searchCandidates: suspend (SimpleSQLiteQuery) -> List<LibrarySearchCandidate>,
): List<LibrarySearchRow>? {
    val fragment = query.trim().take(256)
    if (fragment.isEmpty() || limit <= 0) return emptyList()
    // Match LibraryFtsDao when the UTF-16 limit splits a pair. Only prefix
    // tokenization needs a valid UTF-8 copy; bind the original for infix.
    val terms = if (fragment.any { it.isSurrogate() }) fragment.encodeToByteArray().decodeToString() else fragment
    val hidden = if (revealPrivate) emptyList() else hiddenSites.distinct()
    // page_query reserves four SQLite bindings before prefix exclusions.
    if (hidden.size > 995) return null
    val hits = ArrayList<LibrarySearchRow>()
    var page = Page(0, 0, Long.MAX_VALUE, null)
    var candidates = emptyList<LibrarySearchCandidate>()
    while (true) {
        val nextPage = RustParsers.largeRequest(512, {
            text(terms)
            int(limit)
            int(hidden.size)
            hidden.forEach { bytes(it.encodeToByteArray()) }
            int(page.pass)
            int(page.excluded)
            int(hits.size)
            long(page.ceiling)
            int(candidates.size)
            candidates.forEach { row ->
                long(row.hit.rowId)
                when {
                    hidden.isEmpty() || row.hit.source != "smart_shelves" -> int(0)
                    row.shelfFilter == null -> int(2)
                    else -> {
                        int(1)
                        bytes(row.shelfSite.orEmpty().encodeToByteArray())
                        bytes(row.shelfFilter.encodeToByteArray())
                    }
                }
            }
        }) {
            val selected = indices(candidates.size)
            require(hits.size + selected.size <= limit.coerceIn(0, 200))
            selected.forEachIndexed { index, position ->
                require(index == 0 || position > selected[index - 1])
                hits.add(candidates[position].hit)
            }
            val pass = int().also { require(it in 0..2) }
            if (pass == 0) return@largeRequest Page(0, 0, 0, null)
            val excluded = int().also { require(it in 0..hits.size) }
            val term = text()
            val ceiling = long()
            val size = int().also { require(it in 1..200) }
            val sql = text()
            require(sql.startsWith("WITH hidden_members AS (") && sql.endsWith("ORDER BY rowid DESC LIMIT ?"))
            require(sql.count { it == '?' } == 4 + excluded + hidden.size)
            require(pass > page.pass || (pass == page.pass && ceiling < page.ceiling))
            val args = buildList<Any> {
                repeat(excluded) { add(hits[it].rowId) }
                add(if (pass == 2) fragment else term)
                add(ceiling)
                add(revealPrivate)
                addAll(hidden)
                add(size)
            }
            Page(pass, excluded, ceiling, SimpleSQLiteQuery(sql, args.toTypedArray()))
        }
        page = checkNotNull(nextPage) { "Rust op 512 unavailable" }
        val next = page.query
        if (next == null) return hits
        candidates = searchCandidates(next)
    }
}
