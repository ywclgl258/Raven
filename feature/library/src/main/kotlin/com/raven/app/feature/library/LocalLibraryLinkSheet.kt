package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalLinkField(
    inputText: String,
    attempted: Boolean,
    preview: ResolvedLinkPreview?,
    onInput: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    LibraryTextInputField(
        value = inputText,
        onValueChange = onInput,
        placeholder = "https://… 或包含链接的分享文本",
        singleLine = false,
        minLines = 2,
        maxLines = 4,
        imeAction = ImeAction.Go,
        onImeAction = onSubmit,
        isError = attempted && preview == null,
        supportingText = when {
            preview != null -> "已识别：${preview.siteLabel} · ${preview.kindLabel}"
            attempted -> "未能识别该链接，请确认来自受支持的站点"
            else -> null
        },
    )
}

/**
 * Single-screen "从链接打开" `RavenBottomSheet` powered by `SiteRegistry.resolveLinkFromText`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OpenFromLinkBottomSheet(
    onResolveLink: (String) -> ResolvedLinkPreview?,
    onOpenResolved: (ResolvedLinkPreview) -> Unit,
    onDismiss: () -> Unit,
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var inputText by rememberSaveable { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val preview = remember(inputText) {
        if (inputText.isBlank()) null else onResolveLink(inputText)
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "从链接打开",
        subtitle = "粘贴任意支持站点的作品页、阅读页或标签链接",
        modifier = Modifier.testTag("open_link_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LocalLinkField(inputText, attempted, preview, { inputText = it; attempted = false }, { attempted = true; preview?.let(onOpenResolved) })

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenSecondaryButton(
                    text = "粘贴剪贴板",
                    onClick = {
                        val pasted = clipboard.getText()?.text.orEmpty()
                        if (pasted.isNotBlank()) {
                            inputText = pasted
                            attempted = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                    variant = RavenSecondaryButtonVariant.Surface1,
                    maxLines = 2,
                )

                RavenPrimaryButton(
                    text = "打开链接",
                    onClick = {
                        attempted = true
                        preview?.let(onOpenResolved)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("open_link_confirm_button"),
                    enabled = inputText.isNotBlank(),
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}
