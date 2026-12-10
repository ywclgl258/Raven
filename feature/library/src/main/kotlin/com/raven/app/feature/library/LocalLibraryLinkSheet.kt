package com.raven.app.feature.library

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import com.raven.app.core.designsystem.component.RavenLinkOpenSheet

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
 * Single-screen "从链接打开" sheet powered by `SiteRegistry.resolveLinkFromText`.
 */
@Composable
internal fun OpenFromLinkBottomSheet(
    onResolveLink: (String) -> ResolvedLinkPreview?,
    onOpenResolved: (ResolvedLinkPreview) -> Unit,
    onDismiss: () -> Unit,
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    val preview = remember(inputText) {
        if (inputText.isBlank()) null else onResolveLink(inputText)
    }
    val submit: () -> Unit = {
        attempted = true
        preview?.let(onOpenResolved)
    }
    RavenLinkOpenSheet(
        canSubmit = inputText.isNotBlank(),
        onPasteText = { pasted ->
            inputText = pasted
            attempted = true
        },
        onSubmit = submit,
        onDismiss = onDismiss,
        field = {
            LocalLinkField(
                inputText = inputText,
                attempted = attempted,
                preview = preview,
                onInput = {
                    inputText = it
                    attempted = false
                },
                onSubmit = submit,
            )
        },
    )
}
