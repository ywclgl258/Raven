package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

@Composable
internal fun ChapterPickerHeader(
    chapters: List<MediaItem>,
    loading: Boolean,
    title: String,
    readState: ChapterPickerReadState,
    onOpenNextUnread: ((MediaItem) -> Unit)?,
    selectHint: String,
    completedCount: Int,
    ascendingState: MutableState<Boolean>,
) {
    val colors = LocalRavenColors.current
    var ascending by ascendingState
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
            )
            Text(
                text = when {
                    loading -> "章节载入中…"
                    chapters.isEmpty() -> "暂无章节"
                    completedCount > 0 -> "共 ${chapters.size} 章 · 已读 $completedCount 章"
                    else -> "共 ${chapters.size} 章 · $selectHint"
                },
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = colors.inkSecondary,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenNextUnread != null && chapters.isNotEmpty()) {
                RavenFilterChip(
                    label = readState.nextUnreadChapter?.let { "下一未读" }
                        ?: readState.nextUnreadBoundaryLabel
                        ?: "下一未读",
                    selected = false,
                    leadingIcon = RavenIcons.Filled.PlayArrow,
                    enabled = readState.nextUnreadChapter != null,
                    onClick = {
                        readState.nextUnreadChapter?.let { chapter ->
                            onOpenNextUnread.invoke(chapter)
                        }
                    },
                    modifier = Modifier.testTag("gallery_chapter_next_unread"),
                )
            }
            RavenFilterChip(
                label = if (ascending) "正序" else "倒序",
                selected = false,
                leadingIcon = RavenIcons.AutoMirrored.Sort,
                onClick = { ascending = !ascending },
                modifier = Modifier.testTag("chapter_sort_chip"),
            )
        }
    }
}
