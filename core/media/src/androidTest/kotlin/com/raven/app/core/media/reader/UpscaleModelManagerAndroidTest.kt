package com.raven.app.core.media.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpscaleModelManagerAndroidTest {
    @Test
    fun downloadsVerifiesAndUnpacksTheDefaultModel() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = UpscaleModelManager(context, OkHttpClient())
        manager.delete()
        manager.download()
        val state = withTimeout(120_000L) {
            manager.state.first {
                it is UpscaleModelState.Ready || it is UpscaleModelState.Failed
            }
        }
        assertTrue("state=$state", state is UpscaleModelState.Ready)
        for (scale in listOf(2, 4)) {
            val ready = checkNotNull(manager.readyModel(scale))
            assertTrue(java.io.File(ready.paramPath).length() > 0L)
            assertTrue(java.io.File(ready.binPath).length() > 0L)
        }
    }
}
