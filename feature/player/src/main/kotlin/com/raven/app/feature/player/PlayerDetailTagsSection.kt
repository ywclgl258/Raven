@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.TagRef

internal fun LazyListScope.playerDetailTags(
    onTagClick: (TagRef) -> Unit,
    onTagLongClick: (PlayerTagDisplay) -> Unit,
    colors: RavenExtendedColors,
    combinedTags: List<PlayerTagDisplay>,
) {
    if (combinedTags.isNotEmpty()) {
        item(key = "tags_section") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "标签",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "轻点浏览 · 长按订阅或编辑译名",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkTertiary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    combinedTags.forEach { tagDisplay ->
                        PlayerTagChip(
                            tagDisplay = tagDisplay,
                            onClick = { onTagClick(tagDisplay.tag) },
                            onLongClick = { onTagLongClick(tagDisplay) },
                        )
                    }
                }
            }
        }
    }
}
