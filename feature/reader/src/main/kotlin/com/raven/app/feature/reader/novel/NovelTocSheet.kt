@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelVolume
import kotlinx.coroutines.launch

@Composable
internal fun NovelTocBottomSheet(
    volumes: List<NovelVolume>,
    currentChapterId: String?,
    cachedChapterIds: Set<String>,
    chapterProgress: Map<String, NovelChapterProgress>,
    loadingVolumeIds: Set<String> = emptySet(),
    volumeErrors: Map<String, String> = emptyMap(),
    isReversed: Boolean,
    onToggleOrder: () -> Unit,
    onExpandVolume: (Int) -> Unit = {},
    onSelectChapter: (NovelChapterRef) -> Unit,
    onDismiss: () -> Unit,
) {
    val orderedVolumes = remember(volumes, isReversed) {
        val indexed = volumes.mapIndexed { idx, vol -> idx to vol }
        if (isReversed) indexed.reversed() else indexed
    }
    var expandedVolumes by remember(currentChapterId, volumes.size) {
        mutableStateOf(setOf(resolveVolumeIndexForChapter(volumes, currentChapterId).coerceAtLeast(0)))
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val targetIndex = remember(orderedVolumes, expandedVolumes, loadingVolumeIds, volumeErrors, currentChapterId, isReversed) {
        resolveNovelTocTargetIndex(
            orderedVolumes = orderedVolumes,
            expandedVolumes = expandedVolumes,
            loadingVolumeIds = loadingVolumeIds,
            volumeErrors = volumeErrors,
            currentChapterId = currentChapterId,
            isReversed = isReversed,
        )
    }
    LaunchedEffect(currentChapterId, volumes.size) {
        if (targetIndex != null) {
            listState.scrollToItem((targetIndex - 2).coerceAtLeast(0))
        }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "章节目录",
        trailingAction = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (currentChapterId != null) {
                    RavenTextButton(
                        text = "定位当前",
                        onClick = {
                            val volIdx = resolveVolumeIndexForChapter(volumes, currentChapterId).coerceAtLeast(0)
                            if (volIdx !in expandedVolumes) {
                                expandedVolumes = expandedVolumes + volIdx
                                onExpandVolume(volIdx)
                            }
                            val jumpIdx = resolveNovelTocTargetIndex(
                                orderedVolumes = orderedVolumes,
                                expandedVolumes = expandedVolumes + volIdx,
                                loadingVolumeIds = loadingVolumeIds,
                                volumeErrors = volumeErrors,
                                currentChapterId = currentChapterId,
                                isReversed = isReversed,
                            )
                            if (jumpIdx != null) {
                                scope.launch { listState.animateScrollToItem((jumpIdx - 2).coerceAtLeast(0)) }
                            }
                        },
                        leadingIcon = RavenIcons.Outlined.BookmarkAdded,
                        size = RavenButtonSize.Small,
                    )
                }
                RavenTextButton(
                    text = if (isReversed) "倒序" else "正序",
                    onClick = onToggleOrder,
                    leadingIcon = RavenIcons.Outlined.SwapVert,
                    size = RavenButtonSize.Small,
                )
            }
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            novelVolumeCatalogItems(
                catalog = NovelCatalogData(
                    orderedVolumes = orderedVolumes,
                    expandedVolumes = expandedVolumes,
                    loadingVolumeIds = loadingVolumeIds,
                    volumeErrors = volumeErrors,
                    cachedChapterIds = cachedChapterIds,
                    chapterProgress = chapterProgress,
                    activeChapterId = currentChapterId,
                    isReversed = isReversed,
                ),
                actions = NovelCatalogActions(
                    onToggleExpand = { volIdx ->
                        val expanding = volIdx !in expandedVolumes
                        expandedVolumes = if (expanding) expandedVolumes + volIdx else expandedVolumes - volIdx
                        if (expanding) onExpandVolume(volIdx)
                    },
                    onRetryVolume = onExpandVolume,
                    onOpenChapter = onSelectChapter,
                ),
                keyPrefix = "toc",
            )
        }
    }
}

/** Resolves the flat LazyColumn item index of [currentChapterId] matching [novelVolumeCatalogItems]. */
internal fun resolveNovelTocTargetIndex(
    orderedVolumes: List<Pair<Int, NovelVolume>>,
    expandedVolumes: Set<Int>,
    loadingVolumeIds: Set<String>,
    volumeErrors: Map<String, String>,
    currentChapterId: String?,
    isReversed: Boolean,
): Int? {
    if (currentChapterId.isNullOrBlank()) return null
    var offset = 0
    orderedVolumes.forEach { (volIndex, volume) ->
        val volKey = volume.id.ifBlank { volIndex.toString() }
        val headerIndex = offset
        offset += 1
        val chapters = if (isReversed) volume.chapters.reversed() else volume.chapters
        val chapterPos = chapters.indexOfFirst { it.id == currentChapterId }
        if (volIndex in expandedVolumes) {
            if (volKey in loadingVolumeIds || volumeErrors[volKey] != null) {
                if (chapterPos >= 0) return headerIndex
                offset += 1
            } else {
                if (chapterPos >= 0) return offset + chapterPos
                offset += chapters.size
            }
        } else if (chapterPos >= 0) {
            return headerIndex
        }
    }
    return null
}
