package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Raven (渡鸦) unified custom vector icon system — **Precision Blade & Optical Geometry**.
 *
 * Replaces Material Icons across the application with a cohesive Dark Obsidian × Apple HIG ×
 * Netflix Cinema vector family (`24dp` optical grid, `1.75dp` primary stroke, `1.5dp` micro detail,
 * clean optical negative-space cutouts for active [Filled] glyphs, explicit `autoMirror = true` for
 * directional [AutoMirrored] glyphs, and lazy single-allocation caching).
 *
 * Callers only need a single import: `import com.raven.app.core.designsystem.icon.RavenIcons`.
 */
object RavenIcons {

    /**
     * Refined `1.75dp` stroke outlined icons for resting/unselected states, rows, menus, and toolbars.
     */
    object Outlined {
        // Navigation & Layout
        val Home: ImageVector get() = ravenIconHomeOutlined()
        val Explore: ImageVector get() = ravenIconExploreOutlined()
        val Search: ImageVector get() = ravenIconSearchOutlined()
        val VideoLibrary: ImageVector get() = ravenIconVideoLibraryOutlined()
        val Person: ImageVector get() = ravenIconPersonOutlined()
        val ExpandMore: ImageVector get() = ravenIconExpandMoreOutlined()
        val ExpandLess: ImageVector get() = ravenIconExpandLessOutlined()
        val KeyboardArrowDown: ImageVector get() = ravenIconKeyboardArrowDownOutlined()
        val KeyboardArrowUp: ImageVector get() = ravenIconKeyboardArrowUpOutlined()
        val VerticalAlignTop: ImageVector get() = ravenIconVerticalAlignTopOutlined()
        val SwapHoriz: ImageVector get() = ravenIconSwapHorizOutlined()
        val SwapVert: ImageVector get() = ravenIconSwapVertOutlined()
        val MoreVert: ImageVector get() = ravenIconMoreVertOutlined()
        val Apps: ImageVector get() = ravenIconAppsOutlined()
        val Category: ImageVector get() = ravenIconCategoryOutlined()
        val GridView: ImageVector get() = ravenIconGridViewOutlined()
        val ViewAgenda: ImageVector get() = ravenIconViewAgendaOutlined()
        val OpenInBrowser: ImageVector get() = ravenIconOpenInBrowserOutlined()
        val Public: ImageVector get() = ravenIconPublicOutlined()
        val TravelExplore: ImageVector get() = ravenIconTravelExploreOutlined()

        // Media Playback & Audio
        val PlayArrow: ImageVector get() = ravenIconPlayArrowOutlined()
        val PlayCircle: ImageVector get() = ravenIconPlayCircleOutlined()
        val Pause: ImageVector get() = ravenIconPauseOutlined()
        val StopCircle: ImageVector get() = ravenIconStopCircleOutlined()
        val SkipNext: ImageVector get() = ravenIconSkipNextOutlined()
        val SkipPrevious: ImageVector get() = ravenIconSkipPreviousOutlined()
        val FastForward: ImageVector get() = ravenIconFastForwardOutlined()
        val FastRewind: ImageVector get() = ravenIconFastRewindOutlined()
        val Forward10: ImageVector get() = ravenIconForward10Outlined()
        val Replay10: ImageVector get() = ravenIconReplay10Outlined()
        val Repeat: ImageVector get() = ravenIconRepeatOutlined()
        val RepeatOne: ImageVector get() = ravenIconRepeatOneOutlined()
        val Shuffle: ImageVector get() = ravenIconShuffleOutlined()
        val Speed: ImageVector get() = ravenIconSpeedOutlined()
        val Audiotrack: ImageVector get() = ravenIconAudiotrackOutlined()
        val Headphones: ImageVector get() = ravenIconHeadphonesOutlined()

        // Cinema, Display, Cast & Subtitles
        val Movie: ImageVector get() = ravenIconMovieOutlined()
        val GraphicEq: ImageVector get() = ravenIconGraphicEqOutlined()
        val Mic: ImageVector get() = ravenIconMicOutlined()
        val Fullscreen: ImageVector get() = ravenIconFullscreenOutlined()
        val PictureInPictureAlt: ImageVector get() = ravenIconPictureInPictureAltOutlined()
        val AspectRatio: ImageVector get() = ravenIconAspectRatioOutlined()
        val ZoomOutMap: ImageVector get() = ravenIconZoomOutMapOutlined()
        val Cast: ImageVector get() = ravenIconCastOutlined()
        val CastConnected: ImageVector get() = ravenIconCastConnectedOutlined()
        val Hd: ImageVector get() = ravenIconHdOutlined()
        val HighQuality: ImageVector get() = ravenIconHighQualityOutlined()
        val Subtitles: ImageVector get() = ravenIconSubtitlesOutlined()
        val SubtitlesOff: ImageVector get() = ravenIconSubtitlesOffOutlined()

