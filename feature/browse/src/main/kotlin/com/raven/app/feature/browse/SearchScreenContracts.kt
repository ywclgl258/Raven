package com.raven.app.feature.browse

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import com.raven.app.core.model.SiteDescriptor

/** 搜索页从 SearchScreen 到 SearchStageContent 共用的动作与布局状态。 */

/** 搜索页的全部动作回调聚合（查询、站点、保存、分页、媒体卡片）。 */
@Immutable
internal data class SearchScreenActions(
    val query: SearchQueryActions,
    val tags: SearchTagActions,
    val sites: SearchSiteActions,
    val saved: SavedSearchActions,
    val pagination: SearchPaginationActions,
    val media: BrowseCardActions,
)

/** 与渲染无关的纯回调：链接解析、搜索教程与返回。 */
@Immutable
internal data class SearchScreenCallbacks(
    val onResolveLinkText: (String) -> OpenLinkPreview? = { null },
    val onOpenResolvedLink: (OpenLinkPreview) -> Unit = {},
    val onCompleteSearchTutorial: () -> Unit = {},
    val onSkipAllTutorials: () -> Unit = {},
    val onNavigateBack: (() -> Unit)? = null,
)

/** 页面外壳状态：顶部操作提示条与安全封面开关。 */
@Immutable
internal data class SearchScreenChrome(
    val safeCoverMode: Boolean,
    val actionMessage: BrowseActionMessage? = null,
    val onDismissActionMessage: (Long) -> Unit = {},
    val onToggleSafeCoverMode: (() -> Unit)? = null,
)

/** 搜索页布局态：覆盖层、当前站点与滚动/转场控制器。 */
internal data class SearchLayoutState(
    val overlays: SearchOverlays,
    val activeSite: SiteDescriptor?,
    val controlsVisible: MutableState<Boolean>,
    val autoHideScrollConnection: NestedScrollConnection,
    val headerEnter: EnterTransition,
    val headerExit: ExitTransition,
) {
    fun editQuery() {
        controlsVisible.value = true
        overlays.queryFocusRequested = true
    }
}
