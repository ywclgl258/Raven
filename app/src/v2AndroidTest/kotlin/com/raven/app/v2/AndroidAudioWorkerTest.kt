package com.raven.app.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidAudioWorkerTest {
    @Test
    fun duplicateWakeupsAreUniqueAndStaleWorkFinishes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = WorkManager.getInstance(context)
        val id = "audio-v2-${UUID.randomUUID()}"
        try {
            repeat(2) { scheduleAudioWork(context, id, 300_000) }
            val scheduled = manager.getWorkInfosForUniqueWorkFlow(id).first { it.isNotEmpty() }.single()
            check(scheduled.state == WorkInfo.State.ENQUEUED)
            check(scheduled.constraints.requiredNetworkType == NetworkType.CONNECTED)
            check(scheduled.initialDelayMillis == 300_000L)
        } finally {
            manager.cancelUniqueWork(id).await()
        }
        // No connectivity constraint on this stale wakeup. It must finish without a site request.
        val stale = OneTimeWorkRequestBuilder<AndroidAudioWorker>().setInputData(workDataOf(AUDIO_JOB_ID to id)).build()
        manager.enqueue(stale).await()
        val result = withTimeout(30_000L) {
            manager.getWorkInfoByIdFlow(stale.id).first { it?.state?.isFinished == true }
        }
        check(result?.state == WorkInfo.State.SUCCEEDED)
    }
}
