package com.raven.app.feature.reader.novel

import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelVolume

data class NovelReaderUiState(
    val isLoading: Boolean = true,
    val content: NovelChapterContent? = null,
    val volumes: List<NovelVolume> = emptyList(),
    val errorMessage: String? = null,
    val showChrome: Boolean = false,
    val showTocSheet: Boolean = false,
    val showSettingsSheet: Boolean = false,
    val activeSettingsTab: Int = 0,
    val typography: NovelTypographySettings = NovelTypographySettings(),
    val novelTitle: String = "",
    val coverUrl: String = "",
    val cachedChapterIds: Set<String> = emptySet(),
    val chapterProgress: Map<String, NovelChapterProgress> = emptyMap(),
    val loadingVolumeIds: Set<String> = emptySet(),
    val volumeErrors: Map<String, String> = emptyMap(),
    val initialBlockIndex: Int = 0,
    val readingPercent: Int = 0,
    val isTocReversed: Boolean = false,
)

internal fun resolveNovelChapterIdFromUrl(url: String): String? =
    url.substringAfterLast('/').substringBefore('.').substringBefore('_').takeIf(String::isNotBlank)
