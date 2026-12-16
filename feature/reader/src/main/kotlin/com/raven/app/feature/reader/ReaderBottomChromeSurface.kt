package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.model.ReaderMode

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
                uiState.albumBlockStatus?.let { status ->
                    Text(text = status, style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
                }

                ReaderControlRows(comicMenu(uiState, actions), actions.onPage) {
                    ReaderPageSlider(
                        actions.onScrubPreview, actions.onScrubCommit, scrubState.pages, scrubState.currentPage,
                        scrubState.totalPages, scrubState.maxIdx, scrubState.currentIdx, scrubState.scrubInteractions,
                        scrubState.displayPage, scrubState.isScrubbingState, scrubState.scrubIndexState,
                        isRtl = isReaderSliderRtl(uiState.preferences.mode, uiState.spreadRtl),
                        onJumpToPage = actions.onJumpToPage,
                    )
                }
            }
        }
    }
}

internal fun isReaderSliderRtl(mode: ReaderMode, spreadRtl: Boolean): Boolean =
    mode == ReaderMode.RTL || (mode == ReaderMode.SPREAD && spreadRtl)
