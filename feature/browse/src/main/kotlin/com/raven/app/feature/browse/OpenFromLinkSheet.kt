package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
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
    val siteId: com.raven.app.core.model.SiteId,
    val siteLabel: String,
    val kindLabel: String,
    val link: ResolvedLink,
)

/** 供搜索页使用的纯解析函数（公开浏览请求，绝不携带任何账号凭据）。 */
fun SiteRegistry.resolveOpenLinkPreview(rawText: String): OpenLinkPreview? {
    val resolvedPair = resolveLinkFromText(rawText) ?: return null
    val (plugin, link) = resolvedPair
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

/**
 * 搜索页顶栏「从链接打开」底部弹窗：粘贴任意受支持站点的作品 / 列表链接并直达。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OpenFromLinkBottomSheet(
    onResolveLink: (String) -> OpenLinkPreview?,
    onOpenResolved: (OpenLinkPreview) -> Unit,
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
            val colors = LocalRavenColors.current
            CompactSheetTextField(
                value = inputText,
                onValueChange = {
                    inputText = it
                    attempted = false
                },
                placeholder = "https://… 或包含链接的分享文本",
                modifier = Modifier.fillMaxWidth(),
                onDone = {
                    attempted = true
                    preview?.let(onOpenResolved)
                },
            )
            OpenLinkStatus(preview, attempted)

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
