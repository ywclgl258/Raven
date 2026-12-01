package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.raven.app.core.model.SiteId

internal class SubscriptionEditorDraft(
    initialGroup: SubscriptionGroup?,
    slugState: MutableState<String>,
    labelState: MutableState<String>,
) {
    private val isNew = initialGroup == null
    var slug by slugState
        private set
    var label by labelState
        private set
    var coverage by mutableStateOf(initialGroup?.coverage ?: SubscriptionCoverage.SINGLE)
        private set
    var selectedSiteIds by mutableStateOf(initialGroup?.siteIds.orEmpty())
        private set

    fun updateSlug(value: String) {
        if (isNew) slug = value
    }

    fun updateLabel(value: String) {
        label = value.take(80)
    }

    fun selectCoverage(next: SubscriptionCoverage) {
        coverage = next
        if (next == SubscriptionCoverage.SINGLE && selectedSiteIds.size > 1) {
            selectedSiteIds = selectedSiteIds.take(1).toSet()
        }
    }

    fun toggleSite(id: SiteId) {
        selectedSiteIds = when (coverage) {
            SubscriptionCoverage.SINGLE -> setOf(id)
            SubscriptionCoverage.MULTI -> if (id in selectedSiteIds) selectedSiteIds - id else selectedSiteIds + id
            SubscriptionCoverage.ALL -> selectedSiteIds
        }
    }

    fun canSave(hasEligibleSites: Boolean): Boolean = slug.isNotBlank() && when (coverage) {
        SubscriptionCoverage.ALL -> hasEligibleSites
        SubscriptionCoverage.SINGLE -> selectedSiteIds.size == 1
        SubscriptionCoverage.MULTI -> selectedSiteIds.size >= 2
    }
}

@Composable
internal fun rememberSubscriptionDraft(initialGroup: SubscriptionGroup?): SubscriptionEditorDraft {
    val slug = rememberSaveable(initialGroup?.key) { mutableStateOf(initialGroup?.slug.orEmpty()) }
    val label = rememberSaveable(initialGroup?.key) { mutableStateOf(initialGroup?.label.orEmpty()) }
    return remember(initialGroup?.key, slug, label) { SubscriptionEditorDraft(initialGroup, slug, label) }
}
