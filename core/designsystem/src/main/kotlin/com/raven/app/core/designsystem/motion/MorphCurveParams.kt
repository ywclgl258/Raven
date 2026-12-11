package com.raven.app.core.designsystem.motion

/** 对齐后源/目标两条高斯曲线的中心、尺度与旋转参数。 */
data class MorphCurveParams(
    val caX: Float,
    val caY: Float,
    val cbX: Float,
    val cbY: Float,
    val theta: Float,
    val lnSigma: Float,
)
