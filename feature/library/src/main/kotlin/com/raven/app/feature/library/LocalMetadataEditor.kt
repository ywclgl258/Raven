package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.media.storage.LocalBook
import com.raven.app.core.model.LocalMediaMetadata

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalMetadataEditor(book: LocalBook, onSave: (LocalMediaMetadata) -> Unit, onDismiss: () -> Unit) {
    val metadata = book.metadata
    var title by rememberSaveable(book.id) { mutableStateOf(metadata?.title.orEmpty()) }
    var author by rememberSaveable(book.id) { mutableStateOf(metadata?.author.orEmpty()) }
    var series by rememberSaveable(book.id) { mutableStateOf(metadata?.series.orEmpty()) }
    var language by rememberSaveable(book.id) { mutableStateOf(metadata?.language.orEmpty()) }
    var tags by rememberSaveable(book.id) { mutableStateOf(metadata?.tags.orEmpty().joinToString(", ")) }
    var cover by rememberSaveable(book.id) { mutableStateOf(metadata?.customCoverPage?.toString().orEmpty()) }
    val coverPage = cover.toIntOrNull()
    val coverValid = cover.isBlank() || (coverPage != null && coverPage in 1..book.files.size)

    RavenBottomSheet(onDismissRequest = onDismiss, title = "编辑元数据") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LibraryTextInputField(title, { title = it.take(256) }, book.title, label = "标题")
            LibraryTextInputField(author, { author = it.take(256) }, "作者名", label = "作者")
            LibraryTextInputField(series, { series = it.take(256) }, "系列名", label = "系列")
            LibraryTextInputField(language, { language = it.take(64) }, "例如 zh", label = "语言")
            LibraryTextInputField(tags, { tags = it.take(4096) }, "用逗号分隔", label = "标签")
            if (book.kind.isGallery) {
                LibraryTextInputField(
                    cover, { cover = it.filter(Char::isDigit).take(4) }, "留空使用第一页",
                    label = "封面页码（1–${book.files.size}）",
                    isError = !coverValid,
                )
            }
            RavenPrimaryButton(
                text = "保存",
                enabled = coverValid,
                onClick = {
                    onSave(
                        LocalMediaMetadata(
                            localId = book.id,
                            title = title.trim().ifEmpty { null },
                            author = author.trim().ifEmpty { null },
                            series = series.trim().ifEmpty { null },
                            language = language.trim().ifEmpty { null },
                            tags = tags.split(',', '，'),
                            customCoverPage = coverPage,
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
