package com.raven.app.feature.browse

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.raven.app.core.designsystem.component.RavenLinkOpenSheet
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteRegistry

@Composable
internal fun OpenLinkStatus(
    preview: OpenLinkPreview?,
    attempted: Boolean,
) {
    val colors = LocalRavenColors.current
    Text(
        text = when {
            preview != null -> "已识别：${preview.siteLabel} · ${preview.kindLabel}"
            attempted -> "未能识别该链接，请确认来自受支持的站点"
            else -> "识别后按作品类型直达播放器、阅读器或站点列表"
        },
        style = MaterialTheme.typography.bodySmall,
        color = when {
            preview != null -> colors.success
            attempted -> colors.error
            else -> colors.inkTertiary
        },
    )
}

/** 搜索页「从链接打开」的识别预览：站点 + 链接类型 + 原始解析结果。 */
data class OpenLinkPreview(
    val siteId: SiteId,
    val siteLabel: String,
    val kindLabel: String,
    val link: ResolvedLink,
)

/** 供搜索页使用的纯解析函数（公开浏览请求，绝不携带任何账号凭据）。 */
fun SiteRegistry.resolveOpenLinkPreview(rawText: String): OpenLinkPreview? {
    val (plugin, link) = resolveLinkFromText(rawText) ?: return null
    val kindLabel = when (link) {
        is ResolvedLink.Video -> "视频"
        is ResolvedLink.Audio -> "音声"
        is ResolvedLink.Gallery -> if (link.pageIndex != null) "图集 · 第 ${link.pageIndex} 页" else "漫画 / 图集"
        is ResolvedLink.Feed -> "站点列表 / 标签"
        is ResolvedLink.Directory -> "站点目录"
        is ResolvedLink.Novel -> if (link.chapterId != null) "轻小说 · 章节" else "轻小说"
    }
    return OpenLinkPreview(
        siteId = plugin.id,
        siteLabel = plugin.descriptor.displayName,
        kindLabel = kindLabel,
        link = link,
    )
}

internal fun BrowseNavigator.openResolvedLink(preview: OpenLinkPreview) =
    openResolvedLink(preview.link, fallbackTitle = preview.siteLabel)

/** 搜索页顶栏「从链接打开」底部弹窗：粘贴任意受支持站点的作品 / 列表链接并直达。 */
@Composable
internal fun OpenFromLinkBottomSheet(
    onResolveLink: (String) -> OpenLinkPreview?,
    onOpenResolved: (OpenLinkPreview) -> Unit,
    onDismiss: () -> Unit,
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val preview = remember(inputText) {
        if (inputText.isBlank()) null else onResolveLink(inputText)
    }
    val dismiss = {
        focusManager.clearFocus()
        keyboardController?.hide()
        onDismiss()
    }
    val submit: () -> Unit = {
        attempted = true
        preview?.let {
            focusManager.clearFocus()
            keyboardController?.hide()
            onOpenResolved(it)
        }
    }
    RavenLinkOpenSheet(
        canSubmit = inputText.isNotBlank(),
        onPasteText = { pasted ->
            inputText = pasted
            attempted = true
        },
        onSubmit = submit,
        onDismiss = dismiss,
        field = {
            CompactSheetTextField(
                value = inputText,
                onValueChange = {
                    inputText = it
                    attempted = false
                },
                placeholder = "https://… 或包含链接的分享文本",
                modifier = Modifier.fillMaxWidth(),
                onDone = submit,
            )
        },
        status = { OpenLinkStatus(preview, attempted) },
    )
}
