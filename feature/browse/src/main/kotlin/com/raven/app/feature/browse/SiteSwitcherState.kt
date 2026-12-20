package com.raven.app.feature.browse

import androidx.compose.runtime.Immutable
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

/** 站点切换器状态：站点集合、置顶、启动默认站、排序与封面模式。 */
data class SiteSwitcherState(
    val sites: List<SiteDescriptor>,
    val activeSiteId: SiteId,
    val pinnedSiteIds: List<SiteId> = emptyList(),
    val siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    val startupDefaultSiteId: SiteId? = null,
    val dynamicSiteSorting: Boolean = true,
    val authenticatedSiteIds: Set<SiteId> = emptySet(),
    val unhealthySiteIds: Set<SiteId> = emptySet(),
    val safeCoverMode: Boolean = false,
)

/** 站点切换器动作：选站、置顶、启动默认站、排序与封面模式。 */
@Immutable
data class SiteSwitcherActions(
    val onSelectSite: (SiteId) -> Unit = {},
    val onTogglePinSite: (SiteId) -> Unit = {},
    val onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    val onDynamicSiteSortingChange: (Boolean) -> Unit = {},
    val onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    val onToggleSafeCoverMode: (() -> Unit)? = null,
    val onWarmCandidateSites: (List<SiteDescriptor>) -> Unit = {},
)
