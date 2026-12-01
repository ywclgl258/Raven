package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId

@Composable
internal fun ShelfHubNavigation(
    selectedTab: LibraryHubTab,
    onSelectTab: (LibraryHubTab) -> Unit,
    favoritesSelected: Boolean,
    onSelectFavorites: (Boolean) -> Unit,
    expanded: Boolean,
) {
    if (!expanded) {
        val maxTabHeight = if (LocalDensity.current.fontScale > 1.2f) 60.dp else 48.dp
        RavenSegmentedTabs(
            items = LibraryHubTab.entries,
            selectedItem = selectedTab,
            labelProvider = LibraryHubTab::label,
            onItemSelected = onSelectTab,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .heightIn(max = maxTabHeight)
                .testTag("library_hub_tabs"),
        )
    }
    if (selectedTab == LibraryHubTab.SHELVES) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp)
                .testTag("library_shelves_pane_tabs"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShelvesPane.entries.forEach { pane ->
                val isSelected = if (favoritesSelected) {
                    pane == ShelvesPane.ALL_FAVORITES
                } else {
                    pane == ShelvesPane.SHELF_MANAGER
                }
                RavenFilterChip(
                    label = pane.label,
                    selected = isSelected,
                    onClick = { onSelectFavorites(pane == ShelvesPane.ALL_FAVORITES) },
                )
            }
        }
    }
}

@Composable
internal fun ColumnScope.LibraryHubPanes(
    selectedTab: LibraryHubTab,
    onSelectTab: (LibraryHubTab) -> Unit,
    favoritesSelected: Boolean,
    onSelectFavorites: (Boolean) -> Unit,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    localLibrary: @Composable () -> Unit,
    downloadsViewModel: DownloadsViewModel?,
    favoritesViewModel: FavoritesViewModel?,
    shelvesContent: @Composable () -> Unit,
    scrollSink: (Float) -> Unit,
    collectionLayout: MutableState<LibraryCollectionLayout>,
) {
    RavenListDetailLayout(
        modifier = Modifier.weight(1f),
        listPane = {
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("library_hub_section_list"),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(LibraryHubTab.entries, key = { it.name }) { tab ->
                    RavenListDetailItem(
                        label = tab.label,
                        selected = selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                    )
                }
            }
        },
    ) { expanded ->
        Column(Modifier.fillMaxSize()) {
            ShelfHubNavigation(
                selectedTab, onSelectTab, favoritesSelected, onSelectFavorites, expanded,
            )
            ShelfHubTabContent(
                selectedTab, favoritesSelected, navigator, siteId, localLibrary, downloadsViewModel,
                favoritesViewModel, shelvesContent, scrollSink, collectionLayout,
            )
        }
    }
}

@Composable
internal fun LibraryHubLayout(
    selectedTab: LibraryHubTab,
    onSelectTab: (LibraryHubTab) -> Unit,
    favoritesSelected: Boolean,
    onSelectFavorites: (Boolean) -> Unit,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    modifier: Modifier,
    librarySearch: (@Composable () -> Unit)?,
    topBarSearchAction: (@Composable () -> Unit)?,
    localLibrary: @Composable () -> Unit,
    downloadsViewModel: DownloadsViewModel?,
    favoritesViewModel: FavoritesViewModel?,
    shelvesContent: @Composable () -> Unit,
) {
    val collectionLayout = rememberSaveable { mutableStateOf(defaultCollectionLayout()) }
    var activeScrollFraction by remember(selectedTab, favoritesSelected) { mutableFloatStateOf(0f) }
    val scrollSink: (Float) -> Unit = remember(selectedTab, favoritesSelected) {
        { fraction -> activeScrollFraction = fraction }
    }
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("library_hub_screen"),
    ) {
        LibraryHubTopBar(
            selectedTab, favoritesSelected, topBarSearchAction, downloadsViewModel,
            favoritesViewModel, activeScrollFraction, collectionLayout,
        )

        librarySearch?.invoke()
        LibraryHubPanes(
            selectedTab, onSelectTab, favoritesSelected, onSelectFavorites, navigator, siteId,
            localLibrary, downloadsViewModel, favoritesViewModel, shelvesContent, scrollSink,
            collectionLayout,
        )
    }
}
