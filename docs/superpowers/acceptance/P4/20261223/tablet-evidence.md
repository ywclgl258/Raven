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

## 2026-12-23 后续：DatabaseCutover 启动接线与设备级 cutover drill

- 启动接线：`CoreDatabaseModule` 的 `DatabaseTransactionRunner` 单例在数据库文件存在时先执行 `DatabaseCutover(databaseFile).run()`
  （冷启动窗口，进程尚无 Koin/DB 写者），再 `openForCutover` 打开唯一写入连接。
  平板应用日志实拍：`CoreDatabaseModule: Cutover maintenance: SWITCHED resumed=false`（首启执行并写 journal），
  再次启动 `CoreDatabaseModule: Cutover maintenance: SWITCHED resumed=true`（journal 命中，幂等空操作），
  `CoreDatabaseModule: Cutover: routing database writes through Rust connection`。
- 设备级 drill 测试（替换原 `@Ignore` 的 `rust_commit_notifies_room_observers`）：
  `RoomRustWriteComparisonAndroidTest#cutover_drill_rust_writer_refreshes_room_subscriptions_and_restart_consistent`
  —— Room 建 v20 schema + 种子收藏后关闭；`DatabaseCutover` 切到 `SWITCHED`；`openForCutover` +
  `RustConnectionTransactionRunner(RustCommitNotifier(room)::notifyCommitted)` 写收藏与观看进度；
  Room 流订阅收到刷新发射、`InvalidationTracker.Observer` 收到 `favorites`、`HistoryRepository.getWatchProgress` 读回、
  重启（新 Room 实例）读回切换后写入的收藏与进度。
- 平板结果：该用例 `OK (1 test)`；整类 `RoomRustWriteComparisonAndroidTest` 由 4 项变 `OK (5 tests)`；
  `PlatformSqliteProbeAndroidTest`、`RustDeviceContractTest`、`RustTransportAndroidTest` 复跑仍 `OK`。
- 读路径第一步（2026-12-23 后续）：`RustConnectionTransactionRunner` 新增 `readDatabase`，`CoreDatabaseModule` 注入
  `readDatabase = database`；`NativeQueries.read()` 对 Rust runner 走 `readDatabase.nativeQueries().native(...)`（Rust 生成的
  SELECT 经 Room 连接执行并映射/观察），不再回落 DAO。改后平板复跑 `RoomRustWriteComparisonAndroidTest#cutover_drill_...`
  `OK (1 test)`，`PlatformSqliteProbeAndroidTest` `OK (1 test)`、`RustDeviceContractTest` `OK (5 tests)`、
  `RustTransportAndroidTest` `OK (3 tests)`；`core:database:nativeRegression` `ran=218 skipped=0 failed=0`。

| 原始输出 | 说明 |
|---|---|
| `tablet-cutover-drill.txt` | 设备级 cutover drill `OK (1 test)` |
| `tablet-PlatformSqliteProbeAndroidTest-after.txt` | 改动后复跑 `OK (1 test)` |
| `tablet-RustDeviceContractTest-after.txt` | 改动后复跑 `OK (5 tests)` |
| `tablet-RustTransportAndroidTest-after.txt` | 改动后复跑 `OK (3 tests)` |
| `tablet-cutover-drill-readpath.txt` | 读路径改为 `readDatabase` 后复跑 drill `OK (1 test)` |

## 2026-12-23 后续：关闭 Room 写入口与种子回调（cutover 构建）

- **Room 种子回调关闭**：`RavenDatabase.build(..., seedWithRoomCallback)` 在 cutover 构建（`nativeSqliteAvailable() == true`）不再注册 `watchLaterSeedCallback`（Room `onCreate` 回调写入口）；改由 `seedCutoverDatabase(connection)` 在 Rust 连接上执行 `Batch.INSTALL` 42 条 `CREATE TRIGGER IF NOT EXISTS` + 默认「稍后看」`INSERT OR IGNORE`（与回调同语句、同顺序，幂等，可续做中断的 bootstrap）。`CoreDatabaseModule` 在打开 Rust 连接前先用 `database.openHelper.writableDatabase` 让 Room 完成 schema bootstrap（新装建表 / 升级迁移），再 `openForCutover` + `seedCutoverDatabase`，避免两连接并发迁移。
- **Room 写回退 fail-closed**：`NativeWriter.writeBatch` 不再对 `RustConnectionTransactionRunner` 因 `RustParsers` 不可用提前返回 `null`；`writeBatchThroughConnection` 改为非空返回，writer 缺失直接抛错拒绝回落 Room DAO 写（`Rust writer unavailable after cutover; refusing Room fallback`）。
- **验证**：
  - JVM host 套件 `:core:database:nativeRegression`：`CutoverDatabaseTest#cutover_seed_installs_fts_triggers_and_default_shelf_idempotently` `source=ok`（`count=2`，其余 CutoverDatabaseTest 用例保持 `source=ok`）。
  - 平板设备测试 `CutoverBootstrapAndroidTest#freshSchema_rustBootstrap_installsShelfAndFtsTriggersIdempotently` `OK (1 test)`（新库 Room 建 schema、无回调写入 → Rust bootstrap 重复两次 → `watch-later` 1 行、`library_search_sync_*` 触发器 42 条、`integrity_check=ok`）。
  - 平板重装 cutover Debug/Test APK 后 `RoomRustWriteComparisonAndroidTest` `OK (5 tests)`；冷启动应用日志：`CoreDatabaseModule: Cutover maintenance: SWITCHED resumed=true`、`CoreDatabaseModule: Cutover: routing database writes through Rust connection`、`RavenApplication: Preference import: UpToDate; using Rust preference store`。
- **仍未做**：Room 连接仍为读路径打开（`NativeQueries` `@RawQuery` SELECT 经 `readDatabase` 的 Room 连接执行）；schema 升级迁移仍由 Room 连接执行；读本身尚未迁到 Rust 连接。

## 未覆盖

- `CopyVersionComparisonAndroidTest#splitRoutingAndCovers`：需要系统 HTTP 代理开启 `ravenVerifyCopyDirect` 开关及用户手动配置，未改动用户设置，故未跑。
- Room 种子回调与 DAO 写回落已关闭（上述）；Room 连接关闭与读本身迁到 Rust 连接仍未做（读路径现经 `readDatabase` 走 Room `NativeQueries` 原生 SELECT，Room 仍须保持打开）。
- `LiveJourneyAndroidTest` 搜索→详情→阅读链路在 411x866 手机视口下搜索 `unresolved`（平板 1880x3008 视口曾通过 `cards-9`，此次 668x1070 视口搜索仅状态核对未断言）。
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

