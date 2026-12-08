package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

private fun androidx.compose.ui.graphics.vector.PathBuilder.ravenShieldOutline() {
    moveTo(12f, 3.4f)
    lineTo(19f, 6.3f)
    lineTo(19f, 11.6f)
    curveTo(19f, 16.2f, 16f, 19.3f, 12f, 20.6f)
    curveTo(8f, 19.3f, 5f, 16.2f, 5f, 11.6f)
    lineTo(5f, 6.3f)
    close()
}

private var _lockOutlined: ImageVector? = null
internal fun ravenIconLockOutlined(): ImageVector = _lockOutlined ?: ravenIcon("Outlined.Lock") {
    strokePath {
        roundRect(4.8f, 10.4f, 19.2f, 20.2f, 2.4f)
        moveTo(8.2f, 10.4f)
        lineTo(8.2f, 7.6f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.8f, 7.6f)
        lineTo(15.8f, 10.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 14.3f, 12f, 16.7f)
    }
}.also { _lockOutlined = it }

private var _lockFilled: ImageVector? = null
internal fun ravenIconLockFilled(): ImageVector = _lockFilled ?: ravenIcon("Filled.Lock") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        moveTo(8.2f, 10.4f)
        lineTo(8.2f, 7.6f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.8f, 7.6f)
        lineTo(15.8f, 10.4f)
    }
    evenOddFillPath {
        roundRect(4.4f, 10f, 19.6f, 20.6f, 2.6f)
        circle(12f, 14.6f, 1.3f)
        roundRect(11.3f, 15.4f, 12.7f, 17.8f, 0.5f)
    }
}.also { _lockFilled = it }

private var _lockOpenOutlined: ImageVector? = null
internal fun ravenIconLockOpenOutlined(): ImageVector = _lockOpenOutlined ?: ravenIcon("Outlined.LockOpen") {
    strokePath {
        roundRect(4.8f, 10.4f, 19.2f, 20.2f, 2.4f)
        moveTo(8.2f, 10.4f)
        lineTo(8.2f, 7.6f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.5f, 6.2f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 14.3f, 12f, 16.7f)
    }
}.also { _lockOpenOutlined = it }

private var _lockOpenFilled: ImageVector? = null
internal fun ravenIconLockOpenFilled(): ImageVector = _lockOpenFilled ?: ravenIcon("Filled.LockOpen") {
    strokePath(strokeWidth = RAVEN_STROKE_BOLD) {
        moveTo(8.2f, 10.4f)
        lineTo(8.2f, 7.6f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.5f, 6.2f)
    }
    evenOddFillPath {
        roundRect(4.4f, 10f, 19.6f, 20.6f, 2.6f)
        circle(12f, 14.6f, 1.3f)
        roundRect(11.3f, 15.4f, 12.7f, 17.8f, 0.5f)
    }
}.also { _lockOpenFilled = it }

private var _fingerprintOutlined: ImageVector? = null
internal fun ravenIconFingerprintOutlined(): ImageVector = _fingerprintOutlined ?: ravenIcon("Outlined.Fingerprint") {
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(6.2f, 7.4f)
        arcTo(7.4f, 7.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.8f, 7.4f)
        moveTo(4.8f, 12.4f)
        curveTo(4.8f, 8.2f, 8f, 5.2f, 12f, 5.2f)
        curveTo(16f, 5.2f, 19.2f, 8.2f, 19.2f, 12.4f)
        curveTo(19.2f, 14.6f, 18.6f, 16.6f, 17.5f, 18.4f)
        moveTo(7.6f, 17.8f)
        curveTo(7.2f, 15.9f, 7.1f, 14f, 7.2f, 12.2f)
        curveTo(7.4f, 9.6f, 9.5f, 7.8f, 12f, 7.8f)
        curveTo(14.5f, 7.8f, 16.5f, 9.7f, 16.5f, 12.3f)
        curveTo(16.5f, 15.2f, 15.5f, 17.8f, 13.7f, 19.8f)
        moveTo(10.2f, 19.6f)
        curveTo(9.7f, 17.4f, 9.6f, 14.8f, 9.8f, 12.2f)
        arcTo(2.2f, 2.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.2f, 12.2f)
        curveTo(14.2f, 14.9f, 13.4f, 17.5f, 11.9f, 19.6f)
        moveTo(12f, 12.2f)
        curveTo(12f, 14.5f, 11.6f, 16.5f, 10.9f, 18.2f)
    }
}.also { _fingerprintOutlined = it }

private var _shieldOutlined: ImageVector? = null
internal fun ravenIconShieldOutlined(): ImageVector = _shieldOutlined ?: ravenIcon("Outlined.Shield") {
    strokePath { ravenShieldOutline() }
}.also { _shieldOutlined = it }

private var _shieldFilled: ImageVector? = null
internal fun ravenIconShieldFilled(): ImageVector = _shieldFilled ?: ravenIcon("Filled.Shield") {
    fillPath { ravenShieldOutline() }
}.also { _shieldFilled = it }

private var _securityOutlined: ImageVector? = null
internal fun ravenIconSecurityOutlined(): ImageVector = _securityOutlined ?: ravenIcon("Outlined.Security") {
    strokePath { ravenShieldOutline() }
    fillPath {
        moveTo(12f, 4.4f)
        lineTo(18f, 6.9f)
        lineTo(18f, 11.8f)
        lineTo(12f, 11.8f)
        close()
        moveTo(12f, 11.8f)
        lineTo(6f, 11.8f)
        curveTo(6f, 15.6f, 8.6f, 18.4f, 12f, 19.6f)
        close()
    }
}.also { _securityOutlined = it }

