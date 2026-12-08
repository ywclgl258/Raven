package com.raven.app.feature.player

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet

internal enum class AudioWorkSheet {
    Playlist,
    SleepTimer,
    Speed,
    ShelfPicker,
    Downloads,
    DlsiteDetail,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioWorkSheetHost(
    activeSheet: AudioWorkSheet?,
    ui: AudioWorkUiState,
    viewModel: AudioWorkViewModel,
    downloadTracks: List<AudioDownloadTrack>,
    onChooseDownloadTrack: (AudioDownloadTrack) -> Unit,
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
                onDismiss = onDismiss,
            )
        }

        AudioWorkSheet.SleepTimer -> AudioSleepTimerSheet(
            sleepTimer = ui.sleepTimer,
            onDismiss = onDismiss,
            onSetMinutes = viewModel::setSleepTimerMinutes,
            onSetAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
            onCancelTimer = viewModel::cancelSleepTimer,
        )

        AudioWorkSheet.Speed -> AudioSpeedSheet(
            currentSpeed = ui.effectiveSpeed,
            onDismiss = onDismiss,
            onSelectSpeed = viewModel::setSpeed,
        )

        AudioWorkSheet.ShelfPicker -> RavenShelfPickerSheet(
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

        AudioWorkSheet.Downloads -> AudioWorkDownloadSheet(
            tracks = downloadTracks,
            downloads = viewModel.downloads,
            onChooseTrack = onChooseDownloadTrack,
            onDownloadToLibrary = viewModel::downloadToLibrary,
            canDownloadToLibrary = viewModel.canDownloadAudio,
            onDismiss = onDismiss,
        )

        AudioWorkSheet.DlsiteDetail -> {
            val code = DlsiteWorkIds.extractProductCode(ui.resolvedMediaId)
                ?: DlsiteWorkIds.extractProductCode(ui.detail?.item?.title.orEmpty())
            if (code != null) {
                DlsiteDetailSheet(productCode = code, onDismiss = onDismiss)
            }
        }
    }
}
