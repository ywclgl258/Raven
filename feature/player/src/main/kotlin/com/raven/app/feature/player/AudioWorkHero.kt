package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.AccountActionButton
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.component.RavenDetailCreators
import com.raven.app.core.designsystem.component.RavenMetadataRow
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenWorkCover
import com.raven.app.core.designsystem.component.RavenWorkOverview
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

@Composable
internal fun AudioWorkCover(
    coverUrl: String,
    siteId: SiteId,
    title: String,
    isPlaying: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    RavenWorkCover(
        url = coverUrl,
        siteId = siteId,
        title = title,
        contentScale = ContentScale.Fit,
        onClick = onToggle,
        clickLabel = if (isPlaying) "暂停" else "播放",
        modifier = modifier,
    ) {
        if (onToggle == null) return@RavenWorkCover
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(RavenSpacing.Inline)
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.badgeBackdrop)
                .border(0.5.dp, colors.rimHighlight, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = if (isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
                size = 14.dp,
                tint = if (isPlaying) colors.crimson else colors.inkPrimary,
            )
        }
    }
}

@Composable
internal fun AudioWorkOverview(
    ui: AudioWorkUiState,
    actions: AudioWorkActions,
    onOpenTag: (TagRef) -> Unit,
    onOpenAuthor: (AuthorRef) -> Unit,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    canDownloadAudio: Boolean,
    onLongPressTag: (TagRef) -> Unit = {},
    onLongPressAuthor: (AuthorRef) -> Unit = {},
) {
    val item = ui.detail?.item
    val title = item?.title?.takeIf(String::isNotBlank) ?: ui.route.title.ifBlank { "音声作品" }
    val tags = remember(ui.detail) { collectAudioDisplayTags(ui) }
    val transport = actions.transport
    val coverUrl = item?.coverUrl?.takeIf(String::isNotBlank) ?: ui.route.coverUrl
    RavenWorkOverview(
        title = title,
        hasCover = coverUrl.isNotBlank(),
        coverAspectRatio = item?.coverAspectRatio ?: 1.25f,
        layout = ui.workLayout,
        description = ui.detail?.description.orEmpty(),
        cover = {
            AudioWorkCover(
                coverUrl = coverUrl,
                siteId = ui.siteId,
                title = title,
                isPlaying = ui.isLoadedWorkActive && ui.playback?.isPlaying == true,
                onToggle = transport.playPrimaryAction.takeIf { ui.canControlPlayback },
            )
        },
        creators = { AudioCreatorChips(ui, onOpenAuthor, onLongPressAuthor) },
        metadata = {
            val metadata = remember(item, ui.tracks.size) { buildAudioWorkMetadata(ui) }
            RavenMetadataRow(pills = metadata.pills, details = metadata.details)
        },
        primaryAction = {
            AudioPrimaryActionBar(ui, transport.playPrimaryAction, transport.restartFromBeginning, transport.reload)
        },
        actions = {
            item?.let { AccountActionButton(it) }
            AudioWorkDetailActionBar(ui, canDownloadAudio, onOpenSheet, transport.openLyrics, actions.library.toggleFavorite)
        },
        tags = {
            ExpandableTagChips(tags, onTagClick = onOpenTag, onTagLongClick = onLongPressTag)
        },
    )
}

@Composable
internal fun AudioCreatorChips(
    ui: AudioWorkUiState,
    onOpenAuthor: (AuthorRef) -> Unit,
    onLongPressAuthor: (AuthorRef) -> Unit = {},
) {
    val creators = remember(ui.detail) { resolveCreatorNames(ui.detail) }
    val circle = creators.circle
    if (circle == null && creators.voiceActors.isEmpty()) return
    RavenDetailCreators {
        if (circle != null) {
            val author = AuthorRef(id = circle, name = circle, role = "社团")
            RavenCompactTagPill(
                label = "社团 · $circle",
                leadingIcon = RavenIcons.Outlined.Groups,
                onClick = { onOpenAuthor(author) },
                onLongClick = { onLongPressAuthor(author) },
            )
        }
        creators.voiceActors.forEach { name ->
            val author = AuthorRef(id = name, name = name, role = "CV")
            RavenCompactTagPill(
                label = "CV · $name",
                leadingIcon = RavenIcons.Outlined.Mic,
                onClick = { onOpenAuthor(author) },
                onLongClick = { onLongPressAuthor(author) },
            )
        }
    }
}
