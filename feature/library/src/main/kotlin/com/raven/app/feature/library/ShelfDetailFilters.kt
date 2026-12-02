package com.raven.app.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

@Composable
internal fun ShelfDetailSearch(
    uiState: ShelfDetailUiState,
    onResetFilters: () -> Unit,
    controls: ShelfDetailControls,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (uiState.filterState.hasActiveFilters) {
                "已筛选 · ${uiState.visibleEntries.size} / ${uiState.totalItemCount} 项"
            } else {
                "筛选与分类 · 共 ${uiState.visibleEntries.size} 项"
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        if (uiState.filterState.hasActiveFilters) {
            RavenTextButton(
                text = "重置筛选",
                onClick = onResetFilters,
                size = RavenButtonSize.Small,
            )
        }
        RavenIconButton(
            onClick = { controls.showFilters = !controls.showFilters },
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(
                    if (controls.showFilters || uiState.filterState.hasActiveFilters) {
                        colors.crimson.copy(alpha = 0.16f)
                    } else {
                        colors.surface2
                    },
                )
                .border(0.5.dp, colors.hairline, CircleShape)
                .testTag("shelf_toggle_filters_button"),
        contentDescription = "展开筛选",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.FilterList,
                contentDescription = null,
                tint = if (uiState.filterState.hasActiveFilters) colors.crimson else colors.inkPrimary,
            )
        }
    }
}

@Composable
internal fun ShelfDetailFilterPanel(
    uiState: ShelfDetailUiState,
    onSelectCompletion: (ShelfCompletionFilter) -> Unit,
    onSelectMediaKind: (MediaKind?) -> Unit,
    onSelectSite: (SiteId?) -> Unit,
    onSelectAddedWindow: (ShelfAddedWindow) -> Unit,
    onResetFilters: () -> Unit,
    controls: ShelfDetailControls,
) {
    val motionReduced = com.raven.app.core.designsystem.theme.LocalMotionReduced.current
    AnimatedVisibility(
        visible = controls.showFilters,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically(tween(200, easing = com.raven.app.core.designsystem.theme.RavenMotion.HarmonyDecelerationEasing)) +
                fadeIn(tween(160))
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(tween(170, easing = com.raven.app.core.designsystem.theme.RavenMotion.HarmonyDecelerationEasing)) +
                fadeOut(tween(120))
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.testTag("shelf_multi_filters"),
        ) {
            RavenFilterChipRow(
                items = ShelfCompletionFilter.entries,
                selectedItem = uiState.filterState.completionFilter,
                labelProvider = { it.label },
                onItemSelected = onSelectCompletion,
                keyProvider = { it.name },
            )
            LibraryMediaFilterChips(
                selected = LibraryMediaFilter.fromKind(uiState.filterState.mediaKindFilter),
                onSelect = { onSelectMediaKind(it.mediaKind) },
            )
            RavenFilterChipRow(
                items = ShelfAddedWindow.entries,
                selectedItem = uiState.filterState.addedWindow,
                labelProvider = { it.label },
                onItemSelected = onSelectAddedWindow,
                keyProvider = { it.name },
            )
            LibrarySiteFilterChips(
                options = uiState.siteOptions,
                selectedSiteId = uiState.filterState.siteIdFilter,
                onSelectSite = onSelectSite,
            )
            if (uiState.filterState.hasActiveFilters) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    RavenTextButton(
                        text = "重置筛选",
                        onClick = onResetFilters,
                        size = RavenButtonSize.Small,
                    )
                }
            }
        }
    }
}
