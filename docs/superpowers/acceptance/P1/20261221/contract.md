# P1 契约、取消与可观测性 · 交付记录

对应方案 P1。本批在 V1 帧旁建立 V2 契约，不改变任何已有操作号语义，V1 路径保持不变。

## 已完成

| 项 | 位置 | 说明 |
|---|---|---|
| V2 帧与结果分类 | `rust/raven-parsers/src/contract.rs` | 版本握手 `VERSION=2`；结果 `Ok/Empty/Unsupported/AuthRequired/Challenge/Cancelled/Timeout/NetworkError/ParseError/StorageError/ProtocolError`；坏帧一律 `ProtocolError`，不再以空结果触发宿主回退 |
| 请求标识与代次 | 同上 | `dispatch(version, requestId, operation, sessionEpoch, routeEpoch, payload)`；`advance_epochs` 后旧代次的迟到结果返回 `Stale`/`Cancelled` 并丢弃，不带结果体 |
| 取消 | 同上 | `cancel(requestId) -> Cancelled / AlreadyFinished`；调度期间不持锁，取消与代次切换不被运行中的操作阻塞 |
| 协作式中断 | `dispatch_frame` | 操作执行后、写日志与交付前检查 `state_of`：已取消的请求不写日志、不交付结果体 |
| 写幂等 | `Dispatcher::apply_write` / `dispatch_frame` | 幂等键随载荷传入；已应用的键不再执行；`FileJournal` 追加并 fsync，重启后仍拒绝重放；日志失败返回 `StorageError` |
| 可观测性 | `Telemetry` / `telemetryV2` | 按操作记录 dispatched/delivered/cancelled/stale/writeApplied/writeRefused/unsupported/protocolError/elapsedNanos，仅聚合计数，不含正文、URL、凭据或个人标识 |
| 禁止旧业务测试模式 | `setLegacyForbiddenV2` / `legacyObservedV2` / `legacyCountsV2` | 原生无结果、Kotlin 接管时计数；模式开启时立即抛 `IllegalStateException` 失败，计数留痕可核对 |
| 宿主 API | `core/common/.../RustContract.kt` | 请求编码、结果解码、遥测读取、旧业务模式开关；宿主侧先校验 requestId 与 operation |
| JNI 入口 | `RustParsers.kt` | `contractVersionV2/openJournalV2/setEpochsV2/dispatchV2/cancelV2/telemetryV2/resetTelemetryV2/legacyObservedV2/setLegacyForbiddenV2/legacyViolationV2/legacyCountsV2` |

## 验证

- Rust：352 测试通过；`cargo fmt --check` 与 `cargo clippy --all-targets --all-features -- -D warnings` 通过。
  契约测试含 `stale_result_is_discarded`、`write_is_not_replayed`、`bad_frame_never_falls_back`、
  `dispatch_runs_the_operation_and_returns_a_body`、`dispatch_refuses_a_repeated_write_key`、
  `telemetry_counts_delivered_unsupported_and_bad_frames`、
  `cancelled_request_never_reaches_the_write_or_the_new_session`、`legacy_mode_is_armed_and_reports_the_violation`。
- JVM：`testDebugUnitTest` 全量单测与 `:detekt` `BUILD SUCCESSFUL`；`:core:common:test` 通过。
- 原生：`:nativeRegression`（`-Praven.nativeCoverage=true -Praven.rustPlugins=true -Praven.testInstalledBase=true`）76 测试 0 失败；
  `RustContractNativeTest` 在真实原生库上验证握手、结果体、坏帧、旧代次、未知操作、遥测计数与禁止旧业务模式。
- 文档基线与静态红线通过。

## 尚未完成（P1 之后）

- 真实网络/流式取消：当前协作式中断覆盖契约层的写与交付；P3 网络传输与 P6 下载流的中断需在对应批次接入。
- 重试观测：契约层不重试；重试计数属于 P3/P6 的传输与下载状态机。
- 请求来源标签：遥测按操作号聚合，未记录调用方来源标签。
- `RustParsers.decode` 的旧业务计数只在原生返回空结果时触发；纯 Kotlin 解析入口（边界扫描器 `kotlin_preparse` 项）仍需在 P5/P9 迁移。

## 2026-12-25 遥测口径补充（Batch 29）

- **聚合口径不变**：当前 V2 遥测（`telemetryV2()` / `legacyCountsV2()`，以及宿主侧 device-metrics 读取入口 `RustParsers.operationCounts()` 的 op `900`）只按 `operation` ID 做确定性聚合计数（每操作 ok/missing 两个计数，见 `rust/raven-parsers/src/device_metrics.rs`）。任何路径都不记录 URL、请求体、响应正文、凭据或个人标识；快照仅含非零 `(kind, ok, missing)` 三元组。
- **调用方来源标签（`source`）尚未上线**：线框中刻意未加入来源标签字段，避免在来源路由验证完成前把可归因信息写入遥测帧。该项明确作为开放审计项挂在 P1/P10 清单（见 [plan-checklist-audit.md](../../P8/20261224/plan-checklist-audit.md)「P1 JNI 契约、取消与可观测性」一节），与 Batch 29 新增的设备侧 `app/src/androidTest/kotlin/com/raven/app/NativeBoundaryAndroidTest.kt`（对应此前缺口的桌面等价物 `RustContractNativeTest.kt`）一并由 P10 独立验收复核。
