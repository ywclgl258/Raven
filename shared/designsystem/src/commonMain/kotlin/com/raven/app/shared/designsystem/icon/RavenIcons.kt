package com.raven.app.shared.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Single public catalog of Raven v2 HarmonyOS-styled vector icons.
 * Replaces `androidx.compose.material.icons` across all shared and platform UI modules.
 */
object RavenIcons {
    // Core navigation & actions
    val Home: ImageVector get() = RavenIconsCore.Home
    val Search: ImageVector get() = RavenIconsCore.Search
    val Library: ImageVector get() = RavenIconsCore.Library
    val Downloads: ImageVector get() = RavenIconsCore.Downloads
    val Settings: ImageVector get() = RavenIconsCore.Settings
    val Back: ImageVector get() = RavenIconsCore.Back
    val Close: ImageVector get() = RavenIconsCore.Close
    val ChevronLeft: ImageVector get() = RavenIconsCore.ChevronLeft
    val ChevronRight: ImageVector get() = RavenIconsCore.ChevronRight
    val ChevronDown: ImageVector get() = RavenIconsCore.ChevronDown
    val MoreVert: ImageVector get() = RavenIconsCore.MoreVert
    val Menu: ImageVector get() = RavenIconsCore.Menu
    val Refresh: ImageVector get() = RavenIconsCore.Refresh
    val Add: ImageVector get() = RavenIconsCore.Add
    val Delete: ImageVector get() = RavenIconsCore.Delete
    val Check: ImageVector get() = RavenIconsCore.Check
    val Warning: ImageVector get() = RavenIconsCore.Warning
    val Filter: ImageVector get() = RavenIconsCore.Filter
    val Sort: ImageVector get() = RavenIconsCore.Sort
    val Share: ImageVector get() = RavenIconsCore.Share
    val Edit: ImageVector get() = RavenIconsCore.Edit
    val Info: ImageVector get() = RavenIconsCore.Info

    // Media, reader, library & privacy
    val Play: ImageVector get() = RavenIconsMedia.Play
    val Pause: ImageVector get() = RavenIconsMedia.Pause
    val Fullscreen: ImageVector get() = RavenIconsMedia.Fullscreen
    val FullscreenExit: ImageVector get() = RavenIconsMedia.FullscreenExit
    val VolumeUp: ImageVector get() = RavenIconsMedia.VolumeUp
    val VolumeOff: ImageVector get() = RavenIconsMedia.VolumeOff
    val Favorite: ImageVector get() = RavenIconsMedia.Favorite
    val FavoriteBorder: ImageVector get() = RavenIconsMedia.FavoriteBorder
    val Bookmark: ImageVector get() = RavenIconsMedia.Bookmark
    val BookmarkBorder: ImageVector get() = RavenIconsMedia.BookmarkBorder
    val History: ImageVector get() = RavenIconsMedia.History
    val Folder: ImageVector get() = RavenIconsMedia.Folder
    val Video: ImageVector get() = RavenIconsMedia.Video
    val Comic: ImageVector get() = RavenIconsMedia.Comic
    val Photo: ImageVector get() = RavenIconsMedia.Photo
    val Audio: ImageVector get() = RavenIconsMedia.Audio
    val Novel: ImageVector get() = RavenIconsMedia.Novel
    val Lock: ImageVector get() = RavenIconsMedia.Lock
    val Incognito: ImageVector get() = RavenIconsMedia.Incognito
    val Eye: ImageVector get() = RavenIconsMedia.Eye
    val EyeOff: ImageVector get() = RavenIconsMedia.EyeOff
    val CloudSync: ImageVector get() = RavenIconsMedia.CloudSync
    val DownloadDone: ImageVector get() = RavenIconsMedia.DownloadDone
    val SiteSwitch: ImageVector get() = RavenIconsMedia.SiteSwitch
    val ZoomIn: ImageVector get() = RavenIconsMedia.ZoomIn
    val ZoomOut: ImageVector get() = RavenIconsMedia.ZoomOut

    /** Returns every registered icon keyed by name for contract tests and visual catalogs. */
    fun allIcons(): Map<String, ImageVector> = linkedMapOf(
        "Home" to Home,
        "Search" to Search,
        "Library" to Library,
        "Downloads" to Downloads,
        "Settings" to Settings,
        "Back" to Back,
        "Close" to Close,
        "ChevronLeft" to ChevronLeft,
        "ChevronRight" to ChevronRight,
        "ChevronDown" to ChevronDown,
        "MoreVert" to MoreVert,
        "Menu" to Menu,
        "Refresh" to Refresh,
        "Add" to Add,
        "Delete" to Delete,
        "Check" to Check,
        "Warning" to Warning,
        "Filter" to Filter,
        "Sort" to Sort,
        "Share" to Share,
        "Edit" to Edit,
        "Info" to Info,
        "Play" to Play,
        "Pause" to Pause,
        "Fullscreen" to Fullscreen,
        "FullscreenExit" to FullscreenExit,
        "VolumeUp" to VolumeUp,
        "VolumeOff" to VolumeOff,
        "Favorite" to Favorite,
        "FavoriteBorder" to FavoriteBorder,
        "Bookmark" to Bookmark,
        "BookmarkBorder" to BookmarkBorder,
        "History" to History,
        "Folder" to Folder,
        "Video" to Video,
        "Comic" to Comic,
        "Photo" to Photo,
        "Audio" to Audio,
        "Novel" to Novel,
        "Lock" to Lock,
        "Incognito" to Incognito,
        "Eye" to Eye,
        "EyeOff" to EyeOff,
        "CloudSync" to CloudSync,
        "DownloadDone" to DownloadDone,
        "SiteSwitch" to SiteSwitch,
        "ZoomIn" to ZoomIn,
        "ZoomOut" to ZoomOut,
    )
}
