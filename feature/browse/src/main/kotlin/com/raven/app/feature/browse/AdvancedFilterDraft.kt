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

@Stable
internal class AdvancedFilterDraft(
    includeTags: MutableState<List<String>>,
    includeInput: MutableState<String>,
    excludeTags: MutableState<List<String>>,
    excludeInput: MutableState<String>,
    selectedCategory: MutableState<String?>,
    brandInput: MutableState<String>,
    yearInput: MutableState<String>,
    monthInput: MutableState<String>,
    minDurInput: MutableState<String>,
    maxDurInput: MutableState<String>,
    minPagesInput: MutableState<String>,
    maxPagesInput: MutableState<String>,
    minRating: MutableState<Int?>,
    publishedFromInput: MutableState<String>,
    publishedToInput: MutableState<String>,
    selectedLanguage: MutableState<ComicLanguage>,
) {
    var includeTags by includeTags
    var includeInput by includeInput
    var excludeTags by excludeTags
    var excludeInput by excludeInput
    var selectedCategory by selectedCategory
    var brandInput by brandInput
    var yearInput by yearInput
    var monthInput by monthInput
    var minDurInput by minDurInput
    var maxDurInput by maxDurInput
    var minPagesInput by minPagesInput
    var maxPagesInput by maxPagesInput
    var minRating by minRating
    var publishedFromInput by publishedFromInput
    var publishedToInput by publishedToInput
    var selectedLanguage by selectedLanguage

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
        includeTags = remember(initialFilters) { mutableStateOf(initialFilters.includeTags) },
        includeInput = remember { mutableStateOf("") },
        excludeTags = remember(initialFilters) { mutableStateOf(initialFilters.excludeTags) },
        excludeInput = remember { mutableStateOf("") },
        selectedCategory = remember(initialFilters) { mutableStateOf(initialFilters.category) },
        brandInput = remember(initialFilters) { mutableStateOf(initialFilters.brand.orEmpty()) },
        yearInput = remember(initialFilters) { mutableStateOf(initialFilters.year?.toString().orEmpty()) },
        monthInput = remember(initialFilters) { mutableStateOf(initialFilters.month?.toString().orEmpty()) },
        minDurInput = remember(initialFilters) { mutableStateOf(initialFilters.minDurationMinutes?.toString().orEmpty()) },
        maxDurInput = remember(initialFilters) { mutableStateOf(initialFilters.maxDurationMinutes?.toString().orEmpty()) },
        minPagesInput = remember(initialFilters) { mutableStateOf(initialFilters.minPages?.toString().orEmpty()) },
        maxPagesInput = remember(initialFilters) { mutableStateOf(initialFilters.maxPages?.toString().orEmpty()) },
        minRating = remember(initialFilters) { mutableStateOf(initialFilters.minRating) },
        publishedFromInput = remember(initialFilters) { mutableStateOf(initialFilters.publishedFrom.orEmpty()) },
        publishedToInput = remember(initialFilters) { mutableStateOf(initialFilters.publishedTo.orEmpty()) },
        selectedLanguage = remember(initialLanguage) { mutableStateOf(initialLanguage) },
    )
