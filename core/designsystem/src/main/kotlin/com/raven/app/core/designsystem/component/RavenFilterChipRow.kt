package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Horizontally scrollable row of [RavenFilterChip] options backed by a shared spring-gliding
 * highlight pill ([RavenHighlightContainer]) and dynamic horizontal edge fade.
 */
@Composable
fun <T> RavenFilterChipRow(
    items: List<T>,
    selectedItem: T?,
    labelProvider: (T) -> String,
    onItemSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    keyProvider: ((T) -> Any)? = null,
    iconProvider: ((T) -> ImageVector?)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    listState: LazyListState = rememberLazyListState(),
) {
    val colors = LocalRavenColors.current
    // A nullable option can represent "All". Resolve its key just like the visible chip.
    val activeKey = items.indexOf(selectedItem).takeIf { it >= 0 }?.let { index ->
        val item = items[index]
        keyProvider?.invoke(item) ?: item
    }

    RavenHighlightContainer(
        activeKey = activeKey,
        shape = RavenShapes.PillShape,
        containerColor = colors.primaryCtaContainer,
        borderColor = colors.lightRimTop,
        borderWidth = 0.5.dp,
        modifier = modifier
            .fillMaxWidth()
            .ravenHorizontalEdgeFade(listState = listState),
    ) { highlightState ->
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items = items, key = keyProvider) { item ->
                val itemKey: Any? = keyProvider?.invoke(item) ?: item
                RavenFilterChipImpl(
                    label = labelProvider(item), selected = item == selectedItem,
                    onClick = { onItemSelected(item) }, modifier = Modifier,
                    leadingIcon = iconProvider?.invoke(item), enabled = true,
                    onLongClick = null, onDismiss = null, highlightState = highlightState, highlightKey = itemKey,
                )
            }
        }
    }
}
