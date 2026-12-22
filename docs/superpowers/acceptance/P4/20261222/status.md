# P4 现状核对表（2026-12-22，开工盘点）

对应 `docs/superpowers/plans/2026-12-21-raven-rust-core.md` P4（129–140 行）。只做盘点，不改代码。
结论：**P4 主体未开工**——步骤 1 的负例测试（见 `tests/`）、步骤 2 的 Rust SQLite 驱动/schema 核对（[sqlite-driver-check.md](sqlite-driver-check.md)）与步骤 3 的首刀连接层（[connection-layer.md](connection-layer.md)）已有证据；SQLite 连接、绑定、执行、行映射、事务启动与失效通知在生产上仍全部由 Room 持有。

## 1. Rust 侧已有能力

`rust/raven-parsers/src/lib.rs:89` 把 `500..=599` 分发给 `database::run`；另有两个 JNI 导出。

| 操作号 | 位置 | 能力 |
|---|---|---|
| `50` | `database.rs:475` → `maintenance(mode)` | FTS/维护批处理 SQL（版本 8..14 的批次数见 `database.rs` 测试） |
| `51` | `database.rs:480` → `search(r)` | 搜索匹配串与限制的构造 |
| `52` | `database.rs:481` → `page(r, false)` | 分页/慢查询 SQL |
| `500` | `database.rs:482` → `queries::select(r, false)` | SELECT 模板（Room `@RawQuery` 使用） |
| `501` | `database.rs:483` → `shelves::order(r)` | 书架稳定排序计划（源行索引） |
| `502` | `database.rs:484` → `shelves::summaries(r)` | 书架摘要组 |
| `503` | `database.rs:485` → `page(r, true)` | 原生页（`LibraryFtsDao.nativeLibraryPage`） |
| `504` | `database.rs:486` → `queries::select(r, true)` | 带观察的 SELECT 模板 |
| `505` | `database.rs:487` → `shelves::visible(r)` | 智能书架可见性（`SmartShelfVisibility.kt:32`） |
| `506` | `database.rs:488` → `backup::removed_favorites(r)` | 备份恢复删除集（只删不在快照的收藏） |
| `507` | `database.rs:489` → `schema::plan(r)` | 迁移 SQL 计划（`NativeSchemaMigration.kt:11`） |
| `508` | `database.rs:490` → `backup::locked_export(r)` | 锁定导出（`BackupExportFilters.kt:121`） |
| `509` | `database.rs:491` → `backup::favorite_delta(r)` | 收藏增量（`BackupPayloadWriter.kt:164`） |
| `510` | `database.rs:492` → `open_counts::run(r)` | DataStore 计数顺序 JSON（`SettingsOpenCounts.kt:54/72`） |
| `511` | `database.rs:493` → `mutations::priority_changes(r)` | 下载优先级批量变更（`DownloadQueueSnapshot.kt:83`） |
| `512` | `database.rs:494` → `search_pages::next(r)` | 搜索 keyset 下一页（`NativeLibrarySearch.kt:27`） |
| `513` | `database.rs:495` → `subscriptions::saved_search(r)` | 订阅合并 |
| JNI `NativeWriter.mutateV1` | `database/mutations.rs:629` | 逐条调用宿主回调 `execute(sql,row,columns)`，绑定与执行在 JVM；`database.rs` 之外的 `Change` 枚举（`NativeWriter.kt:10–192`，167 项（操作号 510–701），含 510/511 等与 DataStore 计数共用编号） |
| JNI `NativeRoomTransaction.transactionV1` | `database/transaction.rs:73` | 在 Room 当前事务/连接上驱动 `begin/execute/successful/end` 回调（`NativeRoomTransaction.kt:24`） |

各模块一句话（`rust/raven-parsers/src/database/`）：
- `queries.rs` SELECT 模板；`search_pages.rs` keyset 搜索；`shelves.rs` 排序与摘要；`schema.rs` 迁移计划/触发器；`backup.rs` 恢复删除集与导出增量；`subscriptions.rs` 订阅合并；`open_counts.rs` 计数顺序；`mutations.rs` 变更 SQL 生成；`transaction.rs` 事务驱动。

## 2. Kotlin 写路径现状（谁掌握 SQLite）

