package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenRadioButton
import com.raven.app.core.designsystem.component.RavenSheetPresentation
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteId

@Composable
internal fun LibraryFilterRow(
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Row(modifier = modifier.fillMaxWidth()) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
        actions()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> LibraryFilterPicker(
    title: String,
    options: List<T>,
    current: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    optionLabel: (T) -> String = label,
    optionKey: (T) -> String = label,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    RavenFilterChip(
        label = label(current),
        selected = current != options.firstOrNull(),
        trailingIcon = RavenIcons.Outlined.ExpandMore,
        onClick = { open = true },
    )
    if (!open) return
    RavenBottomSheet(
        title = title,
        presentation = RavenSheetPresentation.Auto,
        onDismissRequest = { open = false },
    ) {
        LazyColumn {
            items(options, key = optionKey, contentType = { "filter_option" }) { option ->
                val chosen = option == current
                RavenGroupedRow(
                    title = optionLabel(option),
                    modifier = Modifier.semantics { selected = chosen },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                    trailingContent = { RavenRadioButton(selected = chosen, onClick = null) },
                )
            }
        }
    }
}

@Composable
internal fun LibrarySiteFilter(
    options: List<SiteFilterOption>,
    selectedSiteId: SiteId?,
    onSelectSite: (SiteId?) -> Unit,
) {
    if (options.isEmpty() && selectedSiteId == null) return
    val siteLabel = stringResource(R.string.library_filter_site)
    val allSites = stringResource(R.string.library_filter_all_sites)
    val sites = remember(options) { listOf(null) + options }
    val current = selectedSiteId?.let { id ->
        options.firstOrNull { it.siteId == id } ?: SiteFilterOption(id, id.value)
    }
    LibraryFilterPicker(
        title = siteLabel,
        options = sites,
        current = current,
        label = { it?.label ?: siteLabel },
        optionLabel = { it?.label ?: allSites },
        onSelect = { onSelectSite(it?.siteId) },
        optionKey = { it?.siteId?.value ?: "_all_sites" },
    )
}

@Composable
internal fun LibraryMediaFilters(
    media: LibraryMediaFilter,
    completion: ShelfCompletionFilter,
    sites: List<SiteFilterOption>,
    siteId: SiteId?,
    onSelectMedia: (LibraryMediaFilter) -> Unit,
    onSelectCompletion: (ShelfCompletionFilter) -> Unit,
    onSelectSite: (SiteId?) -> Unit,
) {
    val allKinds = stringResource(R.string.library_filter_all_kinds)
    LibraryFilterPicker(
        title = stringResource(R.string.library_filter_kind),
        options = LibraryMediaFilter.entries,
        current = media,
        label = { if (it == LibraryMediaFilter.ALL) allKinds else it.label },
        onSelect = onSelectMedia,
    )
    LibraryFilterPicker(
        title = stringResource(R.string.library_filter_completion),
        options = ShelfCompletionFilter.entries,
        current = completion,
        label = ShelfCompletionFilter::label,
        onSelect = onSelectCompletion,
    )
    LibrarySiteFilter(sites, siteId, onSelectSite)
}
