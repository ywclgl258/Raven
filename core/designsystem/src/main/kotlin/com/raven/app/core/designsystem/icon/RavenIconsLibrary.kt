package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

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

