package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.raven.app.core.model.FavoriteKind

@Entity(
    tableName = "favorite_folders",
    indices = [Index(value = ["position"])],
)
data class RoomFavoriteFolderEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    fun toRecord() = FavoriteFolderEntity(
        id = id,
        name = name,
        position = position,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

internal fun FavoriteFolderEntity.toRoomRow() = RoomFavoriteFolderEntity(
    id = id,
    name = name,
    position = position,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

@Entity(
    tableName = "favorite_folder_items",
    primaryKeys = ["folder_id", "site_id", "kind", "target_id"],
    foreignKeys = [
        ForeignKey(
            entity = RoomFavoriteFolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folder_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RoomFavoriteEntity::class,
            parentColumns = ["site_id", "kind", "target_id"],
            childColumns = ["site_id", "kind", "target_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["site_id", "kind", "target_id"]),
        Index(value = ["folder_id"]),
    ],
)
data class RoomFavoriteFolderItemEntity(
    @ColumnInfo(name = "folder_id") val folderId: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "kind") val kind: FavoriteKind,
    @ColumnInfo(name = "target_id") val targetId: String,
    @ColumnInfo(name = "added_at") val addedAt: Long,
) {
    fun toRecord() = FavoriteFolderItemEntity(
        folderId = folderId,
        siteId = siteId,
        kind = kind,
        targetId = targetId,
        addedAt = addedAt,
    )
}

internal fun FavoriteFolderItemEntity.toRoomRow() = RoomFavoriteFolderItemEntity(
    folderId = folderId,
    siteId = siteId,
    kind = kind,
    targetId = targetId,
    addedAt = addedAt,
)

@Entity(
    tableName = "media_author_overrides",
    primaryKeys = ["site_id", "media_id"],
)
data class RoomMediaAuthorOverrideEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "authors_json", defaultValue = "'[]'") val authorsJson: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    fun toRecord() = MediaAuthorOverrideEntity(
        siteId = siteId,
        mediaId = mediaId,
        authorsJson = authorsJson,
        updatedAt = updatedAt,
    )
}

internal fun MediaAuthorOverrideEntity.toRoomRow() = RoomMediaAuthorOverrideEntity(
    siteId = siteId,
    mediaId = mediaId,
    authorsJson = authorsJson,
    updatedAt = updatedAt,
)

@Entity(
    tableName = "media_tag_overrides",
    primaryKeys = ["site_id", "media_id"],
)
data class RoomMediaTagOverrideEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "tags_json", defaultValue = "'[]'") val tagsJson: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    fun toRecord() = MediaTagOverrideEntity(
        siteId = siteId,
        mediaId = mediaId,
        tagsJson = tagsJson,
        updatedAt = updatedAt,
    )
}

internal fun MediaTagOverrideEntity.toRoomRow() = RoomMediaTagOverrideEntity(
    siteId = siteId,
    mediaId = mediaId,
    tagsJson = tagsJson,
    updatedAt = updatedAt,
)
