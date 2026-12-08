package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.domain.LibrarySearchHit
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@Composable
internal fun LibrarySearchIconButton(navigator: LibraryNavigator) {
    val colors = LocalRavenColors.current
    var isOpen by rememberSaveable { mutableStateOf(false) }
    RavenIconButton(
        onClick = { isOpen = true },
        modifier = Modifier.testTag("library_search_icon_button"),
        contentDescription = "搜索资料库",
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Search,
            contentDescription = null,
            tint = colors.inkPrimary,
        )
    }
    if (isOpen) {
        LibrarySearchHost(navigator) { isOpen = false }
    }
}

@Composable
internal fun LibrarySearchEntry(navigator: LibraryNavigator) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    RavenSecondaryButton(
        text = "搜索资料库",
        onClick = { isOpen = true },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    if (isOpen) {
        LibrarySearchHost(navigator) { isOpen = false }
    }
}

/** Owns the search ViewModel; [LibrarySearchSheet] receives only state + callbacks. */
@Composable
private fun LibrarySearchHost(navigator: LibraryNavigator, onDismiss: () -> Unit) {
    val viewModel: LibrarySearchViewModel = koinViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    LibrarySearchSheet(
        state = state,
        onQueryChange = viewModel::search,
        onOpenImported = { viewModel.openImportedResult(navigator, it) },
        onOpenIndexed = { viewModel.openResult(navigator, it) },
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySearchSheet(
    state: LibrarySearchState,
    onQueryChange: (String) -> Unit,
    onOpenImported: suspend (MediaItem) -> Unit,
    onOpenIndexed: suspend (LibrarySearchHit) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    var query by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { onQueryChange(query) }
    RavenBottomSheet(title = "搜索资料库", onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenSearchField(
                query = query,
                onQueryChange = {
                    query = it.take(200)
                    onQueryChange(query)
                },
                placeholder = "作品、作者、片单、书签、标签",
                modifier = Modifier.fillMaxWidth(),
            )
            val status = when {
                query.isBlank() -> null
                state.pending -> "搜索中…"
                state.failed -> "资料库索引暂不可用"
                state.indexed.isEmpty() && state.imported.isEmpty() -> "没有匹配的资料"
                else -> null
            }
            status?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.failed) colors.error else colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
            if (state.imported.isNotEmpty() || state.indexed.isNotEmpty()) {
                LibrarySearchResults(
                    state,
                    onImported = { scope.launch { onOpenImported(it); onDismiss() } },
                    onIndexed = { scope.launch { onOpenIndexed(it); onDismiss() } },
                )
            }
        }
    }
}
