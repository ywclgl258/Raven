package com.raven.app.core.database.model

import kotlinx.serialization.Serializable

@Serializable
enum class NovelReadingDirection(val label: String) {
    SCROLL("上下滚动"),
    PAGED_LTR("左右翻页"),
    PAGED_RTL("右向左翻页"),
}

@Serializable
data class NovelTypographySettings(
    val fontSizeSp: Int = DEFAULT_FONT_SIZE_SP,
    val lineHeight: Float = DEFAULT_LINE_HEIGHT,
    val paragraphSpacingDp: Int = DEFAULT_PARAGRAPH_SPACING_DP,
    val paragraphIndentChars: Int = DEFAULT_PARAGRAPH_INDENT_CHARS,
    val horizontalMarginDp: Int = DEFAULT_HORIZONTAL_MARGIN_DP,
    val readingDirection: NovelReadingDirection = NovelReadingDirection.SCROLL,
    val themeId: String = DEFAULT_THEME_ID,
    val keepScreenOn: Boolean = false,
    val showStatusBar: Boolean = true,
    val volumeKeyPageTurn: Boolean = false,
    val ttsSpeechRate: Float = DEFAULT_TTS_SPEECH_RATE,
    val ttsVoiceName: String = DEFAULT_TTS_VOICE_NAME,
    /** `-1` follows the system brightness; `1..100` pins the window brightness. */
    val brightnessPercent: Int = DEFAULT_BRIGHTNESS_PERCENT,
    /** `0` disables auto-scroll; otherwise the speed in dp per second. */
    val autoScrollSpeedDp: Int = DEFAULT_AUTO_SCROLL_SPEED_DP,
) {
    fun sanitized(): NovelTypographySettings = copy(
        fontSizeSp = fontSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP),
        lineHeight = lineHeight.coerceIn(MIN_LINE_HEIGHT, MAX_LINE_HEIGHT),
        paragraphSpacingDp = paragraphSpacingDp.coerceIn(MIN_PARAGRAPH_SPACING_DP, MAX_PARAGRAPH_SPACING_DP),
        paragraphIndentChars = paragraphIndentChars.coerceIn(MIN_PARAGRAPH_INDENT_CHARS, MAX_PARAGRAPH_INDENT_CHARS),
        horizontalMarginDp = horizontalMarginDp.coerceIn(MIN_HORIZONTAL_MARGIN_DP, MAX_HORIZONTAL_MARGIN_DP),
        themeId = themeId.trim().ifEmpty { DEFAULT_THEME_ID },
        ttsSpeechRate = ttsSpeechRate.coerceIn(MIN_TTS_SPEECH_RATE, MAX_TTS_SPEECH_RATE),
        ttsVoiceName = ttsVoiceName.trim().take(200),
        brightnessPercent = brightnessPercent.coerceIn(MIN_BRIGHTNESS_PERCENT, MAX_BRIGHTNESS_PERCENT),
        autoScrollSpeedDp = autoScrollSpeedDp.coerceIn(0, MAX_AUTO_SCROLL_SPEED_DP),
    )

    companion object {
        const val DEFAULT_FONT_SIZE_SP: Int = 18
        const val MIN_FONT_SIZE_SP: Int = 14
        const val MAX_FONT_SIZE_SP: Int = 28
        const val DEFAULT_LINE_HEIGHT: Float = 1.7f
        const val MIN_LINE_HEIGHT: Float = 1.3f
        const val MAX_LINE_HEIGHT: Float = 2.2f
        const val DEFAULT_PARAGRAPH_SPACING_DP: Int = 14
        const val MIN_PARAGRAPH_SPACING_DP: Int = 4
        const val MAX_PARAGRAPH_SPACING_DP: Int = 32
        const val DEFAULT_PARAGRAPH_INDENT_CHARS: Int = 2
        const val MIN_PARAGRAPH_INDENT_CHARS: Int = 0
        const val MAX_PARAGRAPH_INDENT_CHARS: Int = 4
        const val DEFAULT_HORIZONTAL_MARGIN_DP: Int = 20
        const val MIN_HORIZONTAL_MARGIN_DP: Int = 8
        const val MAX_HORIZONTAL_MARGIN_DP: Int = 48
        const val DEFAULT_THEME_ID: String = "OBSIDIAN"
        const val DEFAULT_TTS_SPEECH_RATE: Float = 1.0f
        const val MIN_TTS_SPEECH_RATE: Float = 0.6f
        const val MAX_TTS_SPEECH_RATE: Float = 2.0f
        const val DEFAULT_TTS_VOICE_NAME: String = ""
        const val DEFAULT_BRIGHTNESS_PERCENT: Int = -1
        const val MIN_BRIGHTNESS_PERCENT: Int = -1
        const val MAX_BRIGHTNESS_PERCENT: Int = 100
        const val DEFAULT_AUTO_SCROLL_SPEED_DP: Int = 0
        const val MAX_AUTO_SCROLL_SPEED_DP: Int = 200

        /** Positive window-brightness fraction, or `-1` to follow the system setting. */
        fun brightnessFraction(percent: Int): Float =
            if (percent < 0) -1f else (percent.coerceIn(0, 100) / 100f).coerceIn(0.01f, 1f)
    }
}
