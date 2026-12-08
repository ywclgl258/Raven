package com.raven.app.feature.player

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem

@Composable
internal fun AudioWorkViewport(
    viewModel: AudioWorkViewModel,
    onBack: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenQueueItem: (MediaItem, String) -> Unit,
    ui: AudioWorkUiState,
    queue: PlaybackQueueSession?,
    snackbarHostState: SnackbarHostState,
    compactListState: LazyListState,
    wideLeftScrollState: ScrollState,
    compactScrollFraction: Float,
    scrollThresholdPx: Float,
    topBarClearance: Dp,
    effectiveAmbientTint: Color?,
    density: Density,
    activeSheetState: MutableState<AudioWorkSheet?>,
    measuredTopBarHeightDpState: MutableState<Dp>,
    canDownloadAudio: Boolean,
    dlsiteCodeState: MutableState<String?>,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        AudioImmersiveBackdrop(tint = effectiveAmbientTint)
        val isWide = maxWidth >= WIDE_AUDIO_BREAKPOINT
        val hasContentBody = !ui.isLoading && !(ui.loadError != null && ui.detail == null)
        val topBarFrostedFraction by remember(
            isWide,
            hasContentBody,
            compactListState,
            wideLeftScrollState,
            scrollThresholdPx,
        ) {
            derivedStateOf {
                when {
                    !hasContentBody -> 0f
                    isWide -> if (scrollThresholdPx > 0f) {
                        (wideLeftScrollState.value.toFloat() / scrollThresholdPx).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    else -> compactScrollFraction
                }
            }
        }

        AudioWorkBody(
            viewModel, onOpenSearch, onOpenMedia, ui, compactListState, wideLeftScrollState,
            topBarClearance, effectiveAmbientTint, isWide, activeSheetState, canDownloadAudio,
            onOpenDlsiteDetail = { code -> dlsiteCodeState.value = code },
        )

        AudioWorkTopBar(
            viewModel, onBack, onOpenQueueItem, ui, queue, effectiveAmbientTint,
            topBarFrostedFraction, density, measuredTopBarHeightDpState,
        )

        AudioSnackbar(snackbarHostState)
    }
    val dlsiteCode by dlsiteCodeState
    if (dlsiteCode != null) {
        DlsiteDetailSheet(productCode = dlsiteCode.orEmpty(), onDismiss = { dlsiteCodeState.value = null })
    }
}
