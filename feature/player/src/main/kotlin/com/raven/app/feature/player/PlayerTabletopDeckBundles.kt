package com.raven.app.feature.player

import com.raven.app.core.model.TimeBookmark

/** 桌面姿态下的播放与进度拖动入口。 */
internal data class PlayerTabletopTransportActions(
    val onTogglePlayPause: () -> Unit,
    val onSeekByStep: (Boolean) -> Unit,
    val onScrubStart: () -> Unit,
    val onScrubPositionChange: (Long) -> Unit,
    val onScrubCommit: (Long) -> Unit,
    val onScrubCancel: () -> Unit,
)

/** 桌面姿态下的弹层、书签与跳过提示入口。 */
internal data class PlayerTabletopMenuActions(
    val onOpenSpeedSheet: () -> Unit,
    val onOpenQualitySheet: () -> Unit,
    val onOpenSettingsSheet: () -> Unit,
    val onOpenQueueSheet: () -> Unit,
    val onOpenAddBookmark: () -> Unit,
    val onJumpBookmark: (TimeBookmark) -> Unit,
    val onExecuteSkipPrompt: () -> Unit,
)
