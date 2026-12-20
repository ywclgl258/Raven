package com.raven.app.feature.player

import android.content.Context
import android.content.Intent
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Ephemeral display hint. Copies targeting another work must not inherit the hint. */
class WatchLaterOrigin internal constructor(private val siteId: SiteId, private val mediaId: String, private val epoch: Long) {
    internal fun epochFor(target: PlayerLaunchArgs): Long? = epoch.takeIf { siteId == target.siteId && mediaId == target.mediaId }
}

/**
 * Compact launch contract for `PlayerActivity` / [VideoPlayerScreen].
 *
 * Uses a UUID [queueToken] pointing into `PlaybackQueueStore` instead of passing large item
 * collections across Android Binder Intent extras.
 */
@Serializable
data class PlayerLaunchArgs(
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String = "",
    val coverUrl: String = "",
    val autoplay: Boolean = true,
    val offlineOnly: Boolean = false,
    val queueToken: String? = null,
    val startPositionMs: Long? = null,
    @Transient private val watchLaterOrigin: WatchLaterOrigin? = null,
) {
    val watchLaterEpoch: Long? get() = watchLaterOrigin?.epochFor(this)

    fun fromAccountWatchLater(epoch: Long) = copy(watchLaterOrigin = WatchLaterOrigin(siteId, mediaId, epoch))

    val compositeKey: String get() = "${siteId.value}:$mediaId"

    fun writeToIntent(intent: Intent): Intent = intent.apply {
        putExtra(EXTRA_SITE_ID, siteId.value)
        putExtra(EXTRA_MEDIA_ID, mediaId)
        putExtra(EXTRA_URL, url)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_COVER_URL, coverUrl)
        putExtra(EXTRA_AUTOPLAY, autoplay)
        putExtra(EXTRA_OFFLINE_ONLY, offlineOnly)
        if (!queueToken.isNullOrBlank()) {
            putExtra(EXTRA_QUEUE_TOKEN, queueToken)
        } else {
            removeExtra(EXTRA_QUEUE_TOKEN)
        }
        if (startPositionMs != null) putExtra(EXTRA_START_POSITION, startPositionMs)
        else removeExtra(EXTRA_START_POSITION)
    }

    fun toIntent(context: Context, activityClass: Class<*>): Intent =
        writeToIntent(Intent(context, activityClass))

    companion object {
        const val EXTRA_SITE_ID: String = "com.raven.app.player.SITE_ID"
        const val EXTRA_MEDIA_ID: String = "com.raven.app.player.MEDIA_ID"
        const val EXTRA_URL: String = "com.raven.app.player.URL"
        const val EXTRA_TITLE: String = "com.raven.app.player.TITLE"
        const val EXTRA_COVER_URL: String = "com.raven.app.player.COVER_URL"
        const val EXTRA_AUTOPLAY: String = "com.raven.app.player.AUTOPLAY"
        const val EXTRA_OFFLINE_ONLY: String = "com.raven.app.player.OFFLINE_ONLY"
        const val EXTRA_QUEUE_TOKEN: String = "com.raven.app.player.QUEUE_TOKEN"
        private const val EXTRA_START_POSITION = "com.raven.app.player.START_POSITION"

        fun fromIntent(intent: Intent?): PlayerLaunchArgs? {
            if (intent == null) return null
            val rawSiteId = intent.getStringExtra(EXTRA_SITE_ID)?.trim().orEmpty()
            val mediaId = intent.getStringExtra(EXTRA_MEDIA_ID)?.trim().orEmpty()
            val url = intent.getStringExtra(EXTRA_URL)?.trim().orEmpty()
            if (rawSiteId.isEmpty() || (mediaId.isEmpty() && url.isEmpty())) return null
            return PlayerLaunchArgs(
                siteId = SiteId.of(rawSiteId),
                mediaId = mediaId.ifEmpty { url },
                url = url,
                title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                coverUrl = intent.getStringExtra(EXTRA_COVER_URL).orEmpty(),
                autoplay = intent.getBooleanExtra(EXTRA_AUTOPLAY, true),
                offlineOnly = intent.getBooleanExtra(EXTRA_OFFLINE_ONLY, false),
                queueToken = intent.getStringExtra(EXTRA_QUEUE_TOKEN)?.takeIf { it.isNotBlank() },
                startPositionMs = intent.getLongExtra(EXTRA_START_POSITION, -1).takeIf { it >= 0 },
            )
        }

        fun fromMediaItem(
            item: MediaItem,
            autoplay: Boolean = true,
            offlineOnly: Boolean = false,
            queueToken: String? = null,
        ): PlayerLaunchArgs = PlayerLaunchArgs(
            siteId = item.siteId,
            mediaId = item.id,
            url = item.url,
            title = item.title,
            coverUrl = item.coverUrl,
            autoplay = autoplay,
            offlineOnly = offlineOnly,
            queueToken = queueToken,
        )
    }
}

