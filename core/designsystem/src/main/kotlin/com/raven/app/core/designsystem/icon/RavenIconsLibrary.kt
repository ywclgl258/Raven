package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

// =============================================================================
// Bookmarks, Favorites, Pins & Subscriptions
// =============================================================================

private var _bookmarkBorderOutlined: ImageVector? = null
internal fun ravenIconBookmarkBorderOutlined(): ImageVector = _bookmarkBorderOutlined ?: ravenIcon("Outlined.BookmarkBorder") {
    strokePath {
        moveTo(6.4f, 5.2f)
        quadTo(6.4f, 3.8f, 7.8f, 3.8f)
        lineTo(16.2f, 3.8f)
        quadTo(17.6f, 3.8f, 17.6f, 5.2f)
        lineTo(17.6f, 20f)
        lineTo(12f, 16.4f)
        lineTo(6.4f, 20f)
        close()
    }
}.also { _bookmarkBorderOutlined = it }

private var _bookmarkFilled: ImageVector? = null
internal fun ravenIconBookmarkFilled(): ImageVector = _bookmarkFilled ?: ravenIcon("Filled.Bookmark") {
    fillPath {
        moveTo(5.8f, 5f)
        quadTo(5.8f, 3.4f, 7.4f, 3.4f)
        lineTo(16.6f, 3.4f)
        quadTo(18.2f, 3.4f, 18.2f, 5f)
        lineTo(18.2f, 20.5f)
        lineTo(12f, 16.6f)
        lineTo(5.8f, 20.5f)
        close()
    }
}.also { _bookmarkFilled = it }

