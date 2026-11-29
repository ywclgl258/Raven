package com.raven.app.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/** A result from one library table. Use [rowId] to distinguish multiple records for the same work. */
data class LibrarySearchHit(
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
abstract class LibraryFtsDao {
    /** Searches literal user text. Prefix matches come first, then literal infix matches. */
    @Transaction
    open suspend fun search(
        query: String,
        limit: Int = 50,
        hiddenSites: List<String> = emptyList(),
        revealPrivate: Boolean = false,
    ): List<LibrarySearchHit> {
        if (limit <= 0) return emptyList()
        val fragment = query.trim().take(256)
        val matchQuery = libraryPrefixQuery(fragment) ?: return emptyList()
        val boundedLimit = limit.coerceAtMost(200)
        val prefix = searchPrefix(matchQuery, boundedLimit, hiddenSites, revealPrivate)
        val remaining = boundedLimit - prefix.size
        if (remaining == 0) return prefix
        return prefix + searchInfix(fragment, prefix.map(LibrarySearchHit::rowId), remaining, hiddenSites, revealPrivate)
    }

    @Query(LIBRARY_PREFIX_SQL)
    protected abstract suspend fun searchPrefix(
        matchQuery: String,
        limit: Int,
        hiddenSites: List<String>,
        revealPrivate: Boolean,
    ): List<LibrarySearchHit>

    @Query(LIBRARY_INFIX_SQL)
    protected abstract suspend fun searchInfix(
        fragment: String,
        excluded: List<Long>,
        limit: Int,
        hiddenSites: List<String>,
        revealPrivate: Boolean,
    ): List<LibrarySearchHit>
}

// Keep query syntax separate from user text. CJK words can also match within a token via infix search.
private val librarySearchToken = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*")

private fun libraryPrefixQuery(fragment: String): String? = librarySearchToken.findAll(fragment)
    .take(16)
    .joinToString(" ") { "search_text:${it.value.lowercase()}*" }
    .ifEmpty { null }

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
    "WHERE library_search_fts MATCH :matchQuery " + VISIBLE_LIBRARY_HIT + "ORDER BY rowid DESC LIMIT :limit"

internal const val LIBRARY_INFIX_SQL = HIDDEN_LIBRARY_CTE + SELECT_LIBRARY_HIT +
    "WHERE rowid NOT IN (:excluded) AND instr(lower(search_text), lower(:fragment)) > 0 " +
    VISIBLE_LIBRARY_HIT + "ORDER BY rowid DESC LIMIT :limit"
