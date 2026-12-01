package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind

@Composable
internal fun SearchSortRows(
    selectedSort: FeedSort,
    onSelectSort: (FeedSort) -> Unit,
    activeSitePrimaryKind: MediaKind?,
    sorts: List<FeedSort>,
) {
    val colors = LocalRavenColors.current
    sorts.forEachIndexed { idx, sort ->
        if (idx > 0) RavenGroupedDivider()
        val selected = selectedSort == sort
        RavenGroupedRow(
            title = sort.displayLabel(activeSitePrimaryKind),
            trailingContent = if (selected) {
                {
                    Icon(
                        imageVector = RavenIcons.Outlined.Check,
                        contentDescription = "已选中",
                        tint = colors.crimson,
                    )
                }
            } else {
                null
            },
            onClick = { onSelectSort(sort) },
            modifier = Modifier.testTag("search_sort_${sort.name.lowercase()}"),
        )
    }
}

/**
 * 搜索页「模式 / 排序 / 来源」控件层：模式切换 Pill、排序 Sheet、跨站来源选择条与来源 Sheet。
 *
 * 从 `SearchScreen.kt` 拆出，保持同包、同名与既有 `testTag` 契约不变，便于独立演进与评审。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchSortPickerSheet(
    mode: SearchMode,
    activeSiteName: String?,
    selectedSort: FeedSort,
    nativeSorts: List<FeedSort>,
    localSorts: List<FeedSort>,
    onSelectSort: (FeedSort) -> Unit,
    onDismiss: () -> Unit,
    activeSitePrimaryKind: MediaKind? = null,
) {
    val colors = LocalRavenColors.current
    val subtitle = when (mode) {
        SearchMode.CROSS_SITE -> "向各站点请求最匹配排序，并按所选条件合并重排"
        SearchMode.SINGLE_SITE -> activeSiteName?.let { "当前站点：$it" }
    }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "排序方式",
        subtitle = subtitle,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("search_sort_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (nativeSorts.isNotEmpty()) {
                RavenGroupedSection(
                    title = if (mode == SearchMode.SINGLE_SITE && localSorts.isNotEmpty()) "站点原生排序" else null,
                ) {
                    SearchSortRows(selectedSort, onSelectSort, activeSitePrimaryKind, nativeSorts)
                }
            }

            if (mode == SearchMode.SINGLE_SITE && localSorts.isNotEmpty()) {
                RavenGroupedSection(
                    title = "已加载结果排序",
                    footer = "当前站点搜索接口未原生提供以下排序，将在已加载结果内实时重排",
                ) {
                    SearchSortRows(selectedSort, onSelectSort, activeSitePrimaryKind, localSorts)
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
