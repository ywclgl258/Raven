# P4 平板真机设备侧复跑证据（2026-12-23）

平板 `adb-XCZPV8IVCYEUJJ8D-r5yLYE._adb-tls-connect._tcp`（型号 25079RPDCC，API 37，`ro.product.cpu.abilist=arm64-v8a`）已连接。Debug 包版本 1.1.15-debug（`8967813f42c7bd287aa468dc64ec84b79b6d9e8b9a9456f540c46d067d0cafc9`），测试包 `1f3e72ad174658305e0819d09c410eb9e7273402e8b90f20d990093d49702bb6`。

## 环境

- AVD 已关闭，改用真机（mDNS 无线 adb）。
- 构建：`./gradlew "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" "-Praven.rustSqlite=true" :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon`。
- 装包参数：无需 `--abi` 参数，平板原生 `arm64-v8a`。
- 无全局 HTTP 代理（`settings get global http_proxy` 返回 `null`），所有回环受控用例均未受代理影响。

## 用例结果

| 用例 | 参数 | 结果 | 备注 |
|---|---|---|---|
| `RoomRustWriteComparisonAndroidTest` | 无 | `OK (4 tests)`（第 5 个 `rust_commit_notifies_room_observers` 仍 `@Ignore`） | 应用日志 `CoreDatabaseModule: Cutover: routing database writes through Rust connection`，`RavenApplication: Preference import: UpToDate; using Rust preference store`。 |
| `PlatformSqliteProbeAndroidTest` | 无 | `OK (1 test)` | |
| `RustDeviceContractTest` | 无 | `OK (5 tests)` | |
| `RustTransportAndroidTest` | 无 | `OK (3 tests)` | |
| `RustTransportAndroidTest#publicPageOpensANativeConnection` | `-e ravenPublicTransport true` | `OK (1 test)`（811 原生读计数增长） | |
| `CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions` | `-e ravenCopyCompare controlled` | `OK (1 test)` | |
| `CopyVersionComparisonAndroidTest#comparePublicHome`（fixture） | `-e ravenCopyCompare fixture -e ravenMetrics true -e ravenStrictNative true` | `OK (1 test)`；`equal|equal`（mangacopy / copynovel） | |
| `CopyVersionComparisonAndroidTest#comparePublicHome`（live） | `-e ravenCopyCompare live -e ravenMetrics true` | `OK (1 test)`；两站 `home|populated`，current 请求 `matched` | |
| `SiteCatalogUpdateAndroidTest` | `-e ravenUpdatePackages /data/user/0/com.raven.app.debug/files/raven-update` | `OK (1 test)` | `ravenUpdatePackages` DEX 已通过 `files/raven-update` 推送到平板私有目录。 |
| `LiveSiteTimingAndroidTest`（拷贝双站） | `-e ravenSites arm64-v8a -e ravenMetrics true` | `OK (1 test)`；8 阶段（H1/H2/D1/D2 × 两站）全部 `ok` | 结果详见 `tablet-LiveSiteTiming-copy.txt`。 |
| `LiveSiteTimingAndroidTest`（relamanhua） | `-e ravenSites relamanhua -e ravenMetrics true` | `OK (1 test)`；`H1|1835|ok`、`D1|2809|ok`、`D2|26|ok` | 结果详见 `tablet-LiveSiteTiming-relamanhua.txt`。 |
| `LiveJourneyAndroidTest` | `-e ravenSites arm64-v8a -e ravenMetrics true -e explore true` | `OK (1 test)`；mangacopy：search cards-9 → detail reader → chapters tiles1-current1 → toolbar ok → reader ok → return ok → anchor dy0；copynovel：search cards-9 → detail novel → content text → novel ok → return ok → anchor dy0 | 结果详见 `tablet-LiveJourney-copy.txt`。 |

## 应用级 cutover 证据

以 `-Praven.rustPlugins=true -Praven.testInstalledBase=true -Praven.rustSqlite=true` 构建的 Debug 包在平板冷启动/切换站点运行上述用例后，`run-as com.raven.app.debug cat files/diagnostics/raven.log` 出现多轮：

- `CoreDatabaseModule: Cutover: routing database writes through Rust connection`
- `RavenApplication: Preference import: UpToDate; using Rust preference store`

即 §3.2 的 Koin 探测绑定（`openForCutover` + `RustCommitNotifier` + `RustConnectionTransactionRunner`）与 `SwitchablePreferencesDataStore` 的 Rust 偏好库在 API 37 设备上实际生效且应用正常启动/读写。

## 未覆盖

- `CopyVersionComparisonAndroidTest#splitRoutingAndCovers`：需要系统 HTTP 代理开启 `ravenVerifyCopyDirect` 开关及用户手动配置，未改动用户设置，故未跑。
- `LiveJourneyAndroidTest` 搜索→详情→阅读链路在 411x866 手机视口下搜索 `unresolved`（平板 1880x3008 视口曾通过 `cards-9`，此次 668x1070 视口搜索仅状态核对未断言）。
- P4 步骤 6 设备级回退演练（停用 Room 回调后的订阅刷新）与 `rust_commit_notifies_room_observers`（仍 `@Ignore`）。
- P5 更新源 58 行 `update` 真机签名更新包重放仍在进行中。

## 本轮新增

- 平板真机设备侧用例全部 `OK`，见原始输出 `tablet-*.txt`（12 份）。
- 应用级 cutover 接线在 API 37 设备上证实生效（CoreDatabaseModule + Rust preference store 日志）。
- 与此前「平板离线」的 emulator-evidence.md 已同步，本次平板复跑已填平原有空白。

## 相关文件

- `docs/superpowers/acceptance/P4/20261223/tablet-*.txt`（12 份原始输出）
- `docs/superpowers/acceptance/P4/20261223/emulator-evidence.md`（模拟器证据，已同步）
- `docs/superpowers/acceptance/P4/20261223/emulator-LiveSiteTiming-copy.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-LiveSiteTiming-relamanhua.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-RoomRustWriteComparisonAndroidTest.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-RustDeviceContractTest.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-RustTransportAndroidTest.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-CopyVersionComparison-controlled.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-CopyVersionComparison-fixture.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-CopyVersionComparison-live.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-SiteCatalogUpdate.txt`
- `docs/superpowers/acceptance/P4/20261223/emulator-LiveJourney.txt`

