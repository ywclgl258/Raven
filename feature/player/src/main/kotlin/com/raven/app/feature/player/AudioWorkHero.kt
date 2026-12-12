package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMetadataRow
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

@Composable
internal fun AudioWorkCover(
    coverUrl: String,
    siteId: SiteId,
    title: String,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    compactBadge: Boolean = false,
    shape: Shape = RavenShapes.CardShape,
    glowTint: Color? = null,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .then(
                if (glowTint != null) {
                    Modifier.shadow(
                        elevation = 22.dp,
                        shape = shape,
                        ambientColor = glowTint.copy(alpha = 0.45f),
                        spotColor = glowTint.copy(alpha = 0.35f),
                    )
                } else {
                    Modifier
                },
            )
            .ravenCardSurface(shape = shape, borderColor = colors.rimHighlight)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = if (isPlaying) "暂停" else "播放",
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onToggle()
            },
    ) {
        RavenImage(
            url = coverUrl,
            siteId = siteId,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(if (compactBadge) 6.dp else 10.dp)
                .size(if (compactBadge) 30.dp else 36.dp)
                .clip(CircleShape)
                .background(colors.badgeBackdrop)
                .border(0.5.dp, colors.rimHighlight, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = if (isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
                size = if (compactBadge) 14.dp else 17.dp,
                tint = if (isPlaying) colors.crimson else colors.inkPrimary,
            )
        }
    }
}

@Composable
internal fun AudioWorkMeta(
    ui: AudioWorkUiState,
    onSearchQuery: (String) -> Unit,
    onTagClick: (TagRef) -> Unit,
    centered: Boolean,
    showTags: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val tags = collectAudioDisplayTags(ui)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(
            text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(8.dp))
        AudioWorkStatsRow(ui = ui, centered = centered)
        Spacer(modifier = Modifier.height(10.dp))
        AudioCreatorChips(ui = ui, onSearchQuery = onSearchQuery, centered = centered)
        if (showTags && tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            ExpandableTagChips(tags = tags, onTagClick = onTagClick)
        }
    }
}

/** 沉浸式 Hero 头部：居中大封面（取色光晕）+ 标题 + 统计行。 */
@Composable
private fun AudioHeroHeader(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    ambientTint: Color?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true)
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AudioWorkCover(
            coverUrl = item?.coverUrl ?: ui.route.coverUrl,
            siteId = ui.siteId,
            title = item?.title ?: ui.route.title,
            isPlaying = isPlaying,
            onToggle = onPrimaryPlayPause,
            shape = RavenShapes.CardShape,
            glowTint = ambientTint ?: colors.crimson,
            modifier = Modifier
                .widthIn(max = 280.dp)
                .fillMaxWidth(0.70f)
                .aspectRatio(1f),
        )
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(10.dp))
        AudioWorkStatsRow(ui = ui, centered = true)
    }
}

internal fun LazyListScope.audioCompactHeader(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    ambientTint: Color?,
) {
    item(key = "header") {
        AudioHeroHeader(ui = ui, onPrimaryPlayPause = onPrimaryPlayPause, ambientTint = ambientTint)
    }
}

internal fun LazyListScope.audioCompactMetadata(
    ui: AudioWorkUiState,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    item: MediaItem?,
    tags: List<TagRef>,
) {
    if (tags.isNotEmpty()) {
        item(key = "tags") {
            ExpandableTagChips(tags = tags, onTagClick = onTagClick)
        }
    }
    ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
        item(key = "description") {
            AudioWorkDescription(description)
        }
    }
    ui.detail?.comments?.takeIf { it.isNotEmpty() }?.let { comments ->
        item(key = "comments") {
            AudioCommentsSection(comments = comments)
        }
    }
    ui.detail?.related?.takeIf { it.isNotEmpty() }?.let { related ->
        item(key = "related") {
            AudioRelatedRow(items = related, onOpen = onOpenMedia)
        }
    }
}

@Composable
private fun AudioWorkStatsRow(ui: AudioWorkUiState, centered: Boolean = false) {
    val metadata = buildAudioWorkMetadata(ui)
    val pills = metadata.pills
    val details = metadata.details
    if (pills.isEmpty() && details.isEmpty()) return

    if (centered) {
        // 居中场景拆成「胶囊行」与「文本行」两次调用，各自作为整体居中，避免左对齐的默认排布。
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            RavenMetadataRow(pills = pills, details = emptyList(), modifier = Modifier.wrapContentWidth())
        }
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            RavenMetadataRow(pills = emptyList(), details = details, modifier = Modifier.wrapContentWidth())
        }
    } else {
        RavenMetadataRow(pills = pills, details = details, modifier = Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioCreatorChips(
    ui: AudioWorkUiState,
    onSearchQuery: (String) -> Unit,
    centered: Boolean = false,
) {
    val creators = resolveCreatorNames(ui.detail)
    val circle = creators.circle
    val voiceActors = creators.voiceActors
    if (circle == null && voiceActors.isEmpty()) return

    val horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, horizontalAlignment),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (circle != null) {
            AudioCreatorPill(
                icon = RavenIcons.Outlined.Groups,
                prefix = "社团",
                name = circle,
                onClick = { onSearchQuery(circle) },
            )
        }
        voiceActors.forEach { cv ->
            AudioCreatorPill(
                icon = RavenIcons.Outlined.Mic,
                prefix = "CV",
                name = cv,
                onClick = { onSearchQuery(cv) },
            )
        }
    }
}

@Composable
private fun AudioCreatorPill(
    icon: ImageVector,
    prefix: String,
    name: String,
    onClick: () -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(RavenShapes.PillShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = "搜索$prefix $name",
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = "$prefix · $name",
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
