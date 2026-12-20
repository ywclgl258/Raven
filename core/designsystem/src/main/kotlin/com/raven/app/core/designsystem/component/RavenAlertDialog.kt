package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenContinuousRoundedShape
import com.raven.app.core.designsystem.theme.RavenShapes

private val AlertIconBadgeShape = RavenContinuousRoundedShape(RavenShapes.CardRadius)

/** Modal for critical notices, prerequisite warnings, and high-risk confirmations. */
@Composable
fun RavenAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    dismissLabel: String? = null,
    onDismiss: (() -> Unit)? = null,
    destructive: Boolean = false,
    confirmLoading: Boolean = false,
    confirmEnabled: Boolean = true,
    dismissOnScrimClick: Boolean = !destructive,
    icon: ImageVector? = null,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val scrollState = rememberScrollState()

    RavenDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        dismissOnScrimClick = dismissOnScrimClick && !confirmLoading,
        dismissOnBackPress = !confirmLoading,
    ) {
        if (icon != null) {
            RavenAlertIcon(
                icon = icon,
                tint = if (destructive) colors.error else colors.crimson,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        val alignment = if (icon != null) TextAlign.Center else TextAlign.Start
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                textAlign = alignment,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
            )
            if (message.isNotBlank()) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                    textAlign = alignment,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            extraContent?.invoke(this)
        }
        RavenAlertActions(
            confirmLabel = confirmLabel,
            onConfirm = onConfirm,
            dismissLabel = dismissLabel,
            onDismiss = onDismiss ?: onDismissRequest,
            destructive = destructive,
            confirmLoading = confirmLoading,
            confirmEnabled = confirmEnabled,
        )
    }
}

@Composable
private fun RavenAlertIcon(icon: ImageVector, tint: Color, modifier: Modifier) {
    Box(
        modifier = modifier
            .size(50.dp)
            .clip(AlertIconBadgeShape)
            .background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.22f), tint.copy(alpha = 0.10f))), AlertIconBadgeShape)
            .border(
                width = 0.6.dp,
                brush = Brush.verticalGradient(listOf(tint.copy(alpha = 0.44f), tint.copy(alpha = 0.16f))),
                shape = AlertIconBadgeShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun RavenAlertActions(
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String?,
    onDismiss: () -> Unit,
    destructive: Boolean,
    confirmLoading: Boolean,
    confirmEnabled: Boolean,
) {
    val buttons: List<@Composable (Modifier) -> Unit> = buildList {
        if (!dismissLabel.isNullOrBlank()) {
            add { buttonModifier ->
                RavenSecondaryButton(
                    text = dismissLabel,
                    onClick = onDismiss,
                    enabled = !confirmLoading,
                    modifier = buttonModifier,
                )
            }
        }
        add { buttonModifier ->
            if (destructive) {
                RavenDangerButton(
                    text = confirmLabel,
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                    loading = confirmLoading,
                    modifier = buttonModifier,
                )
            } else {
                RavenPrimaryButton(
                    text = confirmLabel,
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                    loading = confirmLoading,
                    modifier = buttonModifier,
                )
            }
        }
    }
    RavenButtonRow(buttons = buttons)
}

/** Two-button confirmation dialog with an optional destructive action. */
@Composable
fun RavenConfirmDialog(
    onDismissRequest: () -> Unit,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    cancelLabel: String = "取消",
    onCancel: () -> Unit = onDismissRequest,
    destructive: Boolean = false,
    confirmLoading: Boolean = false,
    confirmEnabled: Boolean = true,
    dismissOnScrimClick: Boolean = !destructive,
    icon: ImageVector? = null,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    RavenAlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        message = message,
        confirmLabel = confirmLabel,
        onConfirm = onConfirm,
        modifier = modifier,
        dismissLabel = cancelLabel,
        onDismiss = onCancel,
        destructive = destructive,
        confirmLoading = confirmLoading,
        confirmEnabled = confirmEnabled,
        dismissOnScrimClick = dismissOnScrimClick,
        icon = icon,
        extraContent = extraContent,
    )
}
