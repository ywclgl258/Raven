package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun SearchSavedNotice(
    saved: SavedSearchActions,
    uiState: SearchUiState,
) {
    val colors = LocalRavenColors.current
    // Saved search confirmation toast banner
    val notice = uiState.lastSavedSearchNotice
    if (!notice.isNullOrBlank()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RavenShapes.ControlShape)
                .background(colors.surface2)
                .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.BookmarkAdded,
                contentDescription = null,
                tint = colors.success,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary,
                modifier = Modifier.weight(1f),
            )
            RavenIconButton(
                onClick = saved.onDismissSavedNotice,
                modifier = Modifier.size(48.dp),
                contentDescription = "关闭提示",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Close,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun SearchTagSuggestions(
    queryActions: SearchQueryActions,
    uiState: SearchUiState,
    controlsVisible: MutableState<Boolean>,
) {
    val focus = LocalFocusManager.current
    val feedback = LocalRavenFeedback.current
    val colors = LocalRavenColors.current
    if (uiState.tagSuggestions.isNotEmpty()) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .testTag("search_tag_suggestions_row"),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(uiState.tagSuggestions, key = { "${it.namespace}:${it.slug}" }, contentType = { "tag" }) { sug ->
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RavenShapes.PillShape)
                        .background(colors.surface2)
                        .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                        .testTag("tag_suggestion_${sug.slug}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .ravenSpringPress()
                            .clickable(role = Role.Button) {
                                feedback.perform(RavenFeedbackEffect.TAP)
                                focus.clearFocus()
                                queryActions.onApplySuggestion(sug)
                            }
                            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.Tag,
                            contentDescription = null,
                            tint = colors.crimson,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "${sug.localizedName} · ${sug.slug}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                    if (uiState.supportsExcludeTags) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clickable(role = Role.Button) {
                                    feedback.perform(RavenFeedbackEffect.TAP)
                                    controlsVisible.value = true
                                    queryActions.onQueryChange(appendExcludeTagToken(uiState.query, sug.slug))
                                }
                                .testTag("tag_suggestion_exclude_${sug.slug}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = RavenIcons.Outlined.RemoveCircleOutline,
                                contentDescription = "排除标签 ${sug.localizedName}",
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
