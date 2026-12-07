package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RAVEN_DEFAULT_COLLAPSED_TAG_COUNT
import com.raven.app.core.designsystem.component.RavenCollapsibleTagSection
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.model.TagRef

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

@Composable
internal fun ExpandableTagChips(
    tags: List<TagRef>,
    onTagClick: (TagRef) -> Unit,
) {
    RavenCollapsibleTagSection(
        tags = tags,
        title = "",
        collapsedLimit = RAVEN_DEFAULT_COLLAPSED_TAG_COUNT,
        horizontalPadding = 0.dp,
        key = { "${it.namespace}:${it.slug}:${it.label}" },
    ) { tag ->
        RavenCompactTagPill(label = tag.label, onClick = { onTagClick(tag) })
    }
}
