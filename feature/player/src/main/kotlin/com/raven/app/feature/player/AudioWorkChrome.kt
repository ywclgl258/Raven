package com.raven.app.feature.player

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem

@Composable
internal fun BoxScope.AudioSnackbar(snackbarHostState: SnackbarHostState) {
    val colors = LocalRavenColors.current
    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) { data ->
        Snackbar(
            snackbarData = data,
            shape = RavenShapes.CardShape,
            containerColor = colors.surface2,
            contentColor = colors.inkPrimary,
            actionColor = colors.crimson,
        )
    }
}

@Composable
internal fun BoxScope.AudioWorkTopBar(
    viewModel: AudioWorkViewModel,
    onBack: () -> Unit,
    onOpenQueueItem: (MediaItem, String) -> Unit,
    ui: AudioWorkUiState,
    queue: PlaybackQueueSession?,
    effectiveAmbientTint: Color?,
    topBarFrostedFraction: Float,
    density: Density,
    activeSheetState: MutableState<AudioWorkSheet?>,
    measuredTopBarHeightDpState: MutableState<Dp>,
    canDownloadAudio: Boolean,
) {
    val colors = LocalRavenColors.current
    var measuredTopBarHeightDp by measuredTopBarHeightDpState
    var activeSheet by activeSheetState
    RavenTopBar(
        title = ui.detail?.item?.title ?: ui.route.title.ifBlank { "音声" },
        frostedFraction = topBarFrostedFraction,
        ambientTint = effectiveAmbientTint,
        ambientGlowAlpha = 0.12f,
        navigationIcon = {
            RavenIconButton(onClick = onBack, contentDescription = "返回") {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            if (queue?.hasNext == true) {
                RavenIconButton(
                    onClick = { viewModel.advanceQueue(onOpenQueueItem) },
                    contentColor = IconButtonDefaults.iconButtonColors().contentColor,
                    contentDescription = "播放队列下一项",
                ) {
                    Icon(RavenIcons.Filled.SkipNext, contentDescription = null)
                }
            }
            AudioWorkTopBarActions(
                ui = ui,
                onToggleFavorite = viewModel::toggleFavorite,
                onOpenShelfPicker = { activeSheet = AudioWorkSheet.ShelfPicker },
                onStopPlayback = viewModel::stopPlayback,
                onOpenPlaylist = { activeSheet = AudioWorkSheet.Playlist },
                onOpenDownloads = if (canDownloadAudio) {
                    { activeSheet = AudioWorkSheet.Downloads }
                } else null,
            )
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

@Composable
private fun AudioWorkTopBarActions(
    ui: AudioWorkUiState,
    onToggleFavorite: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onStopPlayback: () -> Unit,
    onOpenPlaylist: () -> Unit,
    onOpenDownloads: (() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    val favoriteBurst = rememberRavenLikeBurst()
    RavenIconButton(
        onClick = {
            if (!ui.isFavorite) favoriteBurst?.play()
            onToggleFavorite()
        },
        contentDescription = if (ui.isFavorite) "取消收藏" else "收藏",
    ) {
        RavenMorphIcon(
            glyph = if (ui.isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
            contentDescription = null,
            tint = if (ui.isFavorite) colors.crimson else colors.inkPrimary,
            size = 20.dp,
            springPreset = MorphSpringPreset.BOUNCY,
            modifier = Modifier.ravenLikeBurst(favoriteBurst, colors.crimson),
        )
    }
    RavenIconButton(onClick = onOpenShelfPicker, contentDescription = "加入片单") {
        Icon(
            imageVector = if (ui.containingShelfIds.isNotEmpty()) {
                RavenIcons.Filled.CollectionsBookmark
            } else {
                RavenIcons.Outlined.CollectionsBookmark
            },
            contentDescription = null,
            tint = if (ui.containingShelfIds.isNotEmpty()) colors.crimson else colors.inkPrimary,
        )
    }
    if (ui.isLoadedWorkActive) {
        RavenIconButton(onClick = onStopPlayback, contentDescription = "停止音声播放") {
            Icon(
                imageVector = RavenIcons.Filled.StopCircle,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
    if (onOpenDownloads != null) {
        RavenIconButton(
            onClick = onOpenDownloads,
            contentDescription = stringResource(R.string.audio_download_title),
        ) {
            Icon(RavenIcons.Outlined.Download, contentDescription = null, tint = colors.inkPrimary)
        }
    }
    if (ui.tracks.isNotEmpty()) {
        RavenIconButton(onClick = onOpenPlaylist, contentDescription = "打开播放列表") {
            Icon(
                imageVector = RavenIcons.AutoMirrored.QueueMusic,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
    }
}
