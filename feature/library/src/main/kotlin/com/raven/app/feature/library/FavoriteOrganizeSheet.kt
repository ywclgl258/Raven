package com.raven.app.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.TagRef

/** Assign favorites to folders (many-to-many). For a single work also edits custom tags and author. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteOrganizeSheet(
    items: List<FavoriteItem>,
    folders: List<FavoriteFolderSummary>,
    foldersByKey: Map<String, Set<String>>,
    currentAuthor: String,
    currentTags: List<TagRef>,
    onApplyFolders: (Set<String>) -> Unit,
    onApplyAuthor: (String) -> Unit,
    onApplyTags: (List<String>) -> Unit,
    onManageFolders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val single = items.size == 1
    val initialFolders = remember(items, foldersByKey) {
        items.firstOrNull()?.let { foldersByKey[favoriteKey(it)].orEmpty() }.orEmpty()
    }
    var selected by remember { mutableStateOf(initialFolders) }
    val initialTags = remember(items, currentTags) { formatWorkTags(currentTags) }
    val initialAuthor = remember(items, currentAuthor) { currentAuthor }
    var tags by remember { mutableStateOf(initialTags) }
    var author by remember { mutableStateOf(initialAuthor) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (single) "整理收藏" else "批量整理 ${items.size} 项",
        subtitle = if (single) "可同时放入多个文件夹" else "批量模式仅设置文件夹；标签与作者请选择单个作品",
    ) {
        FavoriteFolderHeader(onManageFolders)
        FavoriteFolderChecklist(folders, selected) { id ->
            selected = if (id in selected) selected - id else selected + id
        }
        if (single) {
            FavoriteMetadataInputs(
                tags = tags, onTagsChange = { tags = it },
                author = author, onAuthorChange = { author = it },
            )
        }
        RavenTextButton(
            text = "保存",
            onClick = {
                onApplyFolders(selected)
                if (single) {
                    if (tags != initialTags) onApplyTags(parseOrganizeTags(tags))
                    if (author != initialAuthor) onApplyAuthor(author.trim())
                }
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
    }
}

@Composable
private fun FavoriteFolderHeader(onManageFolders: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("文件夹", color = LocalRavenColors.current.inkPrimary, fontWeight = FontWeight.SemiBold)
        RavenTextButton(text = "管理", onClick = onManageFolders)
    }
}

@Composable
private fun FavoriteFolderChecklist(
    folders: List<FavoriteFolderSummary>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        items(folders, key = { it.id }) { folder ->
            val checked = folder.id in selected
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onToggle(folder.id) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (checked) RavenIcons.Outlined.CheckCircle else RavenIcons.Outlined.RadioButtonUnchecked,
                    null, tint = LocalRavenColors.current.crimson, modifier = Modifier.size(20.dp),
                )
                Text(folder.name, color = LocalRavenColors.current.inkPrimary, modifier = Modifier.padding(start = 8.dp).weight(1f))
            }
        }
    }
}

@Composable
private fun FavoriteMetadataInputs(
    tags: String,
    onTagsChange: (String) -> Unit,
    author: String,
    onAuthorChange: (String) -> Unit,
) {
    Text("作品标签", color = LocalRavenColors.current.inkPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
    LibraryTextInputField(
        value = tags,
        onValueChange = onTagsChange,
        placeholder = "用逗号分隔，留空恢复站点标签",
        supportingText = "自定义标签会用于标签分组、筛选与本地搜索",
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
    Text("作者标签", color = LocalRavenColors.current.inkPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
    LibraryTextInputField(
        value = author,
        onValueChange = onAuthorChange,
        placeholder = "设置作者（留空恢复站点默认）",
        supportingText = "自定义作者优先于站点标签，并影响分组与搜索",
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
}

private fun parseOrganizeTags(raw: String): List<String> =
    raw.split(',', '，').map(String::trim).filter(String::isNotEmpty)
