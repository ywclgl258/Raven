package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun ReaderSerialNavigation(
    uiState: ReaderUiState,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onOpenChapters: () -> Unit,
) {
    if (uiState.isSerialComic) {
        val prevChapter = uiState.effectivePreviousChapter
        val nextChapter = uiState.effectiveNextChapter
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReaderChapterButton(
                icon = RavenIcons.Outlined.SkipPrevious,
                label = "上一话",
                subtitle = prevChapter?.title
                    ?: if (uiState.isChapterListReady) "已是第一话" else "加载或重试",
                enabled = !uiState.isChapterTransitionLoading &&
                    (!uiState.isChapterListReady || prevChapter != null),
                onClick = onPreviousChapter,
                modifier = Modifier
                    .weight(1f)
                    .testTag("reader_previous_chapter"),
            )
            ReaderChapterButton(
                icon = RavenIcons.AutoMirrored.List,
                label = "选话",
                subtitle = if (uiState.chapters.isNotEmpty()) {
                    "共 ${uiState.chapters.size} 话"
                } else {
                    "查看全部章节"
                },
                enabled = !uiState.isChapterTransitionLoading,
                onClick = onOpenChapters,
                modifier = Modifier
                    .weight(1f)
                    .testTag(ReaderTestTags.READER_CHAPTER_PICKER),
            )
            ReaderChapterButton(
                icon = RavenIcons.Outlined.SkipNext,
                label = "下一话",
                subtitle = nextChapter?.title
                    ?: if (uiState.isChapterListReady) "已是最后一话" else "加载或重试",
                enabled = !uiState.isChapterTransitionLoading &&
                    (!uiState.isChapterListReady || nextChapter != null),
                onClick = onNextChapter,
                modifier = Modifier
                    .weight(1f)
                    .testTag("reader_next_chapter"),
            )
        }
    }
}
