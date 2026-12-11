package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelVolume

/** 目录列表渲染所需的数据快照。 */
internal data class NovelCatalogData(
    val orderedVolumes: List<Pair<Int, NovelVolume>>,
    val expandedVolumes: Set<Int>,
    val loadingVolumeIds: Set<String>,
    val volumeErrors: Map<String, String>,
    val cachedChapterIds: Set<String>,
    val chapterProgress: Map<String, NovelChapterProgress>,
    val activeChapterId: String?,
    val isReversed: Boolean,
)

/** 目录列表的交互回调集合。 */
internal data class NovelCatalogActions(
    val onToggleExpand: (Int) -> Unit,
    val onRetryVolume: (Int) -> Unit,
    val onCacheVolume: ((Int) -> Unit)? = null,
    val onOpenChapter: (NovelChapterRef) -> Unit,
)
