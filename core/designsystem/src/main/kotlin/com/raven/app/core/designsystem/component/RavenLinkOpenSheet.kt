package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * 「从链接打开」弹窗骨架：标题、说明、粘贴剪贴板与确认按钮。
 *
 * 各调用方通过 [field] 注入自己的输入框、通过 [status] 注入识别状态行，
 * 因此本组件不依赖任何站点或解析类型。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavenLinkOpenSheet(
    canSubmit: Boolean,
    onPasteText: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    field: @Composable () -> Unit,
    status: @Composable () -> Unit = {},
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "从链接打开",
        subtitle = "粘贴任意支持站点的作品页、阅读页或标签链接",
        modifier = modifier.testTag("open_link_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            field()
            status()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenSecondaryButton(
                    text = "粘贴剪贴板",
                    onClick = {
                        val pasted = clipboard.getText()?.text.orEmpty()
                        if (pasted.isNotBlank()) onPasteText(pasted)
                    },
                    modifier = Modifier.weight(1f),
                    variant = RavenSecondaryButtonVariant.Surface1,
                    maxLines = 2,
                )
                RavenPrimaryButton(
                    text = "打开链接",
                    onClick = onSubmit,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("open_link_confirm_button"),
                    enabled = canSubmit,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}
