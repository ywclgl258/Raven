@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun LanQrImportForm(
    uiState: LanSyncUiState,
    onDismiss: () -> Unit,
    onSelectImage: () -> Unit,
    qrUriInput: String,
    isDecodingQrImage: Boolean,
    qrRememberChecked: Boolean,
    onQrInput: (String) -> Unit,
    onRememberQr: (Boolean) -> Unit,
    onSubmitQr: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = { if (!isDecodingQrImage) onDismiss() },
        title = "二维码配对连接",
        subtitle = "从相册选择对端二维码图片，或粘贴扫码得到的 raven-lan://v1 链接",
        modifier = Modifier.testTag("lan_sync_qr_import_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsPrimaryButton(
                text = if (isDecodingQrImage) "正在离线识别二维码…" else "从相册 / 截图识别二维码",
                icon = RavenIcons.Outlined.ImageSearch,
                loading = isDecodingQrImage,
                enabled = !isDecodingQrImage && !uiState.isBusy,
                onClick = onSelectImage,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lan_sync_qr_pick_image_button"),
            )
            SettingsTextField(
                value = qrUriInput,
                onValueChange = onQrInput,
                label = "或粘贴配对链接",
                placeholder = "raven-lan://v1?host=192.168.1.20&port=45874&pin=123456&fp=...",
                enabled = !isDecodingQrImage && !uiState.isBusy,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.testTag("lan_sync_qr_uri_input"),
            )
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "记住此设备",
                    subtitle = "配对成功后自动记住指纹，下次免码同步",
                    checked = qrRememberChecked,
                    onCheckedChange = onRememberQr,
                )
            }
            SettingsPrimaryButton(
                text = "解析并${uiState.selectedSyncMode.displayLabel}",
                icon = RavenIcons.Outlined.QrCodeScanner,
                enabled = qrUriInput.isNotBlank() && !isDecodingQrImage && !uiState.isBusy,
                onClick = onSubmitQr,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lan_sync_qr_submit_button"),
            )
        }
    }
}

@Composable
internal fun LanQrImportSheet(
    uiState: LanSyncUiState,
    onQrPairSync: (String, Boolean) -> Boolean,
    onReportQrError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var qrUriInput by rememberSaveable { mutableStateOf("") }
    var qrRememberChecked by rememberSaveable { mutableStateOf(true) }
    var isDecodingQrImage by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isDecodingQrImage = true
        scope.launch {
            val text = withContext(Dispatchers.IO) { decodeQrFromImageUri(context, uri) }
            isDecodingQrImage = false
            if (text.isNullOrBlank()) onReportQrError("未能在所选图片中识别到有效的局域网配对二维码，请重试或手动输入 IP 与配对码")
            else {
                qrUriInput = text
                if (onQrPairSync(text, qrRememberChecked)) onDismiss()
            }
        }
    }
    LanQrImportForm(
        uiState = uiState, onDismiss = onDismiss,
        onSelectImage = {
            runCatching { picker.launch(arrayOf("image/*")) }.onFailure {
                onReportQrError("无法打开系统图片选择器，请改用粘贴配对链接或手动输入")
            }
        },
        qrUriInput = qrUriInput, isDecodingQrImage = isDecodingQrImage, qrRememberChecked = qrRememberChecked,
        onQrInput = { qrUriInput = it }, onRememberQr = { qrRememberChecked = it },
        onSubmitQr = { if (onQrPairSync(qrUriInput, qrRememberChecked)) onDismiss() },
    )
}

private fun decodeQrFromImageUri(context: Context, uri: Uri): String? = runCatching {
    val resolver = context.applicationContext.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    var sampleSize = 1
    while (maxDim / sampleSize > 1024) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        ?: return null
    try {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        LanSyncQrCodec.decodeFromArgbPixels(pixels, width, height)
    } finally {
        bitmap.recycle()
    }
}.getOrNull()
