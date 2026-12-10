package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SmartRecommendationCard
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WeightedTagDisplay
import kotlin.math.roundToInt

private val recommendationWeightChoices = listOf(
    LibraryTagPreference.DEFAULT to "恢复默认权重",
    LibraryTagPreference.REDUCED to "降低权重",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreTasteProfileCard(
    tags: List<WeightedTagDisplay>,
    onAdjust: (TagRef, LibraryTagPreference) -> Unit,
) {
    if (tags.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth()) {
        RavenSecondaryButton(
            text = if (expanded) "收起端侧口味画像" else "端侧口味画像",
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
        )
        if (expanded) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tags.forEach { entry ->
                    RavenFilterChip(
                        selected = entry.preference == LibraryTagPreference.REDUCED,
                        label = "${entry.displayLabel} · ${entry.preference.label(entry.normalizedWeight)}",
                        onClick = { selectedTag = entry.key() },
                    )
                }
            }
        }
    }
    tags.firstOrNull { it.key() == selectedTag }?.let { entry ->
        RavenBottomSheet(
            title = entry.displayLabel,
            subtitle = "当前：${entry.preference.label(entry.normalizedWeight)}",
            onDismissRequest = { selectedTag = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                recommendationWeightChoices.forEach { (choice, label) ->
                    RavenTextButton(
                        text = label,
                        onClick = {
                            onAdjust(entry.tag, choice)
                            selectedTag = null
                        },
                    )
                }
                Text("标签偏好保存在此设备。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun ExploreRecommendationGridCard(
    card: SmartRecommendationCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .testTag("explore_rec_card_" + card.item.id)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onLongClickLabel = "更多操作",
                onLongClick = onLongClick?.let { callback ->
                    {
                        feedback.perform(RavenFeedbackEffect.LONG_PRESS)
                        callback()
                    }
                },
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
            ),
    ) {
        RecommendationCardPoster(card = card)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = card.item.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = card.reason,
                style = MaterialTheme.typography.labelSmall,
                color = colors.crimson,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Cover of a recommendation card, with the site label pinned to the top-left corner. */
@Composable
private fun RecommendationCardPoster(card: SmartRecommendationCard) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(card.item.recommendationCoverRatio())
            .background(colors.surface2),
    ) {
        RavenImage(
            url = card.item.coverUrl,
            siteId = card.item.siteId,
            contentDescription = card.item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .clip(RavenShapes.PillShape)
                .background(colors.canvas.copy(alpha = 0.78f))
                .padding(horizontal = 7.dp, vertical = 3.dp),
        ) {
            Text(
                text = card.siteLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkPrimary,
                maxLines = 1,
            )
        }
    }
}

internal fun WeightedTagDisplay.key(): String = "${tag.namespace}:${tag.slug.ifBlank { tag.label }}"

internal fun LibraryTagPreference.label(weight: Float): String {
    val percent = "${(weight * 100).roundToInt()}%"
    return if (this == LibraryTagPreference.REDUCED) "已降权 $percent" else percent
}

internal fun MediaItem.recommendationCoverRatio(): Float {
    val default = when {
        kind.isVideo -> RavenFormatters.VIDEO_ASPECT_RATIO
        kind.isAudio -> 1f
        else -> RavenFormatters.DEFAULT_GALLERY_ASPECT_RATIO
    }
    return RavenFormatters.clampAspectRatio(coverAspectRatio, defaultRatio = default)
}
