package com.raven.app.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenShapes

/** Shared sheet content with an optical rim, optional header, and IME padding. */
@Composable
fun RavenSheetSurface(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    leadingAction: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    applySystemBarPadding: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applySystemBarPadding) Modifier.navigationBarsPadding() else Modifier)
            .imePadding(),
    ) {
        RavenPanelRim()
        if (!title.isNullOrBlank() || leadingAction != null || trailingAction != null) {
            RavenSheetHeader(title, subtitle, leadingAction, trailingAction)
        }
        Column(modifier = Modifier.fillMaxWidth().padding(contentPadding), content = content)
    }
}

@Composable
private fun RavenSheetHeader(
    title: String?,
    subtitle: String?,
    leadingAction: (@Composable () -> Unit)?,
    trailingAction: (@Composable () -> Unit)?,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(
            start = if (leadingAction != null) 8.dp else 20.dp,
            end = if (trailingAction != null) 8.dp else 20.dp,
            top = 8.dp,
            bottom = 12.dp,
        ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingAction?.invoke()
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.inkPrimary,
                    maxLines = if (subtitle.isNullOrBlank()) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingAction?.invoke()
    }
    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
}

@Composable
internal fun RavenCenteredSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    viewportHeightDp: Int,
    detent: RavenSheetDetent,
    dismissOnScrimClick: Boolean,
    dismissOnBackPress: Boolean,
    secure: Boolean = false,
    maxWidth: Dp = RavenLayout.SheetCenterMaxWidth,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val borderColor = if (LocalReduceTransparency.current) colors.outlineSubtle else colors.hairline
    val maxAvailableHeight = (viewportHeightDp - 40).coerceAtLeast(160)
    val maxHeight = (viewportHeightDp * RavenLayout.SHEET_CENTER_MAX_HEIGHT_FRACTION)
        .coerceIn(160f, maxAvailableHeight.toFloat())
        .dp
    val detentModifier = when (detent) {
        is RavenSheetDetent.Fixed -> Modifier.height(detent.height.coerceAtMost(maxHeight))
        RavenSheetDetent.Large -> Modifier.heightIn(
            min = RavenLayout.SheetCenterDefaultHeight.coerceAtMost(maxHeight),
            max = maxHeight,
        )
        RavenSheetDetent.Medium -> Modifier.heightIn(
            min = RavenLayout.SheetCenterMinHeight.coerceAtMost(maxHeight),
            max = (viewportHeightDp * RavenLayout.SHEET_MEDIUM_HEIGHT_FRACTION).dp
                .coerceAtLeast(RavenLayout.SheetCenterMinHeight)
                .coerceAtMost(maxHeight),
        )
        RavenSheetDetent.Auto -> Modifier.heightIn(max = maxHeight)
    }
    RavenPanelDialog(onDismissRequest, dismissOnScrimClick, dismissOnBackPress, secure = secure) { focusModifier ->
        Surface(
            modifier = modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = maxWidth)
                .fillMaxWidth()
                .then(detentModifier)
                .then(focusModifier)
                .border(0.75.dp, borderColor, RavenShapes.DialogShape)
                .testTag("raven_bottom_sheet"),
            shape = RavenShapes.DialogShape,
            color = colors.surface2,
            contentColor = colors.inkPrimary,
            tonalElevation = 0.dp,
            content = content,
        )
    }
}
