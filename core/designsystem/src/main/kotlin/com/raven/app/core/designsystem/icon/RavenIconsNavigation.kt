package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private var _homeOutlined: ImageVector? = null
internal fun ravenIconHomeOutlined(): ImageVector = _homeOutlined ?: ravenIcon("Outlined.Home") {
    strokePath {
        moveTo(3.2f, 10.8f)
        lineTo(11.3f, 3.9f)
        quadTo(12f, 3.3f, 12.7f, 3.9f)
        lineTo(20.8f, 10.8f)
    }
    strokePath {
        moveTo(5.2f, 9.2f)
        lineTo(5.2f, 18.7f)
        quadTo(5.2f, 20.2f, 6.7f, 20.2f)
        lineTo(17.3f, 20.2f)
        quadTo(18.8f, 20.2f, 18.8f, 18.7f)
        lineTo(18.8f, 9.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(9.8f, 20.2f)
        lineTo(9.8f, 14.6f)
        quadTo(9.8f, 13.4f, 11f, 13.4f)
        lineTo(13f, 13.4f)
        quadTo(14.2f, 13.4f, 14.2f, 14.6f)
        lineTo(14.2f, 20.2f)
    }
}.also { _homeOutlined = it }

private var _homeFilled: ImageVector? = null
internal fun ravenIconHomeFilled(): ImageVector = _homeFilled ?: ravenIcon("Filled.Home") {
    evenOddFillPath {
        moveTo(11.1f, 3.2f)
        quadTo(12f, 2.5f, 12.9f, 3.2f)
        lineTo(20.9f, 10.1f)
        quadTo(21.4f, 10.5f, 21.1f, 11.2f)
        quadTo(20.8f, 11.7f, 20.1f, 11.7f)
        lineTo(19.4f, 11.7f)
        lineTo(19.4f, 18.8f)
        quadTo(19.4f, 20.6f, 17.6f, 20.6f)
        lineTo(6.4f, 20.6f)
        quadTo(4.6f, 20.6f, 4.6f, 18.8f)
        lineTo(4.6f, 11.7f)
        lineTo(3.9f, 11.7f)
        quadTo(3.2f, 11.7f, 2.9f, 11.2f)
        quadTo(2.6f, 10.5f, 3.1f, 10.1f)
        close()
        // Negative-space doorway recess
        moveTo(10f, 14.6f)
        quadTo(10f, 13.5f, 11.1f, 13.5f)
        lineTo(12.9f, 13.5f)
        quadTo(14f, 13.5f, 14f, 14.6f)
        lineTo(14f, 20.6f)
        lineTo(10f, 20.6f)
        close()
    }
}.also { _homeFilled = it }

private var _exploreOutlined: ImageVector? = null
internal fun ravenIconExploreOutlined(): ImageVector = _exploreOutlined ?: ravenIcon("Outlined.Explore") {
    strokePath { circle(12f, 12f, 8.75f) }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(15.9f, 8.1f)
        lineTo(13.8f, 13.8f)
        lineTo(8.1f, 15.9f)
        lineTo(10.2f, 10.2f)
        close()
    }
    opticalDot(12f, 12f, 0.85f)
}.also { _exploreOutlined = it }

private var _exploreFilled: ImageVector? = null
internal fun ravenIconExploreFilled(): ImageVector = _exploreFilled ?: ravenIcon("Filled.Explore") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        // Sharp Raven blade needle cutout
        moveTo(16.3f, 7.7f)
        lineTo(13.9f, 13.9f)
        lineTo(7.7f, 16.3f)
        lineTo(10.1f, 10.1f)
        close()
    }
    opticalDot(12f, 12f, 1.05f)
}.also { _exploreFilled = it }

private var _searchOutlined: ImageVector? = null
internal fun ravenIconSearchOutlined(): ImageVector = _searchOutlined ?: ravenIcon("Outlined.Search") {
    strokePath { circle(10.75f, 10.75f, 6.45f) }
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        line(15.55f, 15.55f, 20.1f, 20.1f)
    }
}.also { _searchOutlined = it }

private var _searchFilled: ImageVector? = null
internal fun ravenIconSearchFilled(): ImageVector = _searchFilled ?: ravenIcon("Filled.Search") {
    evenOddFillPath {
        circle(10.75f, 10.75f, 7.1f)
        circle(10.75f, 10.75f, 3.3f)
    }
    strokePath(strokeWidth = 2.35f) {
        line(15.7f, 15.7f, 20.3f, 20.3f)
    }
}.also { _searchFilled = it }

