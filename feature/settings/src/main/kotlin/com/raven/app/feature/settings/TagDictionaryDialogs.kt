package com.raven.app.feature.settings

import com.raven.app.core.database.model.TagDictionaryStats
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.model.TagTranslationEntry

@Composable
internal fun ConfirmDictionaryClear(
    onClearCommunityCache: () -> Unit,
    stats: TagDictionaryStats,
    onDismiss: () -> Unit,
) {
    com.raven.app.core.designsystem.component.RavenConfirmDialog(
        onDismissRequest = { onDismiss() },
        title = "清空社区词库缓存？",
        message = "将移除本地缓存的 ${stats.communityCount} 条 EhTagTranslation 译名，可随时重新同步。",
        confirmLabel = "确认清空",
        destructive = true,
        onConfirm = {
            onDismiss()
            onClearCommunityCache()
        },
        modifier = Modifier.testTag("tag_dictionary_clear_sheet"),
    )
}

@Composable
internal fun ConfirmTranslationDelete(
    onDeleteCustomTranslation: (TagTranslationEntry) -> Unit,
    target: TagTranslationEntry,
    onDismiss: () -> Unit,
) {
    com.raven.app.core.designsystem.component.RavenConfirmDialog(
        onDismissRequest = { onDismiss() },
        title = "删除自定义译名？",
        message = "将移除「${target.qualifiedSlug} → ${target.chineseName}」，恢复为社区词库或内置词典译名。",
        confirmLabel = "确认删除",
        destructive = true,
        onConfirm = {
            onDismiss()
            onDeleteCustomTranslation(target)
        },
        modifier = Modifier.testTag("tag_dictionary_delete_confirm_dialog"),
    )
}

@Composable
internal fun TranslationEditor(
    onSaveCustomTranslation: (String, String, String, TagTranslationEntry?) -> Unit,
    editingEntry: TagTranslationEntry?,
    onCloseEditor: () -> Unit,
    onDeleteEntry: (TagTranslationEntry) -> Unit,
) {
    CustomTagTranslationEditorSheet(
        editing = editingEntry,
        onDismiss = onCloseEditor,
        onSave = { rawSlug, namespace, chineseName ->
            onSaveCustomTranslation(rawSlug, chineseName, namespace, editingEntry)
            onCloseEditor()
        },
        onDelete = editingEntry?.let { entry ->
            {
                onCloseEditor()
                onDeleteEntry(entry)
            }
        },
    )
}
