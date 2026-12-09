@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.RavenPlaybackService
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.SiteId
import com.raven.app.feature.player.PlayerLaunchArgs
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * Run with `adb shell am instrument -w -e class com.raven.app.BackgroundVideoResumeAndroidTest
 * com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
class BackgroundVideoResumeAndroidTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val controller: PlayerSessionController get() = GlobalContext.get().get()
    private val preferences: PreferencesRepository get() = GlobalContext.get().get()
    private val history: HistoryRepository get() = GlobalContext.get().get()
    private val notifications get() = checkNotNull(app.getSystemService(NotificationManager::class.java))

    @Test
    fun backgroundVideoCheckpointsAndNotificationPauseSurviveReopening() = withLocalVideo { args ->
        val pausedPosition = withPlayer(args) { activity ->
            await("Local video and audio must start before the handoff", 15_000L) {
                onMain {
                    val player = controller.currentPlayer() ?: return@onMain false
                    player.isPlaying && player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) &&
                        player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
                }
            }
            assertTrue("The video task must move to the background", onMain { activity.moveTaskToBack(true) })
            await("PlayerActivity must stop before checking background playback", 8_000L) {
                onMain { activity.lifecycle.currentState == Lifecycle.State.CREATED }
            }
            await("Video handoff must play only the audio track and post a notification", 10_000L) {
                notification() != null && onMain {
                    val player = controller.currentPlayer() ?: return@onMain false
                    player.isPlaying && !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) &&
                        player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
                }
            }
            val handoffPosition = currentPosition()
            await("Background progress must reach history without a visible host", 12_000L) {
                savedPosition(args) >= handoffPosition + 3_000L
            }

            val checkpointPosition = savedPosition(args)
            await("Playback must move beyond the last checkpoint", 2_000L) {
                currentPosition() >= checkpointPosition + 500L
            }
            val finalPosition = pauseFromNotificationAndVerifyCheckpoint(args)

            app.stopService(Intent(app, RavenPlaybackService::class.java))
            await("Stopping the service must clear the playback notification", 8_000L) { notification() == null }
            finalPosition
        }

        assertEquals("Room must retain the checkpoint after the old player is destroyed", pausedPosition, savedPosition(args))
        withPlayer(args.copy(startPositionMs = null, autoplay = false)) {
            await("Reopened video must load with the saved checkpoint", 15_000L) {
                onMain { controller.currentPlayer()?.playbackState == Player.STATE_READY }
            }
            assertEquals("A new player must resume from Room", pausedPosition, currentPosition())
        }
    }

    private fun pauseFromNotificationAndVerifyCheckpoint(args: PlayerLaunchArgs): Long {
        val pauseTitle = app.getString(androidx.media3.session.R.string.media3_controls_pause_description)
        val pause = checkNotNull(notification()?.actions?.singleOrNull { it.title.toString() == pauseTitle }) {
            "The active playback notification must expose a Pause action"
        }
        val player = onMain { checkNotNull(controller.currentPlayer()) }
        val listener = object : Player.Listener {
            var positionMs: Long? = null
            var pauseReason: Int? = null

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) {
                    positionMs = player.currentPosition
                    pauseReason = reason
                }
            }
        }
        val beforeCheckpoint = savedPosition(args)
        val beforePause = onMain {
            player.addListener(listener)
            player.currentPosition
        }
        var firstPausedPosition: Long? = null
        var settledPosition: Long? = null
        var storedPosition = beforeCheckpoint
        try {
            pause.actionIntent.send()
            await("The notification's Pause action must pause video audio", 8_000L) { onMain { !player.playWhenReady } }
            firstPausedPosition = onMain { player.currentPosition }
            val finalPosition = positionAfterPlaybackCommands(player)
            settledPosition = finalPosition
            assertTrue("Pause must advance the previously saved checkpoint", finalPosition > beforeCheckpoint)
            await("Pause must write the exact settled position while the host is still stopped", 8_000L) {
                storedPosition = savedPosition(args)
                storedPosition == finalPosition
            }
            assertEquals("The position must stay fixed while paused", finalPosition, currentPosition())
            return finalPosition
        } finally {
            onMain {
                player.removeListener(listener)
                Log.i("RavenVideoResume", "beforePauseMs=$beforePause beforeDbMs=$beforeCheckpoint " +
                    "callbackMs=${listener.positionMs} reason=${listener.pauseReason} firstPausedMs=$firstPausedPosition " +
                    "settledMs=$settledPosition currentMs=${player.currentPosition} savedMs=$storedPosition")
            }
        }
    }

    private fun positionAfterPlaybackCommands(player: ExoPlayer): Long {
        var position: Long? = null
        val message = onMain {
            player.createMessage { _, _ -> position = player.currentPosition }.setLooper(player.applicationLooper).send()
        }
        try {
            await("Media3 must settle the pause on the playback thread", 8_000L) { onMain { position != null } }
            return checkNotNull(onMain { position })
        } finally {
            onMain { message.cancel() }
        }
    }

    private fun <T> withPlayer(args: PlayerLaunchArgs, test: (PlayerActivity) -> T): T {
        val scenario = ActivityScenario.launch<PlayerActivity>(args.toIntent(app, PlayerActivity::class.java))
        lateinit var activity: PlayerActivity
        scenario.onActivity { activity = it }
        try {
            return test(activity)
        } finally {
            // ActivityScenario's automatic finish path starts an EmptyActivity before finishing.
            onMain { activity.finish() }
            await("The old PlayerActivity must finish and release its engine", 10_000L) {
                onMain { activity.isDestroyed && controller.currentPlayer() == null }
            }
            scenario.close()
        }
    }

    private fun currentPosition(): Long = onMain(controller::currentPositionMs)

    private fun savedPosition(args: PlayerLaunchArgs): Long = runBlocking {
        history.getWatchProgress(args.siteId, args.mediaId)?.positionMs ?: 0L
    }

    private fun notification() = notifications.activeNotifications
        .firstOrNull { it.notification.channelId == "raven-playback" }?.notification

    private fun withLocalVideo(test: (PlayerLaunchArgs) -> Unit) {
        val original = runBlocking { preferences.currentSettings() }
        check(!original.isIncognitoForSite(SiteId.LOCAL)) { "Local history must be enabled on the test installation" }
        val importer: LocalLibraryImporter = GlobalContext.get().get()
        val id = UUID.randomUUID()
        val freeBox = ByteBuffer.allocate(24).putInt(24).putInt(0x66726565)
            .putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).array()
        val book = instrumentation.context.assets.open("background-video-resume.mp4").use { video ->
            SequenceInputStream(video, freeBox.inputStream()).use { stream ->
                runBlocking { importer.importVideoStream("Background video resume test", "mp4", stream) }
            }
        }
        try {
            runBlocking { preferences.playback.setBackgroundAudioPlayback(true) }
            val item = importer.toMediaItem(book)
            test(PlayerLaunchArgs(item.siteId, item.id, item.url, item.title,
                startPositionMs = 16_000L, autoplay = true, offlineOnly = true))
        } finally {
            runBlocking {
                preferences.playback.setBackgroundAudioPlayback(original.backgroundAudioPlayback)
                history.removeWatchProgress(SiteId.LOCAL, book.id)
                importer.removeBook(book.id)
            }
        }
    }
}
