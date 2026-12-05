package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun FavoritesEmptyState(uiState: FavoritesUiState) {
    RavenEmptyState(
        title = if (uiState.totalCount == 0) "暂无收藏内容" else "没有匹配的收藏",
        message = if (uiState.totalCount == 0) {
            "收藏喜欢的作品后，可在这里跨站检索、按文件夹/标签/作者整理，并批量移入片单。"
        } else {
            "尝试清除搜索关键词，或切换分组方式。"
        },
        icon = RavenIcons.Outlined.FavoriteBorder,
    )
}
