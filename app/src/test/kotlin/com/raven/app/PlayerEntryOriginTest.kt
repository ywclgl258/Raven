package com.raven.app

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.model.SiteId
import com.raven.app.feature.player.PlayerLaunchArgs
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerEntryOriginTest {
    @Test
    fun onlyExplicitPrivateLaunchConsumesSourceOnce() {
        val plain = PlayerLaunchArgs(SiteId.HANIME1, "123", "https://video.example/watch?v=123")
        val marked = plain.fromAccountWatchLater(7)
        assertEquals(Json.encodeToString(PlayerLaunchArgs.serializer(), plain), Json.encodeToString(PlayerLaunchArgs.serializer(), marked))
        assertNull(marked.copy(siteId = SiteId.IWARA).watchLaterEpoch)
        assertNull(marked.copy(mediaId = "234").watchLaterEpoch)
        val external = marked.writeToIntent(Intent(Intent.ACTION_SEND))
        assertEquals(plain, external.consumePlayerArgs())
        val privateIntent = marked.internalPlayerIntent(ApplicationProvider.getApplicationContext())
        assertEquals(PlayerActivity::class.java.name, privateIntent.component?.className)
        assertEquals(7L, privateIntent.consumePlayerArgs()?.watchLaterEpoch)
        assertEquals(plain, privateIntent.consumePlayerArgs())
    }
}
