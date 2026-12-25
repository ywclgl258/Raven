package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaKind

private val albumLabels = listOf("图片", "视频", "含视频")
private const val ALL_LOADED = "全部已加载"

// Keep the original cards and suspend pagination while filtering a single listing.
@Composable
private fun albumFilter(state: SiteFeedUiState): SiteFeedUiState {
    val kinds = state.site?.supportedKinds.orEmpty()
    if (MediaKind.PHOTO !in kinds || MediaKind.VIDEO !in kinds) return state
    val choices = remember(state.items) {
        val present = state.items.mapNotNullTo(mutableSetOf()) { it.extra["badge"] }
        albumLabels.filter { it in present }
    }
    if (choices.size < 2) return state
    val selected = rememberSaveable { mutableStateOf(ALL_LOADED) }
    val current = selected.value.takeIf { it in choices } ?: ALL_LOADED
    RavenFilterChipRow(
        items = listOf(ALL_LOADED) + choices,
        selectedItem = current,
        labelProvider = { it },
        onItemSelected = { selected.value = it },
        keyProvider = { it },
        contentPadding = PaddingValues(horizontal = 16.dp),
    )
    if (current == ALL_LOADED) return state
    val filtered = remember(state.items, current) { state.items.filter { it.extra["badge"] == current } }
    return state.copy(items = filtered, hasMore = false, paginationErrorMessage = null, isLoadingMore = false)
}

private val selectionSaver = listSaver<LoadedSelection, String>(
    save = { selection -> listOf(selection.query) + selection.fields.flatMap { listOf(it.key, it.value) } },
    restore = { values -> LoadedSelection(values.first(), values.drop(1).chunked(2).associate { it[0] to it[1] }) },
)

@Composable
internal fun loadedMediaFilter(
    state: SiteFeedUiState,
    open: Boolean = false,
    onDismiss: () -> Unit = {},
    onLoadMore: () -> Unit = {},
): SiteFeedUiState {
    val albums = albumFilter(state)
    var applied by rememberSaveable(stateSaver = selectionSaver) { mutableStateOf(LoadedSelection()) }
    if (!open && !applied.active) return albums
    val index = remember(albums.items) { LoadedFeedIndex(albums.items) }
    if (open) {
        LoadedFilterSheet(index, applied, onDismiss) {
            applied = it
            onDismiss()
        }
    }
    if (!applied.active || albums.items.isEmpty()) return albums
    val matches = remember(index, applied) { index.filter(applied) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val label = (listOf(applied.query.trim()) + applied.fields.values).filter(String::isNotBlank).joinToString(" · ")
        Text(
            "${matches.size}/${albums.items.size} · $label", modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium, color = LocalRavenColors.current.inkSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (state.hasMore) {
            RavenTextButton(
                text = when {
                    state.isLoadingMore -> "加载中…"
                    state.paginationErrorMessage != null -> "重试"
                    else -> "再载一页"
                },
                onClick = onLoadMore, enabled = !state.isLoadingMore && !state.isRefreshing, size = RavenButtonSize.Small,
            )
        }
        RavenTextButton(text = "清除", onClick = { applied = LoadedSelection() }, size = RavenButtonSize.Small)
    }
    return albums.copy(items = matches, hasMore = false, paginationErrorMessage = null, isLoadingMore = false)
}

@Composable
internal fun FilterEmptyState() {
    Text(
        "已加载的内容中没有匹配项", Modifier.padding(20.dp),
        color = LocalRavenColors.current.inkSecondary, style = MaterialTheme.typography.bodyMedium,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoadedFilterSheet(
    index: LoadedFeedIndex,
    initial: LoadedSelection,
    onDismiss: () -> Unit,
    onApply: (LoadedSelection) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val count = remember(index, draft) { index.filter(draft).size }
    RavenBottomSheet(
        title = "筛选已加载内容",
        subtitle = "仅在本机匹配，可组合多个条件",
        onDismissRequest = onDismiss,
        trailingAction = {
            RavenTextButton(text = "重置", onClick = { draft = LoadedSelection() }, size = RavenButtonSize.Small)
        },
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenTextField(
                value = draft.query, onValueChange = { draft = draft.copy(query = it.take(120)) },
                modifier = Modifier.fillMaxWidth(),
                options = RavenTextFieldOptions(placeholder = { Text("标题、作者、标签或编号") }),
            )
            index.choices.forEach { (name, values) ->
                Text(name, style = MaterialTheme.typography.titleSmall, color = LocalRavenColors.current.inkPrimary)
                RavenFilterChipRow(
                    items = values, selectedItem = draft.fields[name], labelProvider = { it },
                    onItemSelected = { draft = draft.pick(name, it) }, contentPadding = PaddingValues(0.dp),
                )
            }
            RavenTextButton(
                text = "查看 $count 项", modifier = Modifier.fillMaxWidth(), onClick = { onApply(draft) },
            )
        }
    }
}
