package com.raven.app.feature.player

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.media.download.PlaybackQueueSession

internal enum class AudioWorkSheet {
    Playlist,
    QueueEdit,
    SleepTimer,
    Speed,
    Equalizer,
    ShelfPicker,
    Downloads,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioWorkSheetHost(
    activeSheet: AudioWorkSheet?,
    ui: AudioWorkUiState,
    viewModel: AudioWorkViewModel,
    queue: PlaybackQueueSession?,
    downloadTracks: List<AudioDownloadTrack>,
    onChooseDownloadTrack: (AudioDownloadTrack) -> Unit,
    onOpenQueueEdit: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (activeSheet) {
        null -> Unit

        AudioWorkSheet.Playlist -> if (ui.tracks.isNotEmpty()) {
            AudioPlaylistSheet(
                tracks = ui.tracks,
                folders = ui.trackFolders,
                activeIndex = ui.activeTrackIndex,
                resumeTrackIndex = ui.savedResume?.trackIndex,
                isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
                onSelect = { index ->
                    viewModel.selectTrack(index)
                    onDismiss()
                },
                onMoveTrack = viewModel::movePlaybackTrack,
                onRemoveTrack = viewModel::removePlaybackTrack,
                onDismiss = onDismiss,
                queueCount = queue?.items?.size,
                onOpenQueueEdit = onOpenQueueEdit,
            )
        }

        AudioWorkSheet.QueueEdit -> AudioQueueEditSheet(
            queue = queue,
            onMove = viewModel::moveQueueItem,
            onRemove = viewModel::removeQueueItem,
            onDismiss = onDismiss,
        )

        AudioWorkSheet.SleepTimer -> AudioSleepTimerSheet(
            sleepTimer = ui.sleepTimer,
            onDismiss = onDismiss,
            onSetMinutes = viewModel::setSleepTimerMinutes,
            onSetAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
            onCancelTimer = viewModel::cancelSleepTimer,
        )

        AudioWorkSheet.Speed -> AudioSpeedSheet(
            currentSpeed = ui.effectiveSpeed,
            seekStepSeconds = ui.audioSeekStepSeconds,
            onDismiss = onDismiss,
            onSelectSpeed = viewModel::setSpeed,
            onSelectSeekStep = viewModel::setSeekStepSeconds,
        )

        AudioWorkSheet.Equalizer -> AudioEqualizerSheet(
            enabled = ui.audioEqualizerEnabled,
            bands = ui.audioEqualizerBands,
            onEnabledChange = viewModel::setEqualizerEnabled,
            onBandChange = viewModel::setEqualizerBand,
            onPreset = viewModel::applyEqualizerPreset,
            onDismiss = onDismiss,
        )

        AudioWorkSheet.ShelfPicker -> AudioSheetShelfPicker(ui, viewModel, onDismiss)

        AudioWorkSheet.Downloads -> AudioSheetDownloads(
            downloadTracks = downloadTracks,
            viewModel = viewModel,
            onChooseDownloadTrack = onChooseDownloadTrack,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun AudioSheetShelfPicker(
    ui: AudioWorkUiState,
    viewModel: AudioWorkViewModel,
    onDismiss: () -> Unit,
) {
    RavenShelfPickerSheet(
        title = ui.detail?.item?.title ?: ui.route.title.ifBlank { "音声作品" },
        shelves = ui.shelves.map { summary ->
            RavenShelfOption(
                id = summary.shelf.id,
                name = summary.shelf.name,
                itemCount = summary.itemCount,
                selected = summary.shelf.id in ui.containingShelfIds,
                isSystem = summary.shelf.isSystem,
            )
        },
        onToggleShelf = viewModel::setShelfMembership,
        onCreateShelf = viewModel::createShelfAndAdd,
        onDismiss = onDismiss,
    )
}

@Composable
private fun AudioSheetDownloads(
    downloadTracks: List<AudioDownloadTrack>,
    viewModel: AudioWorkViewModel,
    onChooseDownloadTrack: (AudioDownloadTrack) -> Unit,
    onDismiss: () -> Unit,
) {
    AudioWorkDownloadSheet(
        tracks = downloadTracks,
        downloads = viewModel.downloads,
        onChooseTrack = onChooseDownloadTrack,
        onDownloadToLibrary = viewModel::downloadToLibrary,
        canDownloadToLibrary = viewModel.canDownloadAudio,
        onDismiss = onDismiss,
    )
}