| 文件 | 角色 |
|---|---|
| `core/database/.../RavenDatabase.kt:124-133` | `@Database` 35 实体（`SCHEMA_VERSION = 20`，:177），`nativeQueries(): NativeQueries`（:134）是 `@RawQuery` 入口；Room 建连接、跑迁移、持有 InvalidationTracker |
| `core/database/.../DatabaseTransactionRunner.kt:24-64` | `RoomTransactionRunner.transaction()`：Rust 可用时走 `RoomWriterContext.run(...)` 内的 `NativeRoomTransaction`（:58），否则 `database.withTransaction`（:50）。**事务边界仍由 Room 提供**（`beginTransaction/endTransaction/setTransactionSuccessful` 在 `NativeRoomTransaction.kt:29-41`） |
| `core/database/.../NativeRoomTransaction.kt:14-80` | 一次同步 `transactionV1` JNI 调用；回调内 `database.openHelper.writableDatabase.execSQL(sql)` 执行 Rust 返回的 SQL |
| `core/database/.../NativeWriter.kt:185-215`（`Change` 枚举 :10–192） | `NativeWriter.run(change, columns, rows)` → `mutateV1`；回调 `execute(sql,row,columns)` 里用 `bindStatement` 把参数绑到 Room 的 `SupportSQLiteStatement` 并执行，返回 `sqlite3_changes()`（`mutations.rs`）。缺库 `UnsatisfiedLinkError` 且 `!started` 时返回 null（:205-208）由调用方落回 Room 写法 |
| `core/database/.../NativeQueries.kt:206-260` | `@Dao @RawQuery`；`read(select,args,native,fallback)`：SQL 由 `Select.sql()` 生成，参数由 Room 绑定，行映射/`Flow` 由 Room 完成（Rust 只出 SQL 文本） |
| `core/database/.../NativeSchemaMigration.kt:11` | `nativeSchemaStatements(from,to)` → op 507；迁移语句名单 |
| `core/database/.../LibrarySearchIndex.kt:14` | `nativeStatements(50)` → FTS/维护 SQL；不依赖 `database/transaction.rs` |
| `core/database/.../Dao/*.kt`（`LibraryFtsDao.kt:62,71,164`、`NativeLibrarySearch.kt:27`） | DAO 层调 `RustParsers.request(50..55/500..513)` 生成 SQL，执行仍走 Room |
| `core/database/.../domain/CompletionPolicy.kt:79-95` | 观看/阅读进度过滤规则（op 53-55），纯函数 |

**缺口（P4 要解决的）**：
- 连接生命周期：`RavenDatabase`/Room `RoomDatabase` 构建连接；Rust 没有自己的 connection pool、prepared statement cache、cursor、row mapper。
- 写入路径：`NativeWriter.mutateV1` 每条 SQL 都跨 JNI 回到 Kotlin `SupportSQLiteStatement` 执行；`bindStatement`（`NativeWriter.kt:221-250`）仍在 Kotlin 绑值。
- 事务：`RoomTransactionRunner`/`NativeRoomTransaction` 以 Room 的 `beginTransaction`/`endTransaction` 为边界。
- 通知：Room InvalidationTracker 仍由 Room 负责 Flow 刷新，Rust 没有「提交后通知」。
- 缺库回退：`DatabaseTransactionRunner.kt:49/60`（`withTransaction` 回退）、`NativeWriter.kt:203`（`!RustParsers.available → null`）、`NativeQueries.kt:206`（`?.let` 回退）、`SmartShelfVisibility.kt`、`CompletionPolicy.kt` 等多处。
- 迁移：`NativeSchemaMigration.kt:11` 只从 op 507 拿 SQL；升级仍由 Room `Migrations` 执行（`MigrationsFoundation.kt`、`Migration13To14..19To20.kt`）。

## 3. 偏好设置现状

- `SettingsDataStore.kt:158` 之后是 `createDataStore(context)`：文件 `raven_settings.preferences_pb`（`preferencesDataStoreFile`）。
- 按能力分组的 store：`discovery`、`sites`、`playback`、`reader`、`privacy`、`appearance`、`downloads`、`sync`、`tutorials`（`SettingsDataStore.kt:26-40`）。
- `prefs_store` 类别共 8 处（`docs/superpowers/acceptance/P0/20261221/boundary.csv`）：
  - `app/src/main/kotlin/com/raven/app/AppModule.kt:87`（runner）
  - `app/src/main/kotlin/com/raven/app/RavenDiagnostics.kt:47`（preferences）
  - `app/src/main/kotlin/com/raven/app/SiteBootstrap.kt:45`（declarations）
  - `core/database/.../CoreDatabaseModule.kt:71`（directory）
  - `core/database/.../datastore/SettingsDataStore.kt:158`（createDataStore）
  - `core/media/.../playback/PlayerSubtitleDocuments.kt:142`（preferences）
  - `core/network/.../CopyDirectNetwork.kt:54`（preferences）
  - `feature/browse/.../ExploreTastePreferences.kt:20`（Context）