        // Reader, Images & Comfort
        val AutoStories: ImageVector get() = ravenIconAutoStoriesOutlined()
        val MenuBook: ImageVector get() = ravenIconMenuBookOutlined()
        val Image: ImageVector get() = ravenIconImageOutlined()
        val BrokenImage: ImageVector get() = ravenIconBrokenImageOutlined()
        val ImageSearch: ImageVector get() = ravenIconImageSearchOutlined()
        val Collections: ImageVector get() = ravenIconCollectionsOutlined()
        val PhotoLibrary: ImageVector get() = ravenIconPhotoLibraryOutlined()
        val Crop: ImageVector get() = ravenIconCropOutlined()
        val Brightness6: ImageVector get() = ravenIconBrightness6Outlined()
        val BrightnessHigh: ImageVector get() = ravenIconBrightnessHighOutlined()
        val BrightnessMedium: ImageVector get() = ravenIconBrightnessMediumOutlined()
        val BrightnessLow: ImageVector get() = ravenIconBrightnessLowOutlined()
        val Contrast: ImageVector get() = ravenIconContrastOutlined()
        val Bedtime: ImageVector get() = ravenIconBedtimeOutlined()
        val BlurOn: ImageVector get() = ravenIconBlurOnOutlined()
        val Swipe: ImageVector get() = ravenIconSwipeOutlined()
        val TouchApp: ImageVector get() = ravenIconTouchAppOutlined()
        val AutoMode: ImageVector get() = ravenIconAutoModeOutlined()
        val Translate: ImageVector get() = ravenIconTranslateOutlined()
        val ScreenLockPortrait: ImageVector get() = ravenIconScreenLockPortraitOutlined()
        val Palette: ImageVector get() = ravenIconPaletteOutlined()

        // Library, Bookmarks & Social
        val BookmarkBorder: ImageVector get() = ravenIconBookmarkBorderOutlined()
        val BookmarkAdd: ImageVector get() = ravenIconBookmarkAddOutlined()
        val BookmarkAdded: ImageVector get() = ravenIconBookmarkAddedOutlined()
        val FavoriteBorder: ImageVector get() = ravenIconFavoriteBorderOutlined()
        val PushPin: ImageVector get() = ravenIconPushPinOutlined()
        val Subscriptions: ImageVector get() = ravenIconSubscriptionsOutlined()
        val CollectionsBookmark: ImageVector get() = ravenIconCollectionsBookmarkOutlined()
        val LibraryAdd: ImageVector get() = ravenIconLibraryAddOutlined()
        val History: ImageVector get() = ravenIconHistoryOutlined()
        val WatchLater: ImageVector get() = ravenIconWatchLaterOutlined()
        val Inbox: ImageVector get() = ravenIconInboxOutlined()
        val Archive: ImageVector get() = ravenIconArchiveOutlined()
        val Star: ImageVector get() = ravenIconStarOutlined()
        val ThumbUp: ImageVector get() = ravenIconThumbUpOutlined()
        val LocalFireDepartment: ImageVector get() = ravenIconLocalFireDepartmentOutlined()
        val Tag: ImageVector get() = ravenIconTagOutlined()
        val DateRange: ImageVector get() = ravenIconDateRangeOutlined()
        val Groups: ImageVector get() = ravenIconGroupsOutlined()
        val BarChart: ImageVector get() = ravenIconBarChartOutlined()

