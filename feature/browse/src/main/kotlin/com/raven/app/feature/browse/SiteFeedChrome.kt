package com.raven.app.feature.browse

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLanguageBar
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedTopBar(
    uiState: SiteFeedUiState,
    navigator: BrowseNavigator,
    onToggleSubscribe: () -> Unit,
    showSortSheet: MutableState<Boolean>,
) {
    val colors = LocalRavenColors.current
    RavenTopBar(
        title = uiState.title,
        subtitle = uiState.subtitle,
        showBottomHairline = !uiState.supportsLanguageFilter && uiState.availableSorts.size <= 1,
        navigationIcon = {
            RavenIconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("site_feed_back_button"),
                contentDescription = "返回",
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            if (uiState.canSubscribe) {
                RavenIconButton(
                    onClick = onToggleSubscribe,
                    modifier = Modifier.testTag("site_feed_subscribe_button"),
                    contentDescription = if (uiState.isSubscribed) "取消订阅" else "订阅此标签",
                ) {
                    Icon(
                        imageVector = if (uiState.isSubscribed) {
                            RavenIcons.Filled.NotificationsActive
                        } else {
                            RavenIcons.Outlined.NotificationsNone
                        },
                        contentDescription = null,
                        tint = if (uiState.isSubscribed) colors.crimson else colors.inkPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            if (uiState.availableSorts.size > 1) {
                RavenIconButton(
                    onClick = { showSortSheet.value = true },
                    modifier = Modifier.testTag("site_feed_sort_button"),
                    contentDescription = "排序",
                ) {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.Sort,
                        contentDescription = null,
                        tint = if (uiState.selectedSort != FeedSort.DEFAULT) colors.crimson else colors.inkPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedFilters(
    uiState: SiteFeedUiState,
    onSelectSort: (FeedSort) -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    dismissedLimitedNotice: MutableState<Boolean>,
) {
    val colors = LocalRavenColors.current
    if (uiState.supportsLanguageFilter) {
        RavenLanguageBar(
            selected = uiState.comicLanguage,
            onSelected = onSelectLanguage,
            showBottomHairline = uiState.availableSorts.size <= 1,
        )
    }

    if (uiState.availableSorts.size > 1) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
        ) {
            RavenFilterChipRow(
                items = uiState.availableSorts,
                selectedItem = if (uiState.selectedSort == FeedSort.DEFAULT) {
                    uiState.availableSorts.firstOrNull()
                } else {
                    uiState.selectedSort
                },
                labelProvider = { it.displayLabel() },
                onItemSelected = onSelectSort,
                keyProvider = { it.name },
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
    }

    if (uiState.showLimitedTagBlockNotice && !dismissedLimitedNotice.value) {
        LimitedTagBlockNoticeBanner(
            onDismiss = { dismissedLimitedNotice.value = true },
        )
    }
}
