package com.raven.app.feature.library

import com.raven.app.core.model.DownloadItem

/** 下载列表与瀑布流共用的行模型。 */
internal sealed interface DownloadSectionRow {
    data object Empty : DownloadSectionRow

    data class Header(val section: DownloadSection) : DownloadSectionRow

    data class Cards(val sectionKey: String, val items: List<DownloadItem>) : DownloadSectionRow
}

/**
 * 把 [DownloadsUiState] 折叠成待渲染的行序列。
 *
 * 列表与瀑布流两种布局共用同一套空态 / 分组 / 折叠规则，避免其中一处改动后两处漂移。
 */
internal fun downloadSectionRows(uiState: DownloadsUiState): List<DownloadSectionRow> {
    if (uiState.items.isEmpty()) return listOf(DownloadSectionRow.Empty)
    return buildList {
        uiState.sections.forEach { section ->
            if (uiState.groupMode != DownloadGroupMode.NONE) {
                add(DownloadSectionRow.Header(section))
            }
            if (!section.isCollapsed) {
                add(DownloadSectionRow.Cards(section.key, section.items))
            }
        }
    }
}
