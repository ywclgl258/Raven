package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
    expanded: Boolean,
) {
    if (!expanded) {
        RavenSegmentedTabs(
            items = LibraryHubTab.entries,
            selectedItem = selectedTab,
            labelProvider = LibraryHubTab::label,
            onItemSelected = onSelectTab,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .testTag("library_hub_tabs"),
        )
    }
}

@Composable
internal fun ColumnScope.LibraryHubPanes(
    selectedTab: LibraryHubTab,
    onSelectTab: (LibraryHubTab) -> Unit,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    localLibrary: @Composable () -> Unit,
    downloadsContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)?,
    favoritesContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)?,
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
            ShelfHubNavigation(selectedTab, onSelectTab, expanded)
            ShelfHubTabContent(
                selectedTab, navigator, siteId, localLibrary, favoritesContent,
                downloadsContent, shelvesContent, scrollSink, collectionLayout,
            )
        }
    }
}

@Composable
internal fun LibraryHubLayout(
    selectedTab: LibraryHubTab,
    onSelectTab: (LibraryHubTab) -> Unit,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    modifier: Modifier,
    librarySearch: (@Composable () -> Unit)?,
    topBarSearchAction: (@Composable () -> Unit)?,
    localLibrary: @Composable () -> Unit,
    downloadsContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)?,
    favoritesContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)?,
    downloadsTopBar: HubDownloadsTopBarState?,
    favoritesTopBar: HubFavoritesTopBarState?,
    topBarConfig: LibraryHubTopBarConfig = LibraryHubTopBarConfig(),
    shelvesContent: @Composable () -> Unit,
) {
    val collectionLayout = rememberSaveable(saver = LibraryCollectionLayoutSaver) {
        mutableStateOf(defaultCollectionLayout())
    }
    var activeScrollFraction by remember(selectedTab) { mutableFloatStateOf(0f) }
    val scrollSink: (Float) -> Unit = remember(selectedTab) {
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
            selectedTab, topBarSearchAction, downloadsTopBar,
            favoritesTopBar, activeScrollFraction, collectionLayout, topBarConfig,
        )

        librarySearch?.invoke()
        LibraryHubPanes(
            selectedTab, onSelectTab, navigator, siteId,
            localLibrary, downloadsContent, favoritesContent, shelvesContent, scrollSink,
            collectionLayout,
        )
    }
}
