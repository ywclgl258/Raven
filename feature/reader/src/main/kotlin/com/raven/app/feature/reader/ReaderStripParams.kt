package com.raven.app.feature.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.sitespi.WorkCommentSource

/** 条漫视口的内容、缩放与滚动状态。 */
internal data class ReaderStripContent(
    val transform: ReaderZoomState,
    val isZoomed: Boolean,
    val stripEntries: List<StripFeedEntry>,
    val appendedChapterMap: Map<String, SerialStripChapter>,
    val listState: LazyListState,
    val stripAutoScrollEnabled: Boolean,
    val nextChapter: MediaItem?,
    val colorFilter: ColorFilter?,
)

/** 条漫的交互操作和按话加载的评论来源。 */
internal data class ReaderStripActions(
    val onSingleTap: () -> Unit,
    val onRetryPage: (chapterMediaId: String, pageNumber: Int) -> Unit,
    val onRetryAppendChapter: () -> Unit,
    val chapterComments: WorkCommentSource?,
    val onMoreComments: (ReaderSheet.Comments) -> Unit,
)

/** 条漫视口的宿主环境：章节下拉、配色与画布底色。 */
internal data class ReaderStripEnvironment(
    val chapterPull: StripChapterPullConnection,
    val colors: RavenExtendedColors,
    val canvas: Color,
)
