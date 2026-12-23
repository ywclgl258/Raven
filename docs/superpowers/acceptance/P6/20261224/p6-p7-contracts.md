# P6 / P7 计划命名契约测试验收记录（2026-12-24）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P6 与 P7。
> 本批 5 个命名测试由 OMP（`magpie/auto/deepseek-v4.1-flash --thinking=low`）编写；代码审核、主机端 JVM、平板真机验证与本地提交由主控完成。

## 新增测试清单

| 批次 | 测试名 | 文件位置 | 验证语义 |
|---|---|---|---|
| P6 | `range_ignored_restarts_without_append` | `core/media/src/androidTest/kotlin/com/raven/app/core/media/download/file/AudioFileDownloadSourceStreamingAndroidTest.kt` | 预写脏 `.part` 后服务端忽略 `Range` 返回 200 完整正文，落盘字节精确等于新载荷、不含脏前缀、`.part` 已清理 |
| P6 | `restart_claims_once` | `core/media/src/test/kotlin/com/raven/app/core/media/download/file/FileDownloadRecoveryContractTest.kt` | 并发触发 `onNetworkChanged(true)` 与 3 次 `resume(id)`，`fetch` 仅认领执行 1 次并最终 `COMPLETED` |
| P7 | `stale_player_callback_is_ignored` | `core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackSessionContractTest.kt` | `refresh` 挂起期间 `generation` 递增，旧回调放行后返回 `false`、`switchStream` 0 次、不覆盖 `availableStreams` |
| P7 | `media_range_uses_rust` | `core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackSessionContractTest.kt` | 匿名非签名带 `Range` 的 `MEDIA` 请求挂 `NativePublicRead(0)`；投屏与签名源不挂 |
| P7 | `autoplay_keeps_window_mode` | `feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt` | 全局与站点级 `autoFullscreen = true` 且横屏 `1920x1080` 下，`autoplay = true` 零次发射 `RequestAutoFullscreen` |

## 验收结果

- **静态红线**：`pwsh -NoProfile -File scripts/check-redlines.ps1` → `Raven static redlines passed.`
- **主机端 Gradle**：`:core:media:testDebugUnitTest :feature:player:testDebugUnitTest :core:media:assembleDebugAndroidTest --no-daemon` → `BUILD SUCCESSFUL in 1m 19s`
- **平板真机（API 37 `arm64-v8a`，`25079RPDCC`）**：
  - `com.raven.app.core.media.download.file.AudioFileDownloadSourceStreamingAndroidTest` → `OK (2 tests)`（`0.04s`，含 `interruptedOrCancelledAudioStreamLeavesZeroPartOrTargetFiles` 与 `range_ignored_restarts_without_append`）

## 边界说明

- 本批完成计划点名的 P6/P7 契约护栏；下载状态机、播放会话与投屏决策整体仍按原计划分批迁至 Rust。
