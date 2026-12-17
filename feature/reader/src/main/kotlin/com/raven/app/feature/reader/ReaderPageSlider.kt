package com.raven.app.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import kotlin.math.roundToInt

@Composable
internal fun ReaderPageSlider(
    onScrubPreview: (Int) -> Unit,
    onScrubCommit: (Int) -> Unit,
    pages: List<Int>,
    currentPage: Int,
    totalPages: Int,
    maxIdx: Int,
    currentIdx: Int,
    scrubInteractions: MutableInteractionSource,
    displayPage: Int,
    isScrubbingState: MutableState<Boolean>,
    scrubIndexState: MutableIntState,
    isRtl: Boolean,
    onJumpToPage: (Int) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    var scrubIndex by scrubIndexState
    var isScrubbing by isScrubbingState
    val direction = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val label = stringResource(R.string.reader_page_slider)
    val pagePosition = stringResource(R.string.reader_page_slider_position, displayPage, totalPages)
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReaderPageJumpField(
                currentPage = displayPage,
                pages = pages,
                totalPages = totalPages,
                onJumpToPage = onJumpToPage,
            )
            RavenSlider(
                value = (if (isScrubbing) scrubIndex else currentIdx).toFloat(),
                onValueChange = { raw ->
                    val next = raw.roundToInt().coerceIn(0, maxIdx)
                    if (!isScrubbing || next != scrubIndex) {
                        isScrubbing = true
                        scrubIndex = next
                        onScrubPreview(pages.getOrElse(next) { currentPage })
                    }
                },
                onValueChangeFinished = {
                    if (!isScrubbing) return@RavenSlider
                    val target = pages.getOrElse(scrubIndex) { currentPage }
                    isScrubbing = false
                    onScrubCommit(target)
                },
                valueRange = 0f..maxIdx.coerceAtLeast(1).toFloat(),
                enabled = pages.size > 1,
                interactionSource = scrubInteractions,
                activeTrackColor = colors.crimson,
                inactiveTrackColor = colors.surface3,
                thumbColor = colors.inkPrimary,
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = label
                    stateDescription = pagePosition
                },
            )
            Text(
                text = totalPages.toString(),
                style = RavenTabularTextStyle,
                color = colors.inkSecondary,
                modifier = Modifier.widthIn(min = 28.dp),
                textAlign = TextAlign.Start,
                maxLines = 1,
            )
        }
    }
}

/**
 * Editable page-number box: the left label doubles as the current page and accepts a typed
 * 1..pageCount jump. Commits on IME Done / focus loss and snaps through [resolvePageJump], so
 * RTL, sparse offline pages and wide-page virtual halves behave exactly like the slider.
 */
@Composable
private fun ReaderPageJumpField(
    currentPage: Int,
    pages: List<Int>,
    totalPages: Int,
    onJumpToPage: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    var editing by remember { mutableStateOf(false) }
    var hasBeenFocused by remember(editing) { mutableStateOf(false) }
    var text by remember { mutableStateOf(currentPage.toString()) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val valid = resolvePageJump(text, pages, totalPages) != null
    // Keep the label in sync with external page changes only while idle: an in-progress edit must
    // never be wiped by a slider drag, swipe or auto-advance.
    LaunchedEffect(currentPage, editing) {
        if (!editing) text = currentPage.toString()
    }
    val cancel = {
        focusManager.clearFocus()
        keyboardController?.hide()
        editing = false
        text = currentPage.toString()
    }
    val commit = {
        focusManager.clearFocus()
        keyboardController?.hide()
        val target = resolvePageJump(text, pages, totalPages)
        editing = false
        if (target != null && target != currentPage) onJumpToPage(target) else text = currentPage.toString()
    }
    BackHandler(enabled = editing, onBack = cancel)
    LaunchedEffect(editing) { if (editing) focusRequester.requestFocus() }
    if (!editing) {
        ReaderPageJumpTrigger(
            currentPage = currentPage,
            colors = colors,
            onClick = { editing = true },
        )
        return
    }
    ReaderPageJumpInput(
        text = text,
        onTextChange = { raw -> text = raw.filter(Char::isDigit).take(6) },
        onCommit = commit,
        totalPages = totalPages,
        valid = valid,
        hasBeenFocused = hasBeenFocused,
        onHasBeenFocusedChange = { hasBeenFocused = it },
        focusRequester = focusRequester,
        colors = colors,
    )
}

@Composable
private fun ReaderPageJumpTrigger(
    currentPage: Int,
    colors: RavenExtendedColors,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "当前第 $currentPage 页，点击输入页码跳转" }
            .testTag("reader_page_jump_field"),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = currentPage.toString(),
            style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
            color = colors.inkPrimary,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

@Composable
private fun ReaderPageJumpInput(
    text: String,
    onTextChange: (String) -> Unit,
    onCommit: () -> Unit,
    totalPages: Int,
    valid: Boolean,
    hasBeenFocused: Boolean,
    onHasBeenFocusedChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    colors: RavenExtendedColors,
) {
    val borderColor = if (!valid && text.isNotEmpty()) colors.error else colors.controlStroke
    BasicTextField(
        value = text,
        onValueChange = onTextChange,
        singleLine = true,
        textStyle = RavenTabularTextStyle.copy(color = colors.inkPrimary, textDirection = TextDirection.Ltr),
        cursorBrush = SolidColor(colors.crimson),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onCommit() }),
        modifier = Modifier
            .width(56.dp)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .focusRequester(focusRequester)
            .background(colors.surface2, RavenShapes.ControlShape)
            .border(1.dp, borderColor, RavenShapes.ControlShape)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .onFocusChanged { state ->
                if (state.isFocused) onHasBeenFocusedChange(true) else if (hasBeenFocused) onCommit()
            }
            .testTag("reader_page_jump_input"),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.Center) {
                if (text.isEmpty()) {
                    Text("/$totalPages", style = RavenTabularTextStyle, color = colors.inkTertiary)
                }
                inner()
            }
        },
    )
    if (!valid && text.isNotEmpty()) {
        Text(
            text = "1\u2013$totalPages",
            style = RavenTabularTextStyle,
            color = colors.error,
            modifier = Modifier.widthIn(min = 40.dp),
            maxLines = 1,
        )
    }
}

/**
 * Parses a typed page number and resolves it to a real page in the current chapter.
 *
 * Mirrors the scrubber contract: the user types a *page number* (1-based, not an index), the
 * value is clamped to `1..pageCount`, and sparse offline pages snap to the nearest available
 * page exactly like the slider commit. Wide-page virtual halves are not addressable by number;
 * the jump lands on the page itself (`FULL` half), which the viewport then re-splits.
 */
internal fun resolvePageJump(raw: String, pages: List<Int>, pageCount: Int): Int? {
    val typed = raw.trim().toIntOrNull() ?: return null
    val maxPage = pageCount.coerceAtLeast(pages.maxOrNull() ?: pageCount).coerceAtLeast(1)
    if (typed !in 1..maxPage) return null
    if (pages.isEmpty()) return typed
    return nearestPageIn(pages, typed)
}

/** Whether [raw] is a valid page number for the current chapter, for live field validation. */
internal fun isPageJumpInputValid(raw: String, pages: List<Int>, pageCount: Int): Boolean =
    resolvePageJump(raw, pages, pageCount) != null
