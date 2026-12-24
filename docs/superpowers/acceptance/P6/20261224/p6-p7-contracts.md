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

## P6 确定性验收矩阵（补充）

下表按测试源码记录覆盖范围。上方运行结果仅对应原批次，补充断言待统一验证。Rust 路径相对 `rust/raven-parsers/src/`，JVM 与 androidTest 用文件名和方法名定位。

| 要求 | 文件与测试 | 已有断言与待验项 |
|---|---|---|
| 206 连续区间 | Rust `network/https.rs::range_header_is_accepted_and_limit_zero_streams_unbounded` | 单段 206。连续两段拼接、偏移校验及最终摘要待验 |
| 200 忽略 Range | androidTest `AudioFileDownloadSourceStreamingAndroidTest.kt::range_ignored_restarts_without_append` | 原平板记录覆盖脏 `.part` 被完整正文替换并清理。用例未断言请求携带 Range，实际续传降级待验 |
| 416 对账 | JVM `NativeSiteExchangeTest.kt::rangeResponsesStayWithTheOldClient` | 覆盖 416 响应。按本地长度决定完成或重建待验 |
| ETag 变化 | Rust `network/https.rs::identity_and_conditional_ranges_preserve_the_request_headers` | 覆盖 If-Range 请求头。换标后丢弃旧内容待验 |
| 临时文件截断 | androidTest `AudioFileDownloadSourceStreamingAndroidTest.kt::interruptedOrCancelledAudioStreamLeavesZeroPartOrTargetFiles` | 原平板记录覆盖中断与取消清理。杀进程遗留短文件后的续传待验 |
| 非法路径 | JVM `FileDownloadRecoveryContractTest.kt::restart_claims_once` | 拒绝上级路径、子目录、空串和空白名，目录与数据库无写入 |
| 空间不足与 SAF 撤权 | JVM `DownloadSpacePrecheckTest.kt::empty volume is rejected before any file write` | 注入零可用空间。真机写入中磁盘满、SAF 撤权待验 |
| 部分图片损坏 | androidTest `NativeMediaCommandsAndroidTest.kt::imageAuditRejectsTruncationEvenWhenTheAndroidDecoderFindsBounds`，Rust `media/gallery_download.rs::audit_must_verify_every_requested_page_before_commit` | 分别检查图片截断与审核结果。缺少请求页、零字节或整本缺页均拒绝提交 |
| 未校验不得完成 | Rust `media/file_download.rs::empty_or_short_units_block_even_a_valid_suffix`，`media/video_download.rs::projected_bytes_follow_the_current_snapshot_without_inferring_completion` | 文件缺口阻止推进，抓取后仍短则失败。视频仅映射 Media3 状态，字节达标不触发状态升级 |
| 修复保留记录 | JVM `FileDownloadRecoveryContractTest.kt::restart_claims_once`，androidTest `VideoDownloadQueueAndroidTest.kt::repairingCompletedIndexEntryPreservesRecordAndRequeuesSameId` | 音频 2/5 字节失败后原 ID 恢复至 5/5，核对标题、标签、分组。视频检查原 ID 仍存在。收藏与阅读播放进度待验 |
| 重启只认领一次 | JVM `FileDownloadRecoveryContractTest.kt::restart_claims_once`，Rust `media/video_download.rs::duplicate_waiters_release_only_one_slot_per_id` | 并发唤醒只抓取一次，视频候选去重。下载中、校验后、改名后三处杀进程及重启对账待真机验证 |
