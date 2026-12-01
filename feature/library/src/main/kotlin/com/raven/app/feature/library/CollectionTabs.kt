package com.raven.app.feature.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAnimatedCounter
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Stable
internal class CollectionControls(
    selectedTab: MutableState<CollectionTab>,
    collectionLayout: MutableState<LibraryCollectionLayout>,
    showClearSiteConfirm: MutableState<Boolean>,
) {
    var selectedTab by selectedTab
    var collectionLayout by collectionLayout
    var showClearSiteConfirm by showClearSiteConfirm
}

@Composable
internal fun CollectionTabLabel(
    tab: CollectionTab,
    title: String,
    count: Int,
    badge: String?,
    selected: Boolean,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) colors.crimson else colors.inkPrimary,
            )
            Spacer(modifier = Modifier.width(6.dp))
            RavenAnimatedCounter(
                count = count,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = if (selected) colors.crimson else colors.inkPrimary,
            )
        }
        Text(
            text = badge ?: if (tab == CollectionTab.DOWNLOADS) "已完成下载" else "收藏的作品与标签",
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkSecondary,
            maxLines = 1,
        )
    }
}

internal enum class CollectionTab(val label: String, val tabKey: String) {
    DOWNLOADS("下载", "downloads"),
    FAVORITES("收藏", "favorites");

    companion object {
        fun fromKey(raw: String?): CollectionTab =
            entries.firstOrNull { it.tabKey.equals(raw, ignoreCase = true) } ?: DOWNLOADS
    }
}

@Composable
internal fun CollectionTabSwitcher(
    selected: CollectionTab,
    downloadsCount: Int,
    activeDownloads: Int,
    favoritesCount: Int,
    onSelect: (CollectionTab) -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CollectionTabButton(
            tab = CollectionTab.DOWNLOADS,
            icon = if (selected == CollectionTab.DOWNLOADS) RavenIcons.Filled.Download else RavenIcons.Outlined.Download,
            title = "下载",
            count = downloadsCount,
            badge = if (activeDownloads > 0) "$activeDownloads 进行中" else null,
            selected = selected == CollectionTab.DOWNLOADS,
            onClick = { onSelect(CollectionTab.DOWNLOADS) },
            modifier = Modifier.weight(1f),
        )
        CollectionTabButton(
            tab = CollectionTab.FAVORITES,
            icon = if (selected == CollectionTab.FAVORITES) RavenIcons.Filled.Favorite else RavenIcons.Outlined.FavoriteBorder,
            title = "收藏",
            count = favoritesCount,
            badge = null,
            selected = selected == CollectionTab.FAVORITES,
            onClick = { onSelect(CollectionTab.FAVORITES) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun CollectionTabButton(
    tab: CollectionTab,
    icon: ImageVector,
    title: String,
    count: Int,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val colorSpec = if (motionReduced) {
        snap<androidx.compose.ui.graphics.Color>()
    } else {
        tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }
    val container by animateColorAsState(
        targetValue = if (selected) colors.crimson.copy(alpha = 0.16f) else colors.surface1,
        animationSpec = colorSpec,
        label = "collectionTabContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.crimson else colors.hairline,
        animationSpec = colorSpec,
        label = "collectionTabBorder",
    )
    Row(
        modifier = modifier
            .heightIn(min = 64.dp)
            .clip(RavenShapes.ControlShape)
            .background(container)
            .border(if (selected) 1.dp else 0.5.dp, borderColor, RavenShapes.ControlShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("collection_tab_${tab.tabKey}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (selected) colors.crimson.copy(alpha = 0.18f) else colors.surface2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) colors.crimson else colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        CollectionTabLabel(tab, title, count, badge, selected)
        Spacer(modifier = Modifier.weight(1f))
    }
}

internal fun LibraryCollectionLayout.toggled(): LibraryCollectionLayout =
    if (this == LibraryCollectionLayout.WATERFALL) {
        LibraryCollectionLayout.LIST
    } else {
        LibraryCollectionLayout.WATERFALL
    }
