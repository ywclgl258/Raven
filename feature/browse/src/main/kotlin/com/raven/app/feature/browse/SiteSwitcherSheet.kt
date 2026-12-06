package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.state.RAVEN_SITE_SWITCH_STATE_TAG
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

private enum class SiteSwitcherMode { Browse, Manage, Startup }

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
    scopeDescription: String? = null,
    scopeSelector: (@Composable () -> Unit)? = null,
) {
    var mode by rememberSaveable { mutableStateOf(SiteSwitcherMode.Browse) }
    RavenBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier.testTag("site_switcher_sheet"),
        title = stringResource(R.string.site_switcher_title),
        subtitle = when (mode) {
            SiteSwitcherMode.Browse -> scopeDescription
            SiteSwitcherMode.Manage -> stringResource(R.string.site_switcher_edit_hint)
            SiteSwitcherMode.Startup -> stringResource(R.string.site_switcher_startup_hint)
        },
        trailingAction = {
            SiteSwitcherEditButton(mode != SiteSwitcherMode.Browse) {
                mode = when (mode) {
                    SiteSwitcherMode.Browse, SiteSwitcherMode.Startup -> SiteSwitcherMode.Manage
                    SiteSwitcherMode.Manage -> SiteSwitcherMode.Browse
                }
            }
        },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth().testTag(RAVEN_SITE_SWITCH_STATE_TAG)) {
            if (mode == SiteSwitcherMode.Browse) scopeSelector?.invoke()
            SiteSwitcherDrawerContent(
                sites = sites, activeSiteId = activeSiteId, pinnedSiteIds = pinnedSiteIds,
                siteOpenCounts = siteOpenCounts, startupDefaultSiteId = startupDefaultSiteId,
                editPinsMode = mode == SiteSwitcherMode.Manage, startupSiteMode = mode == SiteSwitcherMode.Startup,
                dynamicSiteSorting = dynamicSiteSorting, onDynamicSiteSortingChange = onDynamicSiteSortingChange,
                onReorderPinnedSites = onReorderPinnedSites,
                onToggleStartupSiteMode = {
                    mode = if (mode == SiteSwitcherMode.Startup) SiteSwitcherMode.Manage else SiteSwitcherMode.Startup
                },
                onSelectStartupDefaultSite = { siteId ->
                    onSelectStartupDefaultSite(siteId)
                    mode = SiteSwitcherMode.Manage
                },
                onSelectSite = { siteId -> onSelectSite(siteId); onDismissRequest() },
                onTogglePinSite = onTogglePinSite, authenticatedSiteIds = authenticatedSiteIds,
                unhealthySiteIds = unhealthySiteIds, safeCoverMode = safeCoverMode,
                onToggleSafeCoverMode = onToggleSafeCoverMode,
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun SiteSwitcherEditButton(editing: Boolean, onClick: () -> Unit) {
    RavenTextButton(
        text = stringResource(if (editing) R.string.site_switcher_done else R.string.site_switcher_manage),
        onClick = onClick,
        modifier = Modifier.testTag("site_switcher_edit_pins_button"),
        tone = if (editing) RavenTextButtonTone.Accent else RavenTextButtonTone.Neutral,
        maxLines = 2,
    )
}
