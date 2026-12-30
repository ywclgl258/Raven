package com.raven.app.core.database.entity

import com.raven.app.core.model.TagTranslationSource

data class TagTranslationEntity(
    val namespace: String,
    val rawSlug: String,
    val source: TagTranslationSource,
    val chineseName: String,
    val intro: String,
    val updatedAt: Long,
)

data class MediaTagCacheEntity(
    val siteId: String,
    val mediaId: String,
    val tagsJson: String,
    // JSON-encoded List<TagRef> of the site-provided author tags (namespace "author").
    val authorsJson: String = "[]",
    val updatedAt: Long,
)
