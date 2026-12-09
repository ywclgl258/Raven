@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.AudioPlaybackController
import org.koin.compose.koinInject

/**
 * DLsite 作品详情弹层：按当前音声作品的 RJ/BJ/VJ 编号实时抓取 DLsite 商品页，
 * 展示社团、CV、发售日、年龄指定、系列、作品形式、容量、标签、评分与简介，并提供浏览器打开入口。
 */
@Composable
fun DlsiteDetailSheet(
    productCode: String,
    onDismiss: () -> Unit,
) {
    val controller = koinInject<AudioPlaybackController>()
    val client = koinInject<DlsiteDetailClient>()
    val uriHandler = LocalUriHandler.current
    val colors = LocalRavenColors.current
    val playback by controller.state.collectAsStateWithLifecycle()
    val result by produceState<DlsiteLoadState>(DlsiteLoadState.Loading, productCode) {
        value = try {
            DlsiteLoadState.Loaded(client.load(productCode))
        } catch (failure: DlsiteDetailException) {
            DlsiteLoadState.Failed(failure.message ?: "DLsite 详情加载失败")
        }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = RavenSheetDetent.Large,
        opaque = true,
        title = "DLsite 作品详情",
        subtitle = "$productCode · DLsite",
        trailingAction = {
            RavenIconButton(
                onClick = { uriHandler.openUri(DlsiteWorkIds.productUrl(productCode)) },
                contentDescription = "在浏览器打开 DLsite",
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.OpenInNew,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
    ) {
        when (val state = result) {
            DlsiteLoadState.Loading -> DlsiteLoadingPane()
            is DlsiteLoadState.Failed -> DlsiteErrorPane(
                message = state.message,
                fallbackCoverUrl = playback?.coverUrl.orEmpty(),
                fallbackTitle = playback?.title.orEmpty(),
                productCode = productCode,
            )
            is DlsiteLoadState.Loaded -> DlsiteDetailContent(
                detail = state.detail,
                fallbackCoverUrl = playback?.coverUrl.orEmpty(),
            )
        }
    }
}

private sealed interface DlsiteLoadState {
    data object Loading : DlsiteLoadState
    data class Loaded(val detail: DlsiteWorkDetail) : DlsiteLoadState
    data class Failed(val message: String) : DlsiteLoadState
}

@Composable
private fun DlsiteLoadingPane() {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenCircularProgress(color = LocalRavenColors.current.crimson)
    }
}
