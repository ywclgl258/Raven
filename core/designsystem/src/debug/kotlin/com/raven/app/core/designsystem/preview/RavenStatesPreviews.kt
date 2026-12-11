package com.raven.app.core.designsystem.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAvatar
import com.raven.app.core.designsystem.component.RavenAvatarSize
import com.raven.app.core.designsystem.component.RavenDetailActionBar
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

/**
 * State, row, and media previews. Debug variant only; see [com.raven.app.core.designsystem.preview].
 */

private fun previewMedia(index: Int, title: String) = MediaItem(
    siteId = SiteId("preview-site"),
    id = "preview-$index",
    url = "https://preview.invalid/$index",
    kind = MediaKind.VIDEO,
    title = title,
    durationSeconds = 754,
    pageCount = 24,
)

@Preview(name = "Empty state", widthDp = 360, heightDp = 320)
@Composable
private fun RavenEmptyStatePreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        RavenEmptyState(
            title = "这里还是空的",
            message = "收藏喜欢的作品，它们会出现在鸦巢里。",
            actionLabel = "去发现",
            onActionClick = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "Error state", widthDp = 360, heightDp = 320)
@Composable
private fun RavenErrorStatePreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        RavenErrorState(
            message = "网络连接失败，请检查网络后重试。",
            onRetry = {},
            secondaryActionLabel = "查看诊断",
            onSecondaryActionClick = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "Avatar", widthDp = 320, heightDp = 90)
@Composable
private fun RavenAvatarPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenAvatar(name = "渡鸦", size = RavenAvatarSize.SM)
            RavenAvatar(name = "Raven", size = RavenAvatarSize.MD)
            RavenAvatar(name = "夜航", size = RavenAvatarSize.LG)
        }
    }
}

@Preview(name = "Grouped row", widthDp = 360, heightDp = 220)
@Composable
private fun RavenGroupedRowPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RavenGroupedRow(
                title = "自动播放",
                subtitle = "进入页面后立即开始播放",
                value = "开",
                showChevron = true,
                onClick = {},
            )
            RavenGroupedRow(
                title = "夜间模式",
                value = "跟随系统",
                icon = RavenIcons.Outlined.Star,
                showChevron = true,
                onClick = {},
            )
            RavenGroupedRow(
                title = "清除全部缓存",
                subtitle = "不会影响已下载内容",
                destructive = true,
                onClick = {},
            )
        }
    }
}

@Preview(name = "Video card", widthDp = 360, heightDp = 300)
@Composable
private fun RavenVideoCardPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenVideoCard(
                item = previewMedia(0, "夜航列车"),
                onClick = {},
                progressFraction = 0.42f,
                badgeText = "新",
                modifier = Modifier.width(160.dp),
            )
            RavenVideoCard(
                item = previewMedia(1, "静谧港湾"),
                onClick = {},
                modifier = Modifier.width(160.dp),
            )
        }
    }
}

@Preview(name = "Detail action bar", widthDp = 360, heightDp = 110)
@Composable
private fun RavenDetailActionBarPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        RavenDetailActionBar(
            actions = listOf(
                RavenDetailActionItem(id = "favorite", label = "收藏", icon = RavenIcons.Outlined.Star, onClick = {}),
                RavenDetailActionItem(id = "download", label = "下载", icon = RavenIcons.Outlined.Download, onClick = {}),
                RavenDetailActionItem(id = "bookmark", label = "片单", icon = RavenIcons.Outlined.Add, onClick = {}),
                RavenDetailActionItem(id = "share", label = "分享", icon = RavenIcons.Outlined.MoreVert, onClick = {}),
            ),
            modifier = Modifier.padding(16.dp),
        )
    }
}
