package com.raven.app.core.media.reader

import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.SiteErrorReporter
import java.io.File

/** 图集页仓储的运行时选项。 */
data class GalleryPageOptions(
    val cacheRootOverride: File? = null,
    val requireAndroidImageDecoder: Boolean = true,
    val hostPacer: HostPacer? = null,
    val errorReporter: SiteErrorReporter? = null,
    val isIncognito: (SiteId?) -> Boolean = { false },
)

/** 图集页仓储的超分与缓存设施。 */
data class GalleryUpscaleSupport(
    val imageUpscaler: ImageUpscaler = NativeImageUpscalerBridge,
    val upscaleModelManager: UpscaleModelManager? = null,
    val upscaleEngineInstaller: UpscaleEngineInstaller? = null,
    val srCache: SrBitmapCache? = null,
)
