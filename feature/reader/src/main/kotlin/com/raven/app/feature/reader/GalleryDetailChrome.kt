package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun BoxScope.GalleryExportStatus(uiState: GalleryDetailUiState, snackbarHostState: SnackbarHostState) {
    val motionReduced = LocalMotionReduced.current
    val exportText = uiState.exportStatusText
    AnimatedVisibility(
        visible = uiState.isExporting && !exportText.isNullOrBlank(),
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (!exportText.isNullOrBlank()) {
            GalleryExportProgressPill(exportText = exportText)
        }
    }

    RavenSnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.align(Alignment.BottomCenter),
    )
}
