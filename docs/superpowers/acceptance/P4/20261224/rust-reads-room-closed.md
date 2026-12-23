# P4 运行时读与 Flow 全量迁至 Rust 并关闭 Room 连接（2026-12-24）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P4 剩余项。

## 改动摘要

- **表变更失效总线（`core/database/src/main/kotlin/com/raven/app/core/database/RustTableInvalidationBus.kt`）**：
  - 使用 `ConcurrentHashMap<String, MutableStateFlow<Long>>` 维护每张表的单调计数；`observeTables(tables)` 经 `combine` 在 `MutableStateFlow` 初始 `0L` 即发射一次，不重复挂 `.onStart`。
- **行映射与原生查询实现**：
  - `RustRowMappers.kt`：对照 `core/database/schemas/.../20.json` 全部 35 张表列序与 3 个 TypeConverter，实现全量实体及投影行（`DownloadCatalogRow`、`DownloadOrganizationRow`、`ProgressIdentity`、`ImageIdentity`、`FavoriteIdentity`、`ShelfSummaryItem`、`PrivateLibraryIdentity`、`GalleryQueueRow`、`GalleryPriorityRow`、`LibrarySearchCandidate`）映射。
  - `RustNativeQueries.kt`：完整实现 `internal interface NativeQueries` + `RustSqlQuery`，全部走 `RustConnectionTransactionRunner.readLocked`。
- **事务执行器与读路径收口**：
  - `DatabaseTransactionRunner.kt`：`RustConnectionTransactionRunner` 持有 `invalidationBus`、`rustQueries`、`dispatchers`；提供 `readLocked`（事务内重入，否则 `mutex.withLock`）和 `observeTables`；`COMMIT` 时排干 `connection.takeCommittedChanges()`，先通知 `invalidationBus`，再回调可选 `notifier`。
  - `NativeQueries.kt`：`read(...)` 对 `RustConnectionTransactionRunner` 直走 `this.rustQueries.native(RustSqlQuery(sql, args))`。
  - `MaintenanceStores.kt`：新增 `MaintenanceLibraryQueries`，将 `LibraryQueryDao.hasNewerDownloadsInSeries` 经 `tx.read(Select.NewerDownloadsInSeries, ...)` 执行。
  - `NativeLibrarySearch.kt` / `LibrarySearchRepository.kt`：抽离参数化 `nativeLibrarySearch(...)`，FTS4 检索走 `runner.readLocked` + `ArgCollectingProgram`。
  - `ReadingSessionRepository.kt`：`totalDurationMs`（op 86）、`topBooks`（op 87）、`dailyReading`（op 88）走 `runner.observeTables(setOf("reading_sessions"))` + `runner.readLocked`。
- **关闭 Room 连接（`CoreDatabaseModule.kt`）**：
  - `nativeSqliteAvailable()` 为真时：若数据库文件存在则执行 `DatabaseCutover` → 打开 `database.openHelper.writableDatabase` 完成 schema bootstrap / 升级迁移 → **立即调用 `database.close()`** 并记录 `Cutover: closed Room connection; Rust owns reads and writes exclusively` → `NativeSqliteConnection.openForCutover` → `seedCutoverDatabase(connection)` → 返回 `RustConnectionTransactionRunner(connection, readDatabase = null, dispatchers = dispatchers)`。
  - `LibraryQueryDao` 绑定 `MaintenanceLibraryQueries(get(), get<RavenDatabase>().libraryQueryDao())`。
- **Rust 代码格式同步**：`rust/raven-parsers/src/database{,.rs,/connection.rs,/live.rs,/sqlite_schema_tests.rs}` 与 `tests/sqlite_v20_schema.rs` 通过 `cargo fmt` 对齐格式。

## 测试与真机验证

- **JVM 与主机原生回归**：
  - `CutoverDatabaseTest` 新增 `cutover_reads_and_reactive_flows_work_without_room_database`；`no_room_writer_after_cutover` 改为经 `notifier` 记录提交表名（runner 已在 `COMMIT` 时排干 `takeCommittedChanges()`）。
  - `:core:database:testDebugUnitTest` → 通过
  - `:core:database:nativeRegression` → `ran=220 failed=0`
  - `:app:testDebugUnitTest` / `:app:compileDebugKotlin` → 通过
- **平板（API 37 `arm64-v8a`，`25079RPDCC`）**：
  - `com.raven.app.RoomRustWriteComparisonAndroidTest` → `OK (6 tests)`（`0.736s`，含新增 `cutover_reads_and_reactive_flows_work_after_room_is_closed` 与 `cutover_drill_rust_writer_refreshes_room_subscriptions_and_restart_consistent`）
  - `com.raven.app.PlatformSqliteProbeAndroidTest` → `OK (1 test)`（`0.03s`）
  - `com.raven.app.core.database.CutoverBootstrapAndroidTest` → `OK (1 test)`（`0.089s`，使用本次构建的 `arm64-v8a/libraven_parsers.so` 临时打包复跑后清理）
  - `com.raven.app.RustDeviceContractTest` → 单独运行 `OK (5 tests)`（`0.426s`）
    - **诚实说明**：此前与其他 `am instrument` 以 `&&` 串行连跑时，`RustDeviceContractTest#progressAndDownloadsPreserveUserMetadata` 曾出现两次无报错卡顿（已手动终止，logcat 与 `raven.log` 均无异常）；随后单独运行该用例（`0.075s`）与整类 `RustDeviceContractTest`（`0.426s`）均一次通过，初步判断为无线 adb 连续调用偶发阻塞而非应用死锁。
- **平板启动日志（`files/diagnostics/raven.log`）**（连续多轮冷启动一致）：
  - `CoreDatabaseModule: Cutover maintenance: SWITCHED resumed=true`
  - `CoreDatabaseModule: Cutover: closed Room connection; Rust owns reads and writes exclusively`
  - `RavenApplication: Preference import: UpToDate; using Rust preference store`

## 边界与未迁项

- Room 仍仅在启动阶段用于新装建表与旧版本 schema 升级迁移，完成后立即 `close()`；运行时读写与 Flow 订阅不再触达 Room。
- Schema 升级迁移脚本自身尚未迁至 Rust 连接执行（仍由启动期 Room bootstrap 处理）。
