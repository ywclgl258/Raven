package com.raven.app.feature.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoEpisode
import com.raven.app.core.model.hasEpisodes

internal fun LazyListScope.playerEpisodes(detail: VideoDetail?, onPlay: (MediaItem) -> Unit) {
    if (detail == null || !detail.hasEpisodes) return
    item(key = "video_episodes") { EpisodePicker(detail, onPlay) }
}

@Composable
private fun EpisodePicker(detail: VideoDetail, onPlay: (MediaItem) -> Unit) {
    val current = detail.item
    val lines = remember(detail.related) { detail.related.groupBy { it.extra[VideoEpisode.LINE].orEmpty() } }
    val playing = current.extra[VideoEpisode.LINE].orEmpty()
    var selected by remember(current.compositeKey, lines) { mutableStateOf(playing) }
    val episodes = lines[selected].orEmpty()
    val active = episodes.indexOfFirst { it.id == current.id }
    val context = LocalContext.current
    val subject = current.extra[VideoEpisode.BANGUMI_SUBJECT]
    val animeko = remember(context, subject) { context.animekoIntent(subject) }
    RavenSectionHeader(
        title = "选集",
        subtitle = current.extra[VideoEpisode.LABEL],
        actionLabel = animeko?.let { "在 Animeko 打开" },
        onActionClick = animeko?.let { { context.openAnimeko(it) } },
    )
    if (lines.size > 1) {
        val names = remember(lines) { lines.keys.toList() }
        EpisodeChoices(names, names.indexOf(selected)) { selected = names[it] }
    }
    key(current.compositeKey, selected) {
        val labels = remember(episodes) { episodes.map { it.extra[VideoEpisode.LABEL] ?: it.title } }
        EpisodeChoices(labels, active) {
            if (it != active) onPlay(episodes[it])
        }
    }
}

@Composable
private fun EpisodeChoices(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(
        state = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 1).coerceAtLeast(0)),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(
            items = labels,
            key = { index, label -> "$index:$label" },
            contentType = { _, _ -> "episode_choice_chip" },
        ) { index, label ->
            RavenFilterChip(label = label, selected = selected == index, onClick = { onSelect(index) })
        }
    }
}

// A site's position in the playlist is not a Bangumi episode number (specials, split seasons).
internal fun animekoSubjectLink(subject: String?): String? =
    subject?.toIntOrNull()?.takeIf { it > 0 }?.let { "ani://subjects/$it" }

private fun Context.animekoIntent(subject: String?): Intent? {
    val uri = animekoSubjectLink(subject) ?: return null
    val intent = Intent(Intent.ACTION_VIEW, uri.toUri()).setPackage("me.him188.ani")
    return intent.takeIf { it.resolveActivity(packageManager) != null }
}

private fun Context.openAnimeko(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "请安装支持番剧链接的 Animeko 版本", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, "系统不允许打开 Animeko", Toast.LENGTH_SHORT).show()
    }
}
