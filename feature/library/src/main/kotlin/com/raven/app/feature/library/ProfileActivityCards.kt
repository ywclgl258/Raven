package com.raven.app.feature.library
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSkeletonBox
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun ProfileActivityLinks(uiState: ProfileUiState, navigator: LibraryNavigator) {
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

@Composable
internal fun ProfileLoadingPlaceholder(modifier: Modifier = Modifier) {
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
internal fun ProfileContinueGalleryCard(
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
