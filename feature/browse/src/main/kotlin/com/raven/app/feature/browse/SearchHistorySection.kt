package com.raven.app.feature.browse

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistoryQueryChip(
    siteShortNames: Map<SiteId, String>,
    onSelectHistory: (SearchHistoryEntry) -> Unit,
    onRemoveHistory: (SearchHistoryEntry) -> Unit,
    entry: SearchHistoryEntry,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val selectInteractionSource = remember { MutableInteractionSource() }
    val removeInteractionSource = remember { MutableInteractionSource() }
    val historySiteKey = if (entry.siteId.isGlobal) "global" else entry.siteId.value
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RavenShapes.PillShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .testTag(
                "search_history_chip_${historySiteKey}_" +
                    "${entry.scope.name.lowercase()}_${entry.query}",
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .ravenSpringPress(interactionSource = selectInteractionSource)
                .clickable(interactionSource = selectInteractionSource, indication = LocalIndication.current, role = Role.Button) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onSelectHistory(entry)
                }
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = historySiteLabel(entry, siteShortNames),
                style = MaterialTheme.typography.labelSmall,
                color = if (entry.siteId.isGlobal) colors.crimson else colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (entry.scope != SearchScope.ALL) {
                    "${entry.scope.displayLabel()}:${entry.query}"
                } else {
                    entry.query
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .ravenSpringPress(interactionSource = removeInteractionSource)
                .clickable(interactionSource = removeInteractionSource, indication = LocalIndication.current, role = Role.Button) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onRemoveHistory(entry)
                }
                .testTag(
                    "search_history_delete_${historySiteKey}_" +
                        "${entry.scope.name.lowercase()}_${entry.query}",
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Close,
                contentDescription = "删除历史记录",
                tint = colors.inkTertiary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchHistorySection(
    searchHistory: List<SearchHistoryEntry>,
    siteShortNames: Map<SiteId, String>,
    onSelectHistory: (SearchHistoryEntry) -> Unit,
    onRemoveHistory: (SearchHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.History,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "最近搜索",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                )
            }
            RavenTextButton(
                text = "清空",
                onClick = onClearHistory,
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Neutral,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                leadingIcon = RavenIcons.Outlined.DeleteOutline,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            searchHistory.forEach { entry ->
                HistoryQueryChip(siteShortNames, onSelectHistory, onRemoveHistory, entry)
            }
        }
    }
}
