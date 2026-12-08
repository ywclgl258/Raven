package com.raven.app.feature.reader

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox

@Composable
internal fun ReaderBottomChromeSurface(
    uiState: ReaderUiState,
    onScrubPreview: (Int) -> Unit,
    onScrubCommit: (Int) -> Unit,
    onOpenThumbnails: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onToggleSpreadOffset: () -> Unit,
    onToggleModePanel: () -> Unit,
    onToggleBrightnessPanel: () -> Unit,
    onOpenSettings: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onOpenChapters: () -> Unit,
    pages: List<Int>,
    currentPage: Int,
    totalPages: Int,
    maxIdx: Int,
    currentIdx: Int,
    scrubInteractions: MutableInteractionSource,
    displayPage: Int,
    isScrubbingState: MutableState<Boolean>,
    scrubIndexState: MutableIntState,
    onJumpToPage: (Int) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    RavenFrostedBox(
        shape = RectangleShape,
        reduceTransparency = reduceTransparency,
        borderWidth = 0.dp,
        borderColor = Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
            ReaderSerialNavigation(uiState, onPreviousChapter, onNextChapter, onOpenChapters)

            // Page Scrubber Row
            ReaderPageSlider(
                onScrubPreview, onScrubCommit, pages, currentPage, totalPages, maxIdx, currentIdx,
                scrubInteractions, displayPage, isScrubbingState, scrubIndexState,
                isRtl = uiState.preferences.mode == ReaderMode.RTL,
                onJumpToPage = onJumpToPage,
            )

            // 5 Quick Action Buttons: 缩略图 / 书签 / 模式 / 亮度与自动翻页 / 更多设置
            ReaderQuickActionBar(
                uiState, onOpenThumbnails, onOpenBookmarks, onToggleSpreadOffset,
                onToggleModePanel, onToggleBrightnessPanel, onOpenSettings,
            )
            }
        }
    }
}
