package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenSegmentedTabs

@Composable
internal fun SearchModeTabs(
    mode: SearchMode,
    onSelectMode: (SearchMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val singleLabel = stringResource(R.string.browse_search_mode_single)
    val crossLabel = stringResource(R.string.browse_search_mode_cross)
    RavenSegmentedTabs(
        items = SearchMode.entries,
        selectedItem = mode,
        labelProvider = { if (it == SearchMode.SINGLE_SITE) singleLabel else crossLabel },
        onItemSelected = onSelectMode,
        modifier = modifier.testTag("search_mode_toggle_pill"),
        itemModifier = {
            Modifier.testTag(if (it == SearchMode.SINGLE_SITE) "search_mode_single" else "search_mode_cross")
        },
    )
}
