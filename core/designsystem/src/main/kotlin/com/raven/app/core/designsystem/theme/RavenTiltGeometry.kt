package com.raven.app.core.designsystem.theme

internal data class SpringTiltAngles(
    val rotationX: Float,
    val rotationY: Float,
)

/**
 * Computes physical 3D press-tilt angles (in degrees) for a pointer inside `(width x height)`:
 * pressing the right edge sinks the right side (`+rotationY`), pressing the top edge sinks the top
 * (`+rotationX`), and pressing dead center stays flat.
 */
internal fun computeSpringTiltAngles(
    pointerX: Float,
    pointerY: Float,
    width: Float,
    height: Float,
    maxDegrees: Float,
): SpringTiltAngles {
    if (!pointerX.isFinite() || !pointerY.isFinite() ||
        !width.isFinite() || !height.isFinite() || !maxDegrees.isFinite() ||
        width <= 0f || height <= 0f || maxDegrees <= 0f
    ) {
        return SpringTiltAngles(0f, 0f)
    }
    val nx = ((pointerX / width) * 2f - 1f).coerceIn(-1f, 1f)
    val ny = ((pointerY / height) * 2f - 1f).coerceIn(-1f, 1f)
    return SpringTiltAngles(
        rotationX = -ny * maxDegrees,
        rotationY = nx * maxDegrees,
    )
}
