package com.raven.app.feature.reader.novel

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Full-screen tap layer over the paged novel: left third steps back, right third steps forward
 * (swapped for RTL), and the middle toggles the reader chrome.
 */
@Composable
internal fun NovelPagedTapLayer(
    rtl: Boolean,
    pageCount: Int,
    stepPage: (Int) -> Unit,
    onToggleChrome: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(rtl, pageCount) {
                detectTapGestures { offset ->
                    val ratio = offset.x / size.width.coerceAtLeast(1)
                    when {
                        ratio < 0.30f -> stepPage(if (rtl) 1 else -1)
                        ratio > 0.70f -> stepPage(if (rtl) -1 else 1)
                        else -> onToggleChrome()
                    }
                }
            },
        content = content,
    )
}
