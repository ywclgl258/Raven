package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAnimatedCounter
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun DownloadsFavoritesSummary(
    completedDownloads: Int,
    completedDownloadBytes: Long,
    activeDownloads: Int,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(colors.crimson.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Download,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "下载与收藏",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.inkPrimary,
            )
            Text(
                text = if (completedDownloads == 0 && activeDownloads == 0) {
                    "离线内容与收藏作品的统一入口"
                } else {
                    buildString {
                        if (activeDownloads > 0) append("$activeDownloads 项正在下载 · ")
                        append("已完成 $completedDownloads 项")
                        append(" · 离线占用 ${RavenFormatters.formatByteSize(completedDownloadBytes)}")
                    }
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
internal fun LibraryDownloadsFavoritesCard(
    completedDownloads: Int,
    completedDownloadBytes: Long,
    activeDownloads: Int,
    favorites: Int,
    onOpenDownloads: () -> Unit,
    onOpenFavorites: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(16.dp)
            .testTag("hub_downloads_favorites_card"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DownloadsFavoritesSummary(completedDownloads, completedDownloadBytes, activeDownloads)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DownloadsFavoritesEntryButton(
                title = "下载",
                count = completedDownloads,
                icon = RavenIcons.Outlined.Download,
                filled = true,
                onClick = onOpenDownloads,
                modifier = Modifier
                    .weight(1f)
                    .testTag("hub_open_downloads"),
            )
            DownloadsFavoritesEntryButton(
                title = "收藏",
                count = favorites,
                icon = RavenIcons.Outlined.FavoriteBorder,
                filled = false,
                onClick = onOpenFavorites,
                modifier = Modifier
                    .weight(1f)
                    .testTag("hub_open_favorites"),
            )
        }
    }
}

@Composable
internal fun DownloadsFavoritesEntryButton(
    title: String,
    count: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    filled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val container = if (filled) colors.crimson else colors.surface2
    val content = if (filled) colors.primaryCtaInk else colors.inkPrimary
    Row(
        modifier = modifier
            .heightIn(min = 62.dp)
            .clip(RavenShapes.ControlShape)
            .background(container)
            .then(
                if (filled) Modifier else Modifier.border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
            )
            .ravenSquashPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(22.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = content,
            )
            RavenAnimatedCounter(
                count = count,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = content,
                formatter = { "$it 项" },
            )
        }
        Spacer(modifier = Modifier.weight(1f))
    }
}
