package com.raven.app.feature.player

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenRemoveDownloadButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.network.RavenOkHttpPool
import org.koin.compose.koinInject

@Composable
internal fun rememberAudioDownloadFolderPicker(downloads: AudioWorkDownloads): (AudioDownloadTrack) -> Unit {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val pool = koinInject<RavenOkHttpPool>()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        downloads.onFolderPicked(folder, resolver, pool)
    }
    return { track ->
        if (downloads.chooseFolder(track)) {
            try {
                picker.launch(null)
            } catch (_: ActivityNotFoundException) {
                downloads.pickerUnavailable()
            } catch (_: SecurityException) {
                downloads.pickerUnavailable()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioWorkDownloadSheet(
    tracks: List<AudioDownloadTrack>,
    downloads: AudioWorkDownloads,
    onChooseTrack: (AudioDownloadTrack) -> Unit,
    onDownloadToLibrary: () -> Unit,
    completedDownload: DownloadItem?,
    stopPlayback: Boolean,
    onDelete: (DownloadItem) -> Unit,
    canDownloadToLibrary: Boolean,
    onDismiss: () -> Unit,
) {
    val status = downloads.status.collectAsStateWithLifecycle()
    val isBusy by remember(status) { derivedStateOf { status.value.isBusy } }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.audio_download_title),
        subtitle = if (tracks.isNotEmpty()) stringResource(R.string.audio_download_choose_track) else null,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AudioDownloadStatusContent(status, tracks.isNotEmpty(), downloads::cancel)
            if (completedDownload != null) {
                RavenRemoveDownloadButton(completedDownload, onDelete, stopPlayback = stopPlayback, enabled = !isBusy)
            } else if (canDownloadToLibrary) {
                RavenGroupedRow(
                    title = "下载到资料库",
                    subtitle = "整部音轨加入统一离线下载，可在「资料库 · 下载」查看进度",
                    icon = com.raven.app.core.designsystem.icon.RavenIcons.Outlined.Download,
                    showChevron = true,
                    enabled = !isBusy,
                    onClick = onDownloadToLibrary,
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(tracks, key = { it.listKey }, contentType = { "audio" }) { track ->
                    RavenGroupedRow(
                        title = track.stream.label.ifBlank { stringResource(R.string.audio_download_track) },
                        value = track.stream.quality,
                        showChevron = true,
                        enabled = !isBusy,
                        onClick = { onChooseTrack(track) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioDownloadStatusContent(
    status: State<AudioDownloadStatus>,
    hasTracks: Boolean,
    onCancel: () -> Unit,
) {
    val colors = LocalRavenColors.current
    when (val current = status.value) {
        is AudioDownloadStatus.Notice -> Text(
            text = stringResource(current.text),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = colors.inkPrimary,
            style = MaterialTheme.typography.bodyMedium,
        )
        is AudioDownloadStatus.Saving -> {
            Text(stringResource(R.string.audio_download_saving), color = colors.inkPrimary, style = MaterialTheme.typography.bodyMedium)
            val modifier = Modifier.fillMaxWidth()
            val percent = current.percent
            if (percent == null) {
                RavenLinearProgress(modifier = modifier)
            } else {
                RavenLinearProgress(progress = { percent / 100f }, modifier = modifier)
            }
            RavenTextButton(text = stringResource(R.string.audio_download_cancel), onClick = onCancel)
        }
        AudioDownloadStatus.Idle -> if (!hasTracks) {
            Text(stringResource(R.string.audio_download_no_tracks), color = colors.inkPrimary, style = MaterialTheme.typography.bodyMedium)
        } else -> Unit
    }
}
