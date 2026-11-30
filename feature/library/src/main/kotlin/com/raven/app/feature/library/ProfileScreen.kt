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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCollapsingLargeTitleTopBar
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSkeletonBox
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.rememberRavenLargeTitleCollapseFraction
import com.raven.app.core.designsystem.icon.RavenIcons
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
    val listState = rememberLazyListState()
    val collapseFraction by rememberRavenLargeTitleCollapseFraction(listState)
    val profileSubtitle = if (uiState.isIncognito) "无痕模式 · 个人消费动态" else "续看、历史、订阅与统计"

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("profile_screen"),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("profile_list"),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(key = "profile_large_title") {
                RavenLargeTitleHeader(
                    title = "我的",
                    subtitle = profileSubtitle,
                    collapseFraction = collapseFraction,
                )
            }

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
                            onContinueClick = {
                                when {
                                    hero.kind.isAudio -> navigator.openAudioWork(
                                        siteId = hero.siteId,
                                        mediaId = hero.mediaId,
                                        url = hero.url,
                                        title = hero.title,
                                        coverUrl = hero.coverUrl,
                                    )
                                    hero.kind.isVideo -> navigator.openVideo(
                                        siteId = hero.siteId,
                                        mediaId = hero.mediaId,
                                        url = hero.url,
                                        title = hero.title,
                                        coverUrl = hero.coverUrl,
                                        offlineOnly = hero.siteId.isLocal,
                                    )
                                    else -> navigator.openReader(
                                        siteId = hero.siteId,
                                        mediaId = hero.mediaId,
                                        url = hero.url,
                                        startPage = hero.resumePage,
                                        offlineOnly = hero.siteId.isLocal,
                                    )
                                }
                            },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                if (uiState.shelfContinueItems.isNotEmpty()) {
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

                // Empty guidance when user has neither hero nor continue activity
                if (uiState.heroItem == null && uiState.continueItems.isEmpty()) {
                    item(key = "profile_empty") {
                        RavenEmptyState(
                            title = "还没有观看或阅读记录",
                            message = "浏览视频、漫画、写真或音声后，未看完的作品与订阅更新会自动汇集到这里。",
                            icon = RavenIcons.Outlined.BookmarkBorder,
                            actionLabel = "前往搜索发现",
                            onActionClick = { navigator.openSearch() },
                        )
                    }
                }

                // 2. 动态与追踪：订阅更新 / 历史 / 统计（明确「我的 = 消费动态」边界）
                item(key = "profile_activity_tracking") {
                    ProfileActivityLinks(uiState, navigator)
                }
            }
        }

        RavenCollapsingLargeTitleTopBar(
            title = "我的",
            subtitle = profileSubtitle,
            collapseFraction = collapseFraction,
            ambientTint = if (uiState.isIncognito) null else colors.crimson,
            ambientGlowAlpha = 0.10f,
            actions = {
                IconButton(
                    onClick = navigator::openSettings,
                    modifier = Modifier.testTag("profile_settings_button"),
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.Settings,
                        contentDescription = "设置",
                        tint = colors.inkPrimary,
                    )
                }
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun ProfileAccountSyncOverviewCard(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val syncTone = when {
        uiState.webDavHasConflict -> RavenStatusTone.WARNING
        uiState.webDavLastSyncAt > 0L -> RavenStatusTone.SUCCESS
        else -> RavenStatusTone.NEUTRAL
    }
    val syncLabel = when {
        uiState.webDavHasConflict -> "同步存在冲突"
        uiState.webDavLastSyncAt > 0L -> "已同步 · ${formatRelativeTime(uiState.webDavLastSyncAt)}"
        else -> "未配置云同步"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(14.dp)
            .testTag("profile_account_sync_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = uiState.activeSite?.displayName ?: "当前站点",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (uiState.isIncognito) {
                        "无痕浏览已开启 · 不记录历史"
                    } else if (uiState.activeSiteSupportsAccount) {
                        "支持站点登录态与会员功能"
                    } else {
                        "当前站点无需登录即可浏览"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RavenStatusPill(
                text = syncLabel,
                tone = syncTone,
                icon = when {
                    uiState.webDavHasConflict -> RavenIcons.Outlined.SyncProblem
                    uiState.webDavLastSyncAt > 0L -> RavenIcons.Filled.CloudDone
                    else -> RavenIcons.Outlined.CloudOff
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenSecondaryButton(
                text = if (uiState.activeSiteSupportsAccount) "站点账号" else "账号与设置",
                onClick = {
                    if (uiState.activeSiteSupportsAccount && uiState.activeSite != null) {
                        navigator.openSiteAccount(uiState.activeSite.id)
                    } else {
                        navigator.openSiteAccounts()
                    }
                },
                size = RavenButtonSize.Small,
                variant = RavenSecondaryButtonVariant.Surface2,
                leadingIcon = RavenIcons.Outlined.ManageAccounts,
                modifier = Modifier.weight(1f),
            )
            RavenSecondaryButton(
                text = if (uiState.webDavHasConflict) "处理同步冲突" else "备份与同步",
                onClick = navigator::openBackupRestore,
                size = RavenButtonSize.Small,
                variant = if (uiState.webDavHasConflict) {
                    RavenSecondaryButtonVariant.CrimsonTint
                } else {
                    RavenSecondaryButtonVariant.Surface2
                },
                leadingIcon = if (uiState.webDavHasConflict) RavenIcons.Outlined.SyncProblem else RavenIcons.Outlined.CloudDone,
                modifier = Modifier.weight(1f),
            )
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
            icon = if (uiState.unreadInboxCount > 0) RavenIcons.Filled.NotificationsActive else RavenIcons.Outlined.NotificationsActive,
            iconTint = if (uiState.unreadInboxCount > 0) colors.crimson else colors.inkPrimary,
            showChevron = true,
            onClick = navigator::openGlobalInbox,
            modifier = Modifier.testTag("profile_subscriptions_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "观看与阅读历史",
            value = "${uiState.totalHistoryCount} 条",
            icon = RavenIcons.Outlined.History,
            showChevron = true,
            onClick = navigator::openHistory,
            modifier = Modifier.testTag("profile_history_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "观看与阅读统计",
            subtitle = "时长、页数、站点分布与标签偏好",
            icon = RavenIcons.Outlined.BarChart,
            showChevron = true,
            onClick = navigator::openStats,
            modifier = Modifier.testTag("profile_stats_row"),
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
                    leadingIcon = RavenIcons.Filled.PlayArrow,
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
