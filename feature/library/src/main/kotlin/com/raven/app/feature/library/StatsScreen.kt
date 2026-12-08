package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCollapsingLargeTitleTopBar
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.designsystem.component.rememberRavenLargeTitleCollapseFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import org.koin.androidx.compose.koinViewModel

@Composable
fun StatsScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: StatsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current
    val listState = rememberLazyListState()
    val collapseFraction by rememberRavenLargeTitleCollapseFraction(listState)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("stats_screen"),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "stats_large_title") {
                RavenLargeTitleHeader(
                    title = "观看与阅读统计",
                    subtitle = "本地数据实时汇总",
                    collapseFraction = collapseFraction,
                )
            }

            item(key = "stats_range_filters") {
                RavenFilterChipRow(
                    items = StatsTimeRange.entries,
                    selectedItem = uiState.selectedRange,
                    labelProvider = { it.label },
                    onItemSelected = viewModel::selectRange,
                    keyProvider = { it.name },
                    modifier = Modifier.testTag("stats_range_filters"),
                )
            }

            if (uiState.isLoading) {
                item(key = "stats_loading") {
                    StatsLoading()
                }
            } else {
                statsOverview(colors, uiState)

                statsReadingTime(uiState)

                statsActivity(navigator, uiState)

                siteActivity(colors, navigator, uiState)

                topTags(navigator, uiState)

                statsNavigation(navigator, uiState)
            }
        }

        RavenCollapsingLargeTitleTopBar(
            title = "观看与阅读统计",
            subtitle = "本地数据实时汇总",
            collapseFraction = collapseFraction,
            ambientTint = colors.crimson,
            ambientGlowAlpha = 0.10f,
            navigationIcon = {
                RavenIconButton(onClick = navigator::navigateBack, contentDescription = "返回") {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun StatsLoading() {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stats_loading"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RavenLoadingSkeleton(rowCount = 4)
        Text(
            text = "正在汇总本地观看、阅读、下载与收藏记录…",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}
