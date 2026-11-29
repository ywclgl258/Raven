package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSkeletonBox
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import org.koin.androidx.compose.koinViewModel

/**
 * 「我的」 Personal Consumption & Activity Hub (`ProfileScreen`).
 */
@Composable
fun ProfileScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ProfileScreenContent(
        uiState = uiState,
        navigator = navigator,
        modifier = modifier,
    )
}

@Composable
fun ProfileScreenContent(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("profile_screen"),
    ) {
        RavenTopBar(
            title = "我的",
            subtitle = if (uiState.isIncognito) "无痕模式 · 消费足迹与工具" else "消费足迹与系统工具",
            actions = {
                IconButton(
                    onClick = navigator::openSettings,
                    modifier = Modifier.testTag("profile_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "设置",
                        tint = colors.inkPrimary,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("profile_list"),
            contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (uiState.isLoading) {
                item(key = "profile_loading") {
                    ProfileLoadingPlaceholder(modifier = Modifier.padding(horizontal = 16.dp))
                }
            } else {
                // 1. 继续观看与阅读：Hero 续看卡 + 未完成横排，入口收敛到「全部」
                uiState.heroItem?.takeIf { it.source == ProfileHeroSource.CONTINUE_ACTIVITY }?.let { hero ->
                    item(key = "profile_hero_${hero.compositeKey}") {
                        ProfileHeroFeatureCard(
                            hero = hero,
                            onContinueClick = {
                                if (hero.kind.isVideo) {
                                    navigator.openVideo(
                                        siteId = hero.siteId,
                                        mediaId = hero.mediaId,
                                        url = hero.url,
                                        title = hero.title,
                                        coverUrl = hero.coverUrl,
                                        offlineOnly = hero.siteId.isLocal,
                                    )
                                } else {
                                    navigator.openReader(siteId = hero.siteId, mediaId = hero.mediaId, url = hero.url, startPage = hero.resumePage, offlineOnly = hero.siteId.isLocal)
                                }
                            },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                if (uiState.continueItems.isNotEmpty()) {
                    item(key = "profile_continue_shelf") {
                        RavenHorizontalShelf(
                            title = "继续观看与阅读",
                            subtitle = "${uiState.continueItems.size} 项未完成",
                            actionLabel = "全部历史",
                            onActionClick = navigator::openHistory,
                            modifier = Modifier.testTag("profile_continue_shelf"),
                        ) {
                            items(
                                items = uiState.continueItems,
                                key = { "cont_${it.compositeKey}" },
                            ) { entry ->
                                if (entry.kind.isVideo) {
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

                // Empty guidance when user has no activity yet
                if (uiState.continueItems.isEmpty()) {
                    item(key = "profile_empty") {
                        RavenEmptyState(
                            title = "还没有观看或阅读记录",
                            message = "浏览视频、漫画或写真后，未看完的作品与订阅更新会自动汇集到这里。",
                            icon = Icons.Outlined.BookmarkBorder,
                            actionLabel = "前往搜索发现",
                            onActionClick = { navigator.openSearch() },
                        )
                    }
                }

                // 2. 动态与追踪：订阅更新 / 历史 / 统计，资产入口全部归鸦巢
                item(key = "profile_activity_tracking") {
                    ProfileActivityLinks(uiState, navigator)
                }

                // 3. 站点与规则：账号、屏蔽词与词典
                item(key = "profile_site_rules") {
                    ProfileSiteLinks(uiState, navigator)
                }

                // 4. 数据与工具：体检、同步与备份
                item(key = "profile_data_tools") {
                    ProfileDataLinks(navigator)
                }
            }
        }
    }
}

@Composable
private fun ProfileActivityLinks(uiState: ProfileUiState, navigator: LibraryNavigator) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(
        title = "动态与追踪",
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        RavenGroupedRow(
            title = "订阅与更新",
            subtitle = "标签、保存的搜索与连载追更的统一收件箱",
            value = if (uiState.unreadInboxCount > 0) "${uiState.unreadInboxCount} 条未读" else "已全部阅读",
            icon = Icons.Outlined.NotificationsActive,
            iconTint = if (uiState.unreadInboxCount > 0) colors.crimson else colors.inkPrimary,
            showChevron = true,
            onClick = navigator::openGlobalInbox,
            modifier = Modifier.testTag("profile_subscriptions_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "观看与阅读历史",
            value = "${uiState.totalHistoryCount} 条",
            icon = Icons.Outlined.History,
            showChevron = true,
            onClick = navigator::openHistory,
            modifier = Modifier.testTag("profile_history_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "观看与阅读统计",
            subtitle = "时长、页数、站点分布与标签偏好",
            icon = Icons.Outlined.BarChart,
            showChevron = true,
            onClick = navigator::openStats,
            modifier = Modifier.testTag("profile_stats_row"),
        )
    }
}

@Composable
private fun ProfileSiteLinks(uiState: ProfileUiState, navigator: LibraryNavigator) {
    RavenGroupedSection(
        title = "站点与规则",
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        RavenGroupedRow(
            title = "站点账号管理",
            icon = Icons.Outlined.ManageAccounts,
            showChevron = true,
            onClick = navigator::openSiteAccounts,
            modifier = Modifier.testTag("profile_site_account_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "屏蔽词管理",
            subtitle = "标签与关键词过滤规则",
            icon = Icons.Outlined.Block,
            showChevron = true,
            enabled = uiState.activeSite != null,
            onClick = uiState.activeSite?.let { site ->
                { navigator.openBlockedTerms(site.id) }
            },
            modifier = Modifier.testTag("profile_blocked_terms_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "标签中文词典",
            subtitle = "社区词库同步与自定义译名管理",
            icon = Icons.Outlined.Translate,
            showChevron = true,
            onClick = navigator::openTagDictionary,
            modifier = Modifier.testTag("profile_tag_dictionary_row"),
        )
    }
}

@Composable
private fun ProfileDataLinks(navigator: LibraryNavigator) {
    RavenGroupedSection(
        title = "数据与工具",
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        RavenGroupedRow(
            title = "存储空间体检",
            subtitle = "下载、本地导入、缓存与日志占用",
            icon = Icons.Outlined.Storage,
            showChevron = true,
            onClick = navigator::openStorageHealth,
            modifier = Modifier.testTag("profile_storage_health_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "局域网多设备同步",
            subtitle = "同一 Wi-Fi 端到端加密同步收藏与进度",
            icon = Icons.Outlined.Devices,
            showChevron = true,
            onClick = navigator::openLanSync,
            modifier = Modifier.testTag("profile_lan_sync_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "加密备份与恢复",
            subtitle = "RVNBK01 加密备份导入与导出",
            icon = Icons.Outlined.Backup,
            showChevron = true,
            onClick = navigator::openBackupRestore,
            modifier = Modifier.testTag("profile_backup_restore_row"),
        )
    }
}

/**
 * Initial-load shimmer matching the hero, status banner, shelf, and grouped-row geometry so the
 * screen never flashes zero counts or empty-state copy before repositories hydrate.
 */
@Composable
private fun ProfileLoadingPlaceholder(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RavenSkeletonBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            shape = RavenShapes.CardShape,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RavenSkeletonBox(
                modifier = Modifier
                    .weight(1f)
                    .height(72.dp),
                shape = RavenShapes.CardShape,
            )
            RavenSkeletonBox(
                modifier = Modifier
                    .weight(1f)
                    .height(72.dp),
                shape = RavenShapes.CardShape,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenSkeletonBox(
                modifier = Modifier
                    .width(216.dp)
                    .height(132.dp),
                shape = RavenShapes.CardShape,
            )
            RavenSkeletonBox(
                modifier = Modifier
                    .width(142.dp)
                    .height(184.dp),
                shape = RavenShapes.CardShape,
            )
        }
        RavenSkeletonBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp),
            shape = RavenShapes.CardShape,
        )
    }
}

@Composable
private fun ProfileContinueGalleryCard(
    entry: ProfileContinueItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenGalleryCard(
            item = entry.mediaItem,
            onClick = onClick,
            progressFraction = entry.progressFraction.takeIf { it > 0f },
            badgeText = entry.siteLabel,
        )
        Text(
            text = entry.resumeLabel,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun ProfileHeroFeatureCard(
    hero: ProfileHeroItem,
    onContinueClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(248.dp)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onContinueClick,
            )
            .testTag("profile_hero_card"),
    ) {
        RavenImage(
            url = hero.coverUrl,
            siteId = hero.siteId,
            contentDescription = hero.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .ambientHeroGlow(tint = colors.crimson, alpha = 0.14f)
                .background(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to colors.canvas.copy(alpha = 0.25f),
                            0.45f to colors.canvas.copy(alpha = 0.58f),
                            0.85f to colors.canvas.copy(alpha = 0.90f),
                            1.0f to colors.scrimBottom,
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenStatusPill(
                    text = hero.statusBadge,
                    tone = if (hero.source == ProfileHeroSource.CONTINUE_ACTIVITY) {
                        RavenStatusTone.ACCENT
                    } else {
                        RavenStatusTone.NEUTRAL
                    },
                )
                RavenStatusPill(
                    text = hero.siteLabel,
                    tone = RavenStatusTone.NEUTRAL,
                )
            }

            Text(
                text = hero.title,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = hero.resumeCaption,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenPrimaryButton(
                    text = hero.ctaLabel,
                    onClick = onContinueClick,
                    modifier = Modifier.testTag("profile_hero_cta"),
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    leadingIcon = Icons.Rounded.PlayArrow,
                )
            }
        }

        if (hero.progressFraction != null && hero.progressFraction > 0f) {
            RavenCrimsonProgressBar(
                fraction = hero.progressFraction,
                trackHeight = 3.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }
    }
}
