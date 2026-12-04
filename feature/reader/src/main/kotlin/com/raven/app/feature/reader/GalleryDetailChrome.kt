package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun BoxScope.GalleryExportStatus(uiState: GalleryDetailUiState, snackbarHostState: SnackbarHostState) {
    val motionReduced = LocalMotionReduced.current
        // Export progress overlay pill at bottom
        val exportText = uiState.exportStatusText
        AnimatedVisibility(
            visible = uiState.isExporting && !exportText.isNullOrBlank(),
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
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
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding(),
    )
}

@Composable
internal fun BoxScope.GalleryDetailTopBar(
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    density: Density,
    topBarAmbientTint: Color,
    scrollFrostedFraction: Float,
    stageKey: Int,
    colors: RavenExtendedColors,
    measuredTopBarHeightDpState: MutableState<Dp>,
    resolvedAmbientTintState: MutableState<Color?>,
) {
    var resolvedAmbientTint by resolvedAmbientTintState
    var measuredTopBarHeightDp by measuredTopBarHeightDpState
    RavenTopBar(
        title = uiState.detail?.item?.title ?: uiState.siteDisplayName,
        subtitle = if (uiState.detail != null) uiState.siteDisplayName else null,
        frostedFraction = if (stageKey == 3) scrollFrostedFraction else 0f,
        ambientTint = if (stageKey == 3 && resolvedAmbientTint != null) topBarAmbientTint else null,
        ambientGlowAlpha = 0.12f,
        navigationIcon = {
            RavenIconButton(onClick = navigator::navigateBack, contentDescription = "返回") {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            if (!uiState.isLocal) {
                RavenIconButton(
                    onClick = { viewModel.loadDetail(forceRefresh = true) },
                    contentDescription = "刷新",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.Refresh,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            }
        },
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { size ->
                if (size.height > 0) {
                    measuredTopBarHeightDp = with(density) { size.height.toDp() }
                }
            },
    )
}
