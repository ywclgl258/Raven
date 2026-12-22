# 平台桥登记说明（2026-12-22 补录）

> 对应计划 [2026-12-21-raven-rust-core.md](../../plans/2026-12-21-raven-rust-core.md) 的
> 「两项结论必须分开」与 P9「用 P0 扫描器及人工审查对全部生产 Kotlin 和 Java 按职责分类」。
>
> 登记表唯一来源：[tools/plugin-bench/rust-boundary-allowlist.json](../../../../../tools/plugin-bench/rust-boundary-allowlist.json)；
> 本目录的 [bridges.csv](bridges.csv) 与 [boundary.csv](boundary.csv) 由扫描器生成，不手工编辑。
>
> 生成命令：

```powershell
pwsh -NoProfile -File tools/plugin-bench/check-rust-boundary.ps1
```

## 1. 什么算「平台桥」

平台桥 = 仍留在 JVM 的 Android 接入，且满足两条：

1. **只返回系统事实或执行明确指令**：不自行决定业务规则、请求策略、解析逻辑、队列或重试；
2. **有对应测试**：能用一个测试证明它的行为。

登记平台桥只表示「这一处不必迁到 Rust」，**不表示业务已迁完**，也不改变该批次的待迁清单。
未登记的命中一律留在 `boundary.csv` 里，按其所属批次继续迁。

| | 登记前 | 登记后（本次） |
|---|---:|---:|
| 边界违规（待迁） | 427 | **411** |
| 已登记平台桥 | 0 | **16** |
| 生产源码文件 | 2,217 | 2,217 |

本轮登记 10 条规则条目，命中 16 个代码位置（`CoreSecurityModule.kt` 一处规则匹配 5 行）。

上述对照用同一版扫描器测量。当日早些时候记录的 362 → 346 来自旧的 `kotlin_fallback` 规则；
本轮同时修正了该规则的误报与漏报（见第 4 节），两版口径不能混比。

## 2. 已登记的平台桥

| # | 类别 | 位置 | 平台依赖 | 保留原因 | 批次 |
|---|---|---|---|---|---|
| 1 | `prefs_store` | `core/security/.../CoreSecurityModule.kt:21,29,46,55,64` | Android Keystore + SharedPreferences | Keystore 密钥材料不得离开 Keystore；JVM 只执行「按别名加解密」这一明确指令 | P4 |
| 2 | `prefs_store` | `core/security/.../SessionVault.kt:115` | 同上 | Keystore 密文的落盘容器 | P4 |
| 3 | `prefs_store` | `core/security/.../PrivacyLockStore.kt:45` | 同上 | PIN 校验需在锁屏场景独立完成 | P4 |
| 4 | `prefs_store` | `core/security/.../WebDavCredentialStore.kt:37` | 同上 | 用户自有 WebDAV 凭据的密文容器 | P4 |
| 5 | `prefs_store` | `core/security/.../NovelTtsSourceStore.kt:49` | 同上 | 用户自配 TTS 端点的密文容器 | P4 |
| 6 | `prefs_store` | `core/security/.../LanSyncTrustStore.kt:50` | 同上 | 局域网配对密钥材料不可迁出 Keystore | P4 |
| 7 | `native_load_fallback` | `core/media/.../NcnnImageUpscalerBridge.kt:126` | `libncnn.so` / `libraven_sr.so` | 可选的端侧 AI 放大加速器；缺库时保留原图预览，是该加速能力不可用，不是业务回退 | P9 |
| 8 | `service_retry` | `feature/settings/.../auth/WebViewChallengeHtmlTransport.kt:322,326,378` | `View.postDelayed` / `Handler.postDelayed` | WebView 页内 DOM 稳定检测与空闲回收的 UI 计时器 | P5 |
| 9 | `service_retry` | `feature/settings/.../auth/SiteAuthVerification.kt:64` | `View.postDelayed` | 登录挑战页自动保存的 UI 计时器，不重发请求 | P5 |
| 10 | `service_retry` | `feature/settings/.../auth/GalleryUnlockActivity.kt:178` | `View.postDelayed` | 图库解锁页的图片 URL 收集轮询 | P5 |

## 3. 明确**不是**平台桥的命中

以下看起来像桥，实际是待迁业务，保留在 `boundary.csv`：

