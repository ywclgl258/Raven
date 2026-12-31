@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.auth

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.raven.app.core.designsystem.component.RavenSheetCancelAction
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.component.RavenSheetPresentation
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.feature.settings.MAX_COOKIE_EXPORT_BYTES
import com.raven.app.feature.settings.SettingsNoticeBanner
import com.raven.app.feature.settings.SettingsSecondaryButton
import com.raven.app.feature.settings.SettingsTextField
import com.raven.app.feature.settings.SettingsTextFieldOptions
import com.raven.app.feature.settings.readBoundedBytes
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ChallengeManualImportSheet(
    siteDisplayName: String,
    onExtractFile: (String) -> String?,
    onSubmit: (rawCookie: String, rawUserAgent: String) -> String?,
    onDismiss: () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var cookieInput by remember { mutableStateOf("") }
    var userAgentInput by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        errorMessage = null
        scope.launch {
            try {
                val clearance = withContext(Dispatchers.IO) {
                    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                    val input = resolver.openInputStream(uri) ?: throw IOException()
                    val text = readBoundedBytes(input, MAX_COOKIE_EXPORT_BYTES).toString(Charsets.UTF_8)
                    onExtractFile(text)
                }
                if (clearance.isNullOrBlank()) {
                    errorMessage = "文件中未找到本站有效的 cf_clearance 凭证，请检查导出域名和有效期。"
                } else {
                    cookieInput = "${ChallengeSession.COOKIE_NAME}=$clearance"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: IllegalArgumentException) {
                errorMessage = invalid.message ?: "Cookie 文件格式无效，请重新导出。"
            } catch (_: Exception) {
                errorMessage = "无法读取文件，请使用 1 MB 以内的 Netscape cookies.txt 或 JSON 导出文件。"
            } finally {
                reading = false
            }
        }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        presentation = RavenSheetPresentation.Center,
        style = RavenBottomSheetStyle(secure = true),
        title = "手动导入 $siteDisplayName 验证凭证",
        subtitle = "在外部浏览器通过验证后，仅提取并保存非身份 cf_clearance 凭证与对应 UA。",
        leadingAction = {
            RavenSheetCancelAction(onClick = onDismiss)
        },
        trailingAction = {
            RavenSheetDoneAction(
                text = "保存",
                onClick = {
                    errorMessage = onSubmit(cookieInput, userAgentInput)
                },
                enabled = !reading && cookieInput.isNotBlank(),
                modifier = Modifier.testTag("challenge_manual_submit_button"),
            )
        },
        modifier = Modifier.testTag("challenge_manual_import_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsSecondaryButton(
                text = if (reading) "正在提取 cf_clearance…" else "选择 cookies.txt 或 JSON 文件",
                enabled = !reading,
                onClick = {
                    try {
                        picker.launch(arrayOf("text/*", "application/json", "application/octet-stream"))
                    } catch (_: ActivityNotFoundException) {
                        errorMessage = "没有可用的文件选择器，请直接粘贴 cf_clearance。"
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("challenge_manual_file_button"),
            )

            SettingsNoticeBanner(
                message = "仅提取 cf_clearance，会自动忽略其他账号 Cookie；若从其他浏览器导出，请同步填写其 User-Agent。",
                tone = RavenStatusTone.NEUTRAL,
            )

            SettingsTextField(
                value = cookieInput,
                onValueChange = {
                    errorMessage = null
                    cookieInput = it
                },
                modifier = Modifier.testTag("challenge_manual_cookie_field"),
                options = SettingsTextFieldOptions(
                    label = "cf_clearance 或 Cookie 内容",
                    placeholder = "粘贴 cf_clearance 值、Cookie 头或导出内容",
                    isPassword = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                    ),
                    enabled = !reading,
                ),
            )

            SettingsTextField(
                value = userAgentInput,
                onValueChange = {
                    errorMessage = null
                    userAgentInput = it
                },
                modifier = Modifier.testTag("challenge_manual_ua_field"),
                options = SettingsTextFieldOptions(
                    label = "User-Agent（选填）",
                    placeholder = "建议粘贴同一浏览器的 User-Agent，留空沿用内置 UA",
                    isPassword = false,
                    enabled = !reading,
                ),
            )

            val sheetError = errorMessage
            if (!sheetError.isNullOrBlank()) {
                SettingsNoticeBanner(
                    message = sheetError,
                    tone = RavenStatusTone.ERROR,
                )
            }
        }
    }
}
