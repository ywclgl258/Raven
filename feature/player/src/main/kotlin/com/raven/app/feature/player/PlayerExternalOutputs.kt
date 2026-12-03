package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.VideoStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerDownloadSheet(
    uiState: PlayerUiState,
    hasVideoDownloadSource: Boolean,
    onDismiss: () -> Unit,
    onEnqueue: (VideoStream?, String) -> Unit,
) {
    var groupName by remember { mutableStateOf("") }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.player_video_download_title),
        subtitle = if (hasVideoDownloadSource) {
            stringResource(
                if (uiState.isOfflineDownloaded) R.string.player_video_download_already_offline
                else R.string.player_video_download_choose_quality,
            )
        } else null,
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_DOWNLOAD_SHEET),
    ) {
        if (!hasVideoDownloadSource) {
            Text(stringResource(R.string.player_video_download_unavailable))
            return@RavenBottomSheet
        }
        val (siteFiles, offlineStreams) = remember(uiState.detail, uiState.availableStreams, uiState.isOffline) {
            playerVideoDownloadOptions(
                uiState.detail,
                uiState.availableStreams.takeUnless { uiState.isOffline }.orEmpty(),
            ).partition { it.isSiteDownload }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenTextField(
                value = groupName,
                onValueChange = { groupName = it },
                label = { Text(stringResource(R.string.player_video_download_group)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (siteFiles.isEmpty() && offlineStreams.isEmpty()) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = stringResource(R.string.player_video_download_preferred_quality),
                        icon = RavenIcons.Outlined.Download,
                        onClick = { onEnqueue(null, groupName) },
                    )
                }
            } else {
                PlayerDownloadOptionsSection(stringResource(R.string.player_video_download_site_files), siteFiles) {
                    onEnqueue(it, groupName)
                }
                PlayerDownloadOptionsSection(stringResource(R.string.player_video_download_playback_streams), offlineStreams) {
                    onEnqueue(it, groupName)
                }
            }
        }
    }
}

@Composable
private fun PlayerDownloadOptionsSection(
    title: String,
    streams: List<VideoStream>,
    onEnqueue: (VideoStream) -> Unit,
) {
    if (streams.isEmpty()) return
    RavenGroupedSection(title = title) {
        streams.forEachIndexed { index, stream ->
            if (index > 0) RavenGroupedDivider(insetWithIcon = true)
            val label = stream.label.ifBlank { stream.quality }
            RavenGroupedRow(
                title = label.ifBlank { stringResource(R.string.player_video_download_default_quality) },
                icon = RavenIcons.Outlined.Download,
                showChevron = true,
                onClick = { onEnqueue(stream) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerExternalPlayersSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "站外播放与原网页",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_EXTERNAL_SHEET),
    ) {
        RavenGroupedSection {
            var renderedCount = 0
            uiState.externalPlayers.forEach { link ->
                if (renderedCount > 0) RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = link.label.ifBlank { link.provider.ifBlank { "站外播放器" } },
                    subtitle = link.provider.takeIf { it.isNotBlank() && it != link.label },
                    icon = RavenIcons.AutoMirrored.OpenInNew,
                    showChevron = true,
                    onClick = { onOpenUrl(link.url) },
                )
                renderedCount++
            }
            if (uiState.url.startsWith("http", ignoreCase = true)) {
                if (renderedCount > 0) RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "在浏览器中打开原网页",
                    subtitle = uiState.url,
                    icon = RavenIcons.AutoMirrored.OpenInNew,
                    showChevron = true,
                    onClick = { onOpenUrl(uiState.url) },
                )
                renderedCount++
            }
            if (renderedCount == 0) {
                RavenGroupedRow(
                    title = "当前视频没有可用的外部链接",
                    enabled = false,
                )
            }
        }
    }
}