        // Downloads, Files, Folders & Cloud
        val Download: ImageVector get() = ravenIconDownloadOutlined()
        val OfflinePin: ImageVector get() = ravenIconOfflinePinOutlined()
        val Upload: ImageVector get() = ravenIconUploadOutlined()
        val UploadFile: ImageVector get() = ravenIconUploadFileOutlined()
        val FileUpload: ImageVector get() = ravenIconFileUploadOutlined()
        val Save: ImageVector get() = ravenIconSaveOutlined()
        val SaveAlt: ImageVector get() = ravenIconSaveAltOutlined()
        val Description: ImageVector get() = ravenIconDescriptionOutlined()
        val FileCopy: ImageVector get() = ravenIconFileCopyOutlined()
        val FileOpen: ImageVector get() = ravenIconFileOpenOutlined()
        val Folder: ImageVector get() = ravenIconFolderOutlined()
        val FolderOpen: ImageVector get() = ravenIconFolderOpenOutlined()
        val FolderShared: ImageVector get() = ravenIconFolderSharedOutlined()
        val FolderZip: ImageVector get() = ravenIconFolderZipOutlined()
        val Backup: ImageVector get() = ravenIconBackupOutlined()
        val CloudDone: ImageVector get() = ravenIconCloudDoneOutlined()
        val CloudDownload: ImageVector get() = ravenIconCloudDownloadOutlined()
        val CloudUpload: ImageVector get() = ravenIconCloudUploadOutlined()
        val CloudOff: ImageVector get() = ravenIconCloudOffOutlined()
        val CloudSync: ImageVector get() = ravenIconCloudSyncOutlined()

        // Security, Privacy & Auth
        val Lock: ImageVector get() = ravenIconLockOutlined()
        val LockOpen: ImageVector get() = ravenIconLockOpenOutlined()
        val Fingerprint: ImageVector get() = ravenIconFingerprintOutlined()
        val Shield: ImageVector get() = ravenIconShieldOutlined()
        val Security: ImageVector get() = ravenIconSecurityOutlined()
        val Verified: ImageVector get() = ravenIconVerifiedOutlined()
        val VerifiedUser: ImageVector get() = ravenIconVerifiedUserOutlined()
        val PrivacyTip: ImageVector get() = ravenIconPrivacyTipOutlined()
        val EnhancedEncryption: ImageVector get() = ravenIconEnhancedEncryptionOutlined()
        val AdminPanelSettings: ImageVector get() = ravenIconAdminPanelSettingsOutlined()
        val ManageAccounts: ImageVector get() = ravenIconManageAccountsOutlined()
        val Visibility: ImageVector get() = ravenIconVisibilityOutlined()
        val VisibilityOff: ImageVector get() = ravenIconVisibilityOffOutlined()
        val Cookie: ImageVector get() = ravenIconCookieOutlined()

        // Settings, Hardware, Network & Alerts
        val Settings: ImageVector get() = ravenIconSettingsOutlined()
        val Tune: ImageVector get() = ravenIconTuneOutlined()
        val SystemUpdate: ImageVector get() = ravenIconSystemUpdateOutlined()
        val Memory: ImageVector get() = ravenIconMemoryOutlined()
        val Devices: ImageVector get() = ravenIconDevicesOutlined()
        val BugReport: ImageVector get() = ravenIconBugReportOutlined()
        val Wifi: ImageVector get() = ravenIconWifiOutlined()
        val WifiTethering: ImageVector get() = ravenIconWifiTetheringOutlined()
        val NetworkCheck: ImageVector get() = ravenIconNetworkCheckOutlined()
        val QrCode2: ImageVector get() = ravenIconQrCode2Outlined()
        val QrCodeScanner: ImageVector get() = ravenIconQrCodeScannerOutlined()
        val Notifications: ImageVector get() = ravenIconNotificationsOutlined()
        val NotificationsActive: ImageVector get() = ravenIconNotificationsActiveOutlined()
        val NotificationsNone: ImageVector get() = ravenIconNotificationsNoneOutlined()
        val Info: ImageVector get() = ravenIconInfoOutlined()
        val WarningAmber: ImageVector get() = ravenIconWarningAmberOutlined()
        val ErrorOutline: ImageVector get() = ravenIconErrorOutlineOutlined()

