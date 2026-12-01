package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.model.MediaItem

internal fun LazyListScope.playerDetailRelated(
    uiState: PlayerUiState,
    compactRelatedList: Boolean,
    onRelatedClick: (MediaItem) -> Unit,
) {
    if (uiState.relatedItems.isNotEmpty()) {
        item(key = "related_header") {
            RavenSectionHeader(
                title = "相关推荐",
                subtitle = "点击视频将直接原位切换播放",
            )
        }

        if (compactRelatedList) {
            items(
                items = uiState.relatedItems,
                key = { "related_row_${it.compositeKey}" },
            ) { item ->
                RavenCompactMediaRow(
                    item = item,
                    onClick = { onRelatedClick(item) },
                    modifier = Modifier
                        .animateItem()
                        .padding(horizontal = 16.dp),
                )
            }
        } else {
            item(key = "related_shelf") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = uiState.relatedItems,
                        key = { "related_card_${it.compositeKey}" },
                    ) { item ->
                        RavenVideoCard(
                            item = item,
                            onClick = { onRelatedClick(item) },
                            modifier = Modifier
                                .animateItem()
                                .width(204.dp),
                        )
                    }
                }
            }
        }
    }
}
