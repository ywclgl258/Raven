# P4 Rust 原生 Schema Bootstrap 与 v1→v20 升级（op 566，2026-12-24）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P4 最终收口：在 cutover 构建中启动期不再打开 Room。
> 本批代码与主机端验证由 OMP 执行，审核、修正、平板真机验收与本地提交由主控完成。

## 改动摘要

- **Rust（`rust/raven-parsers/src/database/`）**：
  - `schema.rs`：抽离 `step_statements(from, to)` 复用 op 507；在 `#[cfg(feature = "sqlite")]` 下内嵌 `20.json` 并新增 `CURRENT_SCHEMA_VERSION = 20` 与 `v20_setup_and_ddl()`（不增加非 `sqlite` 产物）。
  - `connection.rs`：新增 `bootstrap_schema()`：
    - `user_version == 20` → `"up_to_date"`（幂等空操作）；
    - `user_version > 20` → 拒绝并保留原版本号；
    - `user_version == 0` → `BEGIN IMMEDIATE ... COMMIT` 创建全部 35 表/索引 + `room_master_table` + `user_version = 20`，提交后安装脏表追踪触发器 → `"created"`；
    - `1 <= user_version < 20` → 关外键、事务内逐步执行 `step_statements(v, v + 1)` + 更新 `room_master_table` + `user_version = 20`，提交后恢复外键、执行 `foreign_key_check` 并安装脏表追踪触发器 → `"migrated:{version}->20"`。
  - `database.rs` / `live.rs`：分派表扩展至 `550..=566`，新增 op `566` `BootstrapSchema`。
  - `sqlite_schema_tests.rs`：新增 3 项单测（fresh v20 幂等与表/索引一致、v1→v20 数据与 FTS4 保留、拒绝未来版本 21）。
- **Kotlin（`core/database/` 与 `app/src/androidTest/`）**：
  - `NativeSqliteConnection.kt`：新增 `bootstrapSchema(): String = outcome(566, {}) { text() }`。
  - `CoreDatabaseModule.kt`：`get<RavenDatabase>()` 移入非 cutover 的 `else` 分支；cutover 分支改为短连接 `bootstrapSchema()` + `seedCutoverDatabase()` → 既有库跑 `DatabaseCutover` → 长连接 `RustConnectionTransactionRunner(readDatabase = null)`，启动期不再打开 Room。
  - `CutoverDatabaseTest.kt`：新增 `rust_bootstrap_creates_fresh_v20_and_migrates_v1_to_v20_without_room`。
  - `CutoverBootstrapAndroidTest.kt`：新增 `freshSchema_rustOnlyBootstrap_isValidForBothRustAndRoomRollback`。
  - `RoomRustWriteComparisonAndroidTest.kt`：新增 `cutover_app_never_opens_room_database`。

## 审核修正

- 修正 `RoomRustWriteComparisonAndroidTest.kt` 既有 `assertEquals` 的 4 行缩进偏移。
- 为 `schema.rs` 的 `CURRENT_SCHEMA_VERSION` 补 `#[cfg(feature = "sqlite")]`，消除非 `sqlite` 构建 `dead_code` 警告。

## 验证结果

- **Rust**：
  - `cargo fmt --manifest-path rust/raven-parsers/Cargo.toml -- --check` → 通过
  - `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked` → `369 passed; 0 failed`（`sqlite_v20_schema` 在无 `sqlite` 特性下为 `0 tests`）
  - `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features` → `399 passed; 0 failed` + `6 passed` 集成测试
  - `cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings` → 通过（零警告）
- **主机端 Gradle**：
  - `:core:database:testDebugUnitTest :core:database:nativeRegression` → `ran=221 skipped=0 ignored=0 failed=0`，`op=566 cleanTests=1 returned=4 missing=0 rejected=0`（`CutoverDatabaseTest#rust_bootstrap_creates_fresh_v20_and_migrates_v1_to_v20_without_room count=4`）
  - `:core:database:compileDebugAndroidTestKotlin :app:compileDebugAndroidTestKotlin` → 通过
  - `pwsh -NoProfile -File scripts/check-redlines.ps1` → `Raven static redlines passed.`
- **平板真机（API 37 `arm64-v8a`，`25079RPDCC`，`com.raven.app.debug`）**：
  - `com.raven.app.RoomRustWriteComparisonAndroidTest` → `OK (7 tests)`（`0.509s`，含 `cutover_app_never_opens_room_database`）
  - `com.raven.app.core.database.CutoverBootstrapAndroidTest` → `OK (2 tests)`（`0.113s`，临时打入 `arm64-v8a/libraven_parsers.so` 运行后已在 `finally` 清理，含 `freshSchema_rustOnlyBootstrap_isValidForBothRustAndRoomRollback`）
  - `files/diagnostics/raven.log` 实拍：
    - `12-24 01:41:05.239 INFO  CoreDatabaseModule: Cutover schema bootstrap: up_to_date`
    - `12-24 01:41:05.240 INFO  CoreDatabaseModule: Cutover maintenance: SWITCHED resumed=true`
    - `12-24 01:41:05.243 INFO  CoreDatabaseModule: Cutover: Rust owns schema, reads and writes exclusively; Room never opened`
    - `12-24 01:41:05.267 INFO  RavenApplication: Preference import: UpToDate; using Rust preference store`

## 边界说明

- `CoreDatabaseModule` 中各 DAO 的 lazy `single` 绑定签名保留，以兼容非 cutover 构建与 `AppDiGraphTest`；cutover 构建运行时不打开 Room。
- 回退兼容验证已确认 Room 可正常打开纯 Rust 创建并种子的 v20 文件读出 `watch-later`。
