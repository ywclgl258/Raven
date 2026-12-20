package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SmartShelf

internal fun filterCustomShelvesForHub(shelves: List<ShelfWithSummary>): List<ShelfWithSummary> =
    shelves.filterNot { it.shelf.id == Shelf.WATCH_LATER_ID }

@Composable
private fun ShelfCarousel(
    title: String,
    subtitle: String,
    actionLabel: String,
    onActionClick: () -> Unit,
    modifier: Modifier,
    content: LazyListScope.(Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val available = maxWidth - RavenSpacing.ScreenHorizontal * 2
        val gap = 12.dp
        val minimum = 264.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = ((available + gap) / (minimum + gap)).toInt().coerceAtLeast(1)
        val width = if (columns == 1) available * 0.92f else (available + gap) / columns - gap
        val card = Modifier.width(width.coerceIn(0.dp, 320.dp))
        RavenHorizontalShelf(
            itemSpacing = gap,
            title = title,
            subtitle = subtitle,
            actionLabel = actionLabel,
            onActionClick = onActionClick,
        ) { content(card) }
    }
}

@Composable
internal fun CustomShelves(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    onCreateShelf: () -> Unit,
    onEditShelf: (Shelf) -> Unit,
    onToggleShelfPinned: (Shelf) -> Unit,
    onDeleteShelf: (Shelf) -> Unit,
) {
    val customShelves = remember(uiState.shelves) { filterCustomShelvesForHub(uiState.shelves) }
    if (customShelves.isEmpty()) {
        HubShelfAction(
            title = "新建片单",
            subtitle = "手动收藏和排列喜欢的作品",
            icon = RavenIcons.Outlined.Add,
            tag = "hub_custom_shelves_shelf",
            onClick = onCreateShelf,
        )
        return
    }
    ShelfCarousel(
        title = "自定义片单",
        subtitle = "${customShelves.size} 个片单",
        actionLabel = "新建片单",
        onActionClick = onCreateShelf,
        modifier = Modifier.testTag("hub_custom_shelves_shelf"),
    ) { card ->
        items(
            items = customShelves,
            key = { "shelf_${it.shelf.id}" },
            contentType = { "shelf" },
        ) { summary ->
            ShelfSummaryCard(
                summary = summary,
                onClick = { navigator.openShelfDetail(summary.shelf.id) },
                onEditClick = { onEditShelf(summary.shelf) },
                onTogglePinClick = { onToggleShelfPinned(summary.shelf) },
                onDeleteClick = if (summary.shelf.isSystem ||
                    summary.shelf.id == Shelf.WATCH_LATER_ID
                ) {
                    null
                } else {
                    { onDeleteShelf(summary.shelf) }
                },
                modifier = card,
            )
        }
    }
}

@Composable
internal fun SmartShelves(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    onCreateSmartShelf: () -> Unit,
    onEditSmartShelf: (SmartShelf) -> Unit,
    onDeleteSmartShelf: (SmartShelf) -> Unit,
) {
    if (uiState.smartShelves.isEmpty()) {
        HubShelfAction(
            title = "新建智能片单",
            subtitle = "按站点、标签等规则自动收录作品",
            icon = RavenIcons.Outlined.AutoAwesome,
            tag = "hub_smart_shelves_shelf",
            onClick = onCreateSmartShelf,
        )
        return
    }
    ShelfCarousel(
        title = "智能片单",
        subtitle = "${uiState.smartShelves.size} 条规则",
        actionLabel = "新建智能片单",
        onActionClick = onCreateSmartShelf,
        modifier = Modifier.testTag("hub_smart_shelves_shelf"),
    ) { card ->
        items(
            items = uiState.smartShelves,
            key = { "smart_${it.smartShelf.id}" },
            contentType = { "smart_shelf" },
        ) { summary ->
            SmartShelfSummaryCard(
                summary = summary,
                onClick = { navigator.openSmartShelfDetail(summary.smartShelf.id) },
                onEditClick = { onEditSmartShelf(summary.smartShelf) },
                onDeleteClick = { onDeleteSmartShelf(summary.smartShelf) },
                modifier = card,
            )
        }
    }
}
