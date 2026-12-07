package com.raven.app.feature.player

import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.component.RAVEN_DEFAULT_COLLAPSED_TAG_COUNT
import com.raven.app.core.designsystem.component.RavenCollapsibleTagSection
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.TagRef

internal fun LazyListScope.playerDetailTags(
    onTagClick: (TagRef) -> Unit,
    onTagLongClick: (PlayerTagDisplay) -> Unit,
    @Suppress("UNUSED_PARAMETER") colors: RavenExtendedColors,
    combinedTags: List<PlayerTagDisplay>,
) {
    if (combinedTags.isEmpty()) return
    item(key = "tags_section") {
        RavenCollapsibleTagSection(
            tags = combinedTags,
            title = "标签",
            collapsedLimit = RAVEN_DEFAULT_COLLAPSED_TAG_COUNT,
            key = { "${it.tag.namespace}:${it.tag.slug}" },
        ) { tagDisplay ->
            PlayerTagChip(
                tagDisplay = tagDisplay,
                onClick = { onTagClick(tagDisplay.tag) },
                onLongClick = { onTagLongClick(tagDisplay) },
            )
        }
    }
}
