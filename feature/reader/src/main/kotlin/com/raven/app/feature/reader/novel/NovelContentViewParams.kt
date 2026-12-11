package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelAnnotation
import kotlinx.coroutines.flow.SharedFlow

/** 正文视图共享的批注状态：批注列表、长按选区与跳转请求。 */
internal data class NovelAnnotationState(
    val annotations: List<NovelAnnotation>,
    val annotationTarget: NovelSelection?,
    val jumpTarget: NovelJumpTarget?,
)

/** 分页视图的翻页定位与事件源。 */
internal data class NovelPagerControl(
    val initialBlockIndex: Int,
    val pageStepEvents: SharedFlow<Int>,
    val pageJumpEvents: SharedFlow<Int>,
    val pageAnimation: NovelPageAnimation = NovelPageAnimation.SLIDE,
)

/** 分页视图的回调集合。 */
internal data class NovelPagedActions(
    val onToggleChrome: () -> Unit,
    val onProgressChanged: (blockIndex: Int, percent: Int, page: Int, totalPages: Int) -> Unit,
    val onOpenImage: (String) -> Unit,
    val onPrevChapter: () -> Unit,
    val onNextChapter: () -> Unit,
    val onLongPressParagraph: ((NovelSelection) -> Unit)? = null,
    val onConsumeJump: () -> Unit = {},
    val onPageSettled: () -> Unit = {},
)

/** 滚动视图的定位、高亮与自动滚动控制。 */
internal data class NovelScrollControl(
    val initialBlockIndex: Int,
    val ttsBlockIndex: Int,
    val highlightBlockIndex: Int?,
    val autoScrollEnabled: Boolean,
    val autoScrollSpeedDp: Int,
    val seekPercentEvents: SharedFlow<Int>,
    val scrollDeltaEvents: SharedFlow<Int>,
)

/** 滚动视图的回调集合。 */
internal data class NovelScrollActions(
    val onProgressChanged: (blockIndex: Int, percent: Int) -> Unit,
    val onOpenImage: (String) -> Unit,
    val onPrevChapter: () -> Unit,
    val onNextChapter: () -> Unit,
    val onLongPressParagraph: (NovelSelection) -> Unit,
    val onConsumeJump: () -> Unit,
)
