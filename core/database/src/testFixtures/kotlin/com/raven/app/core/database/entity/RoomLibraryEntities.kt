package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SmartShelfRule

@Entity(
    tableName = "favorites",
    primaryKeys = ["site_id", "kind", "target_id"],
    indices = [
        Index(value = ["added_at"], orders = [Index.Order.DESC]),
        Index(value = ["kind", "added_at"], orders = [Index.Order.ASC, Index.Order.DESC]),
        Index(value = ["site_id", "kind", "added_at"], orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC]),
    ],
)
data class RoomFavoriteEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "kind") val kind: FavoriteKind,
    @ColumnInfo(name = "target_id") val targetId: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "extra") val extra: Map<String, String>,
) {
    fun toRecord() = FavoriteEntity(
        siteId = siteId,
        kind = kind,
        targetId = targetId,
        title = title,
        url = url,
        coverUrl = coverUrl,
        addedAt = addedAt,
        extra = extra,
    )
}

internal fun FavoriteEntity.toRoomRow() = RoomFavoriteEntity(
    siteId = siteId,
    kind = kind,
    targetId = targetId,
    title = title,
    url = url,
    coverUrl = coverUrl,
    addedAt = addedAt,
    extra = extra,
)

@Entity(
    tableName = "shelves",
    indices = [
        Index(value = ["is_pinned", "modified_at"], orders = [Index.Order.DESC, Index.Order.DESC]),
    ],
)
data class RoomShelfEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "note") val note: String,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean,
    @ColumnInfo(name = "is_system") val isSystem: Boolean,
    @ColumnInfo(name = "cover_composite_key") val coverCompositeKey: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    @ColumnInfo(name = "is_hidden", defaultValue = "0") val isHidden: Boolean,
) {
    fun toRecord() = ShelfEntity(
        id = id,
        name = name,
        note = note,
        isPinned = isPinned,
        isSystem = isSystem,
        coverCompositeKey = coverCompositeKey,
        createdAt = createdAt,
        modifiedAt = modifiedAt,
        isHidden = isHidden,
    )
}

internal fun ShelfEntity.toRoomRow() = RoomShelfEntity(
    id = id,
    name = name,
    note = note,
    isPinned = isPinned,
    isSystem = isSystem,
    coverCompositeKey = coverCompositeKey,
    createdAt = createdAt,
    modifiedAt = modifiedAt,
    isHidden = isHidden,
)

@Entity(
    tableName = "shelf_items",
    primaryKeys = ["shelf_id", "site_id", "media_id"],
    foreignKeys = [
        ForeignKey(
            entity = RoomShelfEntity::class,
            parentColumns = ["id"],
            childColumns = ["shelf_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["shelf_id", "position"], orders = [Index.Order.ASC, Index.Order.ASC]),
        Index(value = ["shelf_id", "added_at"], orders = [Index.Order.ASC, Index.Order.DESC]),
        Index(value = ["site_id", "media_id"]),
    ],
)
data class RoomShelfItemEntity(
    @ColumnInfo(name = "shelf_id") val shelfId: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "kind") val kind: MediaKind,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "completed") val completed: Boolean,
    @ColumnInfo(name = "duration_seconds") val durationSeconds: Int?,
    @ColumnInfo(name = "page_count") val pageCount: Int?,
    @ColumnInfo(name = "completion_changed_at") val completionChangedAt: Long?,
) {
    fun toRecord() = ShelfItemEntity(
        shelfId = shelfId,
        siteId = siteId,
        mediaId = mediaId,
        url = url,
        kind = kind,
        title = title,
        coverUrl = coverUrl,
        position = position,
        addedAt = addedAt,
        completed = completed,
        durationSeconds = durationSeconds,
        pageCount = pageCount,
        completionChangedAt = completionChangedAt,
    )
}

internal fun ShelfItemEntity.toRoomRow() = RoomShelfItemEntity(
    shelfId = shelfId,
    siteId = siteId,
    mediaId = mediaId,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
    position = position,
    addedAt = addedAt,
    completed = completed,
    durationSeconds = durationSeconds,
    pageCount = pageCount,
    completionChangedAt = completionChangedAt,
)

@Entity(
    tableName = "smart_shelves",
    indices = [
        Index(value = ["is_pinned", "created_at"], orders = [Index.Order.DESC, Index.Order.DESC]),
    ],
)
data class RoomSmartShelfEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "rule") val rule: SmartShelfRule,
    @ColumnInfo(name = "media_kind_filter") val mediaKindFilter: MediaKind?,
    @ColumnInfo(name = "site_id_filter") val siteIdFilter: String?,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "filter_json", defaultValue = "''") val filterJson: String,
) {
    fun toRecord() = SmartShelfEntity(
        id = id,
        name = name,
        rule = rule,
        mediaKindFilter = mediaKindFilter,
        siteIdFilter = siteIdFilter,
        isPinned = isPinned,
        createdAt = createdAt,
        filterJson = filterJson,
    )
}

internal fun SmartShelfEntity.toRoomRow() = RoomSmartShelfEntity(
    id = id,
    name = name,
    rule = rule,
    mediaKindFilter = mediaKindFilter,
    siteIdFilter = siteIdFilter,
    isPinned = isPinned,
    createdAt = createdAt,
    filterJson = filterJson,
)

@Entity(tableName = "local_media_metadata")
data class RoomLocalMediaMetadataEntity(
    @PrimaryKey @ColumnInfo(name = "local_id") val localId: String,
    val title: String?,
    val author: String?,
    val series: String?,
    val language: String?,
    @ColumnInfo(name = "tags_json") val tags: List<String>?,
    @ColumnInfo(name = "custom_cover_page") val customCoverPage: Int?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long?,
) {
    fun toRecord() = LocalMediaMetadataEntity(
        localId = localId,
        title = title,
        author = author,
        series = series,
        language = language,
        tags = tags,
        customCoverPage = customCoverPage,
        updatedAt = updatedAt,
    )
}

internal fun LocalMediaMetadataEntity.toRoomRow() = RoomLocalMediaMetadataEntity(
    localId = localId,
    title = title,
    author = author,
    series = series,
    language = language,
    tags = tags,
    customCoverPage = customCoverPage,
    updatedAt = updatedAt,
)

@Entity(
    tableName = "media_likes",
    primaryKeys = ["site_id", "media_id"],
    indices = [
        Index(value = ["liked_at"], orders = [Index.Order.DESC]),
    ],
)
data class RoomMediaLikeEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "kind") val kind: MediaKind,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    @ColumnInfo(name = "author_name") val authorName: String,
    @ColumnInfo(name = "tags_json") val tagsJson: String,
    @ColumnInfo(name = "liked_at") val likedAt: Long,
) {
    fun toRecord() = MediaLikeEntity(
        siteId = siteId,
        mediaId = mediaId,
        kind = kind,
        title = title,
        url = url,
        coverUrl = coverUrl,
        authorName = authorName,
        tagsJson = tagsJson,
        likedAt = likedAt,
    )
}

internal fun MediaLikeEntity.toRoomRow() = RoomMediaLikeEntity(
    siteId = siteId,
    mediaId = mediaId,
    kind = kind,
    title = title,
    url = url,
    coverUrl = coverUrl,
    authorName = authorName,
    tagsJson = tagsJson,
    likedAt = likedAt,
)
