package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteId

@Composable
internal fun NovelContentBlockView(
    block: NovelContentBlock,
    textOverride: String?,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    isTtsActive: Boolean,
    isHighlighted: Boolean = false,
    siteId: SiteId,
    onOpenImage: (String) -> Unit,
    fontFamily: FontFamily = FontFamily.Default,
    annotations: List<NovelAnnotation> = emptyList(),
    selection: NovelSelection? = null,
    onLongPressParagraph: ((NovelSelection) -> Unit)? = null,
    charOffset: Int = 0,
    blockIndex: Int = 0,
) {
    val colors = LocalRavenColors.current
    when (block) {
        is NovelContentBlock.Paragraph -> {
            val paragraph = remember(block.text, typography.paragraphIndentChars) {
                buildNovelFormattedParagraph(block.text, typography.paragraphIndentChars)
            }
            val rendered = textOverride?.takeIf { it.isNotEmpty() } ?: paragraph.text
            if (rendered.isEmpty()) return
            val text = remember(paragraph, annotations, selection, fontFamily, rendered) {
                if (textOverride.isNullOrEmpty()) {
                    buildNovelParagraph(
                        paragraph = paragraph, annotations = annotations,
                        highlightColor = { novelHighlightColor(it.color, colors) },
                        selection = selection, selectionColor = colors.crimson.copy(alpha = 0.30f),
                    )
                } else {
                    buildNovelSliceParagraph(
                        sliceText = rendered, sliceOffset = charOffset, paragraph = paragraph,
                        annotations = annotations,
                        highlightColor = { novelHighlightColor(it.color, colors) },
                        selection = selection, selectionColor = colors.crimson.copy(alpha = 0.30f),
                    )
                }
            }
            NovelParagraphText(
                text = text,
                fontFamily = fontFamily,
                fontSizeSp = typography.fontSizeSp,
                lineHeight = typography.lineHeight,
                ink = palette.inkPrimary,
                emphasized = isTtsActive || isHighlighted,
                colors = colors,
                onLongPress = onLongPressParagraph?.let { callback ->
                    { renderedOffset: Int ->
                        val slice = textOverride?.takeIf { it.isNotEmpty() }
                        val base = slice?.let { charOffset } ?: 0
                        val mark = if (slice == null && annotations.any { it.isBookmark() }) NOVEL_BOOKMARK_MARK.length else 0
                        callback(
                            novelSelectionFromRendered(
                                raw = block.text, paragraph = paragraph, blockIndex = blockIndex,
                                renderedStart = renderedOffset + base, renderedEnd = renderedOffset + base,
                                bookmarkMarkLength = mark,
                            ),
                        )
                    }
                },
            )
        }
        is NovelContentBlock.Image -> RavenImage(
            url = block.url,
            siteId = siteId,
            contentScale = ContentScale.Fit,
            contentDescription = "章节插图",
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp)
                .clickable(onClickLabel = "放大查看") { onOpenImage(block.url) },
        )
    }
}

/** Paragraph text with optional long-press capture; the layout result maps the tap to a char offset. */
@Composable
private fun NovelParagraphText(
    text: AnnotatedString,
    fontFamily: FontFamily,
    fontSizeSp: Int,
    lineHeight: Float,
    ink: Color,
    emphasized: Boolean,
    colors: com.raven.app.core.designsystem.theme.RavenExtendedColors,
    onLongPress: ((Int) -> Unit)?,
) {
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val currentLongPress by rememberUpdatedState(onLongPress)
    // 普通点击交给阅读器切换菜单或翻页，只有长按标注才消费手势。
    val gesture = if (onLongPress == null) Modifier else Modifier.pointerInput(text) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val offset = layoutResult?.getOffsetForPosition(held.position) ?: return@awaitEachGesture
            currentLongPress?.invoke(offset)
            waitForUpOrCancellation()?.consume()
        }
    }
    val paragraph = Modifier.fillMaxWidth().testTag("novel_paragraph")
    Text(
        text = text,
        fontFamily = fontFamily,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * lineHeight).sp,
        color = ink,
        onTextLayout = { layoutResult = it },
        modifier = if (emphasized) {
            paragraph.clip(RavenShapes.ControlShape)
                .background(colors.crimson.copy(alpha = 0.16f)).padding(horizontal = 6.dp, vertical = 2.dp).then(gesture)
        } else {
            paragraph.then(gesture)
        },
    )
}
