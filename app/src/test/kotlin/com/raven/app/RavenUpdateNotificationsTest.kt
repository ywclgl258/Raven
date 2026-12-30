package com.raven.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Exercises the update-inbox notification payload: unread wording, redacted wording for
 * privacy-sensitive builds, the private public-version fallback, and the guards that keep the
 * app silent without notification permission or with nothing unread.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RavenUpdateNotificationsTest {

    private val app: android.app.Application get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = app
    private val manager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    @Test
    fun zeroUnreadUpdatesPostsNothing() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RavenUpdateNotifications.post(context, 0, redact = false)

        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun missingNotificationPermissionSkipsPosting() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RavenUpdateNotifications.post(context, 4, redact = false)

        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun unreadCountIsRenderedInTheTitleAndBody() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RavenUpdateNotifications.post(context, 3, redact = false)

        val notification = shadowOf(manager).allNotifications.single()
        assertEquals("有新内容", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(
            "收件箱有 3 条未读更新",
            notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertNotNull(notification.contentIntent)
        assertEquals(Notification.FLAG_ONGOING_EVENT and notification.flags, 0)
        assertEquals(0xFFFF4D58.toInt(), notification.color)
    }

    @Test
    fun redactedPostingUsesGenericWordingAndAPublicVersion() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RavenUpdateNotifications.post(context, 9, redact = true)

        val notification = shadowOf(manager).allNotifications.single()
        assertEquals(
            "打开应用查看更新",
            notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertEquals(0, notification.color)
        val publicVersion = notification.publicVersion
        assertNotNull(publicVersion)
        assertEquals(
            "打开应用查看更新",
            publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
    }

    @Test
    fun disguisedLauncherHidesDetailsEvenWhenSettingsPermitThem() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val launcher = ComponentName(context.packageName, "com.raven.app.LauncherDefault")
        context.packageManager.setComponentEnabledSetting(
            launcher,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )

        RavenUpdateNotifications.post(context, 7, redact = false)

        val notification = shadowOf(manager).allNotifications.single()
        assertEquals(
            context.getString(R.string.update_notification_redacted),
            notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertEquals(0, notification.color)
    }

    @Test
    fun updateChannelIsCreatedWithoutBadges() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RavenUpdateNotifications.post(context, 1, redact = false)

        val channel = manager.getNotificationChannel("raven-updates")
        assertNotNull(channel)
        assertEquals("收件箱更新", channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertFalse(channel.canShowBadge())
    }

    @Test
    fun notificationIntentTargetsTheUpdateInboxActionOnTheMainActivity() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RavenUpdateNotifications.post(context, 2, redact = false)

        val notification = shadowOf(manager).allNotifications.single()
        val shadowPendingIntent = shadowOf(notification.contentIntent)
        val savedIntent = shadowPendingIntent.savedIntent
        assertEquals(RavenUpdateNotifications.ACTION_OPEN_INBOX, savedIntent.action)
        assertEquals(MainActivity::class.java.name, savedIntent.component?.className)
        assertTrue(savedIntent.flags and android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(savedIntent.flags and android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
    }
}
