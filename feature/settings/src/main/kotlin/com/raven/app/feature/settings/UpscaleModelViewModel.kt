package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import com.raven.app.core.media.reader.UpscaleEngineEntry
import com.raven.app.core.media.reader.UpscaleEngineInstaller
import com.raven.app.core.media.reader.UpscaleEngineState
import com.raven.app.core.media.reader.UpscaleModelEntry
import com.raven.app.core.media.reader.UpscaleModelManager
import com.raven.app.core.media.reader.UpscaleModelState
import kotlinx.coroutines.flow.StateFlow

internal class UpscaleModelViewModel(
    private val manager: UpscaleModelManager,
    private val engineInstaller: UpscaleEngineInstaller,
) : ViewModel() {
    val state: StateFlow<UpscaleModelState> = manager.state
    val model: UpscaleModelEntry? = manager.model?.copy(
        displayName = "QuickSRNet Small 2× + 4×",
        sizeBytes = manager.packageSizeBytes,
    )
    val engineState: StateFlow<UpscaleEngineState> = engineInstaller.state
    val engine: UpscaleEngineEntry? get() = engineInstaller.entry

    fun download() = manager.download()

    fun delete() = manager.delete()

    fun downloadEngine() = engineInstaller.download()

    fun deleteEngine() = engineInstaller.delete()
}
