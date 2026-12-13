package com.raven.app.feature.library

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.icon.RavenIcons

internal fun LazyListScope.continueWatchingShelf(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
) {
    item(key = "profile_continue_shelf") {
        RavenHorizontalShelf(
            title = "继续观看与阅读",
            subtitle = "${uiState.continueItems.size} 项未完成",
            actionLabel = "全部历史",
            onActionClick = navigator::openHistory,
            modifier = Modifier.testTag("profile_continue_shelf"),
        ) {
            items(
                items = uiState.shelfContinueItems,
                key = { "cont_${it.compositeKey}" },
            ) { entry ->
                if (entry.kind.isVideo || entry.kind.isAudio) {
                    RavenVideoCard(
                        item = entry.mediaItem,
                        onClick = { navigator.openMedia(entry.mediaItem) },
                        progressFraction = entry.progressFraction.takeIf { it > 0f },
                        badgeText = entry.siteLabel,
                        subtitleOverride = entry.resumeLabel,
                        modifier = Modifier.width(216.dp),
                    )
                } else {
                    ProfileContinueGalleryCard(
                        entry = entry,
                        onClick = {
                            navigator.openReader(
                                siteId = entry.siteId,
                                mediaId = entry.mediaId,
                                url = entry.url,
                                startPage = entry.resumePage,
                                offlineOnly = entry.siteId.isLocal,
                            )
                        },
                        modifier = Modifier.width(142.dp),
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.profileActivityItems(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
) {
    if (uiState.isLoading) {
        item(key = "profile_loading") {
            ProfileLoadingPlaceholder(modifier = Modifier.padding(horizontal = 16.dp))
        }
    } else {
        // 0. 顶部简洁的账号与同步状态速览卡片（工具与系统配置归设置页）
        item(key = "profile_account_sync_overview") {
            ProfileAccountSyncOverviewCard(
                uiState = uiState,
                navigator = navigator,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        // 1. 继续观看与阅读：Hero 续看卡（允许 WATCH_LATER_FALLBACK 回退）+ 去重后的未完成横排
        uiState.heroItem?.let { hero ->
            item(key = "profile_hero_${hero.compositeKey}") {
                ProfileHeroFeatureCard(
                    hero = hero,
                    onContinueClick = { navigator.continueProfileHero(hero) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        if (uiState.shelfContinueItems.isNotEmpty()) {
            continueWatchingShelf(uiState, navigator)
        }

        // Empty guidance when user has neither hero nor continue activity
        item(key = "profile_activity_tracking") {
            ProfileActivityLinks(uiState, navigator)
        }
        if (uiState.heroItem == null && uiState.continueItems.isEmpty()) {
            item(key = "profile_empty") {
                RavenGroupedSection(Modifier.padding(horizontal = 16.dp)) {
                    RavenGroupedRow(
                        title = "搜索作品",
                        subtitle = "播放或阅读后，可在这里继续上次的进度。",
                        icon = RavenIcons.Outlined.Search,
                        showChevron = true,
                        onClick = { navigator.openSearch() },
                    )
                }
            }
        }
    }
}
