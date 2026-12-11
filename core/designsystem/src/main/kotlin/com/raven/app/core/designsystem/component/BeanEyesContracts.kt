package com.raven.app.core.designsystem.component

import androidx.compose.ui.graphics.Color

/** [drawBeanEyes] 的眼睛中心、半径与身体旋转几何参数。 */
data class BeanEyesGeometry(
    val centerX: Float,
    val centerY: Float,
    val baseRadius: Float,
    val bodyRotRad: Float,
)

/** [drawBeanEyes] 的主色、强调色与错误色。 */
data class BeanEyesPalette(
    val inkColor: Color,
    val accentColor: Color,
    val errorColor: Color,
)
