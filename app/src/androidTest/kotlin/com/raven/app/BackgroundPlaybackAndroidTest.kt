package com.raven.app

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.SiteId
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * Exercises the real media playback service with a generated local file. For the long acceptance run:
 *
 * ```
 * adb shell am instrument -w -e class 'com.raven.app.BackgroundPlaybackAndroidTest#lockedScreenSoakKeepsPlaybackAlive' \
 *   -e ravenSoak true -e ravenSoakMinutes 30 com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
class BackgroundPlaybackAndroidTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val controller: PlayerSessionController get() = GlobalContext.get().get()
    private val preferences: PreferencesRepository get() = GlobalContext.get().get()
    private val power get() = requireNotNull(context.getSystemService(PowerManager::class.java))
    private val keyguard get() = requireNotNull(context.getSystemService(KeyguardManager::class.java))
    private val notifications get() = requireNotNull(context.getSystemService(NotificationManager::class.java))
    private val title = "Private playback test media"
    private val privateTitle get() = context.getString(com.raven.app.core.media.R.string.raven_private_media_title)

    @Test
    fun privateBackgroundPlaybackSurvivesScreenOffAndStopsWhenDisabled() = withPlayback(fixtureMs = 60_000L) {
        assertPrivateNotification()
        lockScreen()
        val start = positionMs()
        await("Playback must advance with the screen off", 8_000L) { positionMs() >= start + 2_000L }
        // Android can update the active media notification asynchronously during screen-off.
        await("Private background playback notification must remain available with the screen off", 8_000L) {
            assertFalse(power.isInteractive)
            val notification = playbackNotification() ?: return@await false
            assertPrivateNotification(notification)
            true
        }

        runBlocking { preferences.setBackgroundAudioPlayback(false) }
        await("Disabling background playback must pause the engine and clear its notification", 10_000L) {
            onMain { controller.currentPlayer()?.playWhenReady == false } && playbackNotification() == null
        }
    }

    @Test
    fun lockedScreenSoakKeepsPlaybackAlive() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("Pass -e ravenSoak true to run the locked-screen soak", arguments.getString("ravenSoak") == "true")
        val minutes = arguments.getString("ravenSoakMinutes")?.toLongOrNull() ?: 30L
        require(minutes in 1..120)
        val durationMs = minutes * 60_000L
        withPlayback(fixtureMs = durationMs + 60_000L) {
            assertPrivateNotification()
            lockScreen()
            await("Android must show its keyguard", 8_000L) { keyguard.isKeyguardLocked }
            val initialPosition = positionMs()
            val start = SystemClock.elapsedRealtime()
            var elapsed = 0L
            while (elapsed < durationMs) {
                Thread.sleep(minOf(15_000L, durationMs - elapsed))
                elapsed = SystemClock.elapsedRealtime() - start
                assertFalse("Screen became interactive during the soak", power.isInteractive)
                assertTrue("Keyguard disengaged during the soak", keyguard.isKeyguardLocked)
                assertTrue("Playback stopped after ${elapsed}ms", onMain { controller.currentPlayer()?.isPlaying == true })
                assertTrue("Playback fell behind after ${elapsed}ms", positionMs() >= initialPosition + elapsed - 3_000L)
                assertPrivateNotification()
            }
        }
    }

    private fun withPlayback(fixtureMs: Long, assertions: () -> Unit) {
        val original = runBlocking { preferences.currentSettings() }
        val initiallyInteractive = power.isInteractive
        val initiallyLocked = keyguard.isKeyguardLocked
        val fixture = File.createTempFile("raven-playback-", ".wav", context.cacheDir)
        try {
            writeSilentWav(fixture, fixtureMs)
            runBlocking {
                preferences.setBackgroundAudioPlayback(true)
                preferences.setAppLockEnabled(true)
            }
            onMain {
                controller.setPlaybackHostVisible(true)
                controller.loadLocalFile(SiteId.LOCAL, fixture.name, fixture.absolutePath, title = title)
            }
            await("Local WAV must play. Engine error: ${controller.state.value.errorMessage}", 15_000L) {
                onMain { controller.currentPlayer()?.isPlaying == true }
            }
            val returnIntent = PendingIntent.getActivity(
                context, 0, Intent(context, PlayerActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            // This harness enters at the controller with no Activity. Temporarily let it make the same service
            // transition that a visible PlayerActivity can make during onStop.
            deviceShell("cmd deviceidle tempwhitelist -d 15000 ${context.packageName}")
            onMain {
                controller.setPlaybackHostVisible(false)
                assertTrue(controller.beginBackgroundPlayback(returnIntent, title, artworkUrl = ""))
            }
            await("Private foreground notification was never posted", 10_000L) {
                playbackNotification()?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() == privateTitle
            }
            assertions()
        } finally {
            onMain {
                controller.setPlaybackHostVisible(true)
                controller.release()
            }
            runBlocking {
                preferences.setBackgroundAudioPlayback(original.backgroundAudioPlayback)
                preferences.setAppLockEnabled(original.appLockEnabled)
            }
            fixture.delete()
            deviceShell("cmd deviceidle tempwhitelist -r ${context.packageName}")
            if (initiallyInteractive) {
                deviceShell("input keyevent KEYCODE_WAKEUP")
                await("Screen must wake before the next UI test", 8_000L) { power.isInteractive }
                if (!initiallyLocked) {
                    deviceShell("wm dismiss-keyguard")
                    await("Restore the initially unlocked keyguard", 8_000L) { !keyguard.isKeyguardLocked }
                }
            }
        }
    }

    private fun lockScreen() {
        deviceShell("input keyevent KEYCODE_SLEEP")
        await("Android must turn the screen off", 8_000L) { !power.isInteractive }
    }

    private fun playbackNotification(): Notification? = notifications.activeNotifications
        .firstOrNull { it.notification.channelId == "raven-playback" }?.notification

    private fun assertPrivateNotification(
        notification: Notification = checkNotNull(playbackNotification()) { "Background playback notification disappeared" },
    ) {
        assertEquals(privateTitle, notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertFalse(notification.extras.keySet().any { key ->
            notification.extras.getCharSequence(key)?.contains(title) == true
        })
    }

    private fun positionMs(): Long = onMain(controller::currentPositionMs)
}