private var _securityFilled: ImageVector? = null
internal fun ravenIconSecurityFilled(): ImageVector = _securityFilled ?: ravenIcon("Filled.Security") {
    evenOddFillPath {
        ravenShieldOutline()
        moveTo(12f, 5.2f)
        lineTo(6.8f, 7.3f)
        lineTo(6.8f, 11.8f)
        lineTo(12f, 11.8f)
        close()
    }
}.also { _securityFilled = it }

private var _verifiedOutlined: ImageVector? = null
internal fun ravenIconVerifiedOutlined(): ImageVector = _verifiedOutlined ?: ravenIcon("Outlined.Verified") {
    strokePath {
        // Precision 8-point Raven seal badge
        moveTo(12f, 3.2f)
        lineTo(14.6f, 5.1f)
        lineTo(17.9f, 5.2f)
        lineTo(18.9f, 8.3f)
        lineTo(20.8f, 11f)
        lineTo(19.6f, 14.1f)
        lineTo(19.6f, 17.4f)
        lineTo(16.5f, 18.4f)
        lineTo(13.8f, 20.4f)
        lineTo(10.7f, 19.3f)
        lineTo(7.4f, 19.3f)
        lineTo(6.4f, 16.2f)
        lineTo(4.4f, 13.6f)
        lineTo(5.6f, 10.4f)
        lineTo(5.6f, 7.1f)
        lineTo(8.7f, 6.1f)
        close()
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(8.8f, 12.1f)
        lineTo(11f, 14.3f)
        lineTo(15.5f, 9.7f)
    }
}.also { _verifiedOutlined = it }

private var _verifiedFilled: ImageVector? = null
internal fun ravenIconVerifiedFilled(): ImageVector = _verifiedFilled ?: ravenIcon("Filled.Verified") {
    evenOddFillPath {
        moveTo(12f, 2.8f)
        lineTo(14.8f, 4.8f)
        lineTo(18.2f, 4.9f)
        lineTo(19.3f, 8.2f)
        lineTo(21.2f, 11f)
        lineTo(20f, 14.2f)
        lineTo(20f, 17.7f)
        lineTo(16.7f, 18.8f)
        lineTo(13.9f, 20.8f)
        lineTo(10.6f, 19.7f)
        lineTo(7.1f, 19.7f)
        lineTo(6f, 16.4f)
        lineTo(4f, 13.7f)
        lineTo(5.2f, 10.3f)
        lineTo(5.2f, 6.8f)
        lineTo(8.5f, 5.7f)
        close()
        moveTo(8.2f, 12.2f)
        lineTo(9.4f, 11f)
        lineTo(11f, 12.6f)
        lineTo(14.9f, 8.7f)
        lineTo(16.1f, 9.9f)
        lineTo(11f, 15f)
        close()
    }
}.also { _verifiedFilled = it }

private var _verifiedUserOutlined: ImageVector? = null
internal fun ravenIconVerifiedUserOutlined(): ImageVector = _verifiedUserOutlined ?: ravenIcon("Outlined.VerifiedUser") {
    strokePath { ravenShieldOutline() }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        moveTo(8.8f, 12.1f)
        lineTo(11.1f, 14.4f)
        lineTo(15.6f, 9.8f)
    }
}.also { _verifiedUserOutlined = it }

private var _verifiedUserFilled: ImageVector? = null
internal fun ravenIconVerifiedUserFilled(): ImageVector = _verifiedUserFilled ?: ravenIcon("Filled.VerifiedUser") {
    evenOddFillPath {
        ravenShieldOutline()
        moveTo(8.3f, 12.1f)
        lineTo(9.5f, 10.9f)
        lineTo(11.1f, 12.5f)
        lineTo(14.9f, 8.7f)
        lineTo(16.1f, 9.9f)
        lineTo(11.1f, 14.9f)
        close()
    }
}.also { _verifiedUserFilled = it }

private var _privacyTipOutlined: ImageVector? = null
internal fun ravenIconPrivacyTipOutlined(): ImageVector = _privacyTipOutlined ?: ravenIcon("Outlined.PrivacyTip") {
    strokePath { ravenShieldOutline() }
    opticalDot(12f, 8.5f, 1f)
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 11.4f, 12f, 16.2f)
    }
}.also { _privacyTipOutlined = it }

private var _privacyTipFilled: ImageVector? = null
internal fun ravenIconPrivacyTipFilled(): ImageVector = _privacyTipFilled ?: ravenIcon("Filled.PrivacyTip") {
    evenOddFillPath {
        ravenShieldOutline()
        circle(12f, 8.5f, 1.1f)
        roundRect(11.2f, 11f, 12.8f, 16.4f, 0.7f)
    }
}.also { _privacyTipFilled = it }

private var _enhancedEncryptionOutlined: ImageVector? = null
internal fun ravenIconEnhancedEncryptionOutlined(): ImageVector = _enhancedEncryptionOutlined ?: ravenIcon("Outlined.EnhancedEncryption") {
    strokePath {
        roundRect(4.8f, 10.4f, 19.2f, 20.2f, 2.4f)
        moveTo(8.2f, 10.4f)
        lineTo(8.2f, 7.6f)
        arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.8f, 7.6f)
        lineTo(15.8f, 10.4f)
    }
    strokePath(strokeWidth = RAVEN_STROKE_FINE) {
        line(12f, 13.1f, 12f, 17.5f)
        line(9.8f, 15.3f, 14.2f, 15.3f)
    }
}.also { _enhancedEncryptionOutlined = it }

