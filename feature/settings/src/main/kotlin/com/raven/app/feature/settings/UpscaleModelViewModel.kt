package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import com.raven.app.core.media.reader.UpscaleModelEntry
import com.raven.app.core.media.reader.UpscaleModelManager
import com.raven.app.core.media.reader.UpscaleModelState
import kotlinx.coroutines.flow.StateFlow

internal class UpscaleModelViewModel(
    private val manager: UpscaleModelManager,
) : ViewModel() {
    val state: StateFlow<UpscaleModelState> = manager.state
    val model: UpscaleModelEntry? get() = manager.model

    fun download() = manager.download()

    fun delete() = manager.delete()
}
