package com.raven.app.core.database.entity

import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SmartShelfRule

data class FavoriteEntity(
    val siteId: String,
    val kind: FavoriteKind,
    val targetId: String,
    val title: String,
    val url: String,
    val coverUrl: String,
    val addedAt: Long,
    val extra: Map<String, String>,
)

data class ShelfEntity(
    val id: String,
    val name: String,
    val note: String,
    val isPinned: Boolean,
    val isSystem: Boolean,
    val coverCompositeKey: String?,
    val createdAt: Long,
    val modifiedAt: Long,
    val isHidden: Boolean = false,
)

data class ShelfItemEntity(
    val shelfId: String,
    val siteId: String,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String,
    val position: Int,
    val addedAt: Long,
    val completed: Boolean,
    val durationSeconds: Int?,
    val pageCount: Int?,
    val completionChangedAt: Long? = null,
)

data class SmartShelfEntity(
    val id: String,
    val name: String,
    val rule: SmartShelfRule,
    val mediaKindFilter: MediaKind?,
    val siteIdFilter: String?,
    val isPinned: Boolean,
    val createdAt: Long,
    val filterJson: String = "",
)

data class LocalMediaMetadataEntity(
    val localId: String,
    val title: String? = null,
    val author: String? = null,
    val series: String? = null,
    val language: String? = null,
    val tags: List<String>? = null,
    val customCoverPage: Int? = null,
    val updatedAt: Long? = null,
)

data class MediaLikeEntity(
    val siteId: String,
    val mediaId: String,
    val kind: MediaKind,
    val title: String,
    val url: String,
    val coverUrl: String,
    val authorName: String,
    val tagsJson: String,
    val likedAt: Long,
)
