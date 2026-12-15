package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    actions: ReaderBottomChromeActions,
    scrubState: ReaderPageScrubState,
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
            ReaderSerialNavigation(uiState, actions.onPreviousChapter, actions.onNextChapter, actions.onOpenChapters)
            uiState.albumBlockStatus?.let { status ->
                Text(text = status, style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
            }

            // Page Scrubber Row
            ReaderPageSlider(
                actions.onScrubPreview, actions.onScrubCommit, scrubState.pages, scrubState.currentPage,
                scrubState.totalPages, scrubState.maxIdx, scrubState.currentIdx,
                scrubState.scrubInteractions, scrubState.displayPage, scrubState.isScrubbingState,
                scrubState.scrubIndexState,
                isRtl = uiState.preferences.mode == ReaderMode.RTL,
                onJumpToPage = actions.onJumpToPage,
            )

            // 5 Quick Action Buttons: 缩略图 / 书签 / 模式 / 亮度与自动翻页 / 更多设置
            ReaderQuickActionBar(
                uiState, actions.onOpenThumbnails, actions.onOpenBookmarks, actions.onToggleSpreadOffset,
                actions.onToggleModePanel, actions.onToggleBrightnessPanel, actions.onOpenSettings,
            )
            }
        }
    }
}
