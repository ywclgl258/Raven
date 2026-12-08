package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TagTranslationSource {
    USER_CUSTOM,
    COMMUNITY_EHTAG,
    BUILTIN,
}

@Serializable
data class TagTranslationEntry(
    val namespace: String = "",
    val rawSlug: String,
    val chineseName: String,
    val intro: String = "",
    val source: TagTranslationSource = TagTranslationSource.USER_CUSTOM,
    val updatedAt: Long = 0L,
)
