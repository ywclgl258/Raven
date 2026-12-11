package com.raven.app.feature.browse

/**
 * 浏览网格的分页状态（视频 / 图集网格共用：发现、搜索、站点详情）。
 *
 * 只承载状态值，加载更多回调仍由调用方单独传入，避免状态与副作用混在一个对象里。
 */
internal data class BrowseGridPaging(
    val isLoadingMore: Boolean = false,
    val paginationError: String? = null,
    val hasMore: Boolean = false,
    val currentPage: Int = 1,
)
