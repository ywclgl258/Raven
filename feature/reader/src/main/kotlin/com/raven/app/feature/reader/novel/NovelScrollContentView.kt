package com.raven.app.feature.reader.novel

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RAVEN_LONGFORM_MAX_WIDTH
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.model.NovelChapterContent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NovelScrollContentView(
    content: NovelChapterContent,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    fontFamily: FontFamily,
    annotationState: NovelAnnotationState,
    scroll: NovelScrollControl,
    actions: NovelScrollActions,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = scroll.initialBlockIndex.coerceAtLeast(0))
    NovelScrollEffects(listState, content, scroll.initialBlockIndex, scroll.seekPercentEvents, scroll.scrollDeltaEvents, actions.onProgressChanged)
    NovelAutoScrollEffect(listState, scroll.autoScrollEnabled, scroll.autoScrollSpeedDp)
    NovelScrollJumpEffect(listState, annotationState.jumpTarget, actions.onConsumeJump)
    val stableInsets = WindowInsets.statusBarsIgnoringVisibility
        .union(WindowInsets.navigationBarsIgnoringVisibility)
        .union(WindowInsets.displayCutout)
        .asPaddingValues()

    // v4.0: long-form reading copy caps its line measure at 65ch on wide screens.
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = RAVEN_LONGFORM_MAX_WIDTH)
                .fillMaxWidth(),
        contentPadding = PaddingValues(
            start = typography.horizontalMarginDp.dp,
            end = typography.horizontalMarginDp.dp,
            top = stableInsets.calculateTopPadding() + 48.dp,
            bottom = stableInsets.calculateBottomPadding() + 56.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(typography.paragraphSpacingDp.dp),
    ) {
        item(key = "title_${content.chapterId}") {
            Text(
                text = content.title,
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = fontFamily,
                color = palette.inkPrimary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        itemsIndexed(content.blocks, key = { idx, _ -> "${content.chapterId}_$idx" }) { idx, block ->
            NovelContentBlockView(
                block, null, typography, palette,
                isTtsActive = idx == scroll.ttsBlockIndex,
                isHighlighted = idx == scroll.highlightBlockIndex,
                siteId = content.siteId, onOpenImage = actions.onOpenImage,
                fontFamily = fontFamily,
                annotations = annotationState.annotations.forBlock(idx),
                selection = annotationState.annotationTarget?.takeIf { it.blockIndex == idx },
                onLongPressParagraph = actions.onLongPressParagraph,
                blockIndex = idx,
            )
        }
        item(key = "footer_${content.chapterId}") {
            NovelChapterFooterNav(onPrevChapter = actions.onPrevChapter, onNextChapter = actions.onNextChapter)
        }
    }
    }
}

/** Scrolls to a block requested from the annotation list, once per [NovelJumpTarget.token]. */
@Composable
private fun NovelScrollJumpEffect(listState: LazyListState, target: NovelJumpTarget?, onConsume: () -> Unit) {
    LaunchedEffect(target?.token) {
        val jump = target ?: return@LaunchedEffect
        listState.animateScrollToItem(jump.blockIndex.coerceAtLeast(0))
        onConsume()
    }
}

@Composable
private fun NovelScrollEffects(
    listState: LazyListState,
    content: NovelChapterContent,
    initialBlockIndex: Int,
    seekPercentEvents: SharedFlow<Int>,
    scrollDeltaEvents: SharedFlow<Int>,
    onProgressChanged: (Int, Int) -> Unit,
) {
    LaunchedEffect(content.chapterId) {
        listState.scrollToItem(initialBlockIndex.coerceIn(0, content.blocks.size))
    }
    LaunchedEffect(seekPercentEvents, content.chapterId) {
        seekPercentEvents.collectLatest { pct ->
            val maxIdx = content.blocks.size.coerceAtLeast(1)
            listState.scrollToItem(((pct / 100f) * maxIdx).roundToInt().coerceIn(0, maxIdx))
        }
    }
    LaunchedEffect(scrollDeltaEvents) {
        scrollDeltaEvents.collectLatest { delta ->
            val next = (listState.firstVisibleItemIndex + delta * 3).coerceIn(0, content.blocks.size)
            listState.animateScrollToItem(next)
        }
    }
    LaunchedEffect(listState, content.chapterId) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.layoutInfo }.collectLatest { (firstIdx, info) ->
            val total = info.totalItemsCount.coerceAtLeast(1)
            val pct = if (!listState.canScrollForward && total > 0) 100 else {
                ((firstIdx.toFloat() / total.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            }
            onProgressChanged((firstIdx - 1).coerceAtLeast(0), pct)
        }
    }
}

@Composable
private fun NovelChapterFooterNav(onPrevChapter: () -> Unit, onNextChapter: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 36.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RavenSecondaryButton(text = "上一章", onClick = onPrevChapter, modifier = Modifier.weight(1f))
        RavenSecondaryButton(text = "下一章", onClick = onNextChapter, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun NovelAutoScrollEffect(listState: LazyListState, enabled: Boolean, speedDp: Int) {
    if (!enabled || speedDp <= 0) return
    LaunchedEffect(enabled, speedDp) {
        var carry = 0f
        while (true) {
            kotlinx.coroutines.delay(AUTO_SCROLL_FRAME_MS)
            if (!listState.canScrollForward) break
            carry += speedDp / (1_000f / AUTO_SCROLL_FRAME_MS)
            val whole = carry.toInt()
            if (whole <= 0) continue
            carry -= whole
            val consumed = listState.scrollBy(whole.toFloat())
            if (consumed == 0f) break
        }
    }
}

private const val AUTO_SCROLL_FRAME_MS: Long = 16L
