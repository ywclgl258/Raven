package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.ravenElevation
import com.raven.app.core.designsystem.theme.ravenMediaHudSurface
import com.raven.app.core.model.ReaderMode

@Composable
internal fun ReaderBottomChromeSurface(
    uiState: ReaderUiState,
    actions: ReaderBottomChromeActions,
    scrubState: ReaderPageScrubState,
) {
    val colors = LocalRavenColors.current
    ReaderDock(brightBackdrop = true) {
        uiState.albumBlockStatus?.let { status ->
            Text(text = status, style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
        }

        ReaderControlRows(comicMenu(uiState, actions), actions.onPage) {
            ReaderPageSlider(
                scrub = scrubState,
                isRtl = isReaderSliderRtl(uiState.preferences.mode, uiState.spreadRtl),
                onJumpToPage = actions.onJumpToPage,
            )
        }
    }
}

@Composable
internal fun ReaderDock(brightBackdrop: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth()
            .navigationBarsPadding().imePadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .ravenElevation(RavenElevationLevel.Chrome, cornerRadius = 20.dp)
                .ravenMediaHudSurface(
                    brightBackdrop = brightBackdrop,
                    shape = RavenShapes.CardShape,
                    borderWidth = 0.85.dp,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

internal fun isReaderSliderRtl(mode: ReaderMode, spreadRtl: Boolean): Boolean =
    mode == ReaderMode.RTL || (mode == ReaderMode.SPREAD && spreadRtl)
