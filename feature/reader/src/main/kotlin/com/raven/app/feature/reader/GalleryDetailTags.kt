package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RAVEN_DEFAULT_COLLAPSED_TAG_COUNT
import com.raven.app.core.designsystem.component.RavenCollapsibleTagSection
import com.raven.app.core.designsystem.component.RavenDetailTag
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.TagRef

@Composable
internal fun GalleryTagBlock(
    uiState: GalleryDetailUiState,
    formatTagLabel: (TagRef) -> String,
    onOpenTag: (TagRef) -> Unit,
    onLongPressTag: (TagRef) -> Unit,
    detail: GalleryDetail,
) {
    val allTags = remember(detail.categories, detail.characters, detail.tags) {
        (detail.categories + detail.characters + detail.tags).distinctBy { "${it.namespace}:${it.slug}".lowercase() }
    }
    if (allTags.isEmpty()) return
    val dictRevision = uiState.tagDictionaryRevision
    val extras = detail.item.extra
    RavenCollapsibleTagSection(
        tags = allTags,
        horizontalPadding = 0.dp,
        title = extras["tagScope"] ?: "标签",
        collapsedLimit = RAVEN_DEFAULT_COLLAPSED_TAG_COUNT,
        key = { "${it.namespace}:${it.slug}" },
    ) { tag ->
        val label = remember(tag, uiState.translateTags, dictRevision) {
            formatTagLabel(tag)
        }
        if (extras["tagLinksOnly"] == "true" && tag.url.isBlank()) {
            RavenDetailTag(tag, label = label)
        } else {
            RavenDetailTag(
                tag = tag,
                label = listOf(tag.namespace, label).filter(String::isNotBlank).joinToString(" "),
                selected = tagSubscriptionSlug(tag).lowercase() in uiState.subscribedTagSlugs,
                onClick = { onOpenTag(tag) },
                onLongClick = { onLongPressTag(tag) },
            )
        }
    }
}
