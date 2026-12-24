# P9 默认构建切换验收（`raven.rustPlugins` / `raven.rustSqlite` 默认开启，2026-12-24）

## 改动范围

- `app/build.gradle.kts`：
  - 将 `raven.rustPlugins` 默认值从 `false` 切换为 `true`，`raven.rustSqlite` 联动默认为 `rustPlugins && (property ?: true)`（显式传 `-Praven.rustPlugins=false` 时自动联动关闭 `rustSqlite`，避免缺 `.so` 触发启动门禁失败）。
  - 新增 `-Praven.rustAbis`（默认仅 `arm64-v8a`，校验白名单 `arm64-v8a / x86_64 / armeabi-v7a / x86`，仅本地或 CI `x86_64` 模拟器按需传 `-Praven.rustAbis=x86_64`）；Debug 使用 `buildRustPlugins` 输出至 `generated/rust/jniLibs`（并在 ABI 缩减时自动清理遗留 `.so`），Release 使用独立 `buildRustRelease` 仅编译 `arm64-v8a` 至 `generated/rust/releaseJniLibs`（与 `release.ndk.abiFilters` 保持一致）。
  - 移除 `preBuild` 对 `buildRustPlugins` 的挂载，改为挂载到对应变体的 `merge*JniLibFolders`、`merge*NativeLibs` 与 `lint` 任务（`stageRustDebugSites` 同步挂载到 Debug `mergeDebugAssets` 与 Debug `lint` 任务），确保纯 JVM `:app:testDebugUnitTest` 不触发 NDK 编译且消除 Gradle 9 隐式依赖校验报错。
  - 未改动 `release.properties`、`signingConfigs` 与 `validateReleaseSigning`。
- `app/proguard-rules.pro`：
  - 将 `RustParsers` 的 keep 规则扩展为 `native <methods>;`（补齐 11 个 `*V2` JNI 符号，含启动门禁调用的 `contractVersionV2`）。
  - 补齐 `com.raven.app.core.database.NativeWriter { *; }` 与 `com.raven.app.core.media.reader.NativeImageStructure { native <methods>; }`。
- `tools/plugin-bench/native-tests.init.gradle`：第 5 行条件从 `!= 'true'` 改为 `== 'false'`，默认开启时无需再手动传 `-Praven.rustPlugins=true`。
- CI 工具链同步：
  - 新增 `.github/actions/setup-rust-android/action.yml`（安装 NDK `28.2.13676358`、Rust Android target 与 `cargo-ndk`）。
  - 接入 `.github/workflows/ci.yml`（`verify` 默认仅 `aarch64-linux-android`；`r8-smoke`、`smoke-tests`、`device-tests` 三个模拟器 job 显式传 `targets: x86_64-linux-android` 与 `-Praven.rustAbis=x86_64`）与 `.github/workflows/release-verify.yml`（`verify-release`，仅 `aarch64-linux-android`）。

## 验证矩阵与实测结果

| 验收项 | 命令 | 结果 |
|---|---|---|
| 零参数默认单元测试 | `.\gradlew.bat :app:testDebugUnitTest --no-daemon` | `BUILD SUCCESSFUL in 1m 32s`（未触发 `buildRustPlugins`） |
| 显式回退构建 | `.\gradlew.bat :app:assembleDebug "-Praven.rustPlugins=false" --no-daemon` | `BUILD SUCCESSFUL in 34s`，APK 内 `libraven_parsers.so` 计数为 `0` |
| R8 混淆冒烟（含 Lint Vital） | `.\gradlew.bat :app:assembleDebug "-Praven.r8Smoke=true" "-Praven.rustAbis=arm64-v8a" --no-daemon` | `BUILD SUCCESSFUL in 2m 26s`，APK 内仅含 `lib/arm64-v8a/libraven_parsers.so`（`10,752,832 B`），`minifyDebugWithR8` 与 `lintVitalAnalyzeDebug` 零报错 |
| **零参数默认构建（仅 arm64-v8a）** | `.\gradlew.bat :app:assembleDebug --no-daemon` | `BUILD SUCCESSFUL in 42s`，APK 仅含 `lib/arm64-v8a/libraven_parsers.so`（`10,752,832 B`，`count=1`），`generated/rust/jniLibs/x86_64/libraven_parsers.so` 已自动清理（`STALE_X86_64_EXISTS=False`） |
| 静态红线 | `pwsh -NoProfile -File scripts/check-redlines.ps1` | `Raven static redlines passed.` |

## 零参数默认 APK 平板真机验证（`25079RPDCC`，API 37 `arm64-v8a`，`com.raven.app.debug`）

使用上述**不传任何实验参数**构建的 `app-debug.apk` 与 `app-debug-androidTest.apk` 覆盖安装（均返回 `Success`，未触碰正式包 `com.raven.app`）：

- `com.raven.app.RoomRustWriteComparisonAndroidTest` → `OK (7 tests)`（`0.577s`）
- `com.raven.app.SiteCatalogUpdateAndroidTest`（`ravenUpdatePackages`） → `OK (1 test)`（`1.343s`）
- `com.raven.app.RustDeviceContractTest` → `OK (5 tests)`（`0.4s`）
- `com.raven.app.core.media.download.file.AudioFileDownloadSourceStreamingAndroidTest` → `OK (2 tests)`（`0.05s`）
- `files/diagnostics/raven.log` 实拍：
  - `12-24 10:58:59.220 INFO  RustCoreStartup: Rust native contract version 2 verified`
  - `12-24 10:58:59.303 INFO  CoreDatabaseModule: Cutover: Rust owns schema, reads and writes exclusively; Room never opened`
  - `12-24 10:58:59.339 INFO  RavenApplication: Preference import: UpToDate; using Rust preference store`
- 说明：`RustTransportAndroidTest` 中 2 项依赖 `-Praven.testInstalledBase=true` 注入的 `device-metrics`（op 900）与隔离 DEX 类加载器（未传该测试参数时 `operationCounts()` 为 `null` 且测试 APK 含 `:sites:*` 属设计行为）。

## 附记：本轮顺带采集的平板 P6/P7 既有测试状态

- 通过（5 套 / 16 项）：`VideoDownloadQueueAndroidTest`（2/2，`0.731s`）、`BackgroundPlaybackAndroidTest`（2/2，`5.099s`）、`NativeMediaCommandsAndroidTest`（4/4，`0.096s`）、`UnwrappingMediaDataSourceAndroidTest`（5/5，`0.014s`）、`LanCastMediaOpenerAndroidTest`（3/3，`0.148s`）。
- 未通过（待后续单独排查）：`CompletedDownloadPlaybackAndroidTest`（1 项 Compose 20s 等待超时）；`NativeSourceAndroidTest`（3 项失败：隔离构建下 `JavGuruSitePlugin` 缺类与 HLS seek `40000 -> 57026` 跳变）。
