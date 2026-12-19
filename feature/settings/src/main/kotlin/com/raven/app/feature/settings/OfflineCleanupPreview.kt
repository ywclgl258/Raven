package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.media.download.OfflineAutoCleanup
import com.raven.app.core.model.DownloadItem
import kotlinx.coroutines.CancellationException
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineCleanupPreview(onDismiss: () -> Unit) {
    val cleanup = koinInject<OfflineAutoCleanup>()
    var records by remember { mutableStateOf<List<DownloadItem>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(cleanup) {
        try {
            records = cleanup.preview()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "自动清理预览",
        trailingAction = { RavenSheetDoneAction(text = "完成", onClick = onDismiss) },
    ) {
        val loaded = records
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RavenGroupedSection {
                RavenGroupedRow(title = when {
                    failed -> "读取下载记录失败"
                    loaded == null -> "正在检查下载记录…"
                    loaded.isEmpty() -> "没有可自动清理的下载"
                    else -> "${loaded.size} 项，预计释放 ${RavenFormatters.formatByteSize(loaded.sumOf { it.downloadedBytes })}"
                })
            }
            if (!loaded.isNullOrEmpty()) {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(loaded, key = { it.id }) {
                        RavenGroupedRow(title = it.title, value = RavenFormatters.formatByteSize(it.downloadedBytes))
                    }
                }
            }
        }
    }
}
