@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.blockedTermInput(
    uiState: BlockedTermsUiState,
    onQueryChange: (String) -> Unit,
    onAddCurrentInput: () -> Unit,
    onDismissFeedback: () -> Unit,
) {
    item(key = "blocked_terms_input") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenSearchField(
                query = uiState.inputQuery,
                onQueryChange = onQueryChange,
                placeholder = "输入标签或关键词（支持中英文联想）",
                onSearch = { onAddCurrentInput() },
                modifier = Modifier
                    .weight(1f)
                    .testTag("blocked_terms_input_field"),
            )
            SettingsPrimaryButton(
                text = "添加",
                icon = RavenIcons.Outlined.Add,
                enabled = uiState.inputQuery.isNotBlank(),
                onClick = onAddCurrentInput,
                modifier = Modifier.testTag("blocked_terms_add_button"),
            )
        }
    }

    val feedback = uiState.feedbackMessage
    if (!feedback.isNullOrBlank()) {
        item(key = "blocked_terms_feedback") {
            SettingsNoticeBanner(
                message = feedback,
                tone = RavenStatusTone.ACCENT,
                action = {
                    RavenTextButton(
                        text = "知道了",
                        onClick = onDismissFeedback,
                        size = RavenButtonSize.Small,
                        tone = RavenTextButtonTone.Primary,
                    )
                },
            )
        }
    }
}

internal fun LazyListScope.blockedTermSuggestions(
    colors: RavenExtendedColors,
    uiState: BlockedTermsUiState,
    onSelectSuggestion: (TagSuggestion) -> Unit,
    isGlobalScope: Boolean,
    siteShortName: String,
) {
    if (uiState.suggestions.isNotEmpty()) {
        item(key = "blocked_terms_suggestions") {
            RavenGroupedSection(
                title = "词典联想建议",
                footer = if (isGlobalScope) {
                    "点击条目即可直接加入全局屏蔽列表，搜索与推荐将同步中英文过滤。"
                } else {
                    "点击条目即可直接加入 $siteShortName 屏蔽列表。"
                },
            ) {
                uiState.suggestions.forEachIndexed { idx, suggestion ->
                    if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                    val slugSubtitle = if (suggestion.namespace.isNotBlank()) {
                        "${suggestion.namespace}:${suggestion.slug}"
                    } else {
                        suggestion.slug
                    }
                    RavenGroupedRow(
                        title = suggestion.localizedName,
                        subtitle = slugSubtitle,
                        icon = RavenIcons.Outlined.Tag,
                        iconTint = colors.crimson,
                        trailingContent = {
                            Icon(
                                imageVector = RavenIcons.Outlined.Add,
                                contentDescription = "添加屏蔽词 ${suggestion.slug}",
                                tint = colors.inkSecondary,
                            )
                        },
                        onClick = { onSelectSuggestion(suggestion) },
                        modifier = Modifier.testTag("blocked_terms_suggestion_${suggestion.slug}"),
                    )
                }
            }
        }
    }
}
