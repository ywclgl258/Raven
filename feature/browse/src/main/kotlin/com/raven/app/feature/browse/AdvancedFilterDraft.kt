package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage

/** 包含 / 排除标签组的输入状态。 */
@Stable
internal class AdvancedFilterTagState(
    val includeTags: MutableState<List<String>>,
    val includeInput: MutableState<String>,
    val excludeTags: MutableState<List<String>>,
    val excludeInput: MutableState<String>,
)

/** 分类、品牌与发行年月组的输入状态。 */
@Stable
internal class AdvancedFilterCategoryState(
    val selectedCategory: MutableState<String?>,
    val brandInput: MutableState<String>,
    val yearInput: MutableState<String>,
    val monthInput: MutableState<String>,
)

/** 时长与页数区间组的输入状态。 */
@Stable
internal class AdvancedFilterNumericState(
    val minDurInput: MutableState<String>,
    val maxDurInput: MutableState<String>,
    val minPagesInput: MutableState<String>,
    val maxPagesInput: MutableState<String>,
)

/** 评分、发布日期与语言组的输入状态。 */
@Stable
internal class AdvancedFilterRatingState(
    val minRating: MutableState<Int?>,
    val publishedFromInput: MutableState<String>,
    val publishedToInput: MutableState<String>,
    val selectedLanguage: MutableState<ComicLanguage>,
)

/**
 * 高级筛选草稿。
 *
 * 16 个 `MutableState` 分组进四个子状态类后，构造器参数降到 4 个；对外的属性名保持不变，
 * `AdvancedFilterChoices` / `AdvancedFilterRanges` / `AdvancedSearchFilterSheet` 里的扩展函数无需改动。
 */
@Stable
internal class AdvancedFilterDraft(
    tags: AdvancedFilterTagState,
    category: AdvancedFilterCategoryState,
    numeric: AdvancedFilterNumericState,
    rating: AdvancedFilterRatingState,
) {
    var includeTags by tags.includeTags
    var includeInput by tags.includeInput
    var excludeTags by tags.excludeTags
    var excludeInput by tags.excludeInput
    var selectedCategory by category.selectedCategory
    var brandInput by category.brandInput
    var yearInput by category.yearInput
    var monthInput by category.monthInput
    var minDurInput by numeric.minDurInput
    var maxDurInput by numeric.maxDurInput
    var minPagesInput by numeric.minPagesInput
    var maxPagesInput by numeric.maxPagesInput
    var minRating by rating.minRating
    var publishedFromInput by rating.publishedFromInput
    var publishedToInput by rating.publishedToInput
    var selectedLanguage by rating.selectedLanguage

    fun reset() {
        includeTags = emptyList()
        includeInput = ""
        excludeTags = emptyList()
        excludeInput = ""
        selectedCategory = null
        brandInput = ""
        yearInput = ""
        monthInput = ""
        minDurInput = ""
        maxDurInput = ""
        minPagesInput = ""
        maxPagesInput = ""
        minRating = null
        publishedFromInput = ""
        publishedToInput = ""
        selectedLanguage = ComicLanguage.ALL
    }

    fun filters(dateValidation: DateRangeValidation): AdvancedSearchFilters {
        val finalInclude = if (includeInput.isNotBlank()) {
            (includeTags + includeInput.trim()).distinct()
        } else {
            includeTags
        }
        val finalExclude = if (excludeInput.isNotBlank()) {
            (excludeTags + excludeInput.trim().removePrefix("-")).distinct()
        } else {
            excludeTags
        }
        val rawMinDur = minDurInput.toIntOrNull()?.takeIf { it > 0 }
        val rawMaxDur = maxDurInput.toIntOrNull()?.takeIf { it > 0 }
        val (minDur, maxDur) = if (rawMinDur != null && rawMaxDur != null && rawMinDur > rawMaxDur) {
            rawMaxDur to rawMinDur
        } else {
            rawMinDur to rawMaxDur
        }
        val rawMinPages = minPagesInput.toIntOrNull()?.takeIf { it > 0 }
        val rawMaxPages = maxPagesInput.toIntOrNull()?.takeIf { it > 0 }
        val (minPages, maxPages) = if (rawMinPages != null && rawMaxPages != null && rawMinPages > rawMaxPages) {
            rawMaxPages to rawMinPages
        } else {
            rawMinPages to rawMaxPages
        }
        return AdvancedSearchFilters(
            includeTags = finalInclude,
            excludeTags = finalExclude,
            category = selectedCategory?.takeIf { it.isNotBlank() },
            brand = brandInput.trim().takeIf { it.isNotBlank() },
            year = yearInput.toIntOrNull()?.takeIf { it in 1900..2200 },
            month = monthInput.toIntOrNull()?.takeIf { it in 1..12 },
            minDurationMinutes = minDur,
            maxDurationMinutes = maxDur,
            minPages = minPages,
            maxPages = maxPages,
            minRating = minRating?.takeIf { it in 1..5 },
            publishedFrom = dateValidation.normalizedFrom,
            publishedTo = dateValidation.normalizedTo,
        )
    }
}

@Composable
internal fun rememberAdvancedFilterDraft(initialFilters: AdvancedSearchFilters, initialLanguage: ComicLanguage): AdvancedFilterDraft =
    AdvancedFilterDraft(
        tags = AdvancedFilterTagState(
            includeTags = remember(initialFilters) { mutableStateOf(initialFilters.includeTags) },
            includeInput = remember { mutableStateOf("") },
            excludeTags = remember(initialFilters) { mutableStateOf(initialFilters.excludeTags) },
            excludeInput = remember { mutableStateOf("") },
        ),
        category = AdvancedFilterCategoryState(
            selectedCategory = remember(initialFilters) { mutableStateOf(initialFilters.category) },
            brandInput = remember(initialFilters) { mutableStateOf(initialFilters.brand.orEmpty()) },
            yearInput = remember(initialFilters) { mutableStateOf(initialFilters.year?.toString().orEmpty()) },
            monthInput = remember(initialFilters) { mutableStateOf(initialFilters.month?.toString().orEmpty()) },
        ),
        numeric = AdvancedFilterNumericState(
            minDurInput = remember(initialFilters) { mutableStateOf(initialFilters.minDurationMinutes?.toString().orEmpty()) },
            maxDurInput = remember(initialFilters) { mutableStateOf(initialFilters.maxDurationMinutes?.toString().orEmpty()) },
            minPagesInput = remember(initialFilters) { mutableStateOf(initialFilters.minPages?.toString().orEmpty()) },
            maxPagesInput = remember(initialFilters) { mutableStateOf(initialFilters.maxPages?.toString().orEmpty()) },
        ),
        rating = AdvancedFilterRatingState(
            minRating = remember(initialFilters) { mutableStateOf(initialFilters.minRating) },
            publishedFromInput = remember(initialFilters) { mutableStateOf(initialFilters.publishedFrom.orEmpty()) },
            publishedToInput = remember(initialFilters) { mutableStateOf(initialFilters.publishedTo.orEmpty()) },
            selectedLanguage = remember(initialLanguage) { mutableStateOf(initialLanguage) },
        ),
    )
