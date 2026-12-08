package com.raven.app.feature.settings

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.TagDictionaryStats
import com.raven.app.core.model.TagTranslationEntry

internal val TagTranslationEntry.qualifiedSlug: String
    get() = if (namespace.isNotBlank()) "$namespace:$rawSlug" else rawSlug

data class TagDictionaryUiState(
    val stats: TagDictionaryStats = TagDictionaryStats(
        builtInCount = TagDictionary.default.builtInSize,
        communityCount = 0,
        customCount = 0,
    ),
    val autoSyncEnabled: Boolean = true,
    val releaseTag: String = "",
    val lastUpdatedAt: Long = 0L,
    val isSyncing: Boolean = false,
    val syncStatusMessage: String? = null,
    val syncStatusIsError: Boolean = false,
    val searchQuery: String = "",
    val customEntries: List<TagTranslationEntry> = emptyList(),
    val totalCustomCount: Int = 0,
    val feedbackMessage: String? = null,
    val feedbackIsError: Boolean = false,
)

internal data class TagDictionaryControlState(
    val isSyncing: Boolean = false,
    val syncStatusMessage: String? = null,
    val syncStatusIsError: Boolean = false,
    val searchQuery: String = "",
    val feedbackMessage: String? = null,
    val feedbackIsError: Boolean = false,
)
