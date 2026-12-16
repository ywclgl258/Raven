@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenBottomSheetStyle
import com.raven.app.core.designsystem.component.RavenSheetPresentation
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.formatCookieHeader
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private suspend fun SiteAccountUiState.readCookieFile(resolver: ContentResolver, uri: Uri): String =
    withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val input = resolver.openInputStream(uri) ?: throw IOException()
        val text = readBoundedBytes(input, MAX_COOKIE_EXPORT_BYTES).toString(Charsets.UTF_8)
        formatCookieHeader(parseBrowserCookies(text, fromFile = true))
    }

@Composable
private fun CookieImportFields(uiState: SiteAccountUiState, onCookieInputChange: (String) -> Unit) {
    val alternatives = uiState.sessionAliases
    val optionalText = (uiState.optionalCookieNames - alternatives).joinToString("、")
    SettingsNoticeBanner(
        message = buildString {
            append(if (alternatives.isEmpty()) "必需字段：" else "至少一项：")
            append((uiState.requiredCookieNames + alternatives).joinToString("、"))
            if (optionalText.isNotBlank()) append("\n可选字段：$optionalText")
        },
        tone = RavenStatusTone.NEUTRAL,
    )

    SettingsTextField(
        value = uiState.cookieInput,
        onValueChange = onCookieInputChange,
        modifier = Modifier.testTag("site_account_cookie_text_field"),
        options = SettingsTextFieldOptions(
            label = "Cookie 内容",
            placeholder = "粘贴请求头或每行一条 name=value",
            isPassword = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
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
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var fileError by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        fileError = null
        onCookieInputChange("")
        scope.launch {
            try {
                val header = uiState.readCookieFile(resolver, uri)
                if (header.isEmpty()) fileError = "没有找到本站有效的 Cookie，请检查导出域名和有效期。"
                else onCookieInputChange(header)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fileError = "无法读取文件，请使用 1 MB 以内的 Netscape cookies.txt 或 JSON 导出文件。"
            } finally {
                reading = false
            }
        }
    }
    val busy = reading || uiState.isSubmitting
    RavenBottomSheet(
        onDismissRequest = { if (!uiState.isSubmitting) onDismiss() },
        presentation = RavenSheetPresentation.Center,
        style = RavenBottomSheetStyle(secure = true),
        title = "导入 ${site.displayName} Cookie",
        subtitle = "浏览器登录后，选择导出的文件或粘贴内容。仅验证并保存本站会话。",
        modifier = Modifier.testTag("site_account_cookie_import_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsSecondaryButton(
                text = if (reading) "正在筛选本站 Cookie…" else "选择 cookies.txt 或 JSON 文件",
                enabled = !busy,
                onClick = {
                    try {
                        picker.launch(arrayOf("text/*", "application/json", "application/octet-stream"))
                    } catch (_: ActivityNotFoundException) {
                        fileError = "没有可用的文件选择器，请粘贴 Cookie。"
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("site_account_cookie_file_button"),
            )
            CookieImportFields(uiState.copy(isSubmitting = busy, errorMessage = fileError ?: uiState.errorMessage)) {
                fileError = null
                onCookieInputChange(it)
            }
            CookieImportActions(uiState, !busy && uiState.cookieInput.isNotBlank(), onDismiss, onImportCookies)
        }
    }
}

@Composable
private fun CookieImportActions(uiState: SiteAccountUiState, canSubmit: Boolean, onDismiss: () -> Unit, onSubmit: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSecondaryButton(
            text = "取消",
            enabled = !uiState.isSubmitting,
            onClick = onDismiss,
            modifier = Modifier.weight(1f),
        )
        SettingsPrimaryButton(
            text = "验证并导入",
            icon = RavenIcons.Outlined.VerifiedUser,
            loading = uiState.isSubmitting,
            enabled = canSubmit,
            onClick = onSubmit,
            modifier = Modifier.weight(1f).testTag("site_account_cookie_submit_button"),
        )
    }
}
