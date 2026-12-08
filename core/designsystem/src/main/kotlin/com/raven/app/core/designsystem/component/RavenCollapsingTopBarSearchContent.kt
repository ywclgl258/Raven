package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun ExpandableSearchContent(
    ui: ExpandableSearchUiState,
    title: String?,
    subtitle: String?,
    titleContent: (@Composable () -> Unit)?,
    navigationIcon: (@Composable () -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchExpanded: Boolean,
    applyStatusBarsPadding: Boolean,
    searchPlaceholder: String,
    onSearch: ((String) -> Unit)?,
    onSearchExpandedChange: (Boolean) -> Unit,
    searchButtonTestTag: String,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
            .heightIn(min = ui.barMinHeight)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .ravenMotionFrameRate(active = ui.isAnimating),
        contentAlignment = Alignment.Center,
    ) {
        if (ui.showRestingRow) {
            ExpandableSearchRestingRow(
                expandProgress = ui.readExpandProgress,
                searchExpanded = searchExpanded,
                searchQuery = searchQuery,
                onSearchExpandedChange = onSearchExpandedChange,
                searchButtonTestTag = searchButtonTestTag,
                navigationIcon = navigationIcon,
                actions = actions,
                titleSlot = {
                    ExpandableSearchTitleSlot(
                        title = title,
                        subtitle = subtitle,
                        titleContent = titleContent,
                        clampedTitleAlpha = ui.clampedTitleAlpha,
                        resolvedTitleStyle = ui.resolvedTitleStyle,
                    )
                },
            )
        }

        if (ui.showActiveRow) {
            ExpandableSearchActiveRow(
                expandProgress = ui.readExpandProgress,
                searchExpanded = searchExpanded,
                searchQuery = searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                searchPlaceholder = searchPlaceholder,
                onSearch = onSearch,
                searchFocusRequester = ui.searchFocusRequester,
                collapseSearch = ui.collapseSearch,
            )
        }
    }
}

/** Title slot of [RavenExpandableSearchTopBar]: custom `titleContent` or the morphing title/subtitle column. */
@Composable
private fun ExpandableSearchTitleSlot(
    title: String?,
    subtitle: String?,
    titleContent: (@Composable () -> Unit)?,
    clampedTitleAlpha: Float,
    resolvedTitleStyle: TextStyle,
) {
    val colors = LocalRavenColors.current
    when {
        titleContent != null -> titleContent()
        !title.isNullOrBlank() -> {
            Column(
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier
                    .graphicsLayer { alpha = clampedTitleAlpha }
                    .then(
                        if (clampedTitleAlpha < 0.5f) {
                            Modifier.clearAndSetSemantics {}
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Text(
                    text = title,
                    style = resolvedTitleStyle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
