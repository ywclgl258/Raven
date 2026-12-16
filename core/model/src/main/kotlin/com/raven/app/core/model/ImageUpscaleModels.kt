package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ImageUpscaleMode(val factor: Int, val label: String) {
    OFF(1, "关闭"),
    X2(2, "2×"),
    X4(4, "4×"),
    ;

    val isEnabled: Boolean get() = factor > 1

    val performanceWarning: String
        get() = when (this) {
            OFF -> ""
            X2 -> "性能预警 · 2× 会增加 GPU 负载和耗电，滑动时可能卡顿。已下载的作品可在下载中心提前超分。"
            X4 -> "性能预警 · 4× 输出像素是 2× 的 4 倍，更耗内存和电量，可能发热、卡顿。日常阅读建议选 2×。"
        }

    companion object {
        fun fromFactor(factor: Int): ImageUpscaleMode =
            entries.firstOrNull { it.factor == factor } ?: OFF
    }
}
