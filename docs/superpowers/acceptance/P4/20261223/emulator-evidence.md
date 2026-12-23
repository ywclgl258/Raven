# P3/P4/P5 本地模拟器复跑证据（2026-12-23）

平板当时离线，改用本地 AVD `RavenAudit34` 执行设备侧用例。平板恢复在线后已于 2026-12-23 复跑同样一套
设备用例（真机 API 37 通过，见 [tablet-evidence.md](tablet-evidence.md)），本文模拟器证据保留作环境对照。
**性质**：模拟器（API 34，x86_64 镜像 + `libndk_translation` 跑 arm64-v8a），不等同于平板 API 37；结论按「模拟器」
记录，平板最终复跑仍保留。

## 环境与装包

- AVD：`RavenAudit34`，Android 14（API 34），镜像 `system-images;android-34;google_apis;x86_64`；
  `ro.product.cpu.abilist=x86_64,arm64-v8a`，`ro.dalvik.vm.native.bridge=libndk_translation.so`，
  `ro.enable.native.bridge.exec=1`。
- 构建：`./gradlew "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" "-Praven.rustSqlite=true" :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon`
  - `app-debug.apk` 67,907,083 字节，sha256 `8967813f42c7bd287aa468dc64ec84b79b6d9e8b9a9456f540c46d067d0cafc9`
  - 安装后 `dumpsys package com.raven.app.debug`：`primaryCpuAbi=arm64-v8a`，`versionName=1.1.15-debug`；
    `lib/arm64/libraven_parsers.so` 10,558,784 字节，sha256 `cd2e4331cf7586d0b02984b3392c6571e3ad6730136e9eec5b15679b3f04bdbf`
- 装包必须带 `--abi arm64-v8a`（JNI 库只编了 arm64-v8a；不带时系统选中 x86_64 slice，`libraven_parsers.so` 不会被安装，
  `RustParsers.load()` 失败）：
  ```powershell
  adb install -r -t --abi arm64-v8a app/build/outputs/apk/debug/app-debug.apk
  adb install -r -t --abi arm64-v8a app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  ```

### 两个模拟器环境坑

1. **全局 HTTP 代理**：AVD 原先 `settings get global http_proxy` 为 `10.0.2.2:7897`。回环受控服务端用例
   （`CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions`、`SiteCatalogUpdateAndroidTest`）会拿到
   代理返回的 `Update service HTTP 502` / 失败；测试前清掉：
   `adb shell settings put global http_proxy :0`。
   `RustTransportAndroidTest#publicPageOpensANativeConnection`（e-hentai 公网页）**需要**该代理才能过：
   临时 `settings put global http_proxy 10.0.2.2:7897`，跑完改回 `:0`。
2. **更新通道 fixture**：`SiteCatalogUpdateAndroidTest` 需要
   `-e ravenUpdatePackages /data/user/0/com.raven.app.debug/files/raven-update`，先把
   `tools/site-canary/build/site-plugins/{worker,mangacopy,copynovel,hanime1}.dex` 推进私有目录：
   ```powershell
   adb shell mkdir -p /data/local/tmp/raven-update
   adb push tools/site-canary/build/site-plugins/worker.dex .../  # 四个文件
   adb shell "run-as com.raven.app.debug sh -c 'mkdir -p files/raven-update && cp /data/local/tmp/raven-update/*.dex files/raven-update/'"
   ```

## 用例结果

