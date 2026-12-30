package com.raven.app

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.MainThread
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.raven.app.core.database.DefaultStartup
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.theme.RavenTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.workmanager.factory.KoinWorkerFactory

internal enum class StartupPhase { NEW, WAITING, UNAVAILABLE, READY }

/** Called on the main thread. SQLite, Koin, workers and the preference timeout
 * must not start while the other engine owns the directory. */
internal class DefaultAppStartup(
    private val scope: CoroutineScope,
    private val acquire: () -> DefaultStartup,
    private val initialize: () -> Unit,
) {
    private val mutablePhase = MutableStateFlow(StartupPhase.NEW)
    val phase = mutablePhase.asStateFlow()
    val ready get() = phase.value == StartupPhase.READY

    @MainThread
    fun start() {
        if (ready || phase.value == StartupPhase.WAITING) return
        resume(acquire())
    }

    private fun resume(result: DefaultStartup) {
        when (result) {
            is DefaultStartup.Granted -> {
                try {
                    initialize()
                    // Keep access between SQLite handles, until the graph's scope ends.
                    scope.coroutineContext.job.invokeOnCompletion { result.close() }
                    mutablePhase.value = StartupPhase.READY
                } catch (failure: Throwable) {
                    result.close()
                    throw failure
                }
            }
            is DefaultStartup.Waiting -> {
                mutablePhase.value = StartupPhase.WAITING
                scope.launch {
                    delay(result.retryAfterMillis)
                    var pending: DefaultStartup? = null
                    try {
                        withContext(Dispatchers.IO) { pending = acquire() }
                        val next = checkNotNull(pending)
                        pending = null
                        resume(next)
                    } finally {
                        // Cancellation can race the return from the IO dispatcher.
                        (pending as? DefaultStartup.Granted)?.close()
                    }
                }
            }
            DefaultStartup.Unavailable -> mutablePhase.value = StartupPhase.UNAVAILABLE
        }
    }
}

internal class StartupWorkerFactory(
    private val isReady: () -> Boolean,
) : WorkerFactory() {
    private val delegate by lazy { KoinWorkerFactory() }

    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? {
        if (isReady()) return delegate.createWorker(appContext, workerClassName, workerParameters)
        // Returning null here would let WorkManager instantiate the original worker via reflection.
        return object : CoroutineWorker(appContext, workerParameters) {
            override suspend fun doWork(): Result = Result.retry()
        }
    }
}

internal fun ComponentActivity.showStartupWait(startup: DefaultAppStartup) {
    setContent {
        val phase by startup.phase.collectAsStateWithLifecycle()
        RavenTheme {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (phase) {
                    StartupPhase.READY -> LaunchedEffect(Unit) { recreate() }
                    StartupPhase.UNAVAILABLE -> RavenErrorState(
                        title = "暂时无法打开本地数据",
                        message = "请检查设备存储空间后重试。原有数据已保留。",
                        onRetry = startup::start,
                    )
                    StartupPhase.WAITING, StartupPhase.NEW -> Text("正在等待本地数据准备完成…")
                }
            }
        }
    }
}
