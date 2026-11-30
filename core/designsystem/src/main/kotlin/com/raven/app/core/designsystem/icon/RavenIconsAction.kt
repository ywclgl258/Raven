package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

// =============================================================================
// Core Actions, Checkmarks, Cancel & Block
// =============================================================================

private var _addOutlined: ImageVector? = null
internal fun ravenIconAddOutlined(): ImageVector = _addOutlined ?: ravenIcon("Outlined.Add") {
    strokePath {
        line(12f, 5f, 12f, 19f)
        line(5f, 12f, 19f, 12f)
    }
}.also { _addOutlined = it }

private var _closeOutlined: ImageVector? = null
internal fun ravenIconCloseOutlined(): ImageVector = _closeOutlined ?: ravenIcon("Outlined.Close") {
    strokePath {
        line(6f, 6f, 18f, 18f)
        line(18f, 6f, 6f, 18f)
    }
}.also { _closeOutlined = it }

private var _checkOutlined: ImageVector? = null
internal fun ravenIconCheckOutlined(): ImageVector = _checkOutlined ?: ravenIcon("Outlined.Check") {
    strokePath {
        moveTo(5f, 12.5f)
        lineTo(9.8f, 17.3f)
        lineTo(19f, 7.5f)
    }
}.also { _checkOutlined = it }

private var _doneAllOutlined: ImageVector? = null
internal fun ravenIconDoneAllOutlined(): ImageVector = _doneAllOutlined ?: ravenIcon("Outlined.DoneAll") {
    strokePath {
        moveTo(3.2f, 12.6f)
        lineTo(7.4f, 16.8f)
        lineTo(15.6f, 8.2f)
        moveTo(11.4f, 16.8f)
        lineTo(12.2f, 17.6f)
        lineTo(20.8f, 8.2f)
    }
}.also { _doneAllOutlined = it }

private var _checkCircleOutlined: ImageVector? = null
internal fun ravenIconCheckCircleOutlined(): ImageVector = _checkCircleOutlined ?: ravenIcon("Outlined.CheckCircle") {
    strokePath { circle(12f, 12f, 8.75f) }
    strokePath {
        moveTo(8.3f, 12.2f)
        lineTo(10.9f, 14.8f)
        lineTo(15.9f, 9.5f)
    }
}.also { _checkCircleOutlined = it }

private var _checkCircleFilled: ImageVector? = null
internal fun ravenIconCheckCircleFilled(): ImageVector = _checkCircleFilled ?: ravenIcon("Filled.CheckCircle") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        moveTo(7.9f, 12.3f)
        lineTo(9.1f, 11.1f)
        lineTo(10.9f, 12.9f)
        lineTo(15f, 8.7f)
        lineTo(16.2f, 9.9f)
        lineTo(10.9f, 15.3f)
        close()
    }
}.also { _checkCircleFilled = it }

private var _cancelOutlined: ImageVector? = null
internal fun ravenIconCancelOutlined(): ImageVector = _cancelOutlined ?: ravenIcon("Outlined.Cancel") {
    strokePath { circle(12f, 12f, 8.75f) }
    strokePath {
        line(9f, 9f, 15f, 15f)
        line(15f, 9f, 9f, 15f)
    }
}.also { _cancelOutlined = it }

private var _cancelFilled: ImageVector? = null
internal fun ravenIconCancelFilled(): ImageVector = _cancelFilled ?: ravenIcon("Filled.Cancel") {
    evenOddFillPath {
        circle(12f, 12f, 9.3f)
        moveTo(8.4f, 9.6f)
        lineTo(9.6f, 8.4f)
        lineTo(12f, 10.8f)
        lineTo(14.4f, 8.4f)
        lineTo(15.6f, 9.6f)
        lineTo(13.2f, 12f)
        lineTo(15.6f, 14.4f)
        lineTo(14.4f, 15.6f)
        lineTo(12f, 13.2f)
        lineTo(9.6f, 15.6f)
        lineTo(8.4f, 14.4f)
        lineTo(10.8f, 12f)
        close()
    }
}.also { _cancelFilled = it }

