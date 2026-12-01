@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.model.TagRef

@Composable
internal fun GalleryTagBlock(
    uiState: GalleryDetailUiState,
    formatTagLabel: (TagRef) -> String,
    isTagBlocked: (TagRef) -> Boolean,
    onOpenTag: (TagRef) -> Unit,
    onLongPressTag: (TagRef) -> Unit,
    allTags: List<TagRef>,
    compact: Boolean,
) {
    if (allTags.isNotEmpty()) {
        val visibleTags = if (compact) allTags.take(18) else allTags
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RavenSectionHeader(
                title = if (compact && allTags.size > visibleTags.size) "标签摘要 (${allTags.size})" else "标签",
                subtitle = "轻点搜索 · 长按复制、订阅或屏蔽",
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val dictRevision = uiState.tagDictionaryRevision
                visibleTags.forEach { tag ->
                    val label = remember(tag, uiState.translateTags, dictRevision) {
                        formatTagLabel(tag)
                    }
                    val isBlocked = isTagBlocked(tag)
                    val isSubscribed = tagSubscriptionSlug(tag).lowercase() in uiState.subscribedTagSlugs
                    GalleryTagChip(
                        label = label,
                        namespace = tag.namespace,
                        isSubscribed = isSubscribed,
                        isBlocked = isBlocked,
                        onClick = { onOpenTag(tag) },
                        onLongClick = { onLongPressTag(tag) },
                    )
                }
            }
        }
    }
}
