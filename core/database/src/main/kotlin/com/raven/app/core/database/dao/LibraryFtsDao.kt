package com.raven.app.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.Select
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.visibleSmartShelves
import com.raven.app.core.model.SiteId

/** Room projection. The row ID orders records and distinguishes entries for the same work. */
data class LibrarySearchRow(
    @ColumnInfo(name = "rowid") val rowId: Long,
    val source: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "target_id") val targetId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val url: String = "",
    @ColumnInfo(name = "page_number") val pageNumber: Int = 0,
    @ColumnInfo(name = "position_ms") val positionMs: Long = -1,
)

@Dao
abstract class RoomLibraryFtsDao : LibraryFtsDao() {
    @RawQuery
    internal abstract suspend fun searchCandidates(query: SupportSQLiteQuery): List<LibrarySearchCandidate>

    @RawQuery
    internal abstract suspend fun searchRows(query: SupportSQLiteQuery): List<LibrarySearchRow>

    @RawQuery
    internal abstract suspend fun smartShelves(query: SupportSQLiteQuery): List<SmartShelfEntity>
}

internal data class LibrarySearchCandidate(
    @Embedded val hit: LibrarySearchRow,
    @ColumnInfo(name = "shelf_site") val shelfSite: String?,
    @ColumnInfo(name = "shelf_filter") val shelfFilter: String?,
)

@Dao
abstract class LibraryFtsDao {
    /** Searches literal user text. Prefix matches come first, then literal infix matches. */
    @Transaction
    open suspend fun search(
        query: String,
        limit: Int = 50,
        hiddenSites: List<String> = emptyList(),
        revealPrivate: Boolean = false,
    ): List<LibrarySearchRow> {
        if (limit <= 0) return emptyList()
        val fragment = query.trim().take(256)
        if (fragment.isEmpty()) return emptyList()
        // Truncation can split a surrogate pair. A replacement character is a token separator.
        val terms = if (fragment.any { it.isSurrogate() }) fragment.encodeToByteArray().decodeToString() else fragment
        val (matchQuery, boundedLimit) = checkNotNull(RustParsers.request(51, {
            text(terms)
            int(limit)
        }) {
            text() to int().also { require(it in 1..minOf(limit, 200)) }
        }) { "Rust library prefix query (op 51) unavailable" }
        if (matchQuery.isEmpty()) return emptyList()
        val hiddenSiteIds = if (revealPrivate) emptySet() else hiddenSites.mapTo(hashSetOf(), SiteId::of)
        suspend fun page(term: String, excluded: List<Long>?, size: Int): List<LibrarySearchRow> {
            val sql = nativeLibraryPage(excluded?.size, hiddenSites.size)
            return collectVisibleHits(size, hiddenSiteIds) { maxRowId, batchSize ->
                if (this is RoomLibraryFtsDao && sql != null) {
                    val args = buildList<Any> {
                        addAll(excluded.orEmpty())
                        add(term)
                        add(maxRowId)
                        add(revealPrivate)
                        addAll(hiddenSites)
                        add(batchSize)
                    }
                    searchRows(SimpleSQLiteQuery(sql, args.toTypedArray()))
                } else if (excluded == null) {
                    searchPrefix(term, maxRowId, batchSize, hiddenSites, revealPrivate)
                } else {
                    searchInfix(term, excluded, maxRowId, batchSize, hiddenSites, revealPrivate)
                }
            }
        }
        val prefix = page(matchQuery, null, boundedLimit)
        val remaining = boundedLimit - prefix.size
        if (remaining == 0) return prefix
        return prefix + page(fragment, prefix.map(LibrarySearchRow::rowId), remaining)
    }

    // Page through candidates because multi-site smart-shelf visibility requires decoding the filter.
    private suspend fun collectVisibleHits(
        limit: Int,
        hiddenSiteIds: Set<SiteId>,
        load: suspend (maxRowId: Long, limit: Int) -> List<LibrarySearchRow>,
    ): List<LibrarySearchRow> {
        if (hiddenSiteIds.isEmpty()) return load(Long.MAX_VALUE, limit)

        val result = ArrayList<LibrarySearchRow>(limit)
        val batchSize = limit.coerceAtLeast(32)
        var maxRowId = Long.MAX_VALUE
        while (true) {
            val candidates = load(maxRowId, batchSize)
            for (visible in filterMultiSiteSmartShelves(candidates, hiddenSiteIds)) {
                result.add(visible)
                if (result.size == limit) return result
            }
            if (candidates.size < batchSize) return result
            val lastRowId = candidates.last().rowId
            if (lastRowId == Long.MIN_VALUE) return result
            maxRowId = lastRowId - 1
        }
    }

