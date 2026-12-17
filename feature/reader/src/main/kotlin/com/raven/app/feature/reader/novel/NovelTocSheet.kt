@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

/** Data snapshot the TOC list and its scroll math need. */
private class NovelTocListData(
    val orderedVolumes: List<Pair<Int, NovelVolume>>,
    val cachedChapterIds: Set<String>,
    val chapterProgress: Map<String, NovelChapterProgress>,
    val loadingVolumeIds: Set<String>,
    val volumeErrors: Map<String, String>,
    val isReversed: Boolean,
)

/** Expansion state + locate-current target of the TOC sheet. */
private class NovelTocExpansionState(
    val expandedVolumes: Set<Int>,
    val onToggleExpand: (Int) -> Unit,
    val onLocateCurrent: () -> Unit,
)

@Composable
private fun rememberExpansionState(
    volumes: List<NovelVolume>,
    currentChapterId: String?,
    data: NovelTocListData,
    listState: LazyListState,
    onExpandVolume: (Int) -> Unit,
): NovelTocExpansionState {
    var expandedVolumes by remember(currentChapterId, volumes.size) {
        mutableStateOf(setOf(resolveVolumeIndexForChapter(volumes, currentChapterId).coerceAtLeast(0)))
    }
    // Locate-current only records the target; the LaunchedEffect scrolls after the expanded list
    // has recomposed, so the target index reflects the newly opened volume.
    var pendingTarget by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pendingTarget) {
        val target = pendingTarget ?: return@LaunchedEffect
        pendingTarget = null
        if (target >= 0) listState.animateScrollToItem((target - 2).coerceAtLeast(0))
    }
    return NovelTocExpansionState(
        expandedVolumes = expandedVolumes,
        onToggleExpand = { volIdx ->
            val expanding = volIdx !in expandedVolumes
            expandedVolumes = if (expanding) expandedVolumes + volIdx else expandedVolumes - volIdx
            if (expanding) onExpandVolume(volIdx)
        },
        onLocateCurrent = {
            val chapterId = currentChapterId ?: return@NovelTocExpansionState
            val volIdx = resolveVolumeIndexForChapter(volumes, chapterId).coerceAtLeast(0)
            val nextExpanded = if (volIdx in expandedVolumes) expandedVolumes else expandedVolumes + volIdx
            if (nextExpanded != expandedVolumes) {
                expandedVolumes = nextExpanded
                onExpandVolume(volIdx)
            }
            pendingTarget = resolveNovelTocTargetIndex(
                orderedVolumes = data.orderedVolumes,
                expandedVolumes = nextExpanded,
                loadingVolumeIds = data.loadingVolumeIds,
                volumeErrors = data.volumeErrors,
                currentChapterId = chapterId,
                isReversed = data.isReversed,
            )
        },
    )
}

@Composable
private fun rememberInitialTocScroll(
    data: NovelTocListData,
    expandedVolumes: Set<Int>,
    currentChapterId: String?,
    listState: LazyListState,
) {
    val initialTarget = remember(data, expandedVolumes, currentChapterId) {
        resolveNovelTocTargetIndex(
            orderedVolumes = data.orderedVolumes,
            expandedVolumes = expandedVolumes,
            loadingVolumeIds = data.loadingVolumeIds,
            volumeErrors = data.volumeErrors,
            currentChapterId = currentChapterId,
            isReversed = data.isReversed,
        )
    }
    var initialScrollDone by remember(currentChapterId) { mutableStateOf(false) }
    LaunchedEffect(initialTarget, initialScrollDone) {
        if (!initialScrollDone && initialTarget != null) {
            initialScrollDone = true
            listState.scrollToItem((initialTarget - 2).coerceAtLeast(0))
        }
    }
}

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
    val data = NovelTocListData(
        orderedVolumes, cachedChapterIds, chapterProgress, loadingVolumeIds, volumeErrors, isReversed,
    )
    val listState = rememberLazyListState()
    val expansion = rememberExpansionState(volumes, currentChapterId, data, listState, onExpandVolume)
    rememberInitialTocScroll(data, expansion.expandedVolumes, currentChapterId, listState)

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "章节目录",
        trailingAction = {
            NovelTocTrailingRow(
                hasCurrent = currentChapterId != null,
                isReversed = isReversed,
                onLocateCurrent = expansion.onLocateCurrent,
                onToggleOrder = onToggleOrder,
            )
        },
    ) {
        NovelTocList(
            listState = listState,
            data = data,
            expandedVolumes = expansion.expandedVolumes,
            currentChapterId = currentChapterId,
            onToggleExpand = expansion.onToggleExpand,
            onRetryVolume = onExpandVolume,
            onOpenChapter = onSelectChapter,
        )
    }
}

@Composable
private fun NovelTocTrailingRow(
    hasCurrent: Boolean,
    isReversed: Boolean,
    onLocateCurrent: () -> Unit,
    onToggleOrder: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (hasCurrent) {
            RavenTextButton(
                text = "定位当前",
                onClick = onLocateCurrent,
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
}

@Composable
private fun NovelTocList(
    listState: LazyListState,
    data: NovelTocListData,
    expandedVolumes: Set<Int>,
    currentChapterId: String?,
    onToggleExpand: (Int) -> Unit,
    onRetryVolume: (Int) -> Unit,
    onOpenChapter: (NovelChapterRef) -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        novelVolumeCatalogItems(
            catalog = NovelCatalogData(
                orderedVolumes = data.orderedVolumes,
                expandedVolumes = expandedVolumes,
                loadingVolumeIds = data.loadingVolumeIds,
                volumeErrors = data.volumeErrors,
                cachedChapterIds = data.cachedChapterIds,
                chapterProgress = data.chapterProgress,
                activeChapterId = currentChapterId,
                isReversed = data.isReversed,
            ),
            actions = NovelCatalogActions(
                onToggleExpand = onToggleExpand,
                onRetryVolume = onRetryVolume,
                onOpenChapter = onOpenChapter,
            ),
            keyPrefix = "toc",
        )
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
