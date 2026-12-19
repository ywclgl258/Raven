package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.ravenElevation
import com.raven.app.core.designsystem.theme.ravenMediaHudSurface
import com.raven.app.core.model.ReaderMode

private val ReaderFloatingDockShape = RoundedCornerShape(26.dp)

@Composable
internal fun ReaderBottomChromeSurface(
    uiState: ReaderUiState,
    actions: ReaderBottomChromeActions,
    scrubState: ReaderPageScrubState,
) {
    val colors = LocalRavenColors.current
    // v4.0: comic/manga pages frequently contain bright white artwork even on a dark canvas;
    // always apply the Clear-glass 35% dimming layer on the floating dock so controls stay crisp.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .ravenElevation(RavenElevationLevel.Chrome, cornerRadius = 26.dp)
                .ravenMediaHudSurface(
                    brightBackdrop = true,
                    shape = ReaderFloatingDockShape,
                    borderWidth = 0.85.dp,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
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

internal fun isReaderSliderRtl(mode: ReaderMode, spreadRtl: Boolean): Boolean =
    mode == ReaderMode.RTL || (mode == ReaderMode.SPREAD && spreadRtl)
