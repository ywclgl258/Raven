@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun CookieImportFields(uiState: SiteAccountUiState, onCookieInputChange: (String) -> Unit) {
    val requiredText = uiState.requiredCookieNames.joinToString("、")
    val optionalText = uiState.optionalCookieNames.joinToString("、")
    SettingsNoticeBanner(
        message = buildString {
            append("必需字段：$requiredText")
            if (optionalText.isNotBlank()) append("\n可选字段：$optionalText")
            append("\n支持标准 Cookie 请求头（分号分隔）或每行一条 name=value。")
        },
        tone = RavenStatusTone.NEUTRAL,
    )

    val cookiePlaceholder = (uiState.requiredCookieNames + uiState.optionalCookieNames)
        .distinct()
        .takeIf { it.isNotEmpty() }
        ?.joinToString("; ") { "$it=..." }
        ?: "cookie_name=..."
    SettingsTextField(
        value = uiState.cookieInput,
        onValueChange = onCookieInputChange,
        modifier = Modifier.testTag("site_account_cookie_text_field"),
        options = SettingsTextFieldOptions(
            label = "Cookie 内容",
            placeholder = cookiePlaceholder,
            singleLine = false,
            minLines = 3,
            maxLines = 6,
            enabled = !uiState.isSubmitting,
        ),
    )

    val sheetError = uiState.errorMessage
    if (!sheetError.isNullOrBlank()) {
        SettingsNoticeBanner(
            message = sheetError,
            tone = RavenStatusTone.ERROR,
        )
    }

}

@Composable
internal fun AccountCookieImport(
    uiState: SiteAccountUiState,
    onCookieInputChange: (String) -> Unit,
    onImportCookies: () -> Unit,
    site: SiteDescriptor,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = { if (!uiState.isSubmitting) onDismiss() },
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = "手动导入 ${site.displayName} Cookie",
        subtitle = "将先联网验证本站访问权限，确认有效后才加密保存",
        modifier = Modifier.testTag("site_account_cookie_import_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CookieImportFields(uiState, onCookieInputChange)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsSecondaryButton(
                    text = "取消",
                    enabled = !uiState.isSubmitting,
                    onClick = { onDismiss() },
                    modifier = Modifier.weight(1f),
                )
                SettingsPrimaryButton(
                    text = "验证并导入",
                    icon = RavenIcons.Outlined.VerifiedUser,
                    loading = uiState.isSubmitting,
                    enabled = uiState.cookieInput.isNotBlank(),
                    onClick = {
                        onImportCookies()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("site_account_cookie_submit_button"),
                )
            }
        }
    }
}
