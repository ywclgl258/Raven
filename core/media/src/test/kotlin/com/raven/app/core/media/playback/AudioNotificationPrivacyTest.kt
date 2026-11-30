package com.raven.app.core.media.playback

import com.raven.app.core.media.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioNotificationPrivacyTest {

    @Test
    fun redactsAudioNotificationWheneverAnyPrivacyGuardIsEnabled() {
        assertFalse(
            shouldRedactAudioNotification(
                appLockEnabled = false,
                incognitoMode = false,
                privacyScreenSecure = false,
                safeCoverMode = false,
                mediaHiddenByPrivateLibrary = false,
            ),
        )

        assertTrue(
            shouldRedactAudioNotification(
                appLockEnabled = true,
                incognitoMode = false,
                privacyScreenSecure = false,
                safeCoverMode = false,
            ),
        )
        assertTrue(
            shouldRedactAudioNotification(
                appLockEnabled = false,
                incognitoMode = true,
                privacyScreenSecure = false,
                safeCoverMode = false,
            ),
        )
        assertTrue(
            shouldRedactAudioNotification(
                appLockEnabled = false,
                incognitoMode = false,
                privacyScreenSecure = true,
                safeCoverMode = false,
            ),
        )
        assertTrue(
            shouldRedactAudioNotification(
                appLockEnabled = false,
                incognitoMode = false,
                privacyScreenSecure = false,
                safeCoverMode = true,
            ),
        )
        assertTrue(
            shouldRedactAudioNotification(
                appLockEnabled = false,
                incognitoMode = false,
                privacyScreenSecure = false,
                safeCoverMode = false,
                mediaHiddenByPrivateLibrary = true,
            ),
        )
    }

    @Test
    fun audioNotificationSmallIconUsesDedicatedRavenVectorDrawable() {
        assertNotEquals(0, R.drawable.ic_raven_notification_audio)
        assertNotEquals(android.R.drawable.ic_media_play, R.drawable.ic_raven_notification_audio)
    }
}
