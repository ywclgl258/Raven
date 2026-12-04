package com.raven.app.feature.player

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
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
            RavenCompactTagPill(label = tag.label, onClick = { onTagClick(tag) })
        }
        if (tags.size > COLLAPSED_TAG_COUNT) {
            RavenCompactActionPill(
                text = if (expanded) "收起标签" else "+${tags.size - COLLAPSED_TAG_COUNT} 更多",
                onClick = { expanded = !expanded },
            )
        }
    }
}
