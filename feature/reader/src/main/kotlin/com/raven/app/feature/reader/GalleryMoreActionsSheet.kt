package com.raven.app.feature.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryMoreActionsSheet(
    uiState: GalleryDetailUiState,
    item: MediaItem,
    inCustomShelf: Boolean,
    shelfInPrimaryBar: Boolean,
    watchLaterInPrimaryBar: Boolean,
    exportInPrimaryBar: Boolean,
    hasCrossSiteCandidate: Boolean,
    onToggleWatchLater: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onFindSameWork: () -> Unit,
    onExportCbz: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val webUrl = item.url.takeIf { !uiState.isLocal && UrlSanitizer.isSafeHttpUrl(it, allowHttp = true) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    RavenBottomSheet(onDismissRequest = onDismiss, title = "更多操作") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("gallery_more_actions_sheet"),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            GalleryMoreOrganizeSection(
                uiState = uiState,
                item = item,
                inCustomShelf = inCustomShelf,
                shelfInPrimaryBar = shelfInPrimaryBar,
                watchLaterInPrimaryBar = watchLaterInPrimaryBar,
                onToggleWatchLater = onToggleWatchLater,
                onToggleLike = onToggleLike,
                onOpenShelfPicker = onOpenShelfPicker,
                onDismiss = onDismiss,
            )
            GalleryMoreToolsSection(
                uiState = uiState,
                exportInPrimaryBar = exportInPrimaryBar,
                hasCrossSiteCandidate = hasCrossSiteCandidate,
                webUrl = webUrl,
                onExportCbz = onExportCbz,
                onFindSameWork = onFindSameWork,
                onShare = {
                    val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, listOfNotNull(item.title, webUrl).joinToString("\n"))
                    launchExternalIntent(context, Intent.createChooser(share, null)) {
                        scope.launch { snackbar.showSnackbar("没有可用的应用") }
                    }
                    onDismiss()
                },
                onOpenBrowser = {
                    if (webUrl != null) {
                        launchExternalIntent(context, Intent(Intent.ACTION_VIEW, webUrl.toUri())) {
                            scope.launch { snackbar.showSnackbar("没有可用的应用") }
                        }
                    }
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
            if (snackbar.currentSnackbarData != null) {
                RavenSnackbarHost(snackbar, applySafeDrawingInsets = false)
            }
        }
    }
}

@Composable
private fun GalleryMoreOrganizeSection(
    uiState: GalleryDetailUiState,
    item: MediaItem,
    inCustomShelf: Boolean,
    shelfInPrimaryBar: Boolean,
    watchLaterInPrimaryBar: Boolean,
    onToggleWatchLater: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "整理与互动") {
        var needsDivider = false
        if (!shelfInPrimaryBar) {
            RavenGroupedRow(
                title = if (inCustomShelf) "已入片单" else "加入片单",
                icon = if (inCustomShelf) RavenIcons.AutoMirrored.PlaylistAddCheck else RavenIcons.AutoMirrored.PlaylistAdd,
                iconTint = if (inCustomShelf) colors.crimson else colors.inkPrimary,
                onClick = { onDismiss(); onOpenShelfPicker() },
                modifier = Modifier.testTag(ReaderTestTags.GALLERY_ACTION_SHELF_PICKER),
            )
            needsDivider = true
        }
        if (item.kind.isVideo && !watchLaterInPrimaryBar) {
            if (needsDivider) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = if (uiState.isInWatchLater) "已加入稍后看" else "稍后看",
                icon = if (uiState.isInWatchLater) RavenIcons.Outlined.Check else RavenIcons.Outlined.WatchLater,
                iconTint = if (uiState.isInWatchLater) colors.crimson else colors.inkPrimary,
                onClick = { onDismiss(); onToggleWatchLater() },
            )
            needsDivider = true
        }
        if (needsDivider) RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = if (uiState.isLiked) "已点赞" else "点赞",
            icon = if (uiState.isLiked) RavenIcons.Filled.ThumbUp else RavenIcons.Outlined.ThumbUp,
            iconTint = if (uiState.isLiked) colors.crimson else colors.inkPrimary,
            trailingContent = if (uiState.isLiked) {
                { Icon(RavenIcons.Outlined.Check, contentDescription = null, tint = colors.crimson) }
            } else null,
            onClick = { onDismiss(); onToggleLike() },
            modifier = Modifier.testTag("gallery_action_like"),
        )
    }
}

@Composable
private fun GalleryMoreToolsSection(
    uiState: GalleryDetailUiState,
    exportInPrimaryBar: Boolean,
    hasCrossSiteCandidate: Boolean,
    webUrl: String?,
    onExportCbz: () -> Unit,
    onFindSameWork: () -> Unit,
    onShare: () -> Unit,
    onOpenBrowser: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "离线与外部分享") {
        var needsDivider = false
        if (!exportInPrimaryBar) {
            RavenGroupedRow(
                title = "导出 CBZ",
                icon = RavenIcons.Outlined.Archive,
                enabled = !uiState.isExporting,
                onClick = { onDismiss(); onExportCbz() },
            )
            needsDivider = true
        }
        if (hasCrossSiteCandidate) {
            if (needsDivider) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "跨站搜同作",
                icon = RavenIcons.Outlined.TravelExplore,
                onClick = { onDismiss(); onFindSameWork() },
                modifier = Modifier.testTag(ReaderTestTags.GALLERY_ACTION_FIND_SAME_WORK),
            )
            needsDivider = true
        }
        if (needsDivider) RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "分享",
            icon = RavenIcons.Outlined.Share,
            onClick = onShare,
        )
        if (webUrl != null) {
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "浏览器打开",
                icon = RavenIcons.Outlined.OpenInBrowser,
                iconTint = colors.inkPrimary,
                onClick = onOpenBrowser,
            )
        }
    }
}

private fun launchExternalIntent(context: Context, intent: Intent, onFailure: () -> Unit) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onFailure()
    }
}
