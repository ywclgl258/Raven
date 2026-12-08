package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.ravenCardSurface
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
                        ambientColor = glowTint.copy(alpha = 0.55f),
                        spotColor = glowTint.copy(alpha = 0.45f),
                    )
                } else {
                    Modifier
                },
            )
            .ravenCardSurface(shape = shape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource,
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
                .size(if (compactBadge) 32.dp else 44.dp)
                .clip(CircleShape)
                .background(colors.crimsonFill.copy(alpha = 0.92f)),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = if (isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
                size = if (compactBadge) 15.dp else 20.dp,
                tint = colors.inkPrimary,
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
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioWorkStatsRow(ui = ui)
        Spacer(modifier = Modifier.height(8.dp))
        AudioCreatorChips(ui = ui, onSearchQuery = onSearchQuery)
        if (tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            ExpandableTagChips(tags = tags, onTagClick = onTagClick)
        }
    }
}
