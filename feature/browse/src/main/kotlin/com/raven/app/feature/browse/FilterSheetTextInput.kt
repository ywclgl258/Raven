package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun CompactSheetTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    onDone: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.tabular().copy(color = colors.inkPrimary),
            cursorBrush = SolidColor(colors.crimson),
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Single-screen [RavenBottomSheet] to save the current query + filters as a named [SavedSearch].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SaveSearchSheet(
    suggestedName: String,
    summary: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(suggestedName) { mutableStateOf(suggestedName) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "保存搜索方案",
        subtitle = summary,
        modifier = Modifier.testTag("save_search_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection(title = "名称") {
                CompactSheetTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "输入保存的搜索名称",
                    onDone = {
                        onSave(name)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                )
            }

            RavenButtonRow(
                secondary = { buttonModifier ->
                    RavenSecondaryButton(
                        text = "取消",
                        onClick = onDismiss,
                        modifier = buttonModifier,
                        variant = RavenSecondaryButtonVariant.Surface1,
                        maxLines = 2,
                    )
                },
                primary = { buttonModifier ->
                    RavenPrimaryButton(
                        text = "保存",
                        onClick = {
                            onSave(name)
                            onDismiss()
                        },
                        modifier = buttonModifier.testTag("save_search_confirm_button"),
                        variant = RavenPrimaryButtonVariant.Cta,
                        maxLines = 2,
                    )
                },
            )
        }
    }
}
