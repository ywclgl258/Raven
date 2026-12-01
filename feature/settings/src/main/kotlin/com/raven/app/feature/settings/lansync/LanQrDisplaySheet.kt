@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsSecondaryButton
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun LanQrDisplaySheet(
    uiState: LanSyncUiState,
    onRegeneratePin: () -> Unit,
    colors: RavenExtendedColors,
    onDismiss: () -> Unit,
    localQrUri: String,
) {
    val qrMatrix = remember(localQrUri) { LanSyncQrCodec.encodeToMatrix(localQrUri, preferredSize = 256) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "本机一次性配对二维码",
        subtitle = "仅含局域网地址、一次性 6 位配对码与设备指纹，绝不含任何 Cookie 或永久凭据",
        modifier = Modifier.testTag("lan_sync_qr_display_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (qrMatrix != null) {
                Box(
                    modifier = Modifier
                        .clip(RavenShapes.CardShape)
                        .background(Color.White)
                        .padding(14.dp)
                        .testTag("lan_sync_qr_canvas"),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.size(216.dp)) {
                        val cellSize = size.width / qrMatrix.size.toFloat()
                        for (y in 0 until qrMatrix.size) {
                            for (x in 0 until qrMatrix.size) {
                                if (qrMatrix.isDark(x, y)) {
                                    drawRect(
                                        color = Color.Black,
                                        topLeft = Offset(x * cellSize, y * cellSize),
                                        size = Size(cellSize + 0.5f, cellSize + 0.5f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Text(
                text = "配对码：${formatPinDisplay(uiState.pairingPin)} · 指纹：${uiState.localFingerprint}",
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.inkPrimary,
            )
            Text(
                text = uiState.localAddresses.firstOrNull()?.let { "$it:${uiState.listeningPort}" }.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsSecondaryButton(
                    text = "刷新配对码",
                    icon = RavenIcons.Outlined.Refresh,
                    onClick = onRegeneratePin,
                    modifier = Modifier.weight(1f),
                )
                SettingsPrimaryButton(
                    text = "关闭",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
