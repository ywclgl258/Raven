package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteId
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun SubscriptionEditorFields(
    colors: RavenExtendedColors,
    initialGroup: SubscriptionGroup?,
    draft: SubscriptionEditorDraft,
) {
    RavenTextField(
        value = draft.slug,
        onValueChange = draft::updateSlug,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subscription_slug_field"),
        options = RavenTextFieldOptions(
            label = { Text("标签 Slug") },
            placeholder = { Text("例如 cyberpunk") },
            singleLine = true,
            enabled = initialGroup == null,
            readOnly = initialGroup != null,
            supportingText = if (initialGroup != null) {
                { Text("Slug 创建后不可修改") }
            } else {
                null
            },
        ),
    )

    RavenTextField(
        value = draft.label,
        onValueChange = draft::updateLabel,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subscription_label_field"),
        options = RavenTextFieldOptions(
            label = { Text("显示名称") },
            placeholder = { Text("留空则使用 Slug") },
            singleLine = true,
        ),
    )

    Text(
        text = "订阅范围",
        style = MaterialTheme.typography.labelLarge,
        color = colors.inkPrimary,
    )
    RavenFilterChipRow(
        items = SubscriptionCoverage.entries,
        selectedItem = draft.coverage,
        labelProvider = { it.label },
        onItemSelected = draft::selectCoverage,
        keyProvider = { it.name },
        contentPadding = PaddingValues(0.dp),
    )
}

@Composable
internal fun SubscriptionEditorButtons(
    colors: RavenExtendedColors,
    initialGroup: SubscriptionGroup?,
    draft: SubscriptionEditorDraft,
    isSaving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    canSave: Boolean,
    onSave: (String, String, SubscriptionCoverage, Set<SiteId>) -> Unit,
) {
    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

    if (!errorMessage.isNullOrBlank()) {
        Text(
            text = errorMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.error,
            modifier = Modifier.fillMaxWidth().testTag("subscription_editor_error"),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenSecondaryButton(
            text = "取消",
            onClick = onDismiss,
            enabled = !isSaving,
            modifier = Modifier.weight(1f),
        )
        RavenPrimaryButton(
            text = if (initialGroup == null) "添加订阅" else "保存修改",
            onClick = {
                onSave(
                    draft.slug.trim(),
                    draft.label.trim(),
                    draft.coverage,
                    if (draft.coverage == SubscriptionCoverage.ALL) emptySet() else draft.selectedSiteIds,
                )
            },
            enabled = canSave && !isSaving,
            loading = isSaving,
            leadingIcon = if (initialGroup == null) RavenIcons.Outlined.Add else RavenIcons.Outlined.Edit,
            modifier = Modifier
                .weight(1f)
                .testTag("subscription_save_button"),
        )
    }
}
