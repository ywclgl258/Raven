package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.raven.app.core.model.SiteId

/** Names and types shared between the persisted settings and their portable representation. */
object SettingsKeys {
    const val KEY_ACTIVE_SITE_ID: String = "active_site_id"
    const val KEY_STARTUP_DEFAULT_SITE_ID: String = "startup_default_site_id"
    const val KEY_PINNED_SITE_IDS: String = "pinned_site_ids"
    const val KEY_DYNAMIC_SITE_SORTING: String = "dynamic_site_sorting"
    const val KEY_CROSS_SEARCH_SITE_IDS: String = "cross_search_site_ids"
    const val KEY_SITE_OPEN_COUNTS: String = "site_open_counts"
    const val KEY_SECTION_OPEN_COUNTS: String = "section_open_counts"
    const val SITE_LANGUAGE_PREFIX: String = "site_language_"
    const val SITE_EXPLORE_FILTER_PREFIX: String = "site_explore_filter_"
    const val KEY_TRANSLATE_TAGS: String = "translate_tags"
    const val KEY_AUTO_FULLSCREEN: String = "auto_fullscreen"
    const val KEY_PREFERRED_QUALITY: String = "preferred_quality"
    const val KEY_DEFAULT_PLAYBACK_SPEED: String = "default_playback_speed"
    const val KEY_STREAM_CACHE_ENABLED: String = "stream_cache_enabled"
    const val KEY_SEEK_CACHE_ENABLED: String = "seek_cache_enabled"
    const val KEY_DOWNLOAD_UNMETERED_ONLY: String = "download_unmetered_only"
    const val KEY_OFFLINE_CLEANUP_DAYS: String = "offline_cleanup_days"
    const val KEY_SERIES_AUTO_CACHE_COUNT: String = "series_auto_cache_count"
    const val KEY_DOWNLOAD_VIEW: String = "download_view"
    const val KEY_STORAGE_LOCATION: String = "storage_location"
    const val KEY_PENDING_STORAGE_LOCATION: String = "pending_storage_location"
    const val KEY_THEME_MODE: String = "theme_mode"
    const val KEY_DYNAMIC_COLOR_ENABLED: String = "dynamic_color_enabled"
    const val KEY_REDUCE_TRANSPARENCY: String = "reduce_transparency"
    const val KEY_UI_SOUND_EFFECTS_ENABLED: String = "ui_sound_effects_enabled"
    const val KEY_REDUCE_MOTION: String = "reduce_motion"
    const val KEY_HAPTIC_FEEDBACK: String = "haptic_feedback"
    const val KEY_RAIL_EXTENDED: String = "rail_extended"
    const val KEY_AUTO_UPDATE_CHECK: String = "auto_update_check"
    const val KEY_SITE_SWITCH_TUTORIAL_SEEN: String = "site_switch_tutorial_seen"
    const val KEY_SEEN_TUTORIALS: String = "seen_tutorials"
    const val KEY_TAG_DICT_AUTO_SYNC: String = "tag_dict_auto_sync"
    const val KEY_TAG_DICT_ETAG: String = "tag_dict_etag"
    const val KEY_TAG_DICT_RELEASE_TAG: String = "tag_dict_release_tag"
    const val KEY_TAG_DICT_UPDATED_AT: String = "tag_dict_updated_at"
    const val KEY_BLOCK_TAGS_GLOBALLY: String = "block_tags_globally"
    const val KEY_BLOCKED_TERMS_ENABLED: String = "blocked_terms_enabled"
    const val KEY_AUTOPLAY_VIDEO: String = "autoplay_video"
    const val KEY_AUTO_CONTINUE_QUEUE: String = "auto_continue_queue"
    const val KEY_BACKGROUND_AUDIO_PLAYBACK: String = "background_audio_playback"
    const val KEY_AUTO_PIP_ENABLED: String = "auto_pip_enabled"
    const val KEY_READER_TAP_ZONES_ENABLED: String = "reader_tap_zones_enabled"
    const val KEY_READER_SHOW_STATUS_BAR: String = "reader_show_status_bar"
    const val KEY_READER_PREFETCH_PAGES: String = "reader_prefetch_pages"
    const val KEY_READER_MEMORY_BUDGET_MB: String = "reader_memory_budget_mb"
    const val KEY_READER_AUTO_SPLIT_WIDE_PAGES: String = "reader_auto_split_wide_pages"
    const val KEY_READER_IMAGE_UPSCALE_SCALE: String = "reader_image_upscale_scale"
    const val KEY_NOVEL_TYPOGRAPHY: String = "novel_typography"
    const val KEY_IMAGE_LOAD_CONCURRENCY: String = "image_load_concurrency"
    const val KEY_BACKGROUND_SUBSCRIPTION_SYNC: String = "background_subscription_sync"
    const val KEY_PRIVACY_SCREEN_SECURE: String = "privacy_screen_secure"
    const val KEY_APP_LOCK_ENABLED: String = "app_lock_enabled"
    const val KEY_APP_LOCK_TIMEOUT_SECONDS: String = "app_lock_timeout_seconds"
    const val KEY_HIDDEN_SITE_IDS: String = "hidden_site_ids"
    const val KEY_INCOGNITO_MODE: String = "incognito_mode"
    const val KEY_INCOGNITO_SITE_IDS: String = "incognito_site_ids"
    const val KEY_WEBDAV_LAST_SYNC_AT: String = "webdav_last_sync_at"
    const val KEY_UPDATE_NOTIFICATIONS_ENABLED: String = "update_notifications_enabled"
    private const val KEY_WEBDAV_AUTO_SYNC_STATE: String = "webdav_auto_sync_state"
    const val KEY_LEGACY_PORTABLE_SETTINGS: String = "legacy_portable_settings"
    const val KEY_SUBTITLE_FONT_SCALE: String = "subtitle_font_scale"
    const val KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION: String = "subtitle_bottom_margin_fraction"
    const val KEY_SUBTITLE_STROKE_ALPHA: String = "subtitle_stroke_alpha"
    const val KEY_DEFAULT_RESIZE_MODE: String = "default_resize_mode"
    const val KEY_VOLUME_BOOST_PERCENT: String = "volume_boost_percent"
    const val KEY_SERIES_RETENTION_MAX_CHAPTERS: String = "series_retention_max_chapters"
    const val KEY_AUTO_DELETE_READ_CHAPTERS: String = "auto_delete_read_chapters"
    // v18 audio/equalizer/novel settings
    const val KEY_AUDIO_PLAYBACK_SPEED: String = "audio_playback_speed"
    const val KEY_AUDIO_SEEK_STEP_SECONDS: String = "audio_seek_step_seconds"
    const val KEY_AUDIO_EQUALIZER_ENABLED: String = "audio_equalizer_enabled"
    const val KEY_AUDIO_EQUALIZER_BANDS: String = "audio_equalizer_bands"
    const val KEY_NOVEL_FONT_FAMILY: String = "novel_font_family"
    const val KEY_NOVEL_PAGE_ANIMATION: String = "novel_page_animation"

