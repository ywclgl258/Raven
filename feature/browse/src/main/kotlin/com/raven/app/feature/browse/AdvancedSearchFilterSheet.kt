package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteDescriptor

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedFilterDraft.FilterActions(
    onApply: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val dateValidation = validateDateRangeInputs(publishedFromInput, publishedToInput)

    RavenButtonRow(
        modifier = Modifier.padding(bottom = 8.dp),
        secondary = { buttonModifier ->
            RavenSecondaryButton(
                text = "取消",
                onClick = onDismiss,
                modifier = buttonModifier,
                variant = RavenSecondaryButtonVariant.Surface1,
                maxLines = 2,
            )
        },
        primary = { buttonModifier ->
            RavenPrimaryButton(
                text = "应用筛选",
                enabled = dateValidation.canApply,
                onClick = {
                    onApply(filters(dateValidation), selectedLanguage)
                    onDismiss()
                },
                modifier = buttonModifier.testTag("advanced_filter_apply_button"),
                variant = RavenPrimaryButtonVariant.Cta,
                maxLines = 2,
            )
        },
    )
}

/**
 * Single-screen Apple HIG grouped [RavenBottomSheet] for advanced search filters.
 * Every section is driven strictly by [supportedFilters] and [supportsExcludeTags] from the active
 * site's `SearchSource` — zero hardcoded site checks, zero chained dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedSearchFilterSheet(
    site: SiteDescriptor,
    supportedFilters: Set<AdvancedFilterField>,
    supportsExcludeTags: Boolean,
    supportsLanguageFilter: Boolean,
    initialFilters: AdvancedSearchFilters,
    initialLanguage: ComicLanguage,
    onApply: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    tagDictionary: TagDictionary = TagDictionary.default,
) {

    val draft = rememberAdvancedFilterDraft(initialFilters, initialLanguage)

    val categoryOptions = remember(site) {
        site.sections.filter { !it.isDirectory && it.category.isNotBlank() }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "高级筛选",
        subtitle = "${site.displayName} 支持的筛选条件",
        trailingAction = {
            RavenTextButton(
                text = "重置",
                onClick = {
                    draft.reset()
                    onReset()
                },
                modifier = Modifier.testTag("advanced_filter_reset_button"),
                size = RavenButtonSize.Small,
            )
        },
        modifier = Modifier.testTag("advanced_search_filter_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            draft.TagFields(supportedFilters, supportsExcludeTags, tagDictionary)

            draft.CategoryAndLanguage(supportedFilters, supportsLanguageFilter, categoryOptions)

            draft.ReleaseFields(supportedFilters)

            draft.DurationFields(supportedFilters)

            draft.PageFields(supportedFilters)

            draft.RatingAndDateFields(supportedFilters)

            RavenGroupedDivider()

            draft.FilterActions(onApply, onDismiss)
        }
    }
}
