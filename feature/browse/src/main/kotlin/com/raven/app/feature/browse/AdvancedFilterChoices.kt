package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteSectionSpec

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedFilterDraft.TagFields(
    supportedFilters: Set<AdvancedFilterField>,
    supportsExcludeTags: Boolean,
    tagDictionary: TagDictionary,
) {
    if (AdvancedFilterField.INCLUDE_TAGS in supportedFilters) {
        RavenGroupedSection(title = "包含标签") {
            TagChipsEditorBlock(
                tags = includeTags,
                inputValue = includeInput,
                placeholder = "输入标签并添加（支持中文联想）",
                onInputChange = { includeInput = it },
                onAddTag = { tag ->
                    val clean = tag.trim()
                    if (clean.isNotEmpty() && clean !in includeTags) {
                        includeTags = includeTags + clean
                    }
                    includeInput = ""
                },
                onRemoveTag = { includeTags = includeTags - it },
                tagDictionary = tagDictionary,
            )
        }
    }

    if (AdvancedFilterField.EXCLUDE_TAGS in supportedFilters || supportsExcludeTags) {
        RavenGroupedSection(title = "排除标签") {
            TagChipsEditorBlock(
                tags = excludeTags,
                inputValue = excludeInput,
                placeholder = "输入要排除的标签",
                onInputChange = { excludeInput = it },
                onAddTag = { tag ->
                    val clean = tag.trim().removePrefix("-")
                    if (clean.isNotEmpty() && clean !in excludeTags) {
                        excludeTags = excludeTags + clean
                    }
                    excludeInput = ""
                },
                onRemoveTag = { excludeTags = excludeTags - it },
                tagDictionary = tagDictionary,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedFilterDraft.CategoryAndLanguage(
    supportedFilters: Set<AdvancedFilterField>,
    supportsLanguageFilter: Boolean,
    categoryOptions: List<SiteSectionSpec>,
) {
    if (AdvancedFilterField.CATEGORY in supportedFilters && categoryOptions.isNotEmpty()) {
        RavenGroupedSection(title = "分类") {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RavenFilterChip(
                    label = "全部",
                    selected = selectedCategory.isNullOrBlank(),
                    onClick = { selectedCategory = null },
                )
                categoryOptions.forEach { spec ->
                    RavenFilterChip(
                        label = spec.title,
                        selected = selectedCategory == spec.category,
                        onClick = {
                            selectedCategory = if (selectedCategory == spec.category) null else spec.category
                        },
                    )
                }
            }
        }
    }

    if (AdvancedFilterField.LANGUAGE in supportedFilters || supportsLanguageFilter) {
        RavenGroupedSection(title = "语言") {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ComicLanguage.entries.forEach { lang ->
                    RavenFilterChip(
                        label = lang.displayLabel(),
                        selected = selectedLanguage == lang,
                        onClick = { selectedLanguage = lang },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedFilterDraft.RatingAndDateFields(
    supportedFilters: Set<AdvancedFilterField>,
) {
    if (AdvancedFilterField.RATING in supportedFilters) {
        RavenGroupedSection(title = "最低评分") {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf(null to "不限", 2 to "2★+", 3 to "3★+", 4 to "4★+", 5 to "5★")
                options.forEach { (value, label) ->
                    RavenFilterChip(
                        label = label,
                        selected = minRating == value,
                        onClick = { minRating = value },
                    )
                }
            }
        }
    }

    RavenGroupedSection(title = "发布日期范围") {
        DateRangeFilterEditorBlock(
            fromInput = publishedFromInput,
            toInput = publishedToInput,
            onFromChange = { publishedFromInput = it },
            onToChange = { publishedToInput = it },
            onPreset = { from, to ->
                publishedFromInput = from
                publishedToInput = to
            },
        )
    }
}
