package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.raven.app.core.model.FavoriteKind

/**
 * A user-defined favorites folder. Folders persist even when empty and can be reordered.
 * Membership is many-to-many via [FavoriteFolderItemEntity], and a favorite may belong to 0..N folders.
 */
@Entity(
    tableName = "favorite_folders",
    indices = [Index(value = ["position"])],
)
data class FavoriteFolderEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Many-to-many membership: which favorites live in which folders. Both foreign keys cascade so a
 * deleted folder or a removed favorite automatically drops the membership row.
 */
@Entity(
    tableName = "favorite_folder_items",
    primaryKeys = ["folder_id", "site_id", "kind", "target_id"],
    foreignKeys = [
        ForeignKey(
            entity = FavoriteFolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folder_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = FavoriteEntity::class,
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
data class FavoriteFolderItemEntity(
    @ColumnInfo(name = "folder_id") val folderId: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "kind") val kind: FavoriteKind,
    @ColumnInfo(name = "target_id") val targetId: String,
    @ColumnInfo(name = "added_at") val addedAt: Long,
)

/**
 * User override for a work's author tag. Highest priority: never written by tag cache fetches or
 * pruning, and supersedes any site-provided author tag for grouping and search.
 */
@Entity(
    tableName = "media_author_overrides",
    primaryKeys = ["site_id", "media_id"],
)
data class MediaAuthorOverrideEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    // JSON-encoded List<TagRef>
    @ColumnInfo(name = "authors_json", defaultValue = "'[]'") val authorsJson: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * User override for a work's own tags. When present it replaces the site-provided tag cache for
 * grouping, filtering and local search; author tags are still edited separately.
 */
@Entity(
    tableName = "media_tag_overrides",
    primaryKeys = ["site_id", "media_id"],
)
data class MediaTagOverrideEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    // JSON-encoded List<TagRef>
    @ColumnInfo(name = "tags_json", defaultValue = "'[]'") val tagsJson: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
