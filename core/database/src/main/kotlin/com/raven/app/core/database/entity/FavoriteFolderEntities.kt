package com.raven.app.core.database.entity

import com.raven.app.core.model.FavoriteKind

/**
 * A user-defined favorites folder. Folders persist even when empty and can be reordered.
 * Membership is many-to-many via [FavoriteFolderItemEntity], and a favorite may belong to 0..N folders.
 */
data class FavoriteFolderEntity(
    val id: String,
    val name: String,
    val position: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Many-to-many membership: which favorites live in which folders. Both foreign keys cascade so a
 * deleted folder or a removed favorite automatically drops the membership row.
 */
data class FavoriteFolderItemEntity(
    val folderId: String,
    val siteId: String,
    val kind: FavoriteKind,
    val targetId: String,
    val addedAt: Long,
)

/**
 * User override for a work's author tag. Highest priority: never written by tag cache fetches or
 * pruning, and supersedes any site-provided author tag for grouping and search.
 */
data class MediaAuthorOverrideEntity(
    val siteId: String,
    val mediaId: String,
    // JSON-encoded List<TagRef>
    val authorsJson: String,
    val updatedAt: Long,
)

/**
 * User override for a work's own tags. When present it replaces the site-provided tag cache for
 * grouping, filtering and local search; author tags are still edited separately.
 */
data class MediaTagOverrideEntity(
    val siteId: String,
    val mediaId: String,
    // JSON-encoded List<TagRef>
    val tagsJson: String,
    val updatedAt: Long,
)
