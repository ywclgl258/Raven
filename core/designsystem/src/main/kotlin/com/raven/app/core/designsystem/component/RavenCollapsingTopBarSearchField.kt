package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.unit.dp

@Composable
internal fun RowScope.ExpandableSearchFieldPill(
    expandProgress: () -> Float,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchPlaceholder: String,
    onSearch: ((String) -> Unit)?,
    searchFocusRequester: FocusRequester,
    keyboardController: SoftwareKeyboardController?,
    collapseSearch: () -> Unit,
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .layout { measurable, constraints ->
                val collapsedPx = 48.dp.roundToPx().coerceAtMost(constraints.maxWidth)
                val widthPx = computeExpandingSearchWidthPx(
                    progress = expandProgress(),
                    collapsedWidthPx = collapsedPx,
                    expandedWidthPx = constraints.maxWidth,
                )
                val placeable = measurable.measure(
                    constraints.copy(minWidth = widthPx, maxWidth = widthPx),
                )
                layout(constraints.maxWidth, placeable.height) {
                    placeable.placeRelative(
                        x = constraints.maxWidth - widthPx,
                        y = 0,
                    )
                }
            },
    ) {
        RavenSearchField(
            query = searchQuery,
            onQueryChange = onSearchQueryChange,
            placeholder = searchPlaceholder,
            onSearch = { submitted ->
                keyboardController?.hide()
                onSearch?.invoke(submitted)
            },
            focusRequester = searchFocusRequester,
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { keyEvent ->
                    if (
                        keyEvent.type == KeyEventType.KeyUp &&
                        keyEvent.key == Key.Escape &&
                        searchQuery.isEmpty()
                    ) {
                        collapseSearch()
                        true
                    } else {
                        false
                    }
                },
        )
    }
}
