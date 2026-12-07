package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenCompactTagPill

@Composable
internal fun GalleryTagChip(
    label: String,
    namespace: String,
    isSubscribed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    RavenCompactTagPill(
        label = listOf(namespace, label).filter(String::isNotBlank).joinToString(" "),
        selected = isSubscribed,
        onClick = onClick,
        onLongClick = onLongClick,
    )
}
