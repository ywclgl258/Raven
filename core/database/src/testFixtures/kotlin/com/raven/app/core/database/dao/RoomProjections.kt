package com.raven.app.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Embedded
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus

data class RoomPrivateLibraryIdentity(
    @ColumnInfo(name = "site_id") val siteId: String?,
    @ColumnInfo(name = "target_id") val targetId: String,
) {
    fun toRecord() = PrivateLibraryIdentity(
        siteId = siteId,
        targetId = targetId,
    )
}

data class RoomLibrarySearchRow(
    @ColumnInfo(name = "rowid") val rowId: Long,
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
) {
    fun toRecord() = LibrarySearchRow(
        rowId = rowId,
        source = source,
        siteId = siteId,
        targetId = targetId,
        mediaId = mediaId,
        kind = kind,
        title = title,
        subtitle = subtitle,
        url = url,
        pageNumber = pageNumber,
        positionMs = positionMs,
    )
}

data class RoomLibrarySearchCandidate(
    @Embedded val hit: RoomLibrarySearchRow,
    @ColumnInfo(name = "shelf_site") val shelfSite: String?,
    @ColumnInfo(name = "shelf_filter") val shelfFilter: String?,
) {
    fun toRecord() = LibrarySearchCandidate(
        hit = hit.toRecord(),
        shelfSite = shelfSite,
        shelfFilter = shelfFilter,
    )
}

data class RoomDownloadCatalogRow(
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    @ColumnInfo(name = "kind") val kind: DownloadKind,
    @ColumnInfo(name = "status") val status: DownloadStatus,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    fun toRecord() = DownloadCatalogRow(
        id = id,
        siteId = siteId,
        mediaId = mediaId,
        url = url,
        title = title,
        coverUrl = coverUrl,
        kind = kind,
        status = status,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

data class RoomDownloadOrganizationRow(
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "pinned_keep") val pinnedKeep: Boolean,
    @ColumnInfo(name = "group_name") val groupName: String,
) {
    fun toRecord() = DownloadOrganizationRow(
        id = id,
        pinnedKeep = pinnedKeep,
        groupName = groupName,
    )
}
