package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.abs

/** Comic page-turn animation. Ids match the persisted `reader_preferences.page_animation` values. */
enum class ReaderPageAnimation(val id: String, val label: String) {
    SLIDE("SLIDE", "滑动"),
    FADE("FADE", "淡入淡出"),
    NONE("NONE", "无动画"),
    ;

    companion object {
        fun fromId(raw: String?): ReaderPageAnimation =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SLIDE
    }
}

/**
 * Wraps one pager page with the requested turn animation:
 * - [ReaderPageAnimation.SLIDE] keeps the native pager drag offset (pages track the finger).
 * - [ReaderPageAnimation.FADE] pins pages and cross-fades by drag progress.
 * - [ReaderPageAnimation.NONE] pins pages and shows only the settled page (instant swap).
 *
 * Pager state and prefetch are untouched; only the per-page `graphicsLayer` changes.
 */
@Composable
internal fun ComicPagedPage(
    pagerState: PagerState,
    pageIndex: Int,
    animation: ReaderPageAnimation,
    content: @Composable BoxScope.() -> Unit,
) {
    if (animation == ReaderPageAnimation.SLIDE) {
        Box(modifier = Modifier.fillMaxSize(), content = content)
        return
    }
    val crossfade = animation == ReaderPageAnimation.FADE
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val offset = (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
                translationX = offset * size.width
                alpha = if (crossfade) (1f - abs(offset)).coerceIn(0f, 1f)
                else if (pageIndex == pagerState.currentPage) 1f else 0f
            },
        content = content,
    )
}
