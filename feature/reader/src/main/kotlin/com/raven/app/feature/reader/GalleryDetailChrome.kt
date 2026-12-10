package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun BoxScope.GalleryExportStatus(uiState: GalleryDetailUiState, snackbarHostState: SnackbarHostState) {
    val motionReduced = LocalMotionReduced.current
        // Export progress overlay pill at bottom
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

/** Fade height of the cover-tinted band that bleeds under the status bar, in dp. */
internal val GALLERY_TOP_AMBILIGHT_FADE_HEIGHT: Dp = 180.dp

/** Resolves the ambilight tint, dropping it before the cover resolves and under reduced transparency. */
internal fun galleryTopAmbilightTint(tint: Color?, reduceTransparency: Boolean): Color? =
    tint?.takeUnless { reduceTransparency }

/** Fades the ambilight out as the frosted top bar takes over while scrolling. */
internal fun galleryTopAmbilightAlpha(scrollFraction: Float): Float =
    if (scrollFraction.isFinite()) (1f - scrollFraction).coerceIn(0f, 1f) else 1f

private fun galleryTopAmbilightBrush(tint: Color): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0f to tint.copy(alpha = 0.18f),
        0.55f to tint.copy(alpha = 0.07f),
        1f to Color.Transparent,
    ),
)

/**
 * Cover-tinted band drawn from the very top edge so the work's ambient colour bleeds under the
 * status bar; keeps [RavenTopBar] transparent at rest instead of showing a flat canvas strip.
 */
@Composable
internal fun BoxScope.GalleryDetailTopAmbilight(
    tint: Color?,
    topInset: Dp,
    scrollFraction: Float,
) {
    val ambilightTint = galleryTopAmbilightTint(tint, LocalReduceTransparency.current) ?: return
    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(topInset + GALLERY_TOP_AMBILIGHT_FADE_HEIGHT)
            .drawWithCache {
                val brush = galleryTopAmbilightBrush(ambilightTint)
                val alpha = galleryTopAmbilightAlpha(scrollFraction)
                onDrawBehind {
                    if (alpha > 0f) drawRect(brush = brush, alpha = alpha)
                }
            },
    )
}

@Composable
internal fun BoxScope.GalleryDetailTopBar(
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    density: Density,
    topBarAmbientTint: Color,
    scrollFrostedFraction: Float,
    stageKey: Int,
    colors: RavenExtendedColors,
    measuredTopBarHeightDpState: MutableState<Dp>,
    resolvedAmbientTintState: MutableState<Color?>,
    actions: GalleryDetailActions,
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
                    onClick = actions.loadDetail,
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
