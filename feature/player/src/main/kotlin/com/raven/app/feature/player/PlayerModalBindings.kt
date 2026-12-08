package com.raven.app.feature.player

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun rememberSubtitlePicker(
    onPickedSubtitle: (String, android.net.Uri) -> Unit,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    snackbarHostState: SnackbarHostState,
    scope: CoroutineScope,
): () -> Unit {
    var subtitlePickerMediaKey by rememberSaveable { mutableStateOf<String?>(null) }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetKey = subtitlePickerMediaKey
        subtitlePickerMediaKey = null
        navigator.setDocumentPickerOpen(false)
        if (uri != null && targetKey != null) onPickedSubtitle(targetKey, uri)
    }
    return {
        uiState.launchArgs?.let { args ->
            subtitlePickerMediaKey = args.compositeKey
            navigator.setDocumentPickerOpen(true)
            try {
                subtitlePicker.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                subtitlePickerMediaKey = null
                navigator.setDocumentPickerOpen(false)
                scope.launch { snackbarHostState.showSnackbar("系统文件选择器不可用") }
            }
        }
    }
}
