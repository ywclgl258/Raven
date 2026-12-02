package com.raven.app.feature.player

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.TagRef

private const val COLLAPSED_TAG_COUNT = 16

internal fun collectAudioDisplayTags(ui: AudioWorkUiState): List<TagRef> {
    val detail = ui.detail
    val raw = buildList {
        addAll(detail?.tags.orEmpty())
        if (detail?.tags.isNullOrEmpty()) addAll(detail?.item?.tags.orEmpty())
        addAll(detail?.characters.orEmpty())
        addAll(detail?.categories.orEmpty())
    }
    return raw.distinctBy { it.label.lowercase() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpandableTagChips(
    tags: List<TagRef>,
    onTagClick: (TagRef) -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    var expanded by remember(tags) { mutableStateOf(false) }
    val visibleTags = if (expanded || tags.size <= COLLAPSED_TAG_COUNT) tags else tags.take(COLLAPSED_TAG_COUNT)

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        visibleTags.forEach { tag ->
            val interactionSource = remember(tag) { MutableInteractionSource() }
            Text(
                text = tag.label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.crimson,
                maxLines = 1,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson.copy(alpha = 0.10f))
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.28f), RavenShapes.PillShape)
                    .ravenSpringPress(interactionSource = interactionSource)
                    .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onTagClick(tag)
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        if (tags.size > COLLAPSED_TAG_COUNT) {
            val interactionSource = remember { MutableInteractionSource() }
            Text(
                text = if (expanded) "收起标签" else "+${tags.size - COLLAPSED_TAG_COUNT} 更多",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkSecondary,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                    .ravenSpringPress(interactionSource = interactionSource)
                    .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        expanded = !expanded
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
