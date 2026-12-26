package com.raven.app.feature.library

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors

/** Single-download editor for local custom work tags and author override. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadMetadataEditorSheet(
    state: DownloadMetadataEditorState,
    onSave: (tags: String, author: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var tags by remember(state.item.id) { mutableStateOf(state.tags) }
    var author by remember(state.item.id) { mutableStateOf(state.author) }
    var hydrated by remember(state.item.id) { mutableStateOf(!state.isLoading) }
    LaunchedEffect(state.item.id, state.isLoading) {
        if (!hydrated && !state.isLoading) {
            tags = state.tags
            author = state.author
            hydrated = true
        }
    }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "编辑标签与作者",
        subtitle = state.item.title,
    ) {
        Text(
            "作品标签",
            color = LocalRavenColors.current.inkPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        LibraryTextInputField(
            value = tags,
            onValueChange = { tags = it },
            placeholder = "用逗号分隔，留空恢复站点标签",
            supportingText = "自定义标签会用于标签筛选与本地搜索",
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        Text(
            "作者标签",
            color = LocalRavenColors.current.inkPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 12.dp),
        )
        LibraryTextInputField(
            value = author,
            onValueChange = { author = it },
            placeholder = "设置作者（留空恢复站点默认）",
            supportingText = "自定义作者优先于站点标签",
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        RavenTextButton(
            text = if (state.isLoading) "读取中…" else "保存",
            onClick = { onSave(tags, author) },
            enabled = !state.isLoading,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
    }
}
