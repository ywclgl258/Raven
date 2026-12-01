package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SmartShelf

internal fun LazyListScope.watchLaterShelf(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
) {
    item(key = "hub_watch_later_shelf") {
        val colors = LocalRavenColors.current
        RavenHorizontalShelf(
            title = "稍后观看",
            subtitle = "${uiState.watchLaterItems.size} 项待看",
            actionLabel = if (uiState.watchLaterItems.isNotEmpty()) "管理全部" else null,
            onActionClick = { navigator.openShelfDetail(Shelf.WATCH_LATER_ID) },
            modifier = Modifier.testTag("hub_watch_later_shelf"),
        ) {
            if (uiState.watchLaterItems.isEmpty()) {
                item(key = "hub_watch_later_empty") {
                    Text(
                        text = "在详情页轻点「稍后看」加入这里",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkTertiary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                    )
                }
            } else {
                items(
                    items = uiState.watchLaterItems,
                    key = { "wl_${it.compositeKey}" },
                ) { shelfItem ->
                    val mediaItem = MediaItem(
                        siteId = shelfItem.siteId,
                        id = shelfItem.mediaId,
                        url = shelfItem.url,
                        kind = shelfItem.kind,
                        title = shelfItem.title,
                        coverUrl = shelfItem.coverUrl,
                        durationSeconds = shelfItem.durationSeconds,
                        pageCount = shelfItem.pageCount,
                    )
                    val badge = uiState.siteLabels[shelfItem.siteId]
                        ?: shelfItem.siteId.value
                    if (shelfItem.kind.isVideo) {
                        RavenVideoCard(
                            item = mediaItem,
                            onClick = { navigator.openMedia(mediaItem) },
                            badgeText = badge,
                            subtitleOverride = if (shelfItem.completed) "已看完" else null,
                            modifier = Modifier.width(216.dp),
                        )
                    } else {
                        RavenGalleryCard(
                            item = mediaItem,
                            onClick = { navigator.openMedia(mediaItem) },
                            badgeText = badge,
                            modifier = Modifier.width(142.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LibraryShelfList(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    onDismissMessage: () -> Unit,
    onCreateShelf: () -> Unit,
    onEditShelf: (Shelf) -> Unit,
    onToggleShelfPinned: (Shelf) -> Unit,
    onDeleteShelf: (Shelf) -> Unit,
    onCreateSmartShelf: () -> Unit,
    onEditSmartShelf: (SmartShelf) -> Unit,
    onDeleteSmartShelf: (SmartShelf) -> Unit,
) {
    val listState = rememberLazyListState()
    val scrollFraction by rememberRavenTopBarScrollFraction(listState)
    val hubScrollSink = LocalLibraryHubScrollSink.current
    LaunchedEffect(scrollFraction, hubScrollSink) {
        hubScrollSink?.invoke(scrollFraction)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (uiState.message != null) {
            item(key = "hub_feedback") {
                LibraryFeedbackBanner(
                    message = uiState.message,
                    tone = RavenStatusTone.ACCENT,
                    onDismiss = onDismissMessage,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        watchLaterShelf(uiState, navigator)

        item(key = "hub_custom_shelves_shelf") {
            CustomShelves(uiState, navigator, onCreateShelf, onEditShelf, onToggleShelfPinned, onDeleteShelf)
        }
        item(key = "hub_smart_shelves_shelf") {
            SmartShelves(uiState, navigator, onCreateSmartShelf, onEditSmartShelf, onDeleteSmartShelf)
        }
    }
}

/** 横排片单区末尾 / 空态用的「新建」卡片。 */
@Composable
internal fun HubCreateActionCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .aspectRatio(1.6f)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("hub_create_action_card"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "+",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.crimson,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
