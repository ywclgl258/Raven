package com.raven.app.feature.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.unit.Dp

/** 下载页的滚动位置与顶栏磨砂进度。 */
internal data class DownloadsScrollState(
    val listState: LazyListState,
    val gridState: LazyStaggeredGridState,
    val contentTopPadding: Dp,
    val effectiveSearchExpanded: Boolean,
    val scrollFractionProvider: () -> Float,
    val topBarFrostedFractionProvider: () -> Float,
    val topBarHeightPx: MutableIntState,
)
