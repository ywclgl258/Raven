package com.raven.app.feature.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.unit.Dp

/**
 * 下载页的滚动位置与顶栏磨砂进度。
 *
 * 这 7 个入参同属「滚动 + 顶栏」这一族职责，收进一个 `data class` 后
 * `DownloadsContent` 的参数数量降到仓库红线（Composable ≤ 14）以内；
 * `data class` 的构造器被红线脚本显式豁免。
 */
internal data class DownloadsScrollState(
    val listState: LazyListState,
    val gridState: LazyStaggeredGridState,
    val contentTopPadding: Dp,
    val effectiveSearchExpanded: Boolean,
    val scrollFraction: Float,
    val topBarFrostedFraction: Float,
    val topBarHeightPx: MutableIntState,
)