        // Actions, Selection, Delete & Sync
        val Add: ImageVector get() = ravenIconAddOutlined()
        val Close: ImageVector get() = ravenIconCloseOutlined()
        val Check: ImageVector get() = ravenIconCheckOutlined()
        val DoneAll: ImageVector get() = ravenIconDoneAllOutlined()
        val CheckCircle: ImageVector get() = ravenIconCheckCircleOutlined()
        val Cancel: ImageVector get() = ravenIconCancelOutlined()
        val RemoveCircleOutline: ImageVector get() = ravenIconRemoveCircleOutlineOutlined()
        val Block: ImageVector get() = ravenIconBlockOutlined()
        val Edit: ImageVector get() = ravenIconEditOutlined()
        val ContentCopy: ImageVector get() = ravenIconContentCopyOutlined()
        val Share: ImageVector get() = ravenIconShareOutlined()
        val Link: ImageVector get() = ravenIconLinkOutlined()
        val AddLink: ImageVector get() = ravenIconAddLinkOutlined()
        val Delete: ImageVector get() = ravenIconDeleteOutlined()
        val DeleteOutline: ImageVector get() = ravenIconDeleteOutlineOutlined()
        val DeleteSweep: ImageVector get() = ravenIconDeleteSweepOutlined()
        val AutoDelete: ImageVector get() = ravenIconAutoDeleteOutlined()
        val CleaningServices: ImageVector get() = ravenIconCleaningServicesOutlined()
        val CheckBox: ImageVector get() = ravenIconCheckBoxOutlined()
        val CheckBoxOutlineBlank: ImageVector get() = ravenIconCheckBoxOutlineBlankOutlined()
        val RadioButtonUnchecked: ImageVector get() = ravenIconRadioButtonUncheckedOutlined()
        val SelectAll: ImageVector get() = ravenIconSelectAllOutlined()
        val Checklist: ImageVector get() = ravenIconChecklistOutlined()
        val FilterList: ImageVector get() = ravenIconFilterListOutlined()
        val Refresh: ImageVector get() = ravenIconRefreshOutlined()
        val Cached: ImageVector get() = ravenIconCachedOutlined()
        val RestartAlt: ImageVector get() = ravenIconRestartAltOutlined()
        val Restore: ImageVector get() = ravenIconRestoreOutlined()
        val Sync: ImageVector get() = ravenIconSyncOutlined()
        val SyncProblem: ImageVector get() = ravenIconSyncProblemOutlined()
        val AutoAwesome: ImageVector get() = ravenIconAutoAwesomeOutlined()
    }

    /**
     * Solid active/highlighted silhouettes with crisp optical negative-space cutouts.
     * Paired with [Outlined] for top navigation tabs, cinema controls, bookmarks, security, and badges.
     */
    object Filled {
        // Top-Level Navigation
        val Home: ImageVector get() = ravenIconHomeFilled()
        val Explore: ImageVector get() = ravenIconExploreFilled()
        val Search: ImageVector get() = ravenIconSearchFilled()
        val VideoLibrary: ImageVector get() = ravenIconVideoLibraryFilled()
        val Person: ImageVector get() = ravenIconPersonFilled()

        // Media & Cinema
        val PlayArrow: ImageVector get() = ravenIconPlayArrowFilled()
        val PlayCircle: ImageVector get() = ravenIconPlayCircleFilled()
        val Pause: ImageVector get() = ravenIconPauseFilled()
        val StopCircle: ImageVector get() = ravenIconStopCircleFilled()
        val SkipNext: ImageVector get() = ravenIconSkipNextFilled()
        val SkipPrevious: ImageVector get() = ravenIconSkipPreviousFilled()
        val FastForward: ImageVector get() = ravenIconFastForwardFilled()
        val FastRewind: ImageVector get() = ravenIconFastRewindFilled()
        val Forward10: ImageVector get() = ravenIconForward10Filled()
        val Replay10: ImageVector get() = ravenIconReplay10Filled()
        val Audiotrack: ImageVector get() = ravenIconAudiotrackFilled()
        val Headphones: ImageVector get() = ravenIconHeadphonesFilled()
        val Movie: ImageVector get() = ravenIconMovieFilled()
        val Mic: ImageVector get() = ravenIconMicFilled()
        val CastConnected: ImageVector get() = ravenIconCastConnectedFilled()
        val Hd: ImageVector get() = ravenIconHdFilled()
        val HighQuality: ImageVector get() = ravenIconHighQualityFilled()
        val Subtitles: ImageVector get() = ravenIconSubtitlesFilled()

        // Reader & Comfort
        val AutoStories: ImageVector get() = ravenIconAutoStoriesFilled()
        val MenuBook: ImageVector get() = ravenIconMenuBookFilled()
        val PhotoLibrary: ImageVector get() = ravenIconPhotoLibraryFilled()
        val BrightnessHigh: ImageVector get() = ravenIconBrightnessHighFilled()
        val Bedtime: ImageVector get() = ravenIconBedtimeFilled()

