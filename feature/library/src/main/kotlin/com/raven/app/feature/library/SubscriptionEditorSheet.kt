@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubscriptionEditorSheet(
    initialGroup: SubscriptionGroup?,
    eligibleSites: List<SiteFilterOption>,
    siteLabels: Map<SiteId, String>,
    isSaving: Boolean = false,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onSave: (
        slug: String,
        label: String,
        coverage: SubscriptionCoverage,
        siteIds: Set<SiteId>,
    ) -> Unit,
) {
    val colors = LocalRavenColors.current
    val selectableSites = remember(eligibleSites, initialGroup, siteLabels) {
        val extraSiteIds = initialGroup?.subscriptions.orEmpty()
            .map { it.siteId }
            .filter { siteId -> eligibleSites.none { it.siteId == siteId } }
        eligibleSites + extraSiteIds.distinct().map { siteId ->
            SiteFilterOption(
                siteId = siteId,
                label = siteLabels[siteId] ?: siteId.value,
            )
        }
    }

    val draft = rememberSubscriptionDraft(initialGroup)
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (initialGroup == null) "添加标签订阅" else "编辑标签订阅",
        subtitle = "同一 Slug 与标签范围在多个站点聚合为一条逻辑订阅",
        modifier = Modifier.testTag("subscription_editor_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SubscriptionEditorFields(colors, initialGroup, draft)
            SubscriptionSiteOptions(
                colors, eligibleSites, selectableSites, draft.coverage, draft.selectedSiteIds, draft::toggleSite,
            )
            SubscriptionEditorButtons(
                colors = colors, initialGroup = initialGroup, isSaving = isSaving,
                errorMessage = errorMessage, onDismiss = onDismiss,
                draft = draft, canSave = draft.canSave(eligibleSites.isNotEmpty()), onSave = onSave,
            )
        }
    }
}
