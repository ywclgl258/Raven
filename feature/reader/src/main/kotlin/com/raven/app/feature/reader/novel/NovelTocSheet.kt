@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelVolume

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

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "章节目录",
        trailingAction = {
            RavenTextButton(
                text = if (isReversed) "倒序" else "正序",
                onClick = onToggleOrder,
                leadingIcon = RavenIcons.Outlined.SwapVert,
                size = RavenButtonSize.Small,
            )
        },
    ) {
        LazyColumn(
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
