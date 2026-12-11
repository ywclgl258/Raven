package com.raven.app.core.media.download

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.storage.StorageRootManager
import kotlinx.coroutines.CoroutineScope

/** 视频下载重试依赖的运行时设施。 */
internal data class VideoDownloadRetryDeps(
    val storage: StorageRootManager,
    val caches: DownloadCaches,
    val repository: DownloadStateRepository,
    val metadata: VideoDownloadMetadata,
    val requests: VideoDownloadRequests,
    val generationGuard: DeletionGenerationGuard,
    val scope: CoroutineScope,
    val dispatchers: AppDispatchers,
    val clockMs: () -> Long,
)
