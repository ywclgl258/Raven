package com.raven.app.feature.library

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SmartShelf

internal fun filterCustomShelvesForHub(shelves: List<ShelfWithSummary>): List<ShelfWithSummary> =
    shelves.filterNot { it.shelf.id == Shelf.WATCH_LATER_ID }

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
    RavenHorizontalShelf(
        title = "自定义片单",
        subtitle = "${customShelves.size} 个片单",
        actionLabel = "新建片单",
        onActionClick = { onCreateShelf() },
        modifier = Modifier.testTag("hub_custom_shelves_shelf"),
    ) {
        if (customShelves.isEmpty()) {
            item(key = "hub_custom_shelves_empty") {
                HubCreateActionCard(
                    title = "新建片单",
                    onClick = { onCreateShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
        } else {
            items(
                items = customShelves,
                key = { "shelf_${it.shelf.id}" },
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
                    modifier = Modifier.width(280.dp),
                )
            }
            item(key = "hub_custom_shelves_create") {
                HubCreateActionCard(
                    title = "新建片单",
                    onClick = { onCreateShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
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
    RavenHorizontalShelf(
        title = "智能片单",
        subtitle = "${uiState.smartShelves.size} 条规则",
        actionLabel = "新建智能片单",
        onActionClick = { onCreateSmartShelf() },
        modifier = Modifier.testTag("hub_smart_shelves_shelf"),
    ) {
        if (uiState.smartShelves.isEmpty()) {
            item(key = "hub_smart_shelves_empty") {
                HubCreateActionCard(
                    title = "新建智能片单",
                    onClick = { onCreateSmartShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
        } else {
            items(
                items = uiState.smartShelves,
                key = { "smart_${it.smartShelf.id}" },
            ) { summary ->
                SmartShelfSummaryCard(
                    summary = summary,
                    onClick = { navigator.openSmartShelfDetail(summary.smartShelf.id) },
                    onEditClick = { onEditSmartShelf(summary.smartShelf) },
                    onDeleteClick = { onDeleteSmartShelf(summary.smartShelf) },
                    modifier = Modifier.width(280.dp),
                )
            }
            item(key = "hub_smart_shelves_create") {
                HubCreateActionCard(
                    title = "新建智能片单",
                    onClick = { onCreateSmartShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
        }
    }
}
