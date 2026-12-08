package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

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