        // Library, Bookmarks & Storage
        val Bookmark: ImageVector get() = ravenIconBookmarkFilled()
        val BookmarkAdd: ImageVector get() = ravenIconBookmarkAddFilled()
        val BookmarkAdded: ImageVector get() = ravenIconBookmarkAddedFilled()
        val Favorite: ImageVector get() = ravenIconFavoriteFilled()
        val PushPin: ImageVector get() = ravenIconPushPinFilled()
        val Subscriptions: ImageVector get() = ravenIconSubscriptionsFilled()
        val CollectionsBookmark: ImageVector get() = ravenIconCollectionsBookmarkFilled()
        val WatchLater: ImageVector get() = ravenIconWatchLaterFilled()
        val Star: ImageVector get() = ravenIconStarFilled()
        val ThumbUp: ImageVector get() = ravenIconThumbUpFilled()
        val LocalFireDepartment: ImageVector get() = ravenIconLocalFireDepartmentFilled()
        val Tag: ImageVector get() = ravenIconTagFilled()
        val Download: ImageVector get() = ravenIconDownloadFilled()
        val OfflinePin: ImageVector get() = ravenIconOfflinePinFilled()
        val Folder: ImageVector get() = ravenIconFolderFilled()
        val FolderZip: ImageVector get() = ravenIconFolderZipFilled()
        val CloudDone: ImageVector get() = ravenIconCloudDoneFilled()

        // Security, Settings & Status
        val Lock: ImageVector get() = ravenIconLockFilled()
        val LockOpen: ImageVector get() = ravenIconLockOpenFilled()
        val Shield: ImageVector get() = ravenIconShieldFilled()
        val Security: ImageVector get() = ravenIconSecurityFilled()
        val Verified: ImageVector get() = ravenIconVerifiedFilled()
        val VerifiedUser: ImageVector get() = ravenIconVerifiedUserFilled()
        val PrivacyTip: ImageVector get() = ravenIconPrivacyTipFilled()
        val Visibility: ImageVector get() = ravenIconVisibilityFilled()
        val VisibilityOff: ImageVector get() = ravenIconVisibilityOffFilled()
        val Settings: ImageVector get() = ravenIconSettingsFilled()
        val Notifications: ImageVector get() = ravenIconNotificationsFilled()
        val NotificationsActive: ImageVector get() = ravenIconNotificationsActiveFilled()
        val Info: ImageVector get() = ravenIconInfoFilled()
        val WarningAmber: ImageVector get() = ravenIconWarningAmberFilled()
        val ErrorOutline: ImageVector get() = ravenIconErrorOutlineFilled()

        // Actions
        val CheckCircle: ImageVector get() = ravenIconCheckCircleFilled()
        val Cancel: ImageVector get() = ravenIconCancelFilled()
        val Delete: ImageVector get() = ravenIconDeleteFilled()
        val CheckBox: ImageVector get() = ravenIconCheckBoxFilled()
        val AutoAwesome: ImageVector get() = ravenIconAutoAwesomeFilled()
    }

    /**
     * Directional icons explicitly marked with `autoMirror = true` for RTL layout mirroring.
     */
    object AutoMirrored {
        val ArrowBack: ImageVector get() = ravenIconArrowBackAutoMirrored()
        val ArrowForward: ImageVector get() = ravenIconArrowForwardAutoMirrored()
        val Backspace: ImageVector get() = ravenIconBackspaceAutoMirrored()
        val ChromeReaderMode: ImageVector get() = ravenIconChromeReaderModeAutoMirrored()
        val DriveFileMove: ImageVector get() = ravenIconDriveFileMoveAutoMirrored()
        val KeyboardArrowRight: ImageVector get() = ravenIconKeyboardArrowRightAutoMirrored()
        val List: ImageVector get() = ravenIconListAutoMirrored()
        val Login: ImageVector get() = ravenIconLoginAutoMirrored()
        val Logout: ImageVector get() = ravenIconLogoutAutoMirrored()
        val MenuBook: ImageVector get() = ravenIconMenuBookAutoMirrored()
        val OpenInNew: ImageVector get() = ravenIconOpenInNewAutoMirrored()
        val PlaylistAdd: ImageVector get() = ravenIconPlaylistAddAutoMirrored()
        val PlaylistAddCheck: ImageVector get() = ravenIconPlaylistAddCheckAutoMirrored()
        val PlaylistPlay: ImageVector get() = ravenIconPlaylistPlayAutoMirrored()
        val QueueMusic: ImageVector get() = ravenIconQueueMusicAutoMirrored()
        val Sort: ImageVector get() = ravenIconSortAutoMirrored()
        val VolumeDown: ImageVector get() = ravenIconVolumeDownAutoMirrored()
        val VolumeOff: ImageVector get() = ravenIconVolumeOffAutoMirrored()
        val VolumeUp: ImageVector get() = ravenIconVolumeUpAutoMirrored()
    }
}
