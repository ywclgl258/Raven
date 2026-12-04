package com.raven.app.core.media.download

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Progress snapshot for cancellable multi-item batch enqueueing. */
data class BatchEnqueueProgress(
    val total: Int = 0,
    val processed: Int = 0,
    val added: Int = 0,
    val errors: List<String> = emptyList(),
    val isRunning: Boolean = false,
)

internal class BatchDownloadEnqueue(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val siteName: (SiteId) -> String,
    private val enqueue: suspend (MediaItem, String) -> Unit,
) {
    private val lock = Any()
    private var batchJob: Job? = null
    private val _progress = MutableStateFlow(BatchEnqueueProgress())
    val progress = _progress.asStateFlow()

    fun start(items: List<MediaItem>, groupName: String) {
        val job = synchronized(lock) {
            check(batchJob == null) { "已有一批作品正在加入下载，请稍候" }
            val unique = items.distinctBy { it.compositeKey }
            val running = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                for (item in unique) {
                    currentCoroutineContext().ensureActive()
                    enqueueItem(item, groupName)
                }
            }
            batchJob = running
            _progress.value = BatchEnqueueProgress(total = unique.size, isRunning = true)
            // A job cancelled before dispatch never enters its body.
            running.invokeOnCompletion {
                synchronized(lock) {
                    batchJob = null
                    _progress.update { it.copy(isRunning = false) }
                }
            }
            running
        }
        job.start()
    }

    fun cancel() {
        synchronized(lock) { batchJob?.cancel() }
    }

    private suspend fun enqueueItem(item: MediaItem, groupName: String) {
        try {
            enqueue(item, groupName)
            _progress.update { it.copy(processed = it.processed + 1, added = it.added + 1) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            RavenLog.w("DownloadBatch", "Unable to enqueue a batch item", failure)
            val error = "${siteName(item.siteId)} · ${item.title}：${failure.message ?: "添加失败"}"
            _progress.update { it.copy(processed = it.processed + 1, errors = it.errors + error) }
        }
    }
}
