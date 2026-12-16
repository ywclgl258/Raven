package com.raven.app.feature.browse

import androidx.compose.runtime.Immutable
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort

/** SiteFeed 屏幕动作：排序、语言、订阅与信息流翻页。 */
@Immutable
data class SiteFeedActions(
    val onSelectSection: (String) -> Unit = {},
    val onSelectSort: (FeedSort) -> Unit = {},
    val onSelectLanguage: (ComicLanguage) -> Unit = {},
    val onToggleSubscribe: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onLoadNextPage: () -> Unit = {},
    val onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit = { _, _ -> },
)