- `platform-bridges.md` 明确：这些 DataStore 偏好存储不属于平台桥，P4 要迁移 71 个固定偏好键 + 2 类动态站点键。
- 现成契约：`SettingsOpenCounts.kt:54/72`（op 510）已经由 Rust 决定计数顺序 JSON；`NativeWriter.Change.Restore*` 也在 Rust（510..524）。

## 4. P4 清单逐项差距（对应计划 131–140 行）

| # | 计划项 | 现状 | 缺口 / 第一步 |
|---|---|---|---|
| 1 | 先扩展 `RavenDatabaseMigrationTest`、`PersonalDataRetentionRoomTest`、`NativeLibraryDatabaseTest`；新增 `power_loss_keeps_one_complete_state`、`rollback_emits_no_rows`、`no_room_writer_after_cutover`；禁止 JVM 写入后旧实现暴露仍依赖 Room 的路径 | 三个文件原有大量用例（`NativeLibraryDatabaseTest` 原有 26 个，加新增 2 个共 28；`RavenDatabaseMigrationTest` 18 个、`PersonalDataRetentionRoomTest` 10 个）。2026-12-22 已在 `NativeLibraryDatabaseTest` 补 `rollback_emits_no_rows` 与 `power_loss_keeps_one_complete_state`（JDBC 文件库 WAL：未提交快照重开为旧完整态、提交后为新完整态），`:core:database:nativeRegression` ran=192 failed=0。`no_room_writer_after_cutover`（cutover 后正向验收）按 Codex 咨询结论**推迟到 cutover 实现后**：现在写只能是指向不存在 API 的空桩或必然失败的测试。已落「禁止 JVM 写入暴露旧 Room 路径」的可运行负例 `PersonalDataRetentionRoomTest#legacy_room_writer_is_detected_when_jvm_writes_are_forbidden`（TEMP TRIGGER 拦 favorites 插入 → 断言 `SQLiteConstraintException` 含 `P4_ROOM_WRITE_FORBIDDEN` 且无行；撤禁令后同一 `FavoriteRepository.add` 成功），真机 25079RPDCC `OK (1 test)`（[device-legacy-room-writer-blocked.txt](device-legacy-room-writer-blocked.txt)）。另有 `rollback_emits_no_rows`、`power_loss_keeps_one_complete_state` 已在真机跑通 | 下一步：实现 Rust SQLite 驱动与隔离副本对照（第 2、3 条），cutover 时再写 `no_room_writer_after_cutover` 正向验收（0 次 JVM 写尝试 + 持久化可读） |
| 2 | 一次性测试库验证 Rust SQLite 驱动及构建选项；按 v20 的 35 实体核对表/列/默认值/索引/约束/FTS4/分词器/触发器/内置片单/排序/空值/长整数/历史升级；验证各 ABI，记录 SQLite 链接方式 | 现有 `NativeLibraryDatabaseTest` 用 JDBC `jdbc:sqlite::memory:` + 导出 schema（`20.json`）跑 Rust 生成的 SQL，覆盖部分表；`allNativeStatementsMatchTheVersion20SchemaAndArgumentCounts` 是现成锚点；Rust 自身未带 SQLite 驱动（SQLite 由 Android 系统/Room 提供） | 第一步：盘点 `Sqlite` 依赖与各 ABI 可用性；逐实体建核对表（先 35 表 × 列/约束/FTS） **2026-12-22 已做**：`rusqlite = 0.44.0`（`bundled`，libsqlite3-sys 0.41.0，SQLite 3.55.0）仅加为 dev-dependency；`rust/raven-parsers/tests/sqlite_v20_schema.rs` 6 项 + `database::sqlite_schema_tests` 2 项通过（需 `--features sqlite`）（op 50 command 12 的 42 条真实触发器：源表增改删同步 FTS；op 507 逐级 1→20 迁移与新鲜 v20 建库表/索引/列集一致、迁移后触发器同步 FTS）（35 实体列序、38 默认、47 索引、2 组 FK、FTS4+导出分词器 MATCH、i64 边界、BINARY 排序、20 份历史 schema 版本声明、编译选项自报）；host `cargo test --locked`（370+6）与 clippy 通过，Android `arm64-v8a` 交叉编译（cargo ndk，仅构建）通过。仍未做：release 链接与体积量测、设备运行、内置片单种子、设备端 Room MigrationTestHelper 对照、其它 ABI。详见 [sqlite-driver-check.md](sqlite-driver-check.md) |
| 3 | Rust 管理连接生命周期、参数绑定、预编译、游标、行映射、事务、并发、取消与提交后通知；同源双隔离副本对比后切单一写入方；离线对照空库/大库/重复写/锁争用/磁盘满/隐身/异常回滚 | 当前 Rust 只产出 SQL 与参数跨度；绑定在 `NativeWriter.bindStatement`（Kotlin），事务边界是 Room，行映射是 Room DAO/`@RawQuery` | 这是 P4 主体，工作量最大；第一步是在 `database.rs` 建立连接/语句句柄层（可先只在 JVM 测试里用 rusqlite 影子库对比） **2026-12-22 首刀**：[connection-layer.md](connection-layer.md)（`database/connection.rs`，feature `sqlite`）：open/memory 配置（WAL、busy_timeout、foreign_keys）、`execute/query` 绑定与行映射（`prepare_cached` 上限 32）、`BEGIN IMMEDIATE` 事务 drop 回滚/commit、`take_committed_changes`（TEMP 脏表 + TEMP 触发器，提交成功后发布）、`interrupt_handle`；16 个测试（绑定/行序/NULL/i64 边界、回滚/提交、`20.json` 双隔离副本全表逻辑状态一致、second writer `SQLITE_BUSY`、提交后表名列表/回滚不发布、`ROLLBACK TO` 撤销表不发布、interrupt 取消查询、空库、重复写、5000 行批量+异常回滚、`max_page_count` 磁盘满不发布并保留已提交行）。JNI 暴露已做（`database/live.rs` op 550..557，先完整解码并校验无尾字节再执行 + `NativeSqliteConnection.kt` + 4 个 JVM 测试 + 3 个 live 单测；host `buildRustHost` 加 `--features sqlite`）；仍缺：Room 写路径逐 DAO 对照、cutover、订阅刷新对接；设备 SQLite 对照已做（平台 3.50.6、fts4 可用、默认外键关闭/persist，见 sqlite-driver-check.md §6）。 ；**2026-12-22 设备对照**：[connection-layer.md](connection-layer.md) §3.1——`RoomRustWriteComparisonAndroidTest` 在同一文件对 `favorites` 与 `watch_progress` 各做一轮 Room 写→Rust 读逐列一致 + Rust 写→重开 Room 读回（同源 A/B 双隔离副本（Room 写 vs Rust SQL 写：favorites/watch_progress/reading_progress，全表全行含类型与 FTS orbit/read 命中一致），并在 Room Observer 上验证 `RustCommitNotifier` 通知（真机 OK 4 tests）；`-Praven.rustSqlite=true` 时 arm64 `.so` 同 HEAD/NDK 下 device-metrics 8,560,120→device-metrics+sqlite 10,536,128 字节（+1,976,008）） |
| 4 | 维护窗口阻止新写入、等在途事务完成并关句柄；WAL checkpoint 后副本、完整性/外键/FTS 验证；迁移前中后强杀重启可重复 | 无维护窗口、无切换代码；`RavenDatabase` 直接单连接 Room | 第一步：设计 `maintenance` 开关与迁移前的 `PRAGMA integrity_check` / `wal_checkpoint(TRUNCATE)` 流程；连接层已备 `snapshot_to`（`VACUUM INTO`）、`integrity_check`、`foreign_key_check`、`wal_checkpoint_truncate` 助手与副本一致性测试（见 [connection-layer.md](connection-layer.md)） |
| 5 | 71 固定键 + 2 动态站点键迁移；保留默认值/分流开关/隐私/旧备份恢复日志/未完成下载；一次性可重入导入；Keystore 密钥原位 | **2026-12-23 首刀**：71 键清单已程序化生成（`prefs-71-keys.tsv`，boolean 31/string 21/int 10/float 5/long 2/stringSet 2，来自 `SettingsKeys.kt` 的 71 个 val 映射）；表结构 `preference_values(scope,key,type,value,updated_at)`、op 560..562、可重入导入语义与验收口径已定稿（[prefs-migration.md](prefs-migration.md)）；`applied_backup_restore_id` 与 `legacy_portable_settings` 保持 DataStore 原位；Keystore/SessionVault 不进迁移面 | 代码未动：v21 schema 追加、`prefs.rs` op 560..562、Kotlin `PreferenceStore` 接线、JVM/设备测试 |
| 6 | 回退演练：切换后新增收藏/进度；优先磁盘格式兼容，否则增量合并/向前修复；禁止旧快照覆盖新写入；停用 Room 回调后真实查询/写入/订阅刷新/重启一致 | 无回退演练；当前 Room 是唯一写入方，Rust 仅辅助 | 依赖 3 完成后再做 |

## 5. 与 P0/P3/P5 的接口

- P5 已把拷贝双站解析改 Rust 读原始 JSON（`376/377/381/302/300/334`），数据库写入契约未动；
- P6/P7 依赖 P4 的持久化与订阅通知，P4 未完成前不要拆 P6 的下载状态机；
- 现有边界扫描器 `kotlin_fallback` 规则包含 `database` 相关包（`docs/superpowers/acceptance/P0/20261222/platform-bridges.md`）。
