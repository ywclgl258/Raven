package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle

@Composable
internal fun ReaderPageSlider(
    scrub: ReaderPageScrubState,
    isRtl: Boolean,
    onJumpToPage: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    val direction = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val label = stringResource(R.string.reader_page_slider)
    val pagePosition = stringResource(R.string.reader_page_slider_position, scrub.displayPage, scrub.totalPages)
    var editing by remember(scrub.pages, scrub.totalPages) { mutableStateOf(false) }
    if (editing) {
        PageJumpEditor(scrub.pages.orEmpty(), scrub.totalPages, { editing = false }) { target ->
            if (target != scrub.currentPage) onJumpToPage(target)
        }
        return
    }
    // Reserve the widest page number so crossing 9 → 10 does not move the track under the finger.
    val widest = "${scrub.totalPages} / ${scrub.totalPages}"
    val style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Ltr)
    val widthPx = rememberTextMeasurer().measure(widest, style = style, maxLines = 1).size.width
    val triggerWidth = with(LocalDensity.current) { widthPx.toDp() } + 40.dp
    val trigger: @Composable () -> Unit = {
        PageJumpTrigger(scrub.displayPage, scrub.totalPages, triggerWidth, style) { editing = true }
    }
    val track: @Composable (Modifier) -> Unit = { modifier ->
        RavenSlider(
            value = scrub.index.toFloat(),
            onValueChange = scrub.preview,
            onValueChangeFinished = scrub.finish,
            valueRange = 0f..scrub.maxIndex.coerceAtLeast(1).toFloat(),
            enabled = scrub.maxIndex > 0,
            interactionSource = scrub.interactions,
            activeTrackColor = colors.crimson,
            inactiveTrackColor = colors.surface3,
            thumbColor = colors.inkPrimary,
            modifier = modifier.semantics {
                contentDescription = label
                stateDescription = pagePosition
            },
        )
    }
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < triggerWidth + 88.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    trigger()
                    track(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    trigger()
                    track(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PageJumpTrigger(
    currentPage: Int,
    totalPages: Int,
    width: Dp,
    style: TextStyle,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val description = stringResource(R.string.reader_jump_hint, currentPage, totalPages)
    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = width.coerceAtLeast(48.dp), minHeight = 48.dp)
            .testTag("reader_page_jump_field")
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(vertical = 6.dp)
            .background(colors.surface2, RavenShapes.PillShape)
            .border(1.dp, colors.controlStroke, RavenShapes.PillShape)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$currentPage / $totalPages",
            style = style,
            color = colors.inkPrimary,
            maxLines = 2,
        )
        Icon(RavenIcons.Outlined.Edit, contentDescription = null, Modifier.size(14.dp), colors.inkSecondary)
    }
}

@Composable
internal fun PageJumpEditor(
    pages: List<Int>,
    totalPages: Int,
    onDismiss: () -> Unit,
    onJumpToPage: (Int) -> Unit,
) {
    ReaderPositionEditor(
        count = totalPages,
        hint = "1–$totalPages",
        action = stringResource(R.string.reader_jump_confirm),
        cancel = stringResource(R.string.reader_jump_cancel),
        inputTag = "reader_page_jump_input",
        actionTag = "reader_page_jump_confirm",
        cancelTag = "reader_page_jump_cancel",
        resolve = { resolvePageJump(it, pages, totalPages) },
        preview = { stringResource(R.string.reader_page_slider_position, it, totalPages) },
        onSelect = onJumpToPage,
        onDismiss = onDismiss,
    )
}

/**
 * Parses a typed page number and resolves it to a real page in the current chapter.
 *
 * Mirrors the scrubber contract: the user types a *page number* (1-based, not an index), the
 * value must be in `1..pageCount`, and sparse offline pages snap to the nearest available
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
