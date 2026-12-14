package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteSectionSpec

/** 发现页「分类 / 分区」单选弹层；选中后回调 [onSelectSection] 并关闭。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreCategorySheet(
    uiState: ExploreUiState,
    siteDisplayName: String?,
    onSelectSection: (SiteSectionSpec?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "选择分类 / 分区",
        subtitle = siteDisplayName,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            RavenGroupedSection {
                val isDefault = uiState.selectedSectionSpec == null
                RavenGroupedRow(
                    title = uiState.requestedSectionSpec?.let { "默认（${it.title}）" } ?: "默认全部",
                    trailingContent = if (isDefault) {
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
                    onClick = {
                        onSelectSection(null)
                        onDismiss()
                    },
                )
                uiState.availableSections.forEach { spec ->
                    RavenGroupedDivider()
                    val selected = uiState.selectedSectionSpec?.id == spec.id
                    RavenGroupedRow(
                        title = spec.channelLabel,
                        subtitle = spec.subtitle.ifBlank { null },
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
                        onClick = {
                            onSelectSection(spec)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

/** 发现页排序方式单选弹层。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreSortSheet(
    uiState: ExploreUiState,
    onSelectSort: (FeedSort) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "排序方式",
    ) {
        RavenGroupedSection {
            uiState.availableSorts.forEachIndexed { idx, sort ->
                if (idx > 0) RavenGroupedDivider()
                val selected = uiState.filter.sort == sort ||
                    (uiState.filter.sort == FeedSort.DEFAULT && idx == 0)
                RavenGroupedRow(
                    title = sort.displayLabel(),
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
                    onClick = {
                        onSelectSort(sort)
                        onDismiss()
                    },
                )
            }
        }
    }
}

/** 发现页语言筛选单选弹层（同时同步为该站点默认语言偏好）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreLanguageSheet(
    uiState: ExploreUiState,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "语言筛选",
        subtitle = "同时会同步为该站点默认语言偏好",
    ) {
        RavenGroupedSection {
            ComicLanguage.entries.forEachIndexed { idx, lang ->
                if (idx > 0) RavenGroupedDivider()
                val selected = uiState.filter.language == lang
                RavenGroupedRow(
                    title = lang.displayLabel(),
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
                    onClick = {
                        onSelectLanguage(lang)
                        onDismiss()
                    },
                )
            }
        }
    }
}