private var _removeCircleOutlineOutlined: ImageVector? = null
internal fun ravenIconRemoveCircleOutlineOutlined(): ImageVector = _removeCircleOutlineOutlined ?: ravenIcon("Outlined.RemoveCircleOutline") {
    strokePath {
        circle(12f, 12f, 8.75f)
        line(8.2f, 12f, 15.8f, 12f)
    }
}.also { _removeCircleOutlineOutlined = it }

private var _blockOutlined: ImageVector? = null
internal fun ravenIconBlockOutlined(): ImageVector = _blockOutlined ?: ravenIcon("Outlined.Block") {
    strokePath {
        circle(12f, 12f, 8.75f)
        line(5.8f, 5.8f, 18.2f, 18.2f)
    }
}.also { _blockOutlined = it }

// =============================================================================
// Edit, Copy, Share & Links
// =============================================================================

private var _editOutlined: ImageVector? = null
internal fun ravenIconEditOutlined(): ImageVector = _editOutlined ?: ravenIcon("Outlined.Edit") {
    strokePath {
        moveTo(4.4f, 19.6f)
        lineTo(5.6f, 15.1f)
        lineTo(15.8f, 4.9f)
        quadTo(17f, 3.7f, 18.2f, 4.9f)
        lineTo(19.1f, 5.8f)
        quadTo(20.3f, 7f, 19.1f, 8.2f)
        lineTo(8.9f, 18.4f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(13.8f, 6.9f, 17.1f, 10.2f)
    }
}.also { _editOutlined = it }

private var _contentCopyOutlined: ImageVector? = null
internal fun ravenIconContentCopyOutlined(): ImageVector = _contentCopyOutlined ?: ravenIcon("Outlined.ContentCopy") {
    strokePath {
        roundRect(8.4f, 7.4f, 19.6f, 20.2f, 2f)
        moveTo(15.6f, 4.4f)
        quadTo(15.6f, 3.6f, 14.4f, 3.6f)
        lineTo(6.4f, 3.6f)
        quadTo(4.6f, 3.6f, 4.6f, 5.4f)
        lineTo(4.6f, 15.8f)
        quadTo(4.6f, 16.6f, 5.4f, 16.6f)
    }
}.also { _contentCopyOutlined = it }

private var _shareOutlined: ImageVector? = null
internal fun ravenIconShareOutlined(): ImageVector = _shareOutlined ?: ravenIcon("Outlined.Share") {
    strokePath {
        circle(17.2f, 5.8f, 2.4f)
        circle(6.8f, 12f, 2.4f)
        circle(17.2f, 18.2f, 2.4f)
        line(8.9f, 10.7f, 15.1f, 7.1f)
        line(8.9f, 13.3f, 15.1f, 16.9f)
    }
}.also { _shareOutlined = it }

private var _linkOutlined: ImageVector? = null
internal fun ravenIconLinkOutlined(): ImageVector = _linkOutlined ?: ravenIcon("Outlined.Link") {
    strokePath {
        moveTo(10f, 8.2f)
        lineTo(7.2f, 8.2f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, 7.2f, 15.8f)
        lineTo(10f, 15.8f)
        moveTo(14f, 8.2f)
        lineTo(16.8f, 8.2f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16.8f, 15.8f)
        lineTo(14f, 15.8f)
        line(8.6f, 12f, 15.4f, 12f)
    }
}.also { _linkOutlined = it }

private var _addLinkOutlined: ImageVector? = null
internal fun ravenIconAddLinkOutlined(): ImageVector = _addLinkOutlined ?: ravenIcon("Outlined.AddLink") {
    strokePath {
        moveTo(10f, 8.2f)
        lineTo(7.2f, 8.2f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, 7.2f, 15.8f)
        lineTo(10f, 15.8f)
        moveTo(14f, 8.2f)
        lineTo(16.8f, 8.2f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 20.5f, 11.4f)
        line(8.6f, 12f, 14f, 12f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(17.6f, 13.8f, 17.6f, 19.6f)
        line(14.7f, 16.7f, 20.5f, 16.7f)
    }
}.also { _addLinkOutlined = it }

// =============================================================================
// Delete & Cleanup
// =============================================================================

private var _deleteOutlined: ImageVector? = null
internal fun ravenIconDeleteOutlined(): ImageVector = _deleteOutlined ?: ravenIcon("Outlined.Delete") {
    strokePath {
        line(4.4f, 6.4f, 19.6f, 6.4f)
        moveTo(9.2f, 6.4f)
        lineTo(9.2f, 4.6f)
        quadTo(9.2f, 3.6f, 10.2f, 3.6f)
        lineTo(13.8f, 3.6f)
        quadTo(14.8f, 3.6f, 14.8f, 4.6f)
        lineTo(14.8f, 6.4f)
        moveTo(6.2f, 6.4f)
        lineTo(7.1f, 18.6f)
        quadTo(7.2f, 20.2f, 8.8f, 20.2f)
        lineTo(15.2f, 20.2f)
        quadTo(16.8f, 20.2f, 16.9f, 18.6f)
        lineTo(17.8f, 6.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(10.1f, 10.4f, 10.4f, 16.6f)
        line(13.9f, 10.4f, 13.6f, 16.6f)
    }
}.also { _deleteOutlined = it }

private var _deleteFilled: ImageVector? = null
internal fun ravenIconDeleteFilled(): ImageVector = _deleteFilled ?: ravenIcon("Filled.Delete") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        line(4.4f, 6.2f, 19.6f, 6.2f)
        moveTo(9.2f, 6.2f)
        lineTo(9.2f, 4.5f)
        quadTo(9.2f, 3.5f, 10.2f, 3.5f)
        lineTo(13.8f, 3.5f)
        quadTo(14.8f, 3.5f, 14.8f, 4.5f)
        lineTo(14.8f, 6.2f)
    }
    evenOddFillPath {
        moveTo(5.9f, 7.6f)
        lineTo(18.1f, 7.6f)
        lineTo(17.2f, 18.8f)
        quadTo(17.1f, 20.5f, 15.4f, 20.5f)
        lineTo(8.6f, 20.5f)
        quadTo(6.9f, 20.5f, 6.8f, 18.8f)
        close()
        roundRect(9.4f, 10.2f, 10.9f, 17.2f, 0.6f)
        roundRect(13.1f, 10.2f, 14.6f, 17.2f, 0.6f)
    }
}.also { _deleteFilled = it }

private var _deleteOutlineOutlined: ImageVector? = null
internal fun ravenIconDeleteOutlineOutlined(): ImageVector = _deleteOutlineOutlined ?: ravenIcon("Outlined.DeleteOutline") {
    strokePath {
        line(4.4f, 6.4f, 19.6f, 6.4f)
        moveTo(9.2f, 6.4f)
        lineTo(9.2f, 4.6f)
        quadTo(9.2f, 3.6f, 10.2f, 3.6f)
        lineTo(13.8f, 3.6f)
        quadTo(14.8f, 3.6f, 14.8f, 4.6f)
        lineTo(14.8f, 6.4f)
        moveTo(6.2f, 6.4f)
        lineTo(7.1f, 18.6f)
        quadTo(7.2f, 20.2f, 8.8f, 20.2f)
        lineTo(15.2f, 20.2f)
        quadTo(16.8f, 20.2f, 16.9f, 18.6f)
        lineTo(17.8f, 6.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(10.1f, 10.4f, 10.4f, 16.6f)
        line(13.9f, 10.4f, 13.6f, 16.6f)
    }
}.also { _deleteOutlineOutlined = it }

private var _deleteSweepOutlined: ImageVector? = null
internal fun ravenIconDeleteSweepOutlined(): ImageVector = _deleteSweepOutlined ?: ravenIcon("Outlined.DeleteSweep") {
    strokePath {
        line(3.4f, 7f, 13.6f, 7f)
        moveTo(6.6f, 7f)
        lineTo(6.6f, 5.2f)
        lineTo(10.4f, 5.2f)
        lineTo(10.4f, 7f)
        moveTo(4.6f, 7f)
        lineTo(5.3f, 17.8f)
        quadTo(5.4f, 19.4f, 7f, 19.4f)
        lineTo(10f, 19.4f)
        quadTo(11.6f, 19.4f, 11.7f, 17.8f)
        lineTo(12.4f, 7f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(15.2f, 9f, 20.6f, 9f)
        line(15.2f, 13f, 19.4f, 13f)
        line(15.2f, 17f, 18f, 17f)
    }
}.also { _deleteSweepOutlined = it }

private var _autoDeleteOutlined: ImageVector? = null
internal fun ravenIconAutoDeleteOutlined(): ImageVector = _autoDeleteOutlined ?: ravenIcon("Outlined.AutoDelete") {
    strokePath {
        line(3.6f, 6.4f, 15.4f, 6.4f)
        moveTo(7.4f, 6.4f)
        lineTo(7.4f, 4.6f)
        lineTo(11.6f, 4.6f)
        lineTo(11.6f, 6.4f)
        moveTo(5f, 6.4f)
        lineTo(5.7f, 17.6f)
        quadTo(5.8f, 19.2f, 7.4f, 19.2f)
        lineTo(10.6f, 19.2f)
        moveTo(14f, 6.4f)
        lineTo(13.6f, 10.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        circle(16.4f, 16.4f, 4.2f)
        moveTo(16.4f, 14.3f)
        lineTo(16.4f, 16.5f)
        lineTo(18f, 17.5f)
    }
}.also { _autoDeleteOutlined = it }

private var _cleaningServicesOutlined: ImageVector? = null
internal fun ravenIconCleaningServicesOutlined(): ImageVector = _cleaningServicesOutlined ?: ravenIcon("Outlined.CleaningServices") {
    strokePath {
        roundRect(9.8f, 3.2f, 14.2f, 10.6f, 1.8f)
        moveTo(6.4f, 10.6f)
        lineTo(17.6f, 10.6f)
        lineTo(19.6f, 19.2f)
        quadTo(19.9f, 20.4f, 18.6f, 20.4f)
        lineTo(5.4f, 20.4f)
        quadTo(4.1f, 20.4f, 4.4f, 19.2f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(9.2f, 16.2f, 9.2f, 20.4f)
        line(12f, 15.2f, 12f, 20.4f)
        line(14.8f, 16.2f, 14.8f, 20.4f)
    }
}.also { _cleaningServicesOutlined = it }

// =============================================================================
// Selection, Lists & Filters
// =============================================================================

private var _checkBoxOutlined: ImageVector? = null
internal fun ravenIconCheckBoxOutlined(): ImageVector = _checkBoxOutlined ?: ravenIcon("Outlined.CheckBox") {
    strokePath {
        roundRect(4.2f, 4.2f, 19.8f, 19.8f, 2.6f)
    }
    strokePath {
        moveTo(8f, 12.2f)
        lineTo(10.8f, 15f)
        lineTo(16.2f, 9.2f)
    }
}.also { _checkBoxOutlined = it }

private var _checkBoxFilled: ImageVector? = null
internal fun ravenIconCheckBoxFilled(): ImageVector = _checkBoxFilled ?: ravenIcon("Filled.CheckBox") {
    evenOddFillPath {
        roundRect(3.8f, 3.8f, 20.2f, 20.2f, 2.8f)
        moveTo(7.6f, 12.3f)
        lineTo(8.8f, 11.1f)
        lineTo(10.8f, 13.1f)
        lineTo(15.2f, 8.6f)
        lineTo(16.4f, 9.8f)
        lineTo(10.8f, 15.5f)
        close()
    }
}.also { _checkBoxFilled = it }

private var _checkBoxOutlineBlankOutlined: ImageVector? = null
internal fun ravenIconCheckBoxOutlineBlankOutlined(): ImageVector = _checkBoxOutlineBlankOutlined ?: ravenIcon("Outlined.CheckBoxOutlineBlank") {
    strokePath {
        roundRect(4.2f, 4.2f, 19.8f, 19.8f, 2.6f)
    }
}.also { _checkBoxOutlineBlankOutlined = it }

private var _radioButtonUncheckedOutlined: ImageVector? = null
internal fun ravenIconRadioButtonUncheckedOutlined(): ImageVector = _radioButtonUncheckedOutlined ?: ravenIcon("Outlined.RadioButtonUnchecked") {
    strokePath {
        circle(12f, 12f, 8.5f)
    }
}.also { _radioButtonUncheckedOutlined = it }

private var _selectAllOutlined: ImageVector? = null
internal fun ravenIconSelectAllOutlined(): ImageVector = _selectAllOutlined ?: ravenIcon("Outlined.SelectAll") {
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        // Dashed selection frame corners + center target
        moveTo(4f, 7f)
        lineTo(4f, 4f)
        lineTo(7f, 4f)
        line(10.5f, 4f, 13.5f, 4f)
        moveTo(17f, 4f)
        lineTo(20f, 4f)
        lineTo(20f, 7f)
        line(20f, 10.5f, 20f, 13.5f)
        moveTo(20f, 17f)
        lineTo(20f, 20f)
        lineTo(17f, 20f)
        line(13.5f, 20f, 10.5f, 20f)
        moveTo(7f, 20f)
        lineTo(4f, 20f)
        lineTo(4f, 17f)
        line(4f, 13.5f, 4f, 10.5f)
    }
    strokePath {
        roundRect(8.4f, 8.4f, 15.6f, 15.6f, 1.3f)
    }
}.also { _selectAllOutlined = it }

private var _checklistOutlined: ImageVector? = null
internal fun ravenIconChecklistOutlined(): ImageVector = _checklistOutlined ?: ravenIcon("Outlined.Checklist") {
    strokePath {
        moveTo(3.8f, 7.6f)
        lineTo(5.8f, 9.6f)
        lineTo(9.4f, 5.8f)
        line(12.2f, 7.8f, 20.2f, 7.8f)
        moveTo(3.8f, 15.8f)
        lineTo(5.8f, 17.8f)
        lineTo(9.4f, 14f)
        line(12.2f, 16f, 20.2f, 16f)
    }
}.also { _checklistOutlined = it }

private var _filterListOutlined: ImageVector? = null
internal fun ravenIconFilterListOutlined(): ImageVector = _filterListOutlined ?: ravenIcon("Outlined.FilterList") {
    strokePath {
        line(4f, 6.8f, 20f, 6.8f)
        line(6.8f, 12f, 17.2f, 12f)
        line(9.8f, 17.2f, 14.2f, 17.2f)
    }
}.also { _filterListOutlined = it }

// =============================================================================
// Refresh, Sync, Restore & Magic Sparkles
// =============================================================================

private var _refreshOutlined: ImageVector? = null
internal fun ravenIconRefreshOutlined(): ImageVector = _refreshOutlined ?: ravenIcon("Outlined.Refresh") {
    strokePath {
        moveTo(19.2f, 8.4f)
        arcTo(7.8f, 7.8f, 0f, isMoreThanHalf = true, isPositiveArc = false, 19.4f, 14.6f)
        moveTo(15.6f, 8.6f)
        lineTo(19.4f, 8.8f)
        lineTo(19.6f, 5f)
    }
}.also { _refreshOutlined = it }

private var _cachedOutlined: ImageVector? = null
internal fun ravenIconCachedOutlined(): ImageVector = _cachedOutlined ?: ravenIcon("Outlined.Cached") {
    strokePath {
        moveTo(19.3f, 9.4f)
        arcTo(7.8f, 7.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6f, 6.8f)
        moveTo(16.1f, 9.4f)
        lineTo(19.5f, 9.6f)
        lineTo(19.7f, 6.2f)
        moveTo(4.7f, 14.6f)
        arcTo(7.8f, 7.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, 18f, 17.2f)
        moveTo(7.9f, 14.6f)
        lineTo(4.5f, 14.4f)
        lineTo(4.3f, 17.8f)
    }
}.also { _cachedOutlined = it }

private var _restartAltOutlined: ImageVector? = null
internal fun ravenIconRestartAltOutlined(): ImageVector = _restartAltOutlined ?: ravenIcon("Outlined.RestartAlt") {
    strokePath {
        moveTo(12f, 4.4f)
        arcTo(7.6f, 7.6f, 0f, isMoreThanHalf = true, isPositiveArc = true, 5.2f, 15.4f)
        moveTo(8.8f, 4.6f)
        lineTo(12.2f, 4.4f)
        lineTo(10.4f, 7.4f)
    }
}.also { _restartAltOutlined = it }

private var _restoreOutlined: ImageVector? = null
internal fun ravenIconRestoreOutlined(): ImageVector = _restoreOutlined ?: ravenIcon("Outlined.Restore") {
    strokePath {
        moveTo(4.4f, 9f)
        arcTo(8.1f, 8.1f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4.7f, 15.2f)
        moveTo(4.5f, 5f)
        lineTo(4.4f, 9f)
        lineTo(8.4f, 9f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(12f, 7.8f)
        lineTo(12f, 12.2f)
        lineTo(15.2f, 14.2f)
    }
}.also { _restoreOutlined = it }

private var _syncOutlined: ImageVector? = null
internal fun ravenIconSyncOutlined(): ImageVector = _syncOutlined ?: ravenIcon("Outlined.Sync") {
    strokePath {
        moveTo(19.2f, 8.8f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.2f, 6.2f)
        moveTo(19.2f, 4.8f)
        lineTo(19.2f, 8.8f)
        lineTo(15.2f, 8.8f)
        moveTo(4.8f, 15.2f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.8f, 17.8f)
        moveTo(4.8f, 19.2f)
        lineTo(4.8f, 15.2f)
        lineTo(8.8f, 15.2f)
    }
}.also { _syncOutlined = it }

private var _syncProblemOutlined: ImageVector? = null
internal fun ravenIconSyncProblemOutlined(): ImageVector = _syncProblemOutlined ?: ravenIcon("Outlined.SyncProblem") {
    strokePath {
        moveTo(19.2f, 8.8f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 6.8f, 5.8f)
        moveTo(19.2f, 4.8f)
        lineTo(19.2f, 8.8f)
        lineTo(15.2f, 8.8f)
        moveTo(4.8f, 15.2f)
        arcTo(7.9f, 7.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 17.2f, 18.2f)
        moveTo(4.8f, 19.2f)
        lineTo(4.8f, 15.2f)
        lineTo(8.8f, 15.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 8.6f, 12f, 12.6f)
    }
    opticalDot(12f, 15.4f, 0.95f)
}.also { _syncProblemOutlined = it }

private var _autoAwesomeOutlined: ImageVector? = null
internal fun ravenIconAutoAwesomeOutlined(): ImageVector = _autoAwesomeOutlined ?: ravenIcon("Outlined.AutoAwesome") {
    strokePath {
        // Sharp 4-point Raven feather star
        moveTo(10f, 4f)
        quadTo(10.6f, 9.4f, 16f, 10f)
        quadTo(10.6f, 10.6f, 10f, 16f)
        quadTo(9.4f, 10.6f, 4f, 10f)
        quadTo(9.4f, 9.4f, 10f, 4f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(17.8f, 14f)
        quadTo(18.1f, 16.9f, 20.8f, 17.2f)
        quadTo(18.1f, 17.5f, 17.8f, 20.2f)
        quadTo(17.5f, 17.5f, 14.8f, 17.2f)
        quadTo(17.5f, 16.9f, 17.8f, 14f)
        close()
    }
}.also { _autoAwesomeOutlined = it }

private var _autoAwesomeFilled: ImageVector? = null
internal fun ravenIconAutoAwesomeFilled(): ImageVector = _autoAwesomeFilled ?: ravenIcon("Filled.AutoAwesome") {
    fillPath {
        moveTo(10f, 3.2f)
        quadTo(10.8f, 9.2f, 16.8f, 10f)
        quadTo(10.8f, 10.8f, 10f, 16.8f)
        quadTo(9.2f, 10.8f, 3.2f, 10f)
        quadTo(9.2f, 9.2f, 10f, 3.2f)
        close()
        moveTo(17.8f, 13.4f)
        quadTo(18.2f, 16.8f, 21.4f, 17.2f)
        quadTo(18.2f, 17.6f, 17.8f, 20.8f)
        quadTo(17.4f, 17.6f, 14.2f, 17.2f)
        quadTo(17.4f, 16.8f, 17.8f, 13.4f)
        close()
    }
}.also { _autoAwesomeFilled = it }
