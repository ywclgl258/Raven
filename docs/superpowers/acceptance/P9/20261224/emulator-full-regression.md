# P9 零参数构建与 `RavenAudit34` 本地模拟器全套设备回归台账（2026-12-25）

> **环境口径（严禁与真机混标）**：本台账全部设备侧实测均在本地模拟器 **`RavenAudit34`**（Android 14 / API 34，`system-images;android-34;google_apis;x86_64`，`ro.product.cpu.abilist=x86_64,arm64-v8a`，通过 `libndk_translation` 执行 `arm64-v8a` `libraven_parsers.so`）上完成。物理平板 **`25079RPDCC`（API 37 `arm64-v8a`）** 自 Batch 22 起离线，本轮未触达物理平板，物理平板复跑仍按 [residual-boundary-audit.md](residual-boundary-audit.md) 保留为「待平板在线补测」。
>
> **P10 声明**：P10 独立验收仍为 **❌ 未开始 / 未验收**；本台账仅记录执行者侧模拟器复跑与故障修复事实，执行者不代签任何验收结论。

---

## 1. 本轮模拟器实测暴露并修复的 3 个真实问题

1. **`NativeBoundaryAndroidTest.kt`（P1 新增交付物）**：首次在 `RavenAudit34` 上运行 4/5 通过、1 失败，定位到重放幂等写时 `RustContract.dispatch` 返回 `RustContract.Outcome.Empty`（而非 `Outcome.Ok(ByteArray(0))`）；修正断言后重编复跑 **`OK (5 tests)`**（`0.037s`）。
2. **库级 `androidTest` 零参数构建缺 `libraven_parsers.so`（P9 缺口）**：`core/database/build.gradle.kts` 与 `core/media/build.gradle.kts` 此前仅在传 `-I tools/plugin-bench/native-tests.init.gradle -Praven.testInstalledBase=true` 时才把 `:app:buildRustPlugins` 产物接入 `androidTest.jniLibs`。现已改为默认 `raven.rustPlugins = true` 自动接入（配置缓存友好路径），零参数执行 `:core:database:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest` 即可打包 `lib/arm64-v8a/libraven_parsers.so`。
3. **3 个库级 `androidTest` 未在默认路径显式装载原生库**：`RavenDatabaseMigrationTest`、`PersonalDataRetentionRoomTest` 与 `NativeMediaCommandsAndroidTest` 在库级测试进程中不经过 `RavenApplication.onCreate()`，此前只在 `-e ravenStrictNative true` 下调用 `RustParsers.load()`，在全仓 `0 kotlin_fallback` 后默认运行会全部报 `Rust ... unavailable`。统一补齐 `@Before fun ensureRustLoaded() { RustParsers.loadOrThrow() }` 后全部 35 项测试一次性通过。

---

## 2. 零参数 `arm64-v8a` 装包与 10 组核心 `androidTest` 结果（59 / 59 通过）

