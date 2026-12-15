package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.model.ReaderMode

@Composable
internal fun ReaderSerialNavigation(
    uiState: ReaderUiState,
    actions: ReaderBottomChromeActions,
    scrub: ReaderPageScrubState,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (uiState.isSerialComic) ChapterStep(uiState, previous = true, onClick = actions.onPreviousChapter)
        Box(Modifier.weight(1f)) {
            ReaderPageSlider(
                actions.onScrubPreview, actions.onScrubCommit, scrub.pages, scrub.currentPage,
                scrub.totalPages, scrub.maxIdx, scrub.currentIdx,
                scrub.scrubInteractions, scrub.displayPage, scrub.isScrubbingState, scrub.scrubIndexState,
                isRtl = uiState.preferences.mode == ReaderMode.RTL,
                onJumpToPage = actions.onJumpToPage,
            )
        }
        if (uiState.isSerialComic) ChapterStep(uiState, previous = false, onClick = actions.onNextChapter)
    }
}

@Composable
private fun ChapterStep(uiState: ReaderUiState, previous: Boolean, onClick: () -> Unit) {
    val target = if (previous) uiState.effectivePreviousChapter else uiState.effectiveNextChapter
    RavenTextButton(
        text = if (previous) "上一话" else "下一话",
        onClick = onClick,
        enabled = !uiState.isChapterTransitionLoading && (!uiState.isChapterListReady || target != null),
        modifier = Modifier.testTag(if (previous) "reader_previous_chapter" else "reader_next_chapter"),
        contentPadding = PaddingValues(horizontal = 2.dp),
        accent = false,
    )
}
