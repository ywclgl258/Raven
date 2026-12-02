package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular

/**
 * HarmonyOS confirmation dialog for destructive or critical library actions
 * (delete download/shelf, clear history/favorites). Disables scrim dismissal when [destructive] is true.
 */
@Composable
internal fun LibraryConfirmBottomSheet(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = true,
) {
    com.raven.app.core.designsystem.component.RavenConfirmDialog(
        onDismissRequest = onDismiss,
        title = title,
        message = message,
        confirmLabel = confirmLabel,
        onConfirm = {
            onDismiss()
            onConfirm()
        },
        destructive = destructive,
    )
}

/**
 * Multi-select contextual bottom bar for batch add-to-shelf / batch delete across Library screens.
 */
@Composable
internal fun LibrarySelectionActionBar(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onAddToShelf: () -> Unit,
    modifier: Modifier = Modifier,
    onDeleteSelected: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "已选 $selectedCount 项",
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = colors.inkPrimary,
        )
        RavenTextButton(
            text = "全选",
            onClick = onSelectAll,
            size = RavenButtonSize.Small,
            tone = RavenTextButtonTone.Neutral,
        )
        Spacer(modifier = Modifier.weight(1f))
        if (onDeleteSelected != null) {
            RavenDangerButton(
                text = "移除",
                onClick = onDeleteSelected,
                enabled = selectedCount > 0,
                size = RavenButtonSize.Small,
                outlined = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                leadingIcon = RavenIcons.Outlined.DeleteOutline,
            )
        }
        RavenPrimaryButton(
            text = "加入片单",
            onClick = onAddToShelf,
            enabled = selectedCount > 0,
            size = RavenButtonSize.Small,
            variant = RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            leadingIcon = RavenIcons.Outlined.BookmarkBorder,
        )
        RavenIconButton(onClick = onClearSelection, contentDescription = "退出多选") {
            Icon(
                imageVector = RavenIcons.Outlined.Close,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
}
