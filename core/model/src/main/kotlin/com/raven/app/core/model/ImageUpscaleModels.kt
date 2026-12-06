package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ImageUpscaleMode(val factor: Int, val label: String) {
    OFF(1, "关闭"),
    X2(2, "2x"),
    X4(4, "4x"),
    X8(8, "8x"),
    ;

    val isEnabled: Boolean get() = factor > 1

    companion object {
        fun fromFactor(factor: Int): ImageUpscaleMode =
            entries.firstOrNull { it.factor == factor } ?: OFF
    }
}