| 位置 | 为什么不算桥 |
|---|---|
| `core/common/.../RustParsers.kt`（13 处 `UnsatisfiedLinkError`） | 缺库时回退 Kotlin 业务实现。计划 P9 要求「缺库/错 ABI/坏协议版本明确报错」，此处必须改掉回退，不是保留 |
| `core/database/.../NativeWriter.kt:207` | 缺库时回退 Kotlin Room 写路径。原生写不可用就静默换执行者，属 P4/P9 待迁 |
| `core/database/.../SettingsDataStore.kt:158` 等 8 处 `prefs_store` | DataStore 偏好存储，计划 P4 明确要求迁移 71 个固定偏好键与 2 类动态站点键 |
| `core/media/.../download/GalleryDownloadRetry.kt`、`DownloadErrorClassifier.kt:176`、`GalleryRetryWakeupWorker.kt` | 失败分类、退避时长与唤醒调度是业务决策，P6 要迁到 Rust 持久化状态机 |
| `app/.../RavenBackgroundMaintenanceWorker.kt:96` | 周期任务的调度策略由业务决定，P6/P8 待迁 |
| `core/network/.../SignedOriginNetwork.kt`、`SiteTagBridgingCallFactory.kt` | 签名源改道与站点标记桥接属于请求路由决策，随 P3/P5 迁移 |
| `tools/site-canary/.../CanaryHttpClient.kt` | 离线基准工具的自建客户端；工具模块不参与 App 生产路径，但仍是 JVM 网络出口，需在 P9 一并退出默认构建 |

## 4. 与既有文档的差异

`docs/superpowers/acceptance/P0/20261221/baseline.md` 第 6 节记录的是登记前的基线（345 条违规、0 条平台桥）。
本次补录后违规为 411 条、平台桥 16 条。基线文档作为 P0 当日的原始快照**不回改**，
当前数字以本文件与生成的 CSV 为准。

### 扫描器 `kotlin_fallback` 规则修正

旧规则在 `RustParsers.*(` 命中位置向后 400 字符内找 `?:`，有两个方向的问题：

| 问题 | 表现 | 归因 |
|---|---|---|
| 误报 | 参数默认值里的 Elvis（如 `comic?.safeObject("comic") ?: raw`）被当成 Kotlin 回退 | 窗口从调用起点算，含调用参数与读帧 lambda |
| 漏报 | 读帧 lambda 很长时，真回退（`} ?: fallback()` 或 `}?.let { return it }`）落在 400 字符之外 | 同上 |

改为 `LookaheadAfterCall`：先按括号配对找到调用（含尾随 lambda）的结束位置，再只认「结果参与回退」的形状：

1. 同一语句内，调用结果后出现 `?:`；
2. 赋值形式：`val x = <调用>` 之后 400 字符内出现 `?:` 且片段里有 `x`（如 `return x?.map(...) ?: kotlin()`）；
3. 早返回形式：调用结果直接接 `?.let { ... return ... }`（原生成功即返回，失败继续走下面的 Kotlin 实现）。

扫描器自测新增三组夹具：`FixtureAssignFallback.kt`（赋值后 Elvis）、`FixtureEarlyReturn.kt`（`?.let { return }`）、
`FixtureNoFallback.kt`（调用内 Elvis 默认值，不得命中）。实测从 91 条变为 156 条 `kotlin_fallback`：
移除 33 条误报、补回 98 条真实回退。所有 16 条平台桥位置不受影响。

> 仍有一类回退不在该规则视野内：包装函数（`fun nativeX() = RustParsers...`）的**调用方**用
> `nativeX(...) ?: kotlinX(...)` 回退，扫描器只匹配 `RustParsers.*(`，看不到包装函数调用。
> 这类回退在 `boundary.csv` 中由包装函数定义行之外的位置体现，P9 逐文件复查时按函数对清理。

## 5. 未覆盖的桥接面

以下 Android 接入尚未进入登记表，原因是它们当前仍与业务逻辑混在同一文件内，
按文件登记会把业务一起豁免；等对应批次把业务逻辑迁走后自然变成纯桥：

- `core/media/.../playback/` 的 MediaSession、通知与前台服务（`AudioMediaSession.kt`、`RavenPlaybackService.kt`、`DownloadEventNotifications.kt`）——P7。
- `core/media/.../reader/GallerySafExport.kt` 的 SAF 文件描述符——P6/P7。
- `core/network/.../AvifBitmapDecoder.kt` 的平台解码器——P7。
- `core/media/.../cast/NativeLanHttp.kt` 的局域网控制面原生 HTTP——P7。

按计划 P9 的要求（「清点平台适配文件并对非 UI Kotlin 单独计数」），上述各项在对应批次完成时补登记。