/**
 * Stable Compose `testTag` constants for UI automation and regression tests.
 */
object PlayerTestTags {
    const val PLAYER_SCREEN: String = "player_screen"
    const val PLAYER_SURFACE: String = "player_surface"
    const val PLAYER_GESTURE_LAYER: String = "player_gesture_layer"
    const val PLAYER_SEEK_BACK = "player_seek_back"
    const val PLAYER_SEEK_FORWARD = "player_seek_forward"
    const val PLAYER_PLAY_PAUSE: String = "player_play_pause"
    const val PLAYER_WAITING_FRAME: String = "player_waiting_frame"
    const val PLAYER_TIME_LABEL: String = "player_time_label"
    const val PLAYER_SCRUBBER: String = "player_scrubber"
    const val PLAYER_SPEED_PILL: String = "player_speed_pill"
    const val PLAYER_QUALITY_PILL: String = "player_quality_pill"
    const val PLAYER_BOTTOM_QUALITY_PILL: String = "player_bottom_quality_pill"
    const val PLAYER_FULLSCREEN_BUTTON: String = "player_fullscreen_button"
    const val PLAYER_LOCK_BUTTON: String = "player_lock_button"
    const val PLAYER_UNLOCK_PILL: String = "player_unlock_pill"
    const val PLAYER_PIP_BUTTON: String = "player_pip_button"
    const val PLAYER_ORIENTATION_BUTTON: String = "player_orientation_button"
    const val PLAYER_MORE_BUTTON: String = "player_more_button"
    const val PLAYER_SLEEP_INDICATOR: String = "player_sleep_indicator"
    const val PLAYER_TEMP_SPEED_PILL: String = "player_temp_speed_pill"
    const val PLAYER_NOTICE_BANNER: String = "player_notice_banner"
    const val PLAYER_ERROR_OPEN_LOCAL_LIBRARY: String = "player_error_open_local_library"
    const val PLAYER_ERROR_RETRY: String = "player_error_retry"
    const val PLAYER_SETTINGS_SHEET: String = "player_settings_sheet"
    const val PLAYER_SPEED_SHEET: String = "player_speed_sheet"
    const val PLAYER_QUALITY_SHEET: String = "player_quality_sheet"
    const val PLAYER_AB_LOOP_SHEET: String = "player_ab_loop_sheet"
    const val PLAYER_SLEEP_TIMER_SHEET: String = "player_sleep_timer_sheet"
    const val PLAYER_BOOKMARK_SHEET: String = "player_bookmark_sheet"
    const val PLAYER_TAG_SHEET: String = "player_tag_sheet"
    const val PLAYER_DOWNLOAD_SHEET: String = "player_download_sheet"
    const val PLAYER_EXTERNAL_SHEET: String = "player_external_sheet"
    const val PLAYER_DETAIL_PANE: String = "player_detail_pane"
    const val PLAYER_QUEUE_CARD: String = "player_queue_card"
    const val PLAYER_QUEUE_NEXT_BUTTON: String = "player_queue_next_button"
    const val PLAYER_ACTION_WATCH_LATER: String = "player_action_watch_later"
    const val PLAYER_ACTION_FAVORITE: String = "player_action_favorite"
    const val PLAYER_ACTION_DOWNLOAD: String = "player_action_download"
    const val PLAYER_ACTION_BOOKMARK: String = "player_action_bookmark"
    const val PLAYER_ACTION_SHARE: String = "player_action_share"
    const val PLAYER_ACTION_EXTERNAL: String = "player_action_external"
    const val PLAYER_ACTION_SHELF: String = "player_action_shelf"
    const val PLAYER_ACTION_CROSS_SITE: String = "player_action_cross_site"
    const val PLAYER_TIMELINE_BOOKMARK: String = "player_timeline_bookmark"
    const val PLAYER_ADD_BOOKMARK_BUTTON: String = "player_add_bookmark_button"
    const val PLAYER_SKIP_PROMPT_PILL: String = "player_skip_prompt_pill"
    const val PLAYER_DOWNGRADE_PROMPT_PILL: String = "player_downgrade_prompt_pill"
    const val PLAYER_DOWNGRADE_CONFIRM_BUTTON: String = "player_downgrade_confirm_button"
    const val PLAYER_DOWNGRADE_DISMISS_BUTTON: String = "player_downgrade_dismiss_button"
    const val PLAYER_ZOOM_RESET_PILL: String = "player_zoom_reset_pill"
    const val PLAYER_QUEUE_PILL: String = "player_queue_pill"
}
