package com.raven.app.feature.library

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun SavedSearchRow(
    colors: RavenExtendedColors,
    navigator: LibraryNavigator,
    onDelete: (SavedSearch) -> Unit,
    siteLabels: Map<SiteId, String>,
    saved: SavedSearch,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val siteSummary = saved.siteIds.joinToString(" · ") { siteLabels[it] ?: it.value }
    val subtitle = buildList {
        if (saved.query.isNotBlank()) add("关键词：${saved.query}")
        if (siteSummary.isNotBlank()) add(siteSummary)
    }.joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                navigator.openSearch(
                    initialQuery = saved.query.takeIf(String::isNotBlank),
                    crossSite = saved.siteIds.size > 1,
                    sourceSiteId = saved.siteIds.firstOrNull(),
                )
            }
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
            .testTag("saved_search_row_${saved.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Search,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = saved.name,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        RavenIconButton(
            onClick = { onDelete(saved) },
            modifier = Modifier
                .size(48.dp)
                .testTag("delete_saved_search_${saved.id}"),
            contentDescription = "删除保存的搜索",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.DeleteOutline,
                contentDescription = null,
                tint = colors.error,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

internal fun LazyListScope.savedSearchesManagementSection(
    savedSearches: List<SavedSearch>,
    siteLabels: Map<SiteId, String>,
    navigator: LibraryNavigator,
    onDelete: (SavedSearch) -> Unit,
) {
    item(key = "saved_searches_section") {
        val colors = LocalRavenColors.current
        RavenGroupedSection(
            title = "保存的搜索 (${savedSearches.size})",
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .testTag("subscriptions_saved_searches_section"),
        ) {
            if (savedSearches.isEmpty()) {
                RavenGroupedRow(
                    title = "暂无保存的搜索",
                    subtitle = "在搜索页点击「保存搜索」即可在此统一管理与追踪更新。",
                    icon = RavenIcons.Outlined.Search,
                )
            } else {
                savedSearches.forEachIndexed { index, saved ->
                    SavedSearchRow(colors, navigator, onDelete, siteLabels, saved)
                    if (index < savedSearches.lastIndex) {
                        RavenGroupedDivider(insetWithIcon = true)
                    }
                }
            }
        }
    }
}
