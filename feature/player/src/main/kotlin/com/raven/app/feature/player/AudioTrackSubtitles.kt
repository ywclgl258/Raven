package com.raven.app.feature.player

import com.raven.app.core.media.playback.parseAudioSubtitle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenDropdownMenu
import com.raven.app.core.designsystem.component.RavenDropdownMenuItem
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.AudioSubtitleLoader
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
internal fun AudioTrackSubtitles(
    ui: AudioWorkUiState,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
) {
    val playback = ui.playback ?: return
    if (!ui.isLoadedWorkActive) return
    val subtitles = ui.detail?.streams?.getOrNull(playback.currentTrackIndex)?.subtitles.orEmpty()
    if (subtitles.isEmpty()) return
    val loader = koinInject<AudioSubtitleLoader>()
    key(ui.resolvedCompositeKey, playback.currentTrackIndex) {
        AudioSubtitleRow(ui.siteId, subtitles, playbackProgress, loader::load)
    }
}

@Composable
internal fun AudioSubtitleRow(
    siteId: SiteId,
    subtitles: List<StreamSubtitle>,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    load: suspend (SiteId, StreamSubtitle) -> String,
) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val source = subtitles.getOrNull(selected) ?: subtitles.first()
    var attempt by remember(source) { mutableIntStateOf(0) }
    var timeline by remember(siteId, source, attempt) { mutableStateOf<Result<(Long) -> String>?>(null) }
    LaunchedEffect(siteId, source, attempt) {
        timeline = try {
            val document = load(siteId, source)
            Result.success(withContext(Dispatchers.Default) { parseAudioSubtitle(source.format, document) })
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            val result = timeline
            if (result?.isFailure == true) {
                AudioInlineErrorBanner("字幕加载失败", onRetry = { attempt++ })
            } else {
                AudioSubtitleCaption(result = result, playbackProgress = playbackProgress)
            }
        }
        if (subtitles.size > 1) {
            AudioSubtitleMenu(subtitles, source, onSelect = { selected = it })
        }
    }
}

@Composable
private fun AudioSubtitleCaption(
    result: Result<(Long) -> String>?,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
) {
    val progress by playbackProgress.collectAsStateWithLifecycle()
    val caption = result?.getOrNull()?.invoke(progress.positionMs) ?: "正在加载字幕…"
    key(caption) {
        Text(
            text = caption,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalRavenColors.current.inkPrimary,
            modifier = Modifier.heightIn(max = 80.dp).verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun AudioSubtitleMenu(subtitles: List<StreamSubtitle>, active: StreamSubtitle, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        RavenIconButton(
            onClick = { expanded = true },
            contentColor = IconButtonDefaults.iconButtonColors().contentColor,
            contentDescription = "切换字幕，当前 ${active.title}",
        ) {
            Icon(RavenIcons.Outlined.Subtitles, contentDescription = null)
        }
        RavenDropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            subtitles.forEachIndexed { index, subtitle ->
                RavenDropdownMenuItem(
                    text = subtitle.title,
                    enabled = subtitle != active,
                    onClick = {
                        onSelect(index)
                        expanded = false
                    },
                )
            }
        }
    }
}
