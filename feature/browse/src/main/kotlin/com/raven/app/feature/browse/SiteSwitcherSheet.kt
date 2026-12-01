package com.raven.app.feature.browse

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

/**
 * Modal bottom sheet presenting all live sites from [SiteRegistry] grouped by
 * `VIDEO / COMIC / PHOTO` plus a collapsible **常用站点 (Pinned)** section with edit/pin toggle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSwitcherSheet(
    sites: List<SiteDescriptor>,
    activeSiteId: SiteId,
    pinnedSiteIds: List<SiteId>,
    onSelectSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    startupDefaultSiteId: SiteId? = null,
    onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    dynamicSiteSorting: Boolean = true,
    onDynamicSiteSortingChange: (Boolean) -> Unit = {},
    onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    authenticatedSiteIds: Set<SiteId> = emptySet(),
    unhealthySiteIds: Set<SiteId> = emptySet(),
    safeCoverMode: Boolean = false,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    var editPinsMode by rememberSaveable { mutableStateOf(false) }
    var startupSiteMode by rememberSaveable { mutableStateOf(false) }

    RavenBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier.testTag("site_switcher_sheet"),
        title = "切换站点",
        subtitle = if (startupSiteMode) {
            "点击下方任意站点设为 APP 启动时打开的第一个站点"
        } else {
            "共 ${sites.size} 个可用站点 · 长按或编辑可置顶常用站点"
        },
        trailingAction = {
            SiteSwitcherEditButton(startupSiteMode || editPinsMode) {
                if (startupSiteMode) startupSiteMode = false else editPinsMode = !editPinsMode
            }
        },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        SiteSwitcherDrawerContent(
            sites = sites,
            activeSiteId = activeSiteId,
            pinnedSiteIds = pinnedSiteIds,
            siteOpenCounts = siteOpenCounts,
            startupDefaultSiteId = startupDefaultSiteId,
            editPinsMode = editPinsMode,
            startupSiteMode = startupSiteMode,
            dynamicSiteSorting = dynamicSiteSorting,
            onDynamicSiteSortingChange = onDynamicSiteSortingChange,
            onReorderPinnedSites = onReorderPinnedSites,
            onToggleStartupSiteMode = {
                val next = !startupSiteMode
                startupSiteMode = next
                if (next) editPinsMode = false
            },
            onSelectStartupDefaultSite = { siteId ->
                onSelectStartupDefaultSite(siteId)
                startupSiteMode = false
            },
            onSelectSite = { siteId ->
                onSelectSite(siteId)
                onDismissRequest()
            },
            onTogglePinSite = onTogglePinSite,
            authenticatedSiteIds = authenticatedSiteIds,
            unhealthySiteIds = unhealthySiteIds,
            safeCoverMode = safeCoverMode,
            onToggleSafeCoverMode = onToggleSafeCoverMode,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun SiteSwitcherEditButton(editing: Boolean, onClick: () -> Unit) {
    RavenTextButton(
        text = if (editing) "完成" else "编辑常用",
        onClick = onClick,
        modifier = Modifier.testTag("site_switcher_edit_pins_button"),
        tone = if (editing) RavenTextButtonTone.Accent else RavenTextButtonTone.Primary,
        maxLines = 2,
    )
}