| 用例 | 参数 | 结果 | 原始输出 |
|---|---|---|---|
| `RustTransportAndroidTest`（类） | 无 | `OK (3 tests)`（`publicPageOpensANativeConnection` 未传参数时 assume 跳过） | [emulator-RustTransportAndroidTest.txt](emulator-RustTransportAndroidTest.txt) |
| `RustTransportAndroidTest#publicPageOpensANativeConnection` | `-e ravenPublicTransport true` + 临时代理 | `OK (1 test)` | [emulator-RustTransport-publicPage.txt](emulator-RustTransport-publicPage.txt) |
| `RustDeviceContractTest` | 无 | `OK (5 tests)` | [emulator-RustDeviceContractTest.txt](emulator-RustDeviceContractTest.txt) |
| `PlatformSqliteProbeAndroidTest` | 无 | `OK (1 test)` | [emulator-PlatformSqliteProbeAndroidTest.txt](emulator-PlatformSqliteProbeAndroidTest.txt) |
| `RoomRustWriteComparisonAndroidTest` | 无（需 rustSqlite 构建） | `OK (4 tests)`（第 5 个 `rust_commit_notifies_room_observers` 仍 `@Ignore`） | [emulator-RoomRustWriteComparisonAndroidTest.txt](emulator-RoomRustWriteComparisonAndroidTest.txt) |
| `CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions` | `-e ravenCopyCompare controlled`（清代理后） | `OK (1 test)` | [emulator-CopyVersionComparison-controlled.txt](emulator-CopyVersionComparison-controlled.txt) |
| `CopyVersionComparisonAndroidTest#comparePublicHome`（fixture） | `-e ravenCopyCompare fixture -e ravenMetrics true -e ravenStrictNative true` | `OK (1 test)` | [emulator-CopyVersionComparison-fixture.txt](emulator-CopyVersionComparison-fixture.txt) |
| `CopyVersionComparisonAndroidTest#comparePublicHome`（live） | `-e ravenCopyCompare live -e ravenMetrics true` | `OK (1 test)`；两站 `home|populated`，current 请求 `matched` | [emulator-CopyVersionComparison-live.txt](emulator-CopyVersionComparison-live.txt) |
| `SiteCatalogUpdateAndroidTest` | `-e ravenUpdatePackages /data/user/0/com.raven.app.debug/files/raven-update`（清代理后） | `OK (1 test)` | [emulator-SiteCatalogUpdate.txt](emulator-SiteCatalogUpdate.txt) |
| `LiveSiteTimingAndroidTest`（relamanhua） | `-e ravenSites relamanhua -e ravenMetrics true` | `OK (1 test)`；`H1|2608|ok`、`D1|11224|ok`、`D2|52|ok` | [emulator-LiveSiteTiming-relamanhua.txt](emulator-LiveSiteTiming-relamanhua.txt) |
| `LiveSiteTimingAndroidTest`（拷贝双站） | `-e ravenSites mangacopy+copynovel -e ravenMetrics true` | `OK (1 test)`；8 阶段（H1/H2/D1/D2 × 两站）全部 `ok` | [emulator-LiveSiteTiming-copy.txt](emulator-LiveSiteTiming-copy.txt) |
| `LiveJourneyAndroidTest` | `-e ravenSites mangacopy+copynovel -e ravenMetrics true -e explore true` | `OK (1 test)`，但两站都发出 `journey=…|search|…|unresolved`（411x866 手机窗口下搜索页未出卡片，测试本身只发状态不断言）；**不能算搜索→详情→阅读链路通过** | [emulator-LiveJourney.txt](emulator-LiveJourney.txt) |

## 应用级 cutover 证据（本轮新增）

以 `-Praven.rustPlugins=true -Praven.testInstalledBase=true -Praven.rustSqlite=true` 构建的 Debug 包在模拟器
冷启动/切换站点运行上述用例后，`run-as com.raven.app.debug cat files/diagnostics/raven.log` 出现多轮：

- `CoreDatabaseModule: Cutover: routing database writes through Rust connection`
- `RavenApplication: Preference import: UpToDate; using Rust preference store`

即 §3.2 的 Koin 探测绑定（`openForCutover` + `RustCommitNotifier` + `RustConnectionTransactionRunner`）与
`SwitchablePreferencesDataStore` 的 Rust 偏好库在 API 34 设备上实际生效且应用正常启动/读写（`databases/raven.db`、
`raven_preferences.db` 已建）。

## 仍未覆盖（仍待平板或有改动后再跑）

- `LiveJourneyAndroidTest` 搜索→详情→阅读链路：模拟器 411x866 视口下两站搜索 `unresolved`（平板 1880x3008 曾通过 `cards-9`）。
- `CopyVersionComparisonAndroidTest#splitRoutingAndCovers`（需系统代理 + `-e ravenVerifyCopyDirect true`，未改动用户设置）。
- P4 步骤 6 设备级回退演练（停用 Room 回调后的订阅刷新）与 `rust_commit_notifies_room_observers`（仍 `@Ignore`）。
- ~~平板 API 37 真机复跑~~ **已完成 2026-12-23**（[tablet-evidence.md](tablet-evidence.md)：`LiveJourney` 真机 `cards-9` 链路通过、cutover 日志生效）。
- P4 步骤 6 设备级回退演练（停用 Room 回调后的订阅刷新）与 `rust_commit_notifies_room_observers`（仍 `@Ignore`）。
- `CopyVersionComparisonAndroidTest#splitRoutingAndCovers`（需系统代理 + `-e ravenVerifyCopyDirect true`，未改动用户设置）。
