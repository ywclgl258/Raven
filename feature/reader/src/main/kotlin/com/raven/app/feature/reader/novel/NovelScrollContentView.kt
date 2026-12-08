package com.raven.app.feature.reader.novel

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.NovelChapterContent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

@Composable
internal fun NovelScrollContentView(
    content: NovelChapterContent,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    fontFamily: FontFamily,
    initialBlockIndex: Int,
    ttsBlockIndex: Int,
    highlightBlockIndex: Int?,
    annotations: List<NovelAnnotation>,
    annotationTarget: NovelSelection?,
    jumpTarget: NovelJumpTarget?,
    autoScrollEnabled: Boolean,
    autoScrollSpeedDp: Int,
    seekPercentEvents: SharedFlow<Int>,
    scrollDeltaEvents: SharedFlow<Int>,
    onProgressChanged: (blockIndex: Int, percent: Int) -> Unit,
    onOpenImage: (String) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onLongPressParagraph: (NovelSelection) -> Unit,
    onConsumeJump: () -> Unit,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialBlockIndex.coerceAtLeast(0))
    NovelScrollEffects(listState, content, initialBlockIndex, seekPercentEvents, scrollDeltaEvents, onProgressChanged)
    NovelAutoScrollEffect(listState, autoScrollEnabled, autoScrollSpeedDp)
    NovelScrollJumpEffect(listState, jumpTarget, onConsumeJump)

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = typography.horizontalMarginDp.dp, vertical = 72.dp),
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
                isTtsActive = idx == ttsBlockIndex,
                isHighlighted = idx == highlightBlockIndex,
                siteId = content.siteId, onOpenImage = onOpenImage,
                fontFamily = fontFamily,
                annotations = annotations.forBlock(idx),
                selection = annotationTarget?.takeIf { it.blockIndex == idx },
                onLongPressParagraph = onLongPressParagraph,
                blockIndex = idx,
            )
        }
        item(key = "footer_${content.chapterId}") {
            NovelChapterFooterNav(onPrevChapter = onPrevChapter, onNextChapter = onNextChapter)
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
