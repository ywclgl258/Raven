@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
    isReversed: Boolean,
    onToggleOrder: () -> Unit,
    onSelectChapter: (NovelChapterRef) -> Unit,
    onDismiss: () -> Unit,
) {
    val orderedVolumes = remember(volumes, isReversed) {
        val indexed = volumes.mapIndexed { idx, vol -> idx to vol }
        if (isReversed) indexed.reversed() else indexed
    }
    var expandedVolumes by remember(volumes, currentChapterId) {
        val idx = volumes.indexOfFirst { vol -> vol.chapters.any { it.id == currentChapterId } }
        mutableStateOf(setOf(if (idx >= 0) idx else 0))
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
            orderedVolumes.forEach { (volIdx, vol) ->
                val isExpanded = volIdx in expandedVolumes
                val readCount = vol.chapters.count { (chapterProgress[it.id]?.percent ?: 0) >= 95 }
                val cachedCount = vol.chapters.count { it.id in cachedChapterIds }
                item(key = "toc_vol_$volIdx") {
                    NovelVolumeHeader(
                        volume = vol,
                        expanded = isExpanded,
                        readCount = readCount,
                        cachedCount = cachedCount,
                        onToggleExpand = {
                            expandedVolumes = if (isExpanded) expandedVolumes - volIdx else expandedVolumes + volIdx
                        },
                        onCacheVolume = null,
                    )
                }
                if (isExpanded) {
                    val chList = if (isReversed) vol.chapters.reversed() else vol.chapters
                    items(chList, key = { "${volIdx}_${it.id}" }) { ch ->
                        NovelChapterRow(
                            chapter = ch,
                            isActive = ch.id == currentChapterId,
                            isCached = ch.id in cachedChapterIds,
                            progressPercent = chapterProgress[ch.id]?.percent,
                            onClick = { onSelectChapter(ch) },
                        )
                    }
                }
            }
        }
    }
}
