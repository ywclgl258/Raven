package com.raven.app.feature.reader.novel

import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelVolume

data class NovelReaderUiState(
    val isLoading: Boolean = true,
    val content: NovelChapterContent? = null,
    val volumes: List<NovelVolume> = emptyList(),
    val errorMessage: String? = null,
    val chapterMissing: Boolean = false,
    val showChrome: Boolean = false,
    val showTocSheet: Boolean = false,
    val showSettingsSheet: Boolean = false,
    val activeSettingsTab: Int = 0,
    val typography: NovelTypographySettings = NovelTypographySettings(),
    val display: NovelReaderDisplay = NovelReaderDisplay(),
    val novelTitle: String = "",
    val coverUrl: String = "",
    val cachedChapterIds: Set<String> = emptySet(),
    val chapterProgress: Map<String, NovelChapterProgress> = emptyMap(),
    val loadingVolumeIds: Set<String> = emptySet(),
    val volumeErrors: Map<String, String> = emptyMap(),
    val initialBlockIndex: Int = 0,
    val readingPercent: Int = 0,
    val isTocReversed: Boolean = false,
    val search: NovelSearchState = NovelSearchState(),
    val highlightBlockIndex: Int? = null,
    val autoScrollEnabled: Boolean = false,
    /** Every bookmark/highlight/note for this book, ordered chapter → block → offset. */
    val annotations: List<NovelAnnotation> = emptyList(),
    /** Long-press action sheet target; non-null opens [NovelAnnotationSheet]. */
    val annotationTarget: NovelSelection? = null,
    /** Existing annotation being edited (note/colour), or `null` when creating a new one. */
    val annotationEditing: NovelAnnotation? = null,
    /** Note editor target; `null` closes the editor. */
    val noteEditor: NovelNoteDraft? = null,
    val showAnnotationsSheet: Boolean = false,
    val jumpTarget: NovelJumpTarget? = null,
    val actionMessage: String? = null,
    /** Effective window brightness: `-1` follows the system; `0.01..1` pins the window. */
    val brightnessFraction: Float = -1f,
)

internal const val NOVEL_CHAPTER_MISSING_MESSAGE = "目录中已找不到该章节，请返回目录重新选择"

internal fun resolveNovelChapterIdFromUrl(url: String): String? =
    url.substringAfterLast('/').substringBefore('.').substringBefore('_').takeIf(String::isNotBlank)

/** Pending note editor state: either a new note on [target], or an edit of [existing]. */
data class NovelNoteDraft(
    val target: NovelSelection?,
    val existing: NovelAnnotation?,
    val text: String,
    val color: String,
)

/** A one-shot "scroll to this annotation" request consumed by the reader views. */
data class NovelJumpTarget(
    val chapterId: String,
    val blockIndex: Int,
    val startOffset: Int,
    val token: Long,
)
