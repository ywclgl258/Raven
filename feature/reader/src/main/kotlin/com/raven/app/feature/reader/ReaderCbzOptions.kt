package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderCbzOptions(
    onDismiss: () -> Unit,
    uiState: ReaderUiState,
    onExportCbz: (rawRangeOrNull: String?) -> Unit,
    cbzRangeAll: Boolean,
    cbzRangeInput: String,
    cbzValidationError: String?,
    onRangeInput: (String) -> Unit,
    onRangeAll: (Boolean) -> Unit,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RavenFilterChip(
                label = "整本 (${uiState.totalPages} 页)",
                selected = cbzRangeAll,
                onClick = { onRangeAll(true) },
            )
            RavenFilterChip(
                label = "自定义选页",
                selected = !cbzRangeAll,
                onClick = { onRangeAll(false) },
            )
        }
        AnimatedVisibility(
            visible = !cbzRangeAll,
            enter = if (motionReduced) EnterTransition.None else expandVertically(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeIn(tween(120)),
            exit = if (motionReduced) ExitTransition.None else shrinkVertically(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeOut(tween(100)),
        ) {
            RavenTextField(
                value = cbzRangeInput,
                onValueChange = onRangeInput,
                label = { Text("页码范围") },
                placeholder = { Text("例如：1, 3, 5-8") },
                singleLine = true,
                isError = cbzValidationError != null,
                supportingText = cbzValidationError?.let { err ->
                    { Text(text = err, color = colors.error) }
                },
                shape = RavenShapes.ControlShape,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        RavenPrimaryButton(
            text = if (cbzRangeAll) "立即导出整本 CBZ" else "导出选定页码 CBZ",
            onClick = {
                onDismiss()
                onExportCbz(if (cbzRangeAll) null else cbzRangeInput)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !uiState.isExporting && (cbzRangeAll || cbzValidationError == null),
            variant = RavenPrimaryButtonVariant.Cta,
            maxLines = 2,
        )
    }
}
