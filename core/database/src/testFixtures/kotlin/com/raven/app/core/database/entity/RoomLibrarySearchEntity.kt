package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4

@Fts4(
    tokenizer = "unicode" + "61",
    notIndexed = [
        "source", "site_id", "target_id", "media_id", "kind", "title", "subtitle", "url",
        "page_number", "position_ms", "sync_key",
    ],
    prefix = [2, 3, 4],
)
@Entity(tableName = "library_search_fts")
data class RoomLibrarySearchEntity(
    val source: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "target_id") val targetId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val url: String,
    @ColumnInfo(name = "page_number") val pageNumber: Int,
    @ColumnInfo(name = "position_ms") val positionMs: Long,
    @ColumnInfo(name = "search_text") val searchText: String,
    @ColumnInfo(name = "sync_key") val syncKey: String,
)
