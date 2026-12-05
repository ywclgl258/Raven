package com.raven.app.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FavoriteItem

/** Manage user folders: create, rename, delete, reorder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteFolderManagerSheet(
    folders: List<FavoriteFolderSummary>,
    onCreate: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "管理文件夹") {
        LibraryTextInputField(
            value = name,
            onValueChange = { name = it },
            placeholder = "新建文件夹名称",
            onImeAction = { if (name.isNotBlank()) { onCreate(name.trim()); name = "" } },
            modifier = Modifier.fillMaxWidth(),
        )
        RavenTextButton(
            text = "创建文件夹",
            onClick = { if (name.isNotBlank()) { onCreate(name.trim()); name = "" } },
            enabled = name.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            items(folders, key = { it.id }) { folder ->
                FolderManagerRow(
                    folder = folder,
                    canUp = folder != folders.firstOrNull(),
                    canDown = folder != folders.lastOrNull(),
                    onRename = { onRename(folder.id, it) },
                    onDelete = { onDelete(folder.id) },
                    onMove = { delta ->
                        val ids = folders.map { it.id }.toMutableList()
                        val from = ids.indexOf(folder.id)
                        val to = (from + delta).coerceIn(0, ids.lastIndex)
                        if (from != to) { ids.removeAt(from); ids.add(to, folder.id); onReorder(ids) }
                    },
                )
            }
        }
    }
}

@Composable
private fun FolderManagerRow(
    folder: FavoriteFolderSummary,
    canUp: Boolean,
    canDown: Boolean,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    var editing by remember { mutableStateOf<String?>(null) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RavenIcons.Outlined.Folder, null, tint = colors.crimson, modifier = Modifier.size(20.dp))
        if (editing == null) {
            Text(folder.name, color = colors.inkPrimary, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 8.dp))
            Text("${folder.count}", color = colors.inkTertiary)
        } else {
            LibraryTextInputField(
                value = editing.orEmpty(),
                onValueChange = { editing = it },
                placeholder = "文件夹名称",
                onImeAction = { editing?.takeIf { it.isNotBlank() }?.let { onRename(it.trim()); editing = null } },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
        }
        RavenIconButton(icon = RavenIcons.Outlined.Edit, contentDescription = "重命名", onClick = { editing = folder.name })
        RavenIconButton(icon = RavenIcons.Outlined.KeyboardArrowUp, contentDescription = "上移", onClick = { onMove(-1) }, enabled = canUp)
        RavenIconButton(icon = RavenIcons.Outlined.SwapVert, contentDescription = "下移", onClick = { onMove(1) }, enabled = canDown)
        RavenIconButton(icon = RavenIcons.Outlined.Delete, contentDescription = "删除", onClick = onDelete)
    }
}

/** Assign favorites to folders (many-to-many) and edit the author tag override. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteOrganizeSheet(
    items: List<FavoriteItem>,
    folders: List<FavoriteFolderSummary>,
    foldersByKey: Map<String, Set<String>>,
    currentAuthor: String,
    onApplyFolders: (Set<String>) -> Unit,
    onApplyAuthor: (String) -> Unit,
    onManageFolders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = remember(items, foldersByKey) {
        if (items.isEmpty()) emptySet()
        else items.first().let { foldersByKey[favoriteKey(it)].orEmpty() }
    }
    var selected by remember { mutableStateOf(initial) }
    var author by remember { mutableStateOf(currentAuthor) }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "整理收藏", subtitle = "可同时放入多个文件夹") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("文件夹", color = LocalRavenColors.current.inkPrimary, fontWeight = FontWeight.SemiBold)
            RavenTextButton(text = "管理", onClick = onManageFolders)
        }
        LazyColumn(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            items(folders, key = { it.id }) { folder ->
                val checked = folder.id in selected
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        selected = if (checked) selected - folder.id else selected + folder.id
                    }.padding(vertical = 8.dp),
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
        Text("作者标签", color = LocalRavenColors.current.inkPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
        LibraryTextInputField(
            value = author,
            onValueChange = { author = it },
            placeholder = "设置作者（留空恢复站点默认）",
            supportingText = "自定义作者优先于站点标签，并影响分组与搜索",
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        RavenTextButton(
            text = "保存",
            onClick = { onApplyFolders(selected); onApplyAuthor(author.trim()); onDismiss() },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
    }
}

/** All favorites overlays (dialogs + organize + folder manager) in one place. */
@Composable
internal fun FavoritesOverlays(
    uiState: FavoritesUiState,
    viewModel: FavoritesViewModel,
    shelfPickerTargets: List<FavoriteItem>?,
    showBulkRemoveConfirm: Boolean,
    showClearConfirm: Boolean,
    organizeTargets: List<FavoriteItem>?,
    showFolderManager: Boolean,
    onDismissBulkRemove: () -> Unit,
    onDismissShelfPicker: () -> Unit,
    onDismissClear: () -> Unit,
    onDismissOrganize: () -> Unit,
    onDismissFolderManager: () -> Unit,
    onOpenFolderManager: () -> Unit,
) {
    val visibleTargets = shelfPickerTargets?.filter { favorite -> uiState.items.any { it.compositeKey == favorite.compositeKey } }
    FavoriteConfirmationDialogs(
        uiState, viewModel, showBulkRemoveConfirm, visibleTargets?.takeIf { it.isNotEmpty() }, showClearConfirm,
        onDismissBulkRemove, onDismissShelfPicker, onDismissClear,
    )
    organizeTargets?.takeIf { it.isNotEmpty() }?.let { targets ->
        FavoriteOrganizeSheet(
            items = targets,
            folders = uiState.folders,
            foldersByKey = uiState.foldersByKey,
            currentAuthor = uiState.effectiveAuthors[favoriteKey(targets.first())].orEmpty().joinToString(" / "),
            onApplyFolders = { viewModel.setFoldersForItems(targets, it) },
            onApplyAuthor = { viewModel.setAuthorOverride(targets.first(), it) },
            onManageFolders = onOpenFolderManager,
            onDismiss = onDismissOrganize,
        )
    }
    if (showFolderManager) {
        FavoriteFolderManagerSheet(
            folders = uiState.folders,
            onCreate = viewModel::createFolder,
            onRename = viewModel::renameFolder,
            onDelete = viewModel::deleteFolder,
            onReorder = viewModel::reorderFolders,
            onDismiss = onDismissFolderManager,
        )
    }
}