private var _videoLibraryOutlined: ImageVector? = null
internal fun ravenIconVideoLibraryOutlined(): ImageVector = _videoLibraryOutlined ?: ravenIcon("Outlined.VideoLibrary") {
    strokePath {
        roundRect(7.1f, 3.7f, 20.3f, 16.9f, 2.3f)
    }
    strokePath {
        moveTo(3.8f, 7.8f)
        lineTo(3.8f, 18.2f)
        quadTo(3.8f, 20.2f, 5.8f, 20.2f)
        lineTo(16.2f, 20.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(11.9f, 7.7f)
        lineTo(16.4f, 10.3f)
        lineTo(11.9f, 12.9f)
        close()
    }
}.also { _videoLibraryOutlined = it }

private var _videoLibraryFilled: ImageVector? = null
internal fun ravenIconVideoLibraryFilled(): ImageVector = _videoLibraryFilled ?: ravenIcon("Filled.VideoLibrary") {
    evenOddFillPath {
        roundRect(6.7f, 3.2f, 20.8f, 17.3f, 2.6f)
        // Negative-space cinema play blade
        moveTo(11.8f, 7.3f)
        lineTo(17.1f, 10.25f)
        lineTo(11.8f, 13.2f)
        close()
    }
    strokePath(strokeWidth = 1.9f) {
        moveTo(3.7f, 7.6f)
        lineTo(3.7f, 18.3f)
        quadTo(3.7f, 20.3f, 5.7f, 20.3f)
        lineTo(16.4f, 20.3f)
    }
}.also { _videoLibraryFilled = it }

private var _personOutlined: ImageVector? = null
internal fun ravenIconPersonOutlined(): ImageVector = _personOutlined ?: ravenIcon("Outlined.Person") {
    strokePath { circle(12f, 7.75f, 3.45f) }
    strokePath {
        moveTo(4.7f, 19.6f)
        curveTo(4.7f, 15.9f, 7.9f, 13.9f, 12f, 13.9f)
        curveTo(16.1f, 13.9f, 19.3f, 15.9f, 19.3f, 19.6f)
    }
}.also { _personOutlined = it }

private var _personFilled: ImageVector? = null
internal fun ravenIconPersonFilled(): ImageVector = _personFilled ?: ravenIcon("Filled.Person") {
    fillPath {
        circle(12f, 7.6f, 3.9f)
        moveTo(4.1f, 19.2f)
        curveTo(4.1f, 15.2f, 7.6f, 13.2f, 12f, 13.2f)
        curveTo(16.4f, 13.2f, 19.9f, 15.2f, 19.9f, 19.2f)
        quadTo(19.9f, 20.4f, 18.7f, 20.4f)
        lineTo(5.3f, 20.4f)
        quadTo(4.1f, 20.4f, 4.1f, 19.2f)
        close()
    }
}.also { _personFilled = it }

// =============================================================================
// Directional Chevrons, Swaps, Overflow & Layouts (Outlined)
// =============================================================================

private var _expandMoreOutlined: ImageVector? = null
internal fun ravenIconExpandMoreOutlined(): ImageVector = _expandMoreOutlined ?: ravenIcon("Outlined.ExpandMore") {
    strokePath {
        moveTo(6.2f, 9.2f)
        lineTo(12f, 15f)
        lineTo(17.8f, 9.2f)
    }
}.also { _expandMoreOutlined = it }

private var _expandLessOutlined: ImageVector? = null
internal fun ravenIconExpandLessOutlined(): ImageVector = _expandLessOutlined ?: ravenIcon("Outlined.ExpandLess") {
    strokePath {
        moveTo(6.2f, 14.8f)
        lineTo(12f, 9f)
        lineTo(17.8f, 14.8f)
    }
}.also { _expandLessOutlined = it }

private var _keyboardArrowDownOutlined: ImageVector? = null
internal fun ravenIconKeyboardArrowDownOutlined(): ImageVector = _keyboardArrowDownOutlined ?: ravenIcon("Outlined.KeyboardArrowDown") {
    strokePath {
        moveTo(6.5f, 9.4f)
        lineTo(12f, 14.9f)
        lineTo(17.5f, 9.4f)
    }
}.also { _keyboardArrowDownOutlined = it }

private var _keyboardArrowUpOutlined: ImageVector? = null
internal fun ravenIconKeyboardArrowUpOutlined(): ImageVector = _keyboardArrowUpOutlined ?: ravenIcon("Outlined.KeyboardArrowUp") {
    strokePath {
        moveTo(6.5f, 14.6f)
        lineTo(12f, 9.1f)
        lineTo(17.5f, 14.6f)
    }
}.also { _keyboardArrowUpOutlined = it }

private var _verticalAlignTopOutlined: ImageVector? = null
internal fun ravenIconVerticalAlignTopOutlined(): ImageVector = _verticalAlignTopOutlined ?: ravenIcon("Outlined.VerticalAlignTop") {
    strokePath {
        line(5f, 4.5f, 19f, 4.5f)
        line(12f, 8.6f, 12f, 19.8f)
        moveTo(7.5f, 13.1f)
        lineTo(12f, 8.6f)
        lineTo(16.5f, 13.1f)
    }
}.also { _verticalAlignTopOutlined = it }

private var _swapHorizOutlined: ImageVector? = null
internal fun ravenIconSwapHorizOutlined(): ImageVector = _swapHorizOutlined ?: ravenIcon("Outlined.SwapHoriz") {
    strokePath {
        line(4.5f, 8.5f, 19.5f, 8.5f)
        moveTo(15.8f, 4.8f)
        lineTo(19.5f, 8.5f)
        lineTo(15.8f, 12.2f)
        line(19.5f, 15.5f, 4.5f, 15.5f)
        moveTo(8.2f, 11.8f)
        lineTo(4.5f, 15.5f)
        lineTo(8.2f, 19.2f)
    }
}.also { _swapHorizOutlined = it }

private var _swapVertOutlined: ImageVector? = null
internal fun ravenIconSwapVertOutlined(): ImageVector = _swapVertOutlined ?: ravenIcon("Outlined.SwapVert") {
    strokePath {
        line(8.5f, 19.5f, 8.5f, 4.5f)
        moveTo(4.8f, 8.2f)
        lineTo(8.5f, 4.5f)
        lineTo(12.2f, 8.2f)
        line(15.5f, 4.5f, 15.5f, 19.5f)
        moveTo(11.8f, 15.8f)
        lineTo(15.5f, 19.5f)
        lineTo(19.2f, 15.8f)
    }
}.also { _swapVertOutlined = it }