private var _bookmarkAddOutlined: ImageVector? = null
internal fun ravenIconBookmarkAddOutlined(): ImageVector = _bookmarkAddOutlined ?: ravenIcon("Outlined.BookmarkAdd") {
    strokePath {
        moveTo(17.6f, 11.4f)
        lineTo(17.6f, 20f)
        lineTo(12f, 16.4f)
        lineTo(6.4f, 20f)
        lineTo(6.4f, 5.2f)
        quadTo(6.4f, 3.8f, 7.8f, 3.8f)
        lineTo(12.8f, 3.8f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(17.6f, 3.6f, 17.6f, 8.8f)
        line(15f, 6.2f, 20.2f, 6.2f)
    }
}.also { _bookmarkAddOutlined = it }

private var _bookmarkAddFilled: ImageVector? = null
internal fun ravenIconBookmarkAddFilled(): ImageVector = _bookmarkAddFilled ?: ravenIcon("Filled.BookmarkAdd") {
    evenOddFillPath {
        moveTo(5.8f, 5f)
        quadTo(5.8f, 3.4f, 7.4f, 3.4f)
        lineTo(16.6f, 3.4f)
        quadTo(18.2f, 3.4f, 18.2f, 5f)
        lineTo(18.2f, 20.5f)
        lineTo(12f, 16.6f)
        lineTo(5.8f, 20.5f)
        close()
        // Negative-space plus cutout
        roundRect(11.2f, 7.2f, 12.8f, 13.2f, 0.5f)
        roundRect(9f, 9.4f, 15f, 11f, 0.5f)
    }
}.also { _bookmarkAddFilled = it }

private var _bookmarkAddedOutlined: ImageVector? = null
internal fun ravenIconBookmarkAddedOutlined(): ImageVector = _bookmarkAddedOutlined ?: ravenIcon("Outlined.BookmarkAdded") {
    strokePath {
        moveTo(17.6f, 11.4f)
        lineTo(17.6f, 20f)
        lineTo(12f, 16.4f)
        lineTo(6.4f, 20f)
        lineTo(6.4f, 5.2f)
        quadTo(6.4f, 3.8f, 7.8f, 3.8f)
        lineTo(12.5f, 3.8f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(14.8f, 6.4f)
        lineTo(16.8f, 8.4f)
        lineTo(20.6f, 4.4f)
    }
}.also { _bookmarkAddedOutlined = it }

private var _bookmarkAddedFilled: ImageVector? = null
internal fun ravenIconBookmarkAddedFilled(): ImageVector = _bookmarkAddedFilled ?: ravenIcon("Filled.BookmarkAdded") {
    evenOddFillPath {
        moveTo(5.8f, 5f)
        quadTo(5.8f, 3.4f, 7.4f, 3.4f)
        lineTo(16.6f, 3.4f)
        quadTo(18.2f, 3.4f, 18.2f, 5f)
        lineTo(18.2f, 20.5f)
        lineTo(12f, 16.6f)
        lineTo(5.8f, 20.5f)
        close()
        // Negative-space checkmark cutout
        moveTo(9.2f, 10.4f)
        lineTo(10.3f, 9.3f)
        lineTo(11.4f, 10.4f)
        lineTo(14.1f, 7.7f)
        lineTo(15.2f, 8.8f)
        lineTo(11.4f, 12.6f)
        close()
    }
}.also { _bookmarkAddedFilled = it }

private var _favoriteBorderOutlined: ImageVector? = null
internal fun ravenIconFavoriteBorderOutlined(): ImageVector = _favoriteBorderOutlined ?: ravenIcon("Outlined.FavoriteBorder") {
    strokePath {
        moveTo(12f, 19.6f)
        curveTo(7.4f, 16.5f, 3.7f, 13.1f, 3.7f, 8.9f)
        curveTo(3.7f, 6.1f, 5.9f, 4.2f, 8.4f, 4.2f)
        curveTo(10.1f, 4.2f, 11.4f, 5.1f, 12f, 6.4f)
        curveTo(12.6f, 5.1f, 13.9f, 4.2f, 15.6f, 4.2f)
        curveTo(18.1f, 4.2f, 20.3f, 6.1f, 20.3f, 8.9f)
        curveTo(20.3f, 13.1f, 16.6f, 16.5f, 12f, 19.6f)
        close()
    }
}.also { _favoriteBorderOutlined = it }

private var _favoriteFilled: ImageVector? = null
internal fun ravenIconFavoriteFilled(): ImageVector = _favoriteFilled ?: ravenIcon("Filled.Favorite") {
    fillPath {
        moveTo(12f, 20.4f)
        curveTo(6.9f, 17f, 3.1f, 13.3f, 3.1f, 8.8f)
        curveTo(3.1f, 5.6f, 5.6f, 3.6f, 8.4f, 3.6f)
        curveTo(10.1f, 3.6f, 11.4f, 4.6f, 12f, 5.9f)
        curveTo(12.6f, 4.6f, 13.9f, 3.6f, 15.6f, 3.6f)
        curveTo(18.4f, 3.6f, 20.9f, 5.6f, 20.9f, 8.8f)
        curveTo(20.9f, 13.3f, 17.1f, 17f, 12f, 20.4f)
        close()
    }
}.also { _favoriteFilled = it }

private var _pushPinOutlined: ImageVector? = null
internal fun ravenIconPushPinOutlined(): ImageVector = _pushPinOutlined ?: ravenIcon("Outlined.PushPin") {
    strokePath {
        moveTo(8.4f, 4.2f)
        lineTo(15.6f, 4.2f)
        lineTo(14.5f, 10.2f)
        lineTo(17.4f, 13.6f)
        lineTo(6.6f, 13.6f)
        lineTo(9.5f, 10.2f)
        close()
        line(12f, 13.6f, 12f, 20.4f)
    }
}.also { _pushPinOutlined = it }

private var _pushPinFilled: ImageVector? = null
internal fun ravenIconPushPinFilled(): ImageVector = _pushPinFilled ?: ravenIcon("Filled.PushPin") {
    fillPath {
        moveTo(7.9f, 3.6f)
        lineTo(16.1f, 3.6f)
        lineTo(14.9f, 10.1f)
        lineTo(18f, 14f)
        lineTo(6f, 14f)
        lineTo(9.1f, 10.1f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        line(12f, 13.8f, 12f, 20.6f)
    }
}.also { _pushPinFilled = it }

private var _subscriptionsOutlined: ImageVector? = null
internal fun ravenIconSubscriptionsOutlined(): ImageVector = _subscriptionsOutlined ?: ravenIcon("Outlined.Subscriptions") {
    strokePath {
        line(6.8f, 4.2f, 17.2f, 4.2f)
        line(5f, 7.4f, 19f, 7.4f)
        roundRect(3.5f, 10.6f, 20.5f, 19.8f, 2.1f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(10.5f, 13.1f)
        lineTo(14.8f, 15.2f)
        lineTo(10.5f, 17.3f)
        close()
    }
}.also { _subscriptionsOutlined = it }

private var _subscriptionsFilled: ImageVector? = null
internal fun ravenIconSubscriptionsFilled(): ImageVector = _subscriptionsFilled ?: ravenIcon("Filled.Subscriptions") {
    strokePath {
        line(6.8f, 4.1f, 17.2f, 4.1f)
        line(5f, 7.3f, 19f, 7.3f)
    }
    evenOddFillPath {
        roundRect(3.2f, 10.3f, 20.8f, 20.1f, 2.3f)
        moveTo(10.3f, 12.8f)
        lineTo(15.2f, 15.2f)
        lineTo(10.3f, 17.6f)
        close()
    }
}.also { _subscriptionsFilled = it }

private var _collectionsBookmarkOutlined: ImageVector? = null
internal fun ravenIconCollectionsBookmarkOutlined(): ImageVector = _collectionsBookmarkOutlined ?: ravenIcon("Outlined.CollectionsBookmark") {
    strokePath {
        roundRect(7f, 3.8f, 20.2f, 17f, 2.2f)
        moveTo(3.8f, 7.8f)
        lineTo(3.8f, 18.2f)
        quadTo(3.8f, 20.2f, 5.8f, 20.2f)
        lineTo(16.4f, 20.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(12.2f, 3.8f)
        lineTo(12.2f, 11f)
        lineTo(14.8f, 9.3f)
        lineTo(17.4f, 11f)
        lineTo(17.4f, 3.8f)
    }
}.also { _collectionsBookmarkOutlined = it }

private var _collectionsBookmarkFilled: ImageVector? = null
internal fun ravenIconCollectionsBookmarkFilled(): ImageVector = _collectionsBookmarkFilled ?: ravenIcon("Filled.CollectionsBookmark") {
    evenOddFillPath {
        roundRect(6.7f, 3.3f, 20.7f, 17.3f, 2.4f)
        moveTo(12.4f, 3.3f)
        lineTo(17.2f, 3.3f)
        lineTo(17.2f, 11.4f)
        lineTo(14.8f, 9.6f)
        lineTo(12.4f, 11.4f)
        close()
    }
    strokePath(strokeWidth = 1.9f) {
        moveTo(3.7f, 7.6f)
        lineTo(3.7f, 18.3f)
        quadTo(3.7f, 20.3f, 5.7f, 20.3f)
        lineTo(16.4f, 20.3f)
    }
}.also { _collectionsBookmarkFilled = it }

private var _libraryAddOutlined: ImageVector? = null
internal fun ravenIconLibraryAddOutlined(): ImageVector = _libraryAddOutlined ?: ravenIcon("Outlined.LibraryAdd") {
    strokePath {
        roundRect(7f, 3.8f, 20.2f, 17f, 2.2f)
        moveTo(3.8f, 7.8f)
        lineTo(3.8f, 18.2f)
        quadTo(3.8f, 20.2f, 5.8f, 20.2f)
        lineTo(16.4f, 20.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(13.6f, 7.4f, 13.6f, 13.4f)
        line(10.6f, 10.4f, 16.6f, 10.4f)
    }
}.also { _libraryAddOutlined = it }

// =============================================================================
// History, Watch Later, Inbox, Archive, Discovery & Tags
// =============================================================================

private var _historyOutlined: ImageVector? = null
internal fun ravenIconHistoryOutlined(): ImageVector = _historyOutlined ?: ravenIcon("Outlined.History") {
    strokePath {
        moveTo(4.1f, 8.8f)
        arcTo(8.3f, 8.3f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4.4f, 15.2f)
        moveTo(4.2f, 4.8f)
        lineTo(4.1f, 8.8f)
        lineTo(8.1f, 8.8f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(12f, 7.8f)
        lineTo(12f, 12.2f)
        lineTo(15.2f, 14f)
    }
}.also { _historyOutlined = it }

private var _watchLaterOutlined: ImageVector? = null
internal fun ravenIconWatchLaterOutlined(): ImageVector = _watchLaterOutlined ?: ravenIcon("Outlined.WatchLater") {
    strokePath { circle(12f, 12f, 8.75f) }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(12f, 7.2f)
        lineTo(12f, 12.2f)
        lineTo(15.6f, 14.2f)
    }
}.also { _watchLaterOutlined = it }

private var _watchLaterFilled: ImageVector? = null
internal fun ravenIconWatchLaterFilled(): ImageVector = _watchLaterFilled ?: ravenIcon("Filled.WatchLater") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        moveTo(11.1f, 6.8f)
        lineTo(12.9f, 6.8f)
        lineTo(12.9f, 11.7f)
        lineTo(16.2f, 13.6f)
        lineTo(15.3f, 15.1f)
        lineTo(11.1f, 12.7f)
        close()
    }
}.also { _watchLaterFilled = it }

private var _inboxOutlined: ImageVector? = null
internal fun ravenIconInboxOutlined(): ImageVector = _inboxOutlined ?: ravenIcon("Outlined.Inbox") {
    strokePath {
        roundRect(3.8f, 4.2f, 20.2f, 19.8f, 2.4f)
        moveTo(3.8f, 14.2f)
        lineTo(8.4f, 14.2f)
        quadTo(9.4f, 17f, 12f, 17f)
        quadTo(14.6f, 17f, 15.6f, 14.2f)
        lineTo(20.2f, 14.2f)
    }
}.also { _inboxOutlined = it }

private var _archiveOutlined: ImageVector? = null
internal fun ravenIconArchiveOutlined(): ImageVector = _archiveOutlined ?: ravenIcon("Outlined.Archive") {
    strokePath {
        roundRect(3.2f, 4.2f, 20.8f, 8.4f, 1.5f)
        moveTo(4.6f, 8.4f)
        lineTo(4.6f, 18f)
        quadTo(4.6f, 19.8f, 6.4f, 19.8f)
        lineTo(17.6f, 19.8f)
        quadTo(19.4f, 19.8f, 19.4f, 18f)
        lineTo(19.4f, 8.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(9.6f, 12.6f, 14.4f, 12.6f)
    }
}.also { _archiveOutlined = it }

private var _starOutlined: ImageVector? = null
internal fun ravenIconStarOutlined(): ImageVector = _starOutlined ?: ravenIcon("Outlined.Star") {
    strokePath {
        moveTo(12f, 3.6f)
        lineTo(14.6f, 8.9f)
        lineTo(20.4f, 9.7f)
        lineTo(16.2f, 13.8f)
        lineTo(17.2f, 19.6f)
        lineTo(12f, 16.8f)
        lineTo(6.8f, 19.6f)
        lineTo(7.8f, 13.8f)
        lineTo(3.6f, 9.7f)
        lineTo(9.4f, 8.9f)
        close()
    }
}.also { _starOutlined = it }

private var _starFilled: ImageVector? = null
internal fun ravenIconStarFilled(): ImageVector = _starFilled ?: ravenIcon("Filled.Star") {
    fillPath {
        moveTo(12f, 2.9f)
        lineTo(14.9f, 8.7f)
        lineTo(21.2f, 9.6f)
        lineTo(16.6f, 14f)
        lineTo(17.7f, 20.3f)
        lineTo(12f, 17.3f)
        lineTo(6.3f, 20.3f)
        lineTo(7.4f, 14f)
        lineTo(2.8f, 9.6f)
        lineTo(9.1f, 8.7f)
        close()
    }
}.also { _starFilled = it }

private var _thumbUpOutlined: ImageVector? = null
internal fun ravenIconThumbUpOutlined(): ImageVector = _thumbUpOutlined ?: ravenIcon("Outlined.ThumbUp") {
    strokePath {
        roundRect(3.6f, 10.6f, 7.6f, 19.8f, 1.4f)
        moveTo(7.6f, 10.8f)
        lineTo(11.3f, 4.4f)
        quadTo(12f, 3.4f, 13.1f, 3.8f)
        quadTo(14.4f, 4.4f, 14.1f, 6.2f)
        lineTo(13.3f, 9.6f)
        lineTo(18.4f, 9.6f)
        quadTo(20.3f, 9.6f, 20f, 11.6f)
        lineTo(19f, 17.9f)
        quadTo(18.7f, 19.8f, 16.8f, 19.8f)
        lineTo(7.6f, 19.8f)
    }
}.also { _thumbUpOutlined = it }

private var _thumbUpFilled: ImageVector? = null
internal fun ravenIconThumbUpFilled(): ImageVector = _thumbUpFilled ?: ravenIcon("Filled.ThumbUp") {
    fillPath {
        roundRect(3.2f, 10.3f, 7.2f, 20.1f, 1.6f)
        moveTo(8.4f, 10.3f)
        lineTo(11.6f, 4.2f)
        quadTo(12.2f, 3.1f, 13.5f, 3.6f)
        quadTo(14.8f, 4.2f, 14.4f, 6.1f)
        lineTo(13.6f, 9.4f)
        lineTo(18.6f, 9.4f)
        quadTo(20.7f, 9.4f, 20.3f, 11.5f)
        lineTo(19.2f, 18.1f)
        quadTo(18.9f, 20.1f, 16.8f, 20.1f)
        lineTo(8.4f, 20.1f)
        close()
    }
}.also { _thumbUpFilled = it }

private var _localFireDepartmentOutlined: ImageVector? = null
internal fun ravenIconLocalFireDepartmentOutlined(): ImageVector = _localFireDepartmentOutlined ?: ravenIcon("Outlined.LocalFireDepartment") {
    strokePath {
        moveTo(12.4f, 3.2f)
        curveTo(12.4f, 3.2f, 18.4f, 7.3f, 18.4f, 13.2f)
        arcTo(6.4f, 6.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5.6f, 13.2f)
        curveTo(5.6f, 10.5f, 7f, 8.2f, 8.4f, 6.8f)
        curveTo(8.4f, 8.8f, 9.6f, 9.7f, 10.2f, 9.7f)
        curveTo(10.2f, 6.6f, 12.4f, 3.2f, 12.4f, 3.2f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(12f, 19.6f)
        curveTo(10.3f, 19.6f, 9.2f, 18.3f, 9.2f, 16.7f)
        curveTo(9.2f, 15.1f, 10.5f, 13.7f, 12f, 12.4f)
        curveTo(13.5f, 13.7f, 14.8f, 15.1f, 14.8f, 16.7f)
        curveTo(14.8f, 18.3f, 13.7f, 19.6f, 12f, 19.6f)
        close()
    }
}.also { _localFireDepartmentOutlined = it }

private var _localFireDepartmentFilled: ImageVector? = null
internal fun ravenIconLocalFireDepartmentFilled(): ImageVector = _localFireDepartmentFilled ?: ravenIcon("Filled.LocalFireDepartment") {
    evenOddFillPath {
        moveTo(12.5f, 2.7f)
        curveTo(12.5f, 2.7f, 19f, 7f, 19f, 13.2f)
        arcTo(7f, 7f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5f, 13.2f)
        curveTo(5f, 10.3f, 6.6f, 7.8f, 8.1f, 6.3f)
        curveTo(8.1f, 8.5f, 9.4f, 9.4f, 10f, 9.4f)
        curveTo(10f, 6.1f, 12.5f, 2.7f, 12.5f, 2.7f)
        close()
        // Inner flame negative cutout
        moveTo(12f, 18.6f)
        curveTo(10.4f, 18.6f, 9.4f, 17.4f, 9.4f, 16f)
        curveTo(9.4f, 14.6f, 10.6f, 13.4f, 12f, 12.1f)
        curveTo(13.4f, 13.4f, 14.6f, 14.6f, 14.6f, 16f)
        curveTo(14.6f, 17.4f, 13.6f, 18.6f, 12f, 18.6f)
        close()
    }
}.also { _localFireDepartmentFilled = it }

private var _tagOutlined: ImageVector? = null
internal fun ravenIconTagOutlined(): ImageVector = _tagOutlined ?: ravenIcon("Outlined.Tag") {
    strokePath {
        line(9.5f, 4.2f, 7.5f, 19.8f)
        line(16.5f, 4.2f, 14.5f, 19.8f)
        line(4.5f, 9.2f, 19.8f, 9.2f)
        line(4.2f, 14.8f, 19.5f, 14.8f)
    }
}.also { _tagOutlined = it }

private var _tagFilled: ImageVector? = null
internal fun ravenIconTagFilled(): ImageVector = _tagFilled ?: ravenIcon("Filled.Tag") {
    strokePath(strokeWidth = 2.35f) {
        line(9.5f, 4.2f, 7.5f, 19.8f)
        line(16.5f, 4.2f, 14.5f, 19.8f)
        line(4.5f, 9.2f, 19.8f, 9.2f)
        line(4.2f, 14.8f, 19.5f, 14.8f)
    }
}.also { _tagFilled = it }

private var _dateRangeOutlined: ImageVector? = null
internal fun ravenIconDateRangeOutlined(): ImageVector = _dateRangeOutlined ?: ravenIcon("Outlined.DateRange") {
    strokePath {
        roundRect(3.6f, 5.2f, 20.4f, 20.2f, 2.2f)
        line(3.6f, 9.6f, 20.4f, 9.6f)
        line(8.2f, 3.2f, 8.2f, 6.6f)
        line(15.8f, 3.2f, 15.8f, 6.6f)
    }
    opticalDot(8.2f, 13.4f, 1.05f)
    opticalDot(12f, 13.4f, 1.05f)
    opticalDot(15.8f, 13.4f, 1.05f)
    opticalDot(8.2f, 16.8f, 1.05f)
    opticalDot(12f, 16.8f, 1.05f)
}.also { _dateRangeOutlined = it }

private var _groupsOutlined: ImageVector? = null
internal fun ravenIconGroupsOutlined(): ImageVector = _groupsOutlined ?: ravenIcon("Outlined.Groups") {
    strokePath {
        circle(12f, 8.2f, 2.8f)
        moveTo(7.4f, 19.2f)
        curveTo(7.4f, 16.2f, 9.4f, 14.6f, 12f, 14.6f)
        curveTo(14.6f, 14.6f, 16.6f, 16.2f, 16.6f, 19.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        circle(5.8f, 10.2f, 2f)
        moveTo(2.8f, 18.6f)
        curveTo(2.8f, 16.6f, 4.1f, 15.4f, 5.9f, 15.4f)
        circle(18.2f, 10.2f, 2f)
        moveTo(21.2f, 18.6f)
        curveTo(21.2f, 16.6f, 19.9f, 15.4f, 18.1f, 15.4f)
    }
}.also { _groupsOutlined = it }

private var _barChartOutlined: ImageVector? = null
internal fun ravenIconBarChartOutlined(): ImageVector = _barChartOutlined ?: ravenIcon("Outlined.BarChart") {
    strokePath {
        roundRect(4.2f, 11.4f, 8.2f, 19.8f, 1.1f)
        roundRect(10f, 4.2f, 14f, 19.8f, 1.1f)
        roundRect(15.8f, 8.6f, 19.8f, 19.8f, 1.1f)
    }
}.also { _barChartOutlined = it }

// =============================================================================
// AutoMirrored Library, Lists & Playlists (autoMirror = true)
// =============================================================================

private var _listAutoMirrored: ImageVector? = null
internal fun ravenIconListAutoMirrored(): ImageVector = _listAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.List",
    autoMirror = true,
) {
    opticalDot(5.2f, 7f, 1.15f)
    opticalDot(5.2f, 12f, 1.15f)
    opticalDot(5.2f, 17f, 1.15f)
    strokePath {
        line(9f, 7f, 19.8f, 7f)
        line(9f, 12f, 19.8f, 12f)
        line(9f, 17f, 19.8f, 17f)
    }
}.also { _listAutoMirrored = it }

private var _playlistAddAutoMirrored: ImageVector? = null
internal fun ravenIconPlaylistAddAutoMirrored(): ImageVector = _playlistAddAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.PlaylistAdd",
    autoMirror = true,
) {
    strokePath {
        line(3.8f, 6.8f, 16.5f, 6.8f)
        line(3.8f, 11.4f, 16.5f, 11.4f)
        line(3.8f, 16f, 11.5f, 16f)
        line(17.2f, 13.4f, 17.2f, 19.6f)
        line(14.1f, 16.5f, 20.3f, 16.5f)
    }
}.also { _playlistAddAutoMirrored = it }

private var _playlistAddCheckAutoMirrored: ImageVector? = null
internal fun ravenIconPlaylistAddCheckAutoMirrored(): ImageVector = _playlistAddCheckAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.PlaylistAddCheck",
    autoMirror = true,
) {
    strokePath {
        line(3.8f, 6.8f, 16.5f, 6.8f)
        line(3.8f, 11.4f, 16.5f, 11.4f)
        line(3.8f, 16f, 10.6f, 16f)
        moveTo(13.2f, 16.6f)
        lineTo(15.6f, 19f)
        lineTo(20.4f, 14f)
    }
}.also { _playlistAddCheckAutoMirrored = it }

private var _sortAutoMirrored: ImageVector? = null
internal fun ravenIconSortAutoMirrored(): ImageVector = _sortAutoMirrored ?: ravenIcon(
    name = "AutoMirrored.Sort",
    autoMirror = true,
) {
    strokePath {
        line(4f, 6.8f, 20f, 6.8f)
        line(4f, 12f, 15.2f, 12f)
        line(4f, 17.2f, 10.4f, 17.2f)
    }
}.also { _sortAutoMirrored = it }