    private suspend fun filterMultiSiteSmartShelves(
        hits: List<LibrarySearchRow>,
        hiddenSiteIds: Set<SiteId>,
    ): List<LibrarySearchRow> {
        val smartShelfIds = hits.asSequence()
            .filter { it.source == "smart_shelves" }
            .map { it.targetId }
            .distinct()
            .toList()
        if (smartShelfIds.isEmpty()) return hits
        val sql = Select.SmartShelvesByIds.sql(smartShelfIds.size)
        val shelves = if (this is RoomLibraryFtsDao && sql != null) {
            smartShelves(SimpleSQLiteQuery(sql, smartShelfIds.toTypedArray()))
        } else {
            loadSmartShelvesByIds(smartShelfIds)
        }
        val visibleIds = shelves.visibleSmartShelves(hiddenSiteIds).mapTo(hashSetOf()) { it.id }
        return hits.filter { it.source != "smart_shelves" || it.targetId in visibleIds }
    }

    @Query("SELECT * FROM smart_shelves WHERE id IN (:ids)")
    protected abstract suspend fun loadSmartShelvesByIds(ids: List<String>): List<SmartShelfEntity>

    @Query(LIBRARY_PREFIX_SQL)
    protected abstract suspend fun searchPrefix(
        matchQuery: String,
        maxRowId: Long,
        limit: Int,
        hiddenSites: List<String>,
        revealPrivate: Boolean,
    ): List<LibrarySearchRow>

    @Query(LIBRARY_INFIX_SQL)
    protected abstract suspend fun searchInfix(
        fragment: String,
        excluded: List<Long>,
        maxRowId: Long,
        limit: Int,
        hiddenSites: List<String>,
        revealPrivate: Boolean,
    ): List<LibrarySearchRow>
}

/** Rust builds the full query. User text and private identifiers are bound on the Room connection. */
internal fun nativeLibraryPage(excluded: Int?, hidden: Int): String? {
    val count = excluded ?: -1
    if (count !in -1..200 || hidden !in 0..(995 - count.coerceAtLeast(0))) return null
    return checkNotNull(RustParsers.request(503, {
        int(count)
        int(hidden)
    }) {
        val sql = text()
        require(sql.startsWith("WITH hidden_members AS (") && sql.endsWith("ORDER BY rowid DESC LIMIT ?"))
        require(sql.count { it == '?' } == 4 + count.coerceAtLeast(0) + hidden)
        sql
    }) { "Rust library page (op 503) unavailable" }
}

// Progress coordinates change often. Read them by primary key without rewriting FTS entries.
private const val SELECT_LIBRARY_HIT =
    "SELECT rowid, source, site_id, target_id, media_id, kind, title, subtitle, url, " +
        "CASE WHEN source = 'reading_progress' THEN COALESCE((" +
        "SELECT current_page FROM reading_progress WHERE site_id = library_search_fts.site_id " +
        "AND media_id = library_search_fts.media_id), 0) ELSE page_number END AS page_number, " +
        "CASE WHEN source = 'watch_progress' THEN COALESCE((" +
        "SELECT position_ms FROM watch_progress WHERE site_id = library_search_fts.site_id " +
        "AND media_id = library_search_fts.media_id), -1) ELSE position_ms END AS position_ms " +
        "FROM library_search_fts "

private const val VISIBLE_LIBRARY_HIT = """
AND (:revealPrivate OR (
    CASE
        WHEN library_search_fts.source = 'smart_shelves'
            THEN COALESCE((SELECT ss.site_id_filter FROM smart_shelves ss WHERE ss.id = library_search_fts.target_id), '')
        ELSE library_search_fts.site_id
    END NOT IN (:hiddenSites)
    AND NOT EXISTS (
        SELECT 1 FROM shelves WHERE shelves.is_hidden = 1
        AND library_search_fts.source = 'shelves' AND shelves.id = library_search_fts.target_id
    )
    AND NOT EXISTS (
        SELECT 1 FROM hidden_media WHERE hidden_media.site_id = library_search_fts.site_id
        AND hidden_media.media_id = library_search_fts.media_id
    )
))
"""

internal const val LIBRARY_PREFIX_SQL = HIDDEN_LIBRARY_CTE + SELECT_LIBRARY_HIT +
    "WHERE library_search_fts MATCH :matchQuery AND rowid <= :maxRowId " +
    VISIBLE_LIBRARY_HIT + "ORDER BY rowid DESC LIMIT :limit"

internal const val LIBRARY_INFIX_SQL = HIDDEN_LIBRARY_CTE + SELECT_LIBRARY_HIT +
    "WHERE rowid NOT IN (:excluded) AND instr(lower(search_text), lower(:fragment)) > 0 AND rowid <= :maxRowId " +
    VISIBLE_LIBRARY_HIT + "ORDER BY rowid DESC LIMIT :limit"
