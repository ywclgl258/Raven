package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioLyricLine
import com.raven.app.core.media.playback.AudioSubtitleLoader
import com.raven.app.core.media.playback.parseAudioSubtitleLines
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** Full-screen synced lyrics built from the active track's subtitle timeline. */
@Composable
internal fun AudioLyricsDialog(
    ui: AudioWorkUiState,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxSize(),
            color = LocalRavenColors.current.canvas,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                AudioLyricsHeader(ui, onDismiss)
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = LocalRavenColors.current.hairline,
                    modifier = Modifier.padding(top = 12.dp),
                )
                val playback = ui.playback
                val index = playback?.currentTrackIndex ?: ui.previewTrackIndex
                val subtitle = ui.playbackStreams.getOrNull(index)?.subtitles?.firstOrNull()
                if (subtitle == null) {
                    AudioLyricsEmpty("当前音轨没有可用歌词")
                    return@Column
                }
                AudioLyricsBody(
                    siteId = ui.siteId,
                    subtitleKey = subtitle.url,
                    subtitleFormat = subtitle.format,
                    playbackProgress = playbackProgress,
                    onSeek = onSeek,
                )
            }
        }
    }
}

@Composable
private fun AudioLyricsHeader(ui: AudioWorkUiState, onDismiss: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "歌词",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
            )
            Text(
                text = ui.playback?.currentTrackLabel ?: ui.detail?.item?.title.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RavenIconButton(onClick = onDismiss, contentDescription = "关闭歌词") {
            Icon(RavenIcons.Outlined.Close, contentDescription = null, tint = colors.inkPrimary)
        }
    }
}

@Composable
private fun AudioLyricsBody(
    siteId: SiteId,
    subtitleKey: String,
    subtitleFormat: String,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    onSeek: (Long) -> Unit,
) {
    val loader = koinInject<AudioSubtitleLoader>()
    var lines by remember(subtitleKey) { mutableStateOf<List<AudioLyricLine>?>(null) }
    var failed by remember(subtitleKey) { mutableStateOf(false) }
    LaunchedEffect(subtitleKey) {
        failed = false
        lines = try {
            val document = loader.load(
                siteId,
                StreamSubtitle(url = subtitleKey, title = "", format = subtitleFormat),
            )
            withContext(Dispatchers.Default) { parseAudioSubtitleLines(subtitleFormat, document) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
            null
        }
    }
    val loaded = lines
    when {
        failed -> AudioLyricsEmpty("歌词加载失败")
        loaded == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            RavenCircularProgress()
        }
        loaded.isEmpty() -> AudioLyricsEmpty("当前音轨没有可用歌词")
        else -> AudioLyricsListWrapper(loaded, playbackProgress, onSeek)
    }
}

@Composable
private fun AudioLyricsListWrapper(
    lines: List<AudioLyricLine>,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    onSeek: (Long) -> Unit,
) {
    val formattedTimestamps = remember(lines) {
        lines.map { RavenFormatters.formatDurationMs(it.startMs) }
    }
    val activeIndexFlow = remember(lines, playbackProgress) {
        playbackProgress
            .map { findActiveLyricIndex(lines, it.positionMs) }
            .distinctUntilChanged()
    }
    val initialActiveIndex = remember(lines, playbackProgress) {
        findActiveLyricIndex(lines, playbackProgress.value.positionMs)
    }
    val activeIndex by activeIndexFlow.collectAsStateWithLifecycle(initialValue = initialActiveIndex)
    AudioLyricsList(
        lines = lines,
        formattedTimestamps = formattedTimestamps,
        activeIndex = activeIndex,
        onSeek = onSeek,
    )
}

private fun findActiveLyricIndex(lines: List<AudioLyricLine>, positionMs: Long): Int {
    if (lines.isEmpty()) return 0
    var low = 0
    var high = lines.lastIndex
    var result = 0
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lines[mid].startMs <= positionMs) {
            result = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return result
}

@Composable
private fun AudioLyricsList(
    lines: List<AudioLyricLine>,
    formattedTimestamps: List<String>,
    activeIndex: Int,
    onSeek: (Long) -> Unit,
) {
    val colors = LocalRavenColors.current
    val state = rememberLazyListState()
    LaunchedEffect(activeIndex) { state.animateScrollToItem(activeIndex) }
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 20.dp),
    ) {
        itemsIndexed(
            items = lines,
            key = { idx, line -> "${idx}_${line.startMs}" },
            contentType = { _, _ -> "lyric_line" },
        ) { index, line ->
            val active = index == activeIndex
            val timestamp = formattedTimestamps[index]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(RavenShapes.ControlShape)
                    .background(if (active) colors.surface2 else Color.Transparent)
                    .clickable(onClickLabel = "跳转到 $timestamp") {
                        onSeek(line.startMs)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = timestamp,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = if (active) colors.crimsonText else colors.inkTertiary,
                    modifier = Modifier.padding(end = 12.dp, top = 3.dp),
                )
                Text(
                    text = line.text,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) colors.inkPrimary else colors.inkSecondary,
                )
            }
        }
    }
}

@Composable
private fun AudioLyricsEmpty(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalRavenColors.current.inkTertiary,
        )
    }
}
