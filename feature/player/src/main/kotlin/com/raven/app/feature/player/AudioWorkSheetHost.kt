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
    DlsiteDetail,
    MoreActions,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioWorkSheetHost(
    activeSheet: AudioWorkSheet?,
    ui: AudioWorkUiState,
    actions: AudioWorkActions,
    queue: PlaybackQueueSession?,
    downloadTracks: List<AudioDownloadTrack>,
    downloads: AudioWorkDownloads,
    canDownloadToLibrary: Boolean,
    onChooseDownloadTrack: (AudioDownloadTrack) -> Unit,
    onOpenSheet: (AudioWorkSheet) -> Unit,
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
                    actions.selectTrack(index)
                    onDismiss()
                },
                onMoveTrack = actions.movePlaybackTrack,
                onRemoveTrack = actions.removePlaybackTrack,
                onDismiss = onDismiss,
                queueCount = queue?.items?.size,
                onOpenQueueEdit = { onOpenSheet(AudioWorkSheet.QueueEdit) },
            )
        }

        AudioWorkSheet.QueueEdit -> AudioQueueEditSheet(
            queue = queue,
            onMove = actions.moveQueueItem,
            onRemove = actions.removeQueueItem,
            onDismiss = onDismiss,
        )

        AudioWorkSheet.SleepTimer -> AudioSleepTimerSheet(
            sleepTimer = ui.sleepTimer,
            onDismiss = onDismiss,
            onSetMinutes = actions.setSleepTimerMinutes,
            onSetAfterCurrentTrack = actions.setSleepAfterCurrentTrack,
            onCancelTimer = actions.cancelSleepTimer,
        )

        AudioWorkSheet.Speed -> AudioSpeedSheet(
            currentSpeed = ui.effectiveSpeed,
            seekStepSeconds = ui.audioSeekStepSeconds,
            onDismiss = onDismiss,
            onSelectSpeed = actions.setSpeed,
            onSelectSeekStep = actions.setSeekStepSeconds,
        )

        AudioWorkSheet.Equalizer -> AudioEqualizerSheet(
            enabled = ui.audioEqualizerEnabled,
            bands = ui.audioEqualizerBands,
            onEnabledChange = actions.setEqualizerEnabled,
            onBandChange = actions.setEqualizerBand,
            onPreset = actions.applyEqualizerPreset,
            onDismiss = onDismiss,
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
            onToggleShelf = actions.setShelfMembership,
            onCreateShelf = actions.createShelfAndAdd,
            onDismiss = onDismiss,
        )

        AudioWorkSheet.Downloads -> AudioWorkDownloadSheet(
            tracks = downloadTracks,
            downloads = downloads,
            onChooseTrack = onChooseDownloadTrack,
            onDownloadToLibrary = actions.downloadToLibrary,
            canDownloadToLibrary = canDownloadToLibrary,
            onDismiss = onDismiss,
        )

        AudioWorkSheet.DlsiteDetail -> {
            val code = DlsiteWorkIds.extractProductCode(ui.resolvedMediaId)
                ?: DlsiteWorkIds.extractProductCode(ui.detail?.item?.title.orEmpty())
            if (code != null) {
                DlsiteDetailSheet(productCode = code, onDismiss = onDismiss)
            }
        }

        AudioWorkSheet.MoreActions -> AudioWorkMoreSheet(
            ui = ui,
            queueCount = queue?.items?.size,
            onOpenEqualizer = { onOpenSheet(AudioWorkSheet.Equalizer) },
            onOpenLyrics = actions.openLyrics,
            onOpenSpeed = { onOpenSheet(AudioWorkSheet.Speed) },
            onOpenSleepTimer = { onOpenSheet(AudioWorkSheet.SleepTimer) },
            onOpenQueueEdit = { onOpenSheet(AudioWorkSheet.QueueEdit) },
            onStopPlayback = actions.stopPlayback,
            onDismiss = onDismiss,
        )
    }
}