构建命令（零实验参数）：

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :core:database:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest --no-daemon
```

安装命令（强制 `arm64-v8a`，测试前 `adb shell settings put global http_proxy :0`，测毕恢复 `10.0.2.2:7897`）：

```powershell
adb -s emulator-5554 install -r -t --abi arm64-v8a app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r -t --abi arm64-v8a app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 install -r -t --abi arm64-v8a core/database/build/outputs/apk/androidTest/debug/database-debug-androidTest.apk
adb -s emulator-5554 install -r -t --abi arm64-v8a core/media/build/outputs/apk/androidTest/debug/media-debug-androidTest.apk
```

| 序号 | 测试类 | 模块 / Runner | 结果（模拟器 `RavenAudit34`） | 耗时 | 关键覆盖 |
|---:|---|---|---|---:|---|
| 1 | `NativeBoundaryAndroidTest` | `:app` | **OK (5 tests)** | `0.037s` | V2 握手、旧代次丢弃、写日志重开不重放、`ProtocolError`/`Unsupported`、`setLegacyForbidden` |
| 2 | `RustDeviceContractTest` | `:app` | **OK (5 tests)** | `1.526s` | 进度/阅读统计/标签缓存/FTS 重建/批量失败回滚 |
| 3 | `RoomRustWriteComparisonAndroidTest` | `:app` | **OK (7 tests)** | `2.821s` | `cutover_app_never_opens_room_database`、关 Room 后读写与 Flow、懒加载 DataStore 非便携键往返 |
| 4 | `VideoDownloadQueueAndroidTest` | `:app` | **OK (2 tests)** | `1.805s` | 队列调整优先级与已完成记录修复重排 |
| 5 | `LocalCommentLikesAndroidTest` | `:app` | **OK (1 test)** | `0.114s` | 原子偏好本地点赞重复更新与清除持久化 |
| 6 | `CutoverBootstrapAndroidTest` | `:core:database` | **OK (2 tests)** | `0.640s` | op `566` 原生建库、幂等触发器/默认书架、Room 回退兼容 |
| 7 | `RavenDatabaseMigrationTest` | `:core:database` | **OK (19 tests)** | `18.277s` | v1→v20 全 19 段迁移、`power_loss_keeps_one_complete_state`、万条中英文 FTS |
| 8 | `PersonalDataRetentionRoomTest` | `:core:database` | **OK (12 tests)** | `1.236s` | `rollback_emits_no_rows`、`legacy_room_writer_is_detected_when_jvm_writes_are_forbidden`、收藏/书签/并发槽位 |
| 9 | `NativeMediaCommandsAndroidTest` | `:core:media` | **OK (4 tests)** | `0.265s` | `interruptedHandoffReleasesRealMediaSessionAndPlayerListener`、图集取消落盘、截断图片拒审、重入有序 |
| 10 | `AudioFileDownloadSourceStreamingAndroidTest` | `:core:media` | **OK (2 tests)** | `0.130s` | `range_ignored_restarts_without_append`、中断取消零残留 `.part`/目标文件 |
| — | **合计（10 组）** | — | **59 / 59 通过（0 失败 / 0 跳过）** | **~27s** | 全部基于零参数构建产物与 `primaryCpuAbi=arm64-v8a` |

---

## 3. 诚实记录：未通过/跳过/阻塞项（不美化）

| 测试类 | 状态（零参数无头模拟器） | 精确原因 |
|---|---|---|
| `SiteIsolationTest` | `AssumptionViolatedException`（1 跳过） | 依赖 `-Praven.testInstalledBase=true` 注入的隔离基础包；零参数普通包按预期跳过 |
| `WorkPluginIsolationTest` | `AssumptionViolatedException`（4 跳过） | 同上，依赖测试基础包资产 |
| `RustTransportAndroidTest` | 2 失败 / 1 跳过（零参数包下） | `pinnedBasePreservesFrozenVideoRecords` 与 `controlledServerCapturesUnmigratedKindsAndErrors` 依赖测试基础包；`publicPageOpensANativeConnection` 未传 `-e ravenPublicTransport true` 跳过 |
| `CompletedDownloadPlaybackAndroidTest` | 无头模拟器阻塞（已中止） | 涉及 Activity / Compose / ExoPlayer 渲染，在 `-no-window` 无头模拟器下挂起；待带屏真机 `25079RPDCC` 复跑 |
| `NativeSourceAndroidTest` | 无头模拟器阻塞（已中止） | 同上，涉及 Media3 播放器界面渲染；待带屏真机 `25079RPDCC` 复跑 |

---

## 4. P9 缺库 / 错 ABI 设备侧 fail-closed 负例实证（`RavenAudit34`）

将同一份零参数 `app-debug.apk`（仅含 `lib/arm64-v8a/libraven_parsers.so`，不含 `x86_64` 版本）以 `--abi x86_64` 装入 `RavenAudit34`（`dumpsys package` 确认 `primaryCpuAbi=x86_64`），拉起 `com.raven.app.debug/com.raven.app.MainActivity` 后立即捕获 `AndroidRuntime:E`：

```text
12-24 18:51:24.173  6165  6165 E AndroidRuntime: FATAL EXCEPTION: main
12-24 18:51:24.173  6165  6165 E AndroidRuntime: Process: com.raven.app.debug, PID: 6165
12-24 18:51:24.173  6165  6165 E AndroidRuntime: java.lang.RuntimeException: Unable to create application com.raven.app.RavenApplication: com.raven.app.core.common.RustCoreStartupException: Failed to link libraven_parsers: incompatible ABI or missing JNI symbol
...
12-24 18:51:24.173  6165  6165 E AndroidRuntime: Caused by: com.raven.app.core.common.RustCoreStartupException: Failed to link libraven_parsers: incompatible ABI or missing JNI symbol
12-24 18:51:24.173  6165  6165 E AndroidRuntime: 	at com.raven.app.core.common.RustCoreStartupVerifier.requireReady(RustCoreStartupVerifier.kt:36)
12-24 18:51:24.173  6165  6165 E AndroidRuntime: 	at com.raven.app.RavenApplication.onCreate(RavenApplication.kt:86)
...
12-24 18:51:24.173  6165  6165 E AndroidRuntime: Caused by: java.lang.UnsatisfiedLinkError: dlopen failed: library "libraven_parsers.so" not found
12-24 18:51:24.173  6165  6165 E AndroidRuntime: 	at com.raven.app.core.common.RustParsers.loadOrThrow(RustParsers.kt:44)
```

结论（仅限模拟器 `RavenAudit34`）：缺库 / 错 ABI 时在 `RavenApplication.onCreate`（Koin 装配之前）立即明确抛出 `RustCoreStartupException` 并保留底层 `UnsatisfiedLinkError` 根因，**零静默回退 Kotlin**。测试后已恢复 `--abi arm64-v8a` 安装与原代理 `10.0.2.2:7897`。
