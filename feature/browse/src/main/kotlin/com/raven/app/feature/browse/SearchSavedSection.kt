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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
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
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SavedSearch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SavedSearchChips(
    savedSearches: List<SavedSearch>,
    onApplySavedSearch: (SavedSearch) -> Unit,
    onDeleteSavedSearch: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        savedSearches.forEach { saved ->
            val applyInteractionSource = remember(saved.id) { MutableInteractionSource() }
            val deleteInteractionSource = remember(saved.id) { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                    .testTag("saved_search_chip_${saved.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .ravenSpringPress(interactionSource = applyInteractionSource)
                        .clickable(interactionSource = applyInteractionSource, indication = LocalIndication.current, role = Role.Button) {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            onApplySavedSearch(saved)
                        }
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = saved.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (saved.siteIds.size > 1) {
                        Text(
                            text = "${saved.siteIds.size}站",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.crimson,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .ravenSpringPress(interactionSource = deleteInteractionSource)
                        .clickable(interactionSource = deleteInteractionSource, indication = LocalIndication.current, role = Role.Button) {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            onDeleteSavedSearch(saved.id)
                        }
                        .testTag("saved_search_delete_${saved.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.Close,
                        contentDescription = "删除 ${saved.name}",
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SavedSearchSection(
    savedSearches: List<SavedSearch>,
    onApplySavedSearch: (SavedSearch) -> Unit,
    onDeleteSavedSearch: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.BookmarkAdded,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "已保存搜索",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
        }
        SavedSearchChips(savedSearches, onApplySavedSearch, onDeleteSavedSearch)
    }
}
