@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun NovelSearchSheet(
    search: NovelSearchState,
    onQueryChange: (String) -> Unit,
    onSelectHit: (NovelSearchHit) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hideIme = {
        focusManager.clearFocus()
        keyboardController?.hide()
    }
    RavenBottomSheet(
        onDismissRequest = {
            hideIme()
            onDismiss()
        },
        title = "书内搜索",
        subtitle = "在已缓存章节与当前章节中查找",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RavenTextField(
                value = search.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                options = RavenTextFieldOptions(
                    singleLine = true,
                    placeholder = { Text("输入至少 2 个字") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { hideIme() }),
                ),
            )
            when {
                search.isSearching -> Text("正在搜索…", color = colors.inkSecondary, style = MaterialTheme.typography.bodyMedium)
                search.query.trim().length >= 2 && search.hits.isEmpty() ->
                    Text("没有找到匹配内容", color = colors.inkSecondary, style = MaterialTheme.typography.bodyMedium)
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).ravenDismissImeOnScroll(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(search.hits, key = { "${it.chapterId}:${it.blockIndex}:${it.charStart}" }) { hit ->
                        RavenGroupedRow(
                            title = hit.chapterTitle,
                            subtitle = hit.snippet,
                            showChevron = true,
                            onClick = {
                                hideIme()
                                onSelectHit(hit)
                            },
                            modifier = Modifier.padding(horizontal = 4.dp),
                            subtitleMaxLines = 3,
                        )
                    }
                }
            }
        }
    }
}
