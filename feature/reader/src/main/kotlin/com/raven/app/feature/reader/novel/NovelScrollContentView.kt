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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RAVEN_LONGFORM_MAX_WIDTH
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.feature.reader.FlingBrakeTapGuard
import com.raven.app.feature.reader.ObserveLazyListFlingBrake
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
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
    flingGuard: FlingBrakeTapGuard? = null,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = scroll.initialBlockIndex.coerceAtLeast(0))
    if (flingGuard != null) {
        ObserveLazyListFlingBrake(listState, flingGuard)
    }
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
        item(key = "title_${content.chapterId}", contentType = "title") {
            Text(
                text = content.title,
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = fontFamily,
                color = palette.inkPrimary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        itemsIndexed(
            content.blocks,
            key = { idx, _ -> "${content.chapterId}_$idx" },
            contentType = { _, block -> block::class },
        ) { idx, block ->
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
        item(key = "footer_${content.chapterId}", contentType = "footer") {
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
    val blockCount by rememberUpdatedState(content.blocks.size)
    LaunchedEffect(content.chapterId) {
        listState.scrollToItem(initialBlockIndex.coerceIn(0, blockCount))
    }
    LaunchedEffect(seekPercentEvents, content.chapterId) {
        seekPercentEvents.collectLatest { pct ->
            val maxIdx = blockCount.coerceAtLeast(1)
            listState.scrollToItem(((pct / 100f) * maxIdx).roundToInt().coerceIn(0, maxIdx))
        }
    }
    LaunchedEffect(scrollDeltaEvents, content.chapterId) {
        scrollDeltaEvents.collectLatest { delta ->
            val next = (listState.firstVisibleItemIndex + delta * 3).coerceIn(0, blockCount)
            listState.animateScrollToItem(next)
        }
    }
    LaunchedEffect(listState, content.chapterId) {
        snapshotFlow {
            val firstIdx = listState.firstVisibleItemIndex
            val total = listState.layoutInfo.totalItemsCount.coerceAtLeast(1)
            val pct = if (!listState.canScrollForward && total > 0) 100 else {
                ((firstIdx.toFloat() / total.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            }
            (firstIdx - 1).coerceAtLeast(0) to pct
        }.distinctUntilChanged().collectLatest { (blockIndex, pct) ->
            onProgressChanged(blockIndex, pct)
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
    val density = LocalDensity.current
    val pxPerSecond = with(density) { speedDp.dp.toPx() }
    LaunchedEffect(listState, enabled, pxPerSecond) {
        var lastFrameNanos = withFrameNanos { it }
        var carry = 0f
        while (true) {
            val frameNanos = withFrameNanos { it }
            val dtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
            lastFrameNanos = frameNanos
            if (!listState.canScrollForward) break
            carry += pxPerSecond * dtSec
            val whole = carry.toInt()
            if (whole <= 0) continue
            carry -= whole
            val consumed = listState.scrollBy(whole.toFloat())
            if (consumed == 0f) break
        }
    }
}