    val ACTIVE_SITE_ID = stringPreferencesKey(KEY_ACTIVE_SITE_ID)
    val STARTUP_DEFAULT_SITE_ID = stringPreferencesKey(KEY_STARTUP_DEFAULT_SITE_ID)
    val PINNED_SITE_IDS = stringPreferencesKey(KEY_PINNED_SITE_IDS)
    val DYNAMIC_SITE_SORTING = booleanPreferencesKey(KEY_DYNAMIC_SITE_SORTING)
    val CROSS_SEARCH_SITE_IDS = stringPreferencesKey(KEY_CROSS_SEARCH_SITE_IDS)
    val SITE_OPEN_COUNTS = stringPreferencesKey(KEY_SITE_OPEN_COUNTS)
    val SECTION_OPEN_COUNTS = stringPreferencesKey(KEY_SECTION_OPEN_COUNTS)
    val TRANSLATE_TAGS = booleanPreferencesKey(KEY_TRANSLATE_TAGS)
    val AUTO_FULLSCREEN = booleanPreferencesKey(KEY_AUTO_FULLSCREEN)
    val PREFERRED_QUALITY = stringPreferencesKey(KEY_PREFERRED_QUALITY)
    val DEFAULT_PLAYBACK_SPEED = floatPreferencesKey(KEY_DEFAULT_PLAYBACK_SPEED)
    val STREAM_CACHE_ENABLED = booleanPreferencesKey(KEY_STREAM_CACHE_ENABLED)
    val SEEK_CACHE_ENABLED = booleanPreferencesKey(KEY_SEEK_CACHE_ENABLED)
    val DOWNLOAD_UNMETERED_ONLY = booleanPreferencesKey(KEY_DOWNLOAD_UNMETERED_ONLY)
    val OFFLINE_CLEANUP_DAYS = intPreferencesKey(KEY_OFFLINE_CLEANUP_DAYS)
    val SERIES_AUTO_CACHE_COUNT = intPreferencesKey(KEY_SERIES_AUTO_CACHE_COUNT)
    val DOWNLOAD_VIEW = stringPreferencesKey(KEY_DOWNLOAD_VIEW)
    val FAVORITES_GROUP_MODE = stringPreferencesKey("favorites_group_mode")
    val STORAGE_LOCATION = stringPreferencesKey(KEY_STORAGE_LOCATION)
    val PENDING_STORAGE_LOCATION = stringPreferencesKey(KEY_PENDING_STORAGE_LOCATION)
    val THEME_MODE = stringPreferencesKey(KEY_THEME_MODE)
    val DYNAMIC_COLOR_ENABLED = booleanPreferencesKey(KEY_DYNAMIC_COLOR_ENABLED)
    val REDUCE_TRANSPARENCY = booleanPreferencesKey(KEY_REDUCE_TRANSPARENCY)
    val UI_SOUND_EFFECTS_ENABLED = booleanPreferencesKey(KEY_UI_SOUND_EFFECTS_ENABLED)
    val REDUCE_MOTION = booleanPreferencesKey(KEY_REDUCE_MOTION)
    val HAPTIC_FEEDBACK = booleanPreferencesKey(KEY_HAPTIC_FEEDBACK)
    val RAIL_EXTENDED = booleanPreferencesKey(KEY_RAIL_EXTENDED)
    val AUTO_UPDATE_CHECK = booleanPreferencesKey(KEY_AUTO_UPDATE_CHECK)
    val SITE_SWITCH_TUTORIAL_SEEN = booleanPreferencesKey(KEY_SITE_SWITCH_TUTORIAL_SEEN)
    val SEEN_TUTORIALS = stringPreferencesKey(KEY_SEEN_TUTORIALS)
    val TAG_DICT_AUTO_SYNC = booleanPreferencesKey(KEY_TAG_DICT_AUTO_SYNC)
    val TAG_DICT_ETAG = stringPreferencesKey(KEY_TAG_DICT_ETAG)
    val TAG_DICT_RELEASE_TAG = stringPreferencesKey(KEY_TAG_DICT_RELEASE_TAG)
    val TAG_DICT_UPDATED_AT = longPreferencesKey(KEY_TAG_DICT_UPDATED_AT)
    val BLOCK_TAGS_GLOBALLY = booleanPreferencesKey(KEY_BLOCK_TAGS_GLOBALLY)
    val BLOCKED_TERMS_ENABLED = booleanPreferencesKey(KEY_BLOCKED_TERMS_ENABLED)
    val AUTOPLAY_VIDEO = booleanPreferencesKey(KEY_AUTOPLAY_VIDEO)
    val AUTO_CONTINUE_QUEUE = booleanPreferencesKey(KEY_AUTO_CONTINUE_QUEUE)
    val BACKGROUND_AUDIO_PLAYBACK = booleanPreferencesKey(KEY_BACKGROUND_AUDIO_PLAYBACK)
    val AUTO_PIP_ENABLED = booleanPreferencesKey(KEY_AUTO_PIP_ENABLED)
    val READER_TAP_ZONES_ENABLED = booleanPreferencesKey(KEY_READER_TAP_ZONES_ENABLED)
    val READER_SHOW_STATUS_BAR = booleanPreferencesKey(KEY_READER_SHOW_STATUS_BAR)
    val READER_PREFETCH_PAGES = intPreferencesKey(KEY_READER_PREFETCH_PAGES)
    val READER_MEMORY_BUDGET_MB = intPreferencesKey(KEY_READER_MEMORY_BUDGET_MB)
    val READER_AUTO_SPLIT_WIDE_PAGES = booleanPreferencesKey(KEY_READER_AUTO_SPLIT_WIDE_PAGES)
    val READER_IMAGE_UPSCALE_SCALE = intPreferencesKey(KEY_READER_IMAGE_UPSCALE_SCALE)
    val NOVEL_TYPOGRAPHY = stringPreferencesKey(KEY_NOVEL_TYPOGRAPHY)
    val IMAGE_LOAD_CONCURRENCY = intPreferencesKey(KEY_IMAGE_LOAD_CONCURRENCY)
    val BACKGROUND_SUBSCRIPTION_SYNC = booleanPreferencesKey(KEY_BACKGROUND_SUBSCRIPTION_SYNC)
    val PRIVACY_SCREEN_SECURE = booleanPreferencesKey(KEY_PRIVACY_SCREEN_SECURE)
    val APP_LOCK_ENABLED = booleanPreferencesKey(KEY_APP_LOCK_ENABLED)
    val APP_LOCK_TIMEOUT_SECONDS = intPreferencesKey(KEY_APP_LOCK_TIMEOUT_SECONDS)
    val HIDDEN_SITE_IDS = stringSetPreferencesKey(KEY_HIDDEN_SITE_IDS)
    val INCOGNITO_MODE = booleanPreferencesKey(KEY_INCOGNITO_MODE)
    val INCOGNITO_SITE_IDS = stringSetPreferencesKey(KEY_INCOGNITO_SITE_IDS)
    val WEBDAV_LAST_SYNC_AT = longPreferencesKey(KEY_WEBDAV_LAST_SYNC_AT)
    val UPDATE_NOTIFICATIONS_ENABLED = booleanPreferencesKey(KEY_UPDATE_NOTIFICATIONS_ENABLED)
    val WEBDAV_AUTO_SYNC_STATE = stringPreferencesKey(KEY_WEBDAV_AUTO_SYNC_STATE)
    internal val APPLIED_RESTORE_ID = stringPreferencesKey("applied_backup_restore_id")
    val LEGACY_PORTABLE_SETTINGS = stringPreferencesKey(KEY_LEGACY_PORTABLE_SETTINGS)
    val SUBTITLE_FONT_SCALE = floatPreferencesKey(KEY_SUBTITLE_FONT_SCALE)
    val SUBTITLE_BOTTOM_MARGIN_FRACTION = floatPreferencesKey(KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION)
    val SUBTITLE_STROKE_ALPHA = floatPreferencesKey(KEY_SUBTITLE_STROKE_ALPHA)
    val DEFAULT_RESIZE_MODE = stringPreferencesKey(KEY_DEFAULT_RESIZE_MODE)
    val VOLUME_BOOST_PERCENT = intPreferencesKey(KEY_VOLUME_BOOST_PERCENT)
    val SERIES_RETENTION_MAX_CHAPTERS = intPreferencesKey(KEY_SERIES_RETENTION_MAX_CHAPTERS)
    val AUTO_DELETE_READ_CHAPTERS = booleanPreferencesKey(KEY_AUTO_DELETE_READ_CHAPTERS)
    val AUDIO_PLAYBACK_SPEED = floatPreferencesKey(KEY_AUDIO_PLAYBACK_SPEED)
    val AUDIO_SEEK_STEP_SECONDS = intPreferencesKey(KEY_AUDIO_SEEK_STEP_SECONDS)
    val AUDIO_EQUALIZER_ENABLED = booleanPreferencesKey(KEY_AUDIO_EQUALIZER_ENABLED)
    val AUDIO_EQUALIZER_BANDS = stringPreferencesKey(KEY_AUDIO_EQUALIZER_BANDS)
    val NOVEL_FONT_FAMILY = stringPreferencesKey(KEY_NOVEL_FONT_FAMILY)
    val NOVEL_PAGE_ANIMATION = stringPreferencesKey(KEY_NOVEL_PAGE_ANIMATION)

    fun siteLanguage(siteId: SiteId): Preferences.Key<String> =
        stringPreferencesKey("$SITE_LANGUAGE_PREFIX${siteId.value}")

    fun siteExploreFilter(siteId: SiteId): Preferences.Key<String> =
        stringPreferencesKey("$SITE_EXPLORE_FILTER_PREFIX${siteId.value}")
}
