package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenWindowWidthClass

/**
 * Canonical HarmonyOS v5.0 non-nested modal dialog (`32dp` G2 continuous corners).
 * Replaces bare `AlertDialog` across v2 modules; never nest dialogs inside dialogs.
 */
@Composable
fun RavenModalDialog(
    title: String,
    onDismissRequest: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    dismissLabel: String? = null,
    onDismiss: (() -> Unit)? = null,
    destructive: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RavenShapes.DialogShape,
            color = colors.surface2,
            border = BorderStroke(1.dp, colors.hairline),
            modifier = modifier
                .padding(horizontal = RavenSpacing.GridRow)
                .fillMaxWidth()
                .widthIn(max = 420.dp),
        ) {
            Column(
                modifier = Modifier.padding(RavenSpacing.GridRow + RavenSpacing.Inline),
                verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.inkPrimary,
                )
                if (!body.isNullOrBlank()) {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkSecondary,
                    )
                }
                content?.invoke(this)
                Spacer(Modifier.height(RavenSpacing.Tight))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline, Alignment.End),
                ) {
                    if (dismissLabel != null) {
                        RavenSecondaryButton(
                            text = dismissLabel,
                            onClick = onDismiss ?: onDismissRequest,
                        )
                    }
                    if (destructive) {
                        RavenDangerButton(text = confirmLabel, onClick = onConfirm)
                    } else {
                        RavenPrimaryButton(text = confirmLabel, onClick = onConfirm)
                    }
                }
            }
        }
    }
}

/**
 * Adaptive HarmonyOS v5.0 sheet: renders a `ModalBottomSheet` (`32dp` top G2 corners) on phone/
 * foldable widths, and a centered modal panel (`maxWidth = 560dp`) on tablet/Windows PC widths.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavenBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val widthClass = LocalRavenBreakpointSpec.current.widthClass
    val isDesktopWide = widthClass == RavenWindowWidthClass.EXPANDED ||
        widthClass == RavenWindowWidthClass.LARGE

    if (isDesktopWide) {
        Dialog(
            onDismissRequest = onDismissRequest,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                shape = RavenShapes.DialogShape,
                color = colors.surface2,
                border = BorderStroke(1.dp, colors.hairline),
                modifier = modifier
                    .padding(RavenSpacing.GridRow)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
            ) {
                SheetBody(title = title, showCloseButton = true, onDismissRequest = onDismissRequest, content = content)
            }
        }
    } else {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            shape = RavenShapes.SheetShape,
            containerColor = colors.surface2,
            contentColor = colors.inkPrimary,
            modifier = modifier,
        ) {
            SheetBody(title = title, showCloseButton = false, onDismissRequest = onDismissRequest, content = content)
        }
    }
}

@Composable
private fun SheetBody(
    title: String?,
    showCloseButton: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.GridRow + RavenSpacing.Tight)
            .padding(top = RavenSpacing.Inline, bottom = RavenSpacing.PageBottom),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        if (!title.isNullOrBlank() || showCloseButton) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title.orEmpty(),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (showCloseButton) {
                    RavenIconButton(
                        icon = RavenIcons.Close,
                        contentDescription = "Close",
                        onClick = onDismissRequest,
                    )
                }
            }
        }
        content()
    }
}
