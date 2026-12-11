package com.raven.app.feature.browse

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.MutableState
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

/**
 * 搜索页的承载对象集合。
 *
 * `SearchScreen → SearchDestination → SearchPageLayout → SearchStageContent` 是一条纵向传递链，
 * 过去每一层都要逐个透传数十个回调与布局状态。这里把回调、动作与布局态收敛成几个
 * `data class`，让每一层的参数个数保持在仓库红线阈值以内，同时保持调用顺序与行为不变。
 */

/** 搜索页的全部动作回调聚合（查询、站点、保存、分页、媒体卡片）。 */
internal data class SearchScreenActions(
    val query: SearchQueryActions,
    val sites: SearchSiteActions,
    val saved: SavedSearchActions,
    val pagination: SearchPaginationActions,
    val media: BrowseCardActions,
)

/** 与渲染无关的纯回调：链接解析、搜索教程与返回。 */
internal data class SearchScreenCallbacks(
    val onResolveLinkText: (String) -> OpenLinkPreview? = { null },
    val onOpenResolvedLink: (OpenLinkPreview) -> Unit = {},
    val onCompleteSearchTutorial: () -> Unit = {},
    val onSkipAllTutorials: () -> Unit = {},
    val onNavigateBack: (() -> Unit)? = null,
)

/** 页面外壳状态：顶部操作提示条与安全封面开关。 */
internal data class SearchScreenChrome(
    val safeCoverMode: Boolean,
    val actionMessage: BrowseActionMessage? = null,
    val onDismissActionMessage: (Long) -> Unit = {},
    val onToggleSafeCoverMode: (() -> Unit)? = null,
)

/** 搜索页布局态：覆盖层、当前站点、紧凑模式与滚动/转场控制器。 */
internal data class SearchLayoutState(
    val overlays: SearchOverlays,
    val activeSite: SiteDescriptor?,
    val siteShortNames: Map<SiteId, String>,
    val compactFilters: Boolean,
    val controlsVisible: MutableState<Boolean>,
    val resultsAtTop: MutableState<Boolean>,
    val autoHideScrollConnection: NestedScrollConnection,
    val headerEnter: EnterTransition,
    val headerExit: ExitTransition,
)

/** 发现面板（历史 / 保存的搜索 / 榜单）的展示数据。 */
internal data class SearchDiscoveryData(
    val mode: SearchMode,
    val activeSite: SiteDescriptor?,
    val searchHistory: List<SearchHistoryEntry>,
    val savedSearches: List<SavedSearch>,
    val siteShortNames: Map<SiteId, String>,
    val trendingTags: List<SearchTrendingTag>,
    val hotTagRanking: List<SearchTrendingTag>,
    val hotWorksRanking: List<MediaItem>,
    val watchProgressMap: Map<String, Float>,
    val readingProgressMap: Map<String, Float>,
)
