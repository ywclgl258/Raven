package com.raven.app.feature.reader

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.theme.LocalRavenColors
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = displayPage.toString(),
                style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary,
                modifier = Modifier.widthIn(min = 40.dp),
                textAlign = TextAlign.End,
                maxLines = 1,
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
                modifier = Modifier.widthIn(min = 40.dp),
                textAlign = TextAlign.Start,
                maxLines = 1,
            )
        }
    }
}
