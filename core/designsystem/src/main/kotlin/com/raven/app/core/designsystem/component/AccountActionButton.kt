package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.raven.app.core.model.MediaItem

val LocalAccountAction = staticCompositionLocalOf<(MediaItem) -> (() -> Unit)?> { { null } }

@Composable
fun AccountActionButton(item: MediaItem, onDismiss: () -> Unit = {}) {
    val open = LocalAccountAction.current(item) ?: return
    RavenSecondaryButton(
        text = "原站账号操作",
        onClick = {
            onDismiss()
            open()
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
