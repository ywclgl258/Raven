package com.raven.app.feature.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.media.storage.LocalBook
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@Composable
fun LocalLibraryScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    viewModel: LocalLibraryViewModel = koinViewModel(),
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { localLibraryActions(viewModel) }
    var removingBook by remember { mutableStateOf<LocalBook?>(null) }
    var bookActions by remember { mutableStateOf<LocalBook?>(null) }
    var editingBook by remember { mutableStateOf<LocalBook?>(null) }
    var showShelfPicker by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    val gridState = rememberLazyStaggeredGridState()
    val scrollFractionState = rememberRavenTopBarScrollFraction(gridState)
    val effectiveScrollSink = onScrollFractionChange ?: LocalLibraryHubScrollSink.current
    val latestScrollSink by rememberUpdatedState(effectiveScrollSink)
    val hasScrollSink = effectiveScrollSink != null
    LaunchedEffect(embedded, scrollFractionState, hasScrollSink) {
        if (!embedded || !hasScrollSink) return@LaunchedEffect
        snapshotFlow { scrollFractionState.value }
            .distinctUntilChanged()
            .collect { latestScrollSink?.invoke(it) }
    }
    LibraryReselectScrollEffect(gridState, enabled = embedded)
    BackHandler(enabled = uiState.selectionMode, onBack = actions.selection.clearSelection)
    val pickers = rememberImportPickers(actions)
    val scrollFractionProvider: () -> Float = remember(embedded, scrollFractionState) {
        { if (embedded) 0f else scrollFractionState.value }
    }
    LocalLibraryLayout(uiState, actions, navigator, embedded, scrollFractionProvider, modifier) { topPadding, gridModifier ->
        LocalLibraryContents(
            uiState, actions, navigator, gridState, topPadding, pickers,
            onBookActions = { bookActions = it },
            onAddToShelf = { showShelfPicker = true },
            onDeleteBatch = { showBatchDeleteConfirm = true },
            modifier = gridModifier,
        )
    }

    LocalLibraryBookDialogs(
        bookActions = bookActions,
        editingBook = editingBook,
        removingBook = removingBook,
        onBookActionsChange = { bookActions = it },
        onEditingBookChange = { editingBook = it },
        onRemovingBookChange = { removingBook = it },
        actions = actions,
    )

    LocalLibraryBatchDialogs(
        uiState = uiState,
        actions = actions,
        showBatchDeleteConfirm = showBatchDeleteConfirm,
        onDismissBatchDelete = { showBatchDeleteConfirm = false },
        showShelfPicker = showShelfPicker,
        onDismissShelfPicker = { showShelfPicker = false },
    )

}

internal data class LocalImportPickers(
    val archive: () -> Unit,
    val folder: () -> Unit,
    val video: () -> Unit,
    val novel: () -> Unit,
)

@Composable
internal fun rememberImportPickers(actions: LocalLibraryActions): LocalImportPickers {
    val archiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) actions.imports.importArchive(uri)
    }
    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) actions.imports.importDirectory(uri)
    }
    val videoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) actions.imports.importVideo(uri)
    }
    val novelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) actions.imports.importNovel(uri)
    }
    val launchArchivePicker = {
        archiveLauncher.launch(
            arrayOf(
                "application/zip",
                "application/x-cbz",
                "application/vnd.comicbook+zip",
                "application/octet-stream",
            ),
        )
    }
    return LocalImportPickers(
        archive = launchArchivePicker,
        folder = { folderLauncher.launch(null) },
        video = { videoLauncher.launch(arrayOf("video/*")) },
        novel = { novelLauncher.launch(arrayOf("application/epub+zip", "text/plain", "application/octet-stream")) },
    )
}
