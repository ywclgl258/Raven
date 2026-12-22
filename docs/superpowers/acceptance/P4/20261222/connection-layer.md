# P4 步骤 3 首刀：Rust 侧 SQLite 连接层（2026-12-22）

范围：计划第 134 行——「Rust 管理连接生命周期、参数绑定、预编译、游标、行映射、事务、并发、取消与
提交后通知。先在同源的两个隔离副本上对比查询结果和写入后的完整逻辑状态，再切单一写入方……」。
本轮只落「连接层 + 影子库对照」，**未切任何写入方**，Room 仍是唯一写入方。

## 1. 入口与开关

| 项 | 值 |
|---|---|
| 模块 | `rust/raven-parsers/src/database/connection.rs`（`database.rs` 中 `#[cfg(feature = "sqlite")] pub(crate) mod connection;`） |
| 开关 | `Cargo.toml`：`rusqlite = { version = "=0.44.0", features = ["bundled"], optional = true }`；`sqlite = ["dep:rusqlite"]` |
| 默认构建 | 不启用 `sqlite`：release `libraven_parsers.so` 仍不含 SQLite；`cargo test --locked` 368 单测（sqlite 用例按 cfg 跳过） |
| 启用后 | `cargo test --locked --features sqlite` / `--all-features`：**393 单测 + 6 集成**；Android `arm64-v8a` `cargo ndk -- test --features sqlite --no-run` 编译通过 |
| 现状 | 只有本模块与测试引用；`#[allow(dead_code)]` 标注「等下一步 JNI 接入」；无任何生产调用 |

## 2. 已实现的连接语义

- `Connection::open_in_memory()` / `Connection::open(path)`：生命周期归 `Connection`（Drop 关闭）。
- 配置：`busy_timeout = 5s`；`PRAGMA foreign_keys = ON`（显式，不依赖编译默认）；文件库 `journal_mode=WAL, synchronous=NORMAL`。
- `execute(sql, &[SqlValue]) -> usize`：参数绑定用 `rusqlite::types::Value`（Null/Integer/Text/Real/Blob），返回变更行数；预编译语句走连接内缓存（上限 32，可用 `statement_cache_capacity(n)` 调整）。
- `query(sql, &[SqlValue]) -> Vec<Vec<SqlValue>>`：缓存 `prepare_cached` → 游标迭代 → 按列序取每列值；空结果返回空 Vec。
- `transaction() -> Tx`：`BEGIN IMMEDIATE`；`Tx::{execute, query, commit}`；未 `commit` 即 Drop 自动回滚；返回错误时事务对象释放也会回滚。
- `take_committed_changes() -> Vec<String>`：连接建立时在 TEMP 库建 `raven_dirty_tables` 表，并为 `main` 下每个真实行表建 TEMP 触发器（insert/update/delete → 记录表名去重；虚拟表与 FTS 影子表除外）。TEMP 表的写入随事务/SAVEPOINT 一起回滚，所以只在 `COMMIT` **成功后**（`Tx::commit` 返回 Ok 或自动提交语句成功返回后）读取并发布，失败/回滚/`ROLLBACK TO` 撤销的表不会发布；调用后取走并清空。
- `interrupt_handle() -> InterruptHandle`：跨线程调用 `interrupt()` 中止本连接上正在执行的语句（返回 `SQLITE_INTERRUPT`）。
- JNI 暴露（`database/live.rs`，`parseV1` 操作号 **550..557**）：`550 open(path|"")`→handle、`551 execute`、`552 query`、`553 close`、`554 takeCommittedChanges`、`555 snapshotTo`、`556 integrityCheck`、`557 walCheckpointTruncate`。请求/响应均为带 `flag` 状态的帧：失败时返回状态 0 + 文本消息，不返回空帧。参数/值为 `TAG_NULL/INTEGER/REAL/TEXT/BLOB` 编码（`RustParsers.Packet.bytes` / `Frame.bytes` 新增）。Kotlin 包装：`core/database/.../NativeSqliteConnection.kt`（`openInMemory/open/execute/query/takeCommittedChanges/snapshotTo/integrityCheck/walCheckpointTruncate/close`，失败抛 `IllegalStateException`）。
- `snapshot_to(path)`：`VACUUM INTO ?1` 从活库（含 WAL）导出事务一致副本到新路径。
- `integrity_check()` / `foreign_key_check()` / `wal_checkpoint_truncate()`：`PRAGMA integrity_check`、`PRAGMA foreign_key_check`、`PRAGMA wal_checkpoint(TRUNCATE)` 的封装（步骤 4 维护窗口的基础件）。

## 3. 测试（`connection::tests`，19 项）

| 测试 | 断言 |
|---|---|
| `prepared_queries_bind_values_and_map_rows_in_column_order` | 绑定 `i64::MAX/i64::MIN/NULL/空串/中文` 往返；`SELECT` 列序 `note, score, label` 按请求顺序映射；无命中返回空 |
| `transaction_rolls_back_on_drop_and_commits_on_commit` | 事务内 `INSERT` 不提交即释放 → 表为空；再次事务内 `Tx::query` 可见 → `commit` 后可见 |
| `isolated_copies_match_full_logical_state_until_one_writes` | 由 `20.json` 建文件库并复制为两份隔离副本；两边做相同 `favorites` 写入（`BEGIN IMMEDIATE`）后**全表全行逻辑状态**（`sqlite_master` 所有非 `sqlite_%` 表、排除 `library_search_fts_*` 影子表、按 `rowid` 排序）逐项相等；只在一份再写后两份不等 |
| `second_writer_hits_busy_until_the_immediate_transaction_commits` | A 持有 `BEGIN IMMEDIATE` 时，B（`busy_timeout=0`）写入返回 `SQLITE_BUSY`；A 提交后 B 写入成功且行序正确 |
| `committed_table_changes_are_published_only_after_commit` | 回滚事务不发布；提交事务（a 写两次、b 写一次）→ `["a","b"]`（去重）；取走后清空；自动提交的 INSERT 也发布 `b` |
| `savepoint_rollback_table_is_not_published_by_the_outer_commit` | `BEGIN; INSERT a; SAVEPOINT s; INSERT b; ROLLBACK TO s; RELEASE s; COMMIT` → 只发布 `a`，`b` 无行且不出现于变更列表 |
| `batch_publishes_committed_insert_before_an_open_transaction_starts` | 批尾停在显式事务内：`CREATE x; INSERT 1; BEGIN; INSERT 2;` → 批返回后立即 `take_committed_changes()==["x"]`（INSERT 1 在 autocommit 下已提交并逐句发布，未被后续 BEGIN 推迟）；`ROLLBACK` 后再取为空、表内只剩 1 |
| `batch_publishes_committed_inserts_before_a_later_begin_and_rollback` | 批内 `CREATE x; INSERT 1; BEGIN; INSERT 2; ROLLBACK;` → 第一条自提交 INSERT 已发布 `["x"]`（不被后面的 ROLLBACK 吞掉）；批内整段 `BEGIN … COMMIT` 只在提交后发布一次 |
| `ddl_changes_in_a_batch_report_tables_that_received_rows` | `CREATE TABLE fresh; INSERT fresh; INSERT seed` 同批 → 发布 `["fresh","seed"]`（fresh 批后无 TEMP 触发器但已有行，种子表由已装触发器记录）；`DROP TABLE fresh; CREATE TABLE fresh; INSERT fresh` 同批（删表会丢掉 TEMP 触发器）→ 仍发布 `["fresh"]`；只建两张空表 → 不发布 |
| `cached_statements_reuse_by_sql_and_respect_capacity_bound` | 容量降到 2：同一 INSERT 第一次执行后 `SQLITE_STMTSTATUS_RUN=2`，第二次后 `=4`（同一缓存语句复用，非重新 prepare）；随后执行 B、C 两条 SQL 后再次取该 INSERT 的 `RUN=0`（LRU 淘汰后为新建语句） |
| `large_import_with_delete_vacuum_and_wal_checkpoint_stays_consistent` | 文件库单事务导入 20,000 行 → 断言 `COUNT=20_000` 并取走 `["bulk"]`；`DELETE` 一半后再取走 `["bulk"]`；`VACUUM` 后断言不再发布；`wal_checkpoint(TRUNCATE)` 返回 `[0,0,0]`；计数/`MAX(id)`/`integrity_check` 正确；VACUUM 后 TEMP 触发器仍生效（新写入发布 `["bulk"]`，`COUNT=10_001`） |
| `snapshot_copy_is_consistent_and_passes_integrity_and_foreign_key_checks` | 带父子外键的文件库事务提交后 `snapshot_to` 导出副本：源与副本均 `integrity_check=ok`、`foreign_key_check` 空、`wal_checkpoint(TRUNCATE)=(0,0,0)`；`logical_state` 全表全行（含 `child.parent_id`）源与副本逐项一致 |
| `live.rs: open_execute_query_changes_and_close_round_trip_over_the_wire` | ops 550→551→554→552→553 线协议往返；关闭后再查返回 `unknown connection` 状态帧 |
| `live.rs: sqlite_failures_are_reported_as_flagged_messages` | 第二次主键重复 INSERT 返回 `flag=0` + `UNIQUE` 消息 |
| `live.rs: malformed_requests_with_trailing_bytes_have_no_side_effects` | 带尾字节的 550/551/553/554 在**执行前**被拒绝：不泄漏句柄、不提交 INSERT、不排空变更列表、不关闭连接 |
| `NativeSqliteConnectionTest`（JVM，`feature=sqlite` 的 host 库 4 项） | 内存库参数往返（Text/Long/Double/Blob/Null）与变更通知；`BEGIN IMMEDIATE`/`ROLLBACK` 不发布、重复键抛 `IllegalStateException`(UNIQUE)；`snapshotTo` 副本一致性（integrity ok、checkpoint `(0,0,0)`、数据一致）；关闭后查询报 `unknown connection` |
| `interrupt_handle_cancels_a_running_query` | 工作线程执行递归 CTE 查询，主线程 30ms 后 `interrupt()` → `SQLITE_INTERRUPT` |
| `interrupt_inside_a_transaction_keeps_a_read_transaction_open` | 事务内先写一行再跑长 SELECT，`interrupt()` 中止查询（`SQLITE_INTERRUPT`）；**drop 之前**经 `Tx::query` 仍可见 `pending`（显式事务仍开），drop 后才回滚且无提交通知 |
| `interrupt_of_a_write_inside_a_transaction_rolls_the_transaction_back` | 事务内对递归 CTE 做长 INSERT，`interrupt()` 中止后 `Tx::is_autocommit()==true`（SQLite 自动回滚整个显式事务），`pending` 也不可见、无提交通知 |
| `empty_database_has_no_schema_and_enforces_foreign_keys` | 空库 `sqlite_master` 无表、`PRAGMA foreign_keys=1`、`quick_check=ok` |
| `duplicate_writes_report_constraint_errors_without_partial_state` | 主键重复 → `SQLITE_CONSTRAINT`；`INSERT OR IGNORE` 0 行；原行未被改写 |
| `large_batch_stays_consistent_across_commit_and_rollback` | 5000 行事务提交后计数/边界正确；下一事务先成功写 10000、再重复键报错，未提交释放 → 10000 行也回滚（5000 行不变） |
| `disk_full_failure_keeps_committed_state_and_reports_no_change` | `PRAGMA max_page_count = page_count+1` 后 1MB 写入 → `SQLITE_FULL`；**不发布** `committed_changes`；已提交行保留；放开上限后可写 |

## 3.1 设备对照：Room 写路径 vs Rust 连接（2026-12-22）

- 以 `-Praven.rustPlugins=true -Praven.testInstalledBase=true -Praven.rustSqlite=true` 构建 debug + androidTest（Gradle 新增 `raven.rustSqlite` 属性 → `buildRustPlugins` 追加 `--features sqlite`，`BuildConfig.RUST_SQLITE` 标识，release 默认仍不带 SQLite）。同一 HEAD、同一 NDK 28.2.13676358、`arm64-v8a` release 实测：`--features device-metrics` = **8,560,120** 字节；`--features device-metrics,sqlite` = **10,536,128** 字节；sqlite 净增益 **+1,976,008** 字节（+23.1%）。单独 `--features sqlite` 为 10,534,464（不带 metrics，不作基线）。
- 设备库与本地一致核对（2026-12-23 复跑）：三开关重建 `:app:assembleDebug :app:assembleDebugAndroidTest` 后覆盖安装，`app-debug.apk` 内 `lib/arm64-v8a/libraven_parsers.so` sha256=`3c30c26c36202eff4cc57ec869861ab4b58d66d660bb8cacfdbb0042b2e5d3ac`，设备 legacyNativeLibraryDir/arm64/libraven_parsers.so 同摘要；随后 `RoomRustWriteComparisonAndroidTest` 全类 `OK (4 tests)`（之前 23:11 安装的 app APK 早于 23:47 的 `execute_batch` 修复，只装 androidTest 会用旧库，已更正）。
- 真机 `RoomRustWriteComparisonAndroidTest` 两项（`192.168.0.104:43593`，API 37）→ `OK (2 tests)`，原始输出 `device-room-rust-write-compare-20261222.txt`：
  - `room_and_rust_connection_see_the_same_favorite_rows`：Room 文件库经 `FavoriteRepository.add` 写 1 条 → Room `openHelper` 原生查询的 8 列字符串行 == `NativeSqliteConnection.open(file).query(...)` 逐列一致；Rust `INSERT` 第 2 条 → `takeCommittedChanges()==["favorites"]`；重开 Room `observeBySiteAndKind` 读回 `b`,`a`（`added_at` 倒序），`From Rust` 标题与空 `extra` 正确。
  - `room_and_rust_connection_see_the_same_watch_progress_rows`：`HistoryRepository.saveWatchProgress` 写 1 条（10 列含 `quality=null`）→ Room 原生查询 == Rust 查询逐列一致；Rust `INSERT` 第 2 条（`quality=1080p`、`completed=1`）→ `takeCommittedChanges()==["watch_progress"]`；重开 Room `getWatchProgress` 读回标题/进度/完成/清晰度正确。
- `isolated_copies_converge_for_room_writes_and_rust_writes`（计划第 134 行主口径）：Room 建 seed 库（favorites 1 条 + watch_progress 1 条，并用 `runWithoutFtsTriggers {}` 让 `Room.databaseBuilder` 路径安装 FTS 触发器/重建索引），关闭后 `NativeSqliteConnection.walCheckpointTruncate()` 得 `(0,0,0)` 再复制为 A/B 两个隔离副本。
  - A 走 Room：`FavoriteRepository.add(new)`、`FavoriteRepository.add(seed.copy(title=Seed Orbit Renamed))`、`HistoryRepository.saveWatchProgress(new)`、`HistoryRepository.saveReadingProgress(new)`、`FavoriteFolderRepository.create/assign`（clock 固定 7L）、`BookmarkRepository.saveImageFavorite`、`BrowsePositionRepository.save`、`NovelPreferencesRepository.saveBook`、`SearchHistoryRepository.recordSearch(site, "orbit query", ALL)`（clock 固定 9L）、`BookmarkRepository.savePageBookmark(pg-1, createdAt=12)`、`BookmarkRepository.saveTimeBookmark(tb-1, createdAt=13, endPositionMs=600)`、`LikeRepository.like(work-like, VIDEO, tags=[]，clock 17L)`、`SeriesSkipRuleRepository.saveRule(series-k, intro 100/200, outro 300, autoSkip=false，clock 15L)`、`ShelfRepository.createShelf(id=shelf-a, name="Ab Shelf", note="shelf note", isPinned=true)` 与 `addItem(shelf-a, ShelfItem(… addedAt=21))`（clock 19L；addItem 后 `touch` 把 shelves.modified_at 推到 20）、`FeedEventRepository.record(FeedEvent(nhentai, new-fav, IMPRESSION, occurredAt=23))` + `flush()`（clock 23L；`flush()` 后 `pruneIfDue` 因 `lastPruneAt==0` 仍执行一次 `prune()`，clock 23 远早于保留期、行数远小于上限，故未删任何行）、`MediaAuthorOverrideRepository.set(nhentai, new-fav, [TagRef(elf, 精灵)], clock 25L)`、`MediaTagOverrideRepository.set(nhentai, new-fav, [TagRef(maid, 女仆)], clock 27L)`、`ReadingSessionRepository.record(nhentai, new-r, \"New Read\", NOVEL, startedAt=31, durationMs=5000, pagesRead=3)`、`NovelAnnotationRepository.upsert(NovelAnnotation(new-r, chapterId=\" ch-1 \"（带空白）, \"Chapter 1\", idx 2/5, span 10..20, excerpt \"ex\", note, \"#ff0000\", createdAt=41, updatedAt=42))`：op 84 在 Kotlin 侧先 trim chapterId（`annotationRows()`，`ReadingRowBatches.kt:59`）；op 648 的 SQL 只做 `NULLIF(?,0)` 自增、不 trim。B 侧 INSERT OR REPLACE 绑定 op 84 产物 trim 后的 `ch-1`，两副本终态 `chapter_id=ch-1` 相等，trim 由 A 路径证明。归因订正：A 走仓储而非固定 DAO——`ShelfRepository` 的 `Change.SaveShelf/AddShelfItem/TouchShelf` 在 `NativeWriter.kt:74-81` 映射为 600/602/605，`mutations.rs:379,382` 实现 `append_item()` 与 `UPDATE shelves`，Rust 可用时走 NativeWriter→Rust 生成 SQL、否则 DAO 回落；本次未加计数核对该分支，只断言终态。
  - B 走 Rust 连接：等价 SQL（INSERT favorite / UPDATE title / INSERT watch_progress / INSERT reading_progress / INSERT favorite_folders / INSERT OR IGNORE favorite_folder_items ×2 / INSERT image_favorites / INSERT browse_positions / INSERT novel_preferences / INSERT search_history / INSERT page_bookmarks / INSERT time_bookmarks / INSERT media_likes / INSERT series_skip_rules / INSERT shelves / INSERT shelf_items / INSERT feed_events（不写 id，autoGenerate 得 1） / INSERT media_author_overrides（authors_json=`[{\"slug\":\"elf\",\"label\":\"精灵\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]`） / INSERT media_tag_overrides（tags_json=`[{\"slug\":\"maid\",\"label\":\"女仆\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]`） / INSERT reading_sessions / INSERT OR REPLACE novel_annotations（14 列，NULLIF(?,0) 包裹自增 id，chapter_id 绑 op 84 trim 后的 ch-1）），`takeCommittedChanges()` 含 20 张表（前 19 张 + novel_annotations）。
  - 比较：`PRAGMA main.table_list` 中全部 `type='table'`（排除 `sqlite_%`）按 `ORDER BY rowid` 全行逐列，**保留类型**（`int:`/`str:`/`null`/`real:`/`blob:` 前缀规范化）；A、B 完全相等；显式断言新 favorite 行 `added_at=2`（int）、`extra="{}"`，新 watch 行 `position_ms=500`/`duration_ms=1000`/`completed=0`（int）/`quality=NULL`，新 reading 14 列（`kind=NOVEL`、`current_page=3`、`scroll_offset_px=120`、`series_id=series-a`、`series_title=Series A`、`series_url=NULL`）；扩展到 `favorite_folders`/`favorite_folder_items`（FK）/`image_favorites`/`browse_positions`/`novel_preferences` 后全表全行仍逐项相等；再扩 `search_history`/`page_bookmarks`/`time_bookmarks` 后仍逐项相等，并显式断言 `search_history` 行 `site_id=nhentai, query=orbit query, scope=ALL, searched_at=9`，`page_bookmarks` 行 11 列（`id=pg-1`、`page=4`、`total_pages=50`、`scroll_offset_px=30`、`created_at=12`），`time_bookmarks` 行 12 列（`id=tb-1`、`position_ms=250`、`duration_ms=1000`、`group_name=grp`、`end_position_ms=600`）；再扩 `media_likes`（9 列，`tags_json="[]"`、`liked_at=17`）与 `series_skip_rules`（7 列，`auto_skip=0`、`updated_at=15`）；再扩 `shelves`（9 列，`is_pinned=1`、`is_system=0`、`cover_composite_key=NULL`、`created_at=19`、`modified_at=20`、`is_hidden=0`）与 `shelf_items`（13 列，FK→shelves，`kind=COMIC`、`position=0`、`added_at=21`、`duration_seconds/page_count/completion_changed_at=NULL`）后仍逐项相等；随后扩 `feed_events`（5 列，`id=1`、`event_type=IMPRESSION`、`occurred_at=23`，A 经 `Change.AppendEvents` 批写 / B 省略 id 自增）、`media_author_overrides`（4 列，`authors_json`=`[{\"slug\":\"elf\",\"label\":\"精灵\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]`、`updated_at=25`）、`media_tag_overrides`（4 列，`tags_json`=`[{\"slug\":\"maid\",\"label\":\"女仆\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]`、`updated_at=27`）、`reading_sessions`（8 列，自增 `id=1`、`media_kind=NOVEL`、`started_at=31`、`duration_ms=5000`、`pages_read=3`）、`novel_annotations`（14 列，`id=1`、`chapter_id=ch-1`（trim）、`chapter_index=2`、`block_index=5`、`span 10..20`、`excerpt=ex`、`note=note`、`color=#ff0000`、`created_at=41`、`updated_at=42`）后全表全行仍逐项相等（`encodeDefaults=true` 的 kotlinx JSON，`count=null` 显式输出）。本轮真机 `RoomRustWriteComparisonAndroidTest` 全类 `OK (4 tests)`（文件已更新）。
  - FTS：`MATCH 'orbit'` A、B 结果相等且包含 `seed-fav`、`new-fav`；`MATCH 'read'` 结果相等且包含 `new-r`（reading_progress 源）。
  - 真机结果 `OK (4 tests)`（本 A/B 用例 + favorites/watch_progress 互通 + `rust_commit_notifies_room_observers`）。
- `rust_commit_notifies_room_observers`：Room 打开期间先用 `repository.observeAll().produceIn(this)` 收第一条发射并断言只有 `seed-fav`（证明订阅已建立、不是写后首个查询），注册 `InvalidationTracker.Observer("favorites")`；Rust 连接写 1 条 favorite → `takeCommittedChanges()==["favorites"]` → `RustCommitNotifier(room).notifyCommitted(changes)`（反射 `TriggerBasedInvalidationTracker.observedTableVersions.increment(ids)` + `notifyObserversByTableNames$room_runtime`）→ 同 Flow 收到第二条发射 `rust-fav`+`seed-fav`，Observer 收到含 `favorites` 的 `onInvalidated`。
- 说明：同源双隔离副本对照已按计划第 134 行方式落地（不再逐表追加以同文件顺序读写为主的用例）；同文件互通保留为冒烟证据。仍未切单一写入方。
- `a_busy_writer_on_one_handle_does_not_block_another_handles_commit`（`live.rs`，sqlite 特性）：经 op 550 打开 A/B 两个句柄（同文件），A `BEGIN IMMEDIATE`+写 `first`；B 线程写 `second` 在 SQLite busy handler 等待；150ms 后主线程经 A `COMMIT` 在 <2s 内返回（修复前 JNI 注册表的全局 `LIVE` 锁被 B 持着等 SQLite，A 的 COMMIT 被挡到 B 5s 超时；现改为表存 `Arc<Mutex<Connection>>` 查柄后释放全局锁，仅锁目标连接），B 随后成功，表内 `first`/`second` 行齐全。

## 4. 仍未做（步骤 3 剩余）

1. 语句缓存/限量已做（`prepare_cached`，默认上限 32，容量可调）；取消语义已测：中断 SELECT 只中止语句、显式事务保持打开（drop 后回滚），中断 INSERT/UPDATE/DELETE 时 SQLite 自动回滚整个显式事务（`sqlite3.h` 文档，用例以 `Tx::is_autocommit()` 验证）；仍缺查询/超时/取消沿调用链（协程/宿主）传递。
2. 提交后变更列表已测（TEMP 脏表 + TEMP 触发器，提交成功后发布）。`RustCommitNotifier`（Room 2.8.5 内部）双通道已真机验证（§3.1）：`notifyObserversByTableNames$room_runtime` 驱动显式 `InvalidationTracker.Observer`；同批写反射 `TriggerBasedInvalidationTracker.observedTableVersions.increment(ids)` 驱动 DAO `createFlow` —— `observeAll().first { size==2 }` 在 15s 内发射。依赖内部方法/字段名，Room 升级时需复审。同一 `execute_batch` 内新建/删除重建后插入行的通知缺口已补：改用 `rusqlite::Batch` 逐句执行，每句后补装触发器、对缺触发器的非空 main 表保守标脏并立即 `publish_committed()`（成功句也发布，不只错误/批尾）（`ddl_changes_in_a_batch_report_tables_that_received_rows`、`batch_publishes_committed_inserts_before_a_later_begin_and_rollback`，修复「批尾 BEGIN+ROLLBACK 把前面已提交 INSERT 的通知一起回滚」）；逐行触发器写入开销待测。
3. JNI 暴露已做（op 550..557 + `NativeSqliteConnection`，静待 `hot buildRustHost` 的 host 库带 `--features sqlite`）；`connection.rs` 仍无生产调用方，待切单一写入方后接入。
4. 与 Room 写路径的设备对照：`favorites`/`watch_progress` 的同文件互通 + 同源 A/B 双隔离副本全表全行（含类型）与 FTS MATCH 一致已通过（§3.1），A/B 已扩展至 `favorite_folders`/`favorite_folder_items`/`image_favorites`/`browse_positions`/`novel_preferences`/`search_history`/`page_bookmarks`/`time_bookmarks`/`media_likes`/`series_skip_rules`/`shelves`/`shelf_items`/`feed_events`/`media_author_overrides`/`media_tag_overrides`/`reading_sessions`/`novel_annotations`（20 张表）；JNI 句柄并发持锁窗口已测（§3 最后行：`Arc<Mutex<Connection>>` 按连接加锁）；仍缺逐 DAO 方法覆盖（其余表批量走 A/B 方式）。覆盖口径：35 个实体 = 34 张普通表 + 1 张 FTS4 虚表 `library_search_fts`；虚表不算普通写入目标（FTS 另以 `MATCH` 结果对照），`logicalState` 只比 `type='table'` 普通表。18 张普通表已做 A/B **20/34 张普通表**、**剩 14 张普通表**：`backup_restore_journal`、`blocked_terms`、`download_items`、`inbox_dismissed`、`local_media_metadata`、`media_tag_cache`、`playback_preferences`、`reader_preferences`、`saved_searches`、`series_follows`、`smart_shelves`、`tag_subscriptions`、`tag_translations`、`update_inbox`。
5. 离线场景：空库、大库（20k 行导入 + 删除 + VACUUM + WAL checkpoint）、重复写、磁盘满、异常回滚与单写者锁争用已由 §3 测试覆盖；设备 SQLite 对照已做（平台 3.50.6 vs bundled 3.55.0，见 [sqlite-driver-check.md](sqlite-driver-check.md) §6）。隐身模式语义：由仓储层 `isIncognito` 门禁在进入写入前拦截（现有 JVM 测试 `CoreDataWave1FixesTest` 已覆盖 DataStore + 4 个仓储，另有 `LikeRepositoryIncognitoTest`/`NovelReadingV18Test`/`FeedEventRepositoryTest`）；连接层不感知隐身，任何到达 Rust 连接层的写入都应被写。cutover 接线时需保证 Rust 写入路径仍走同一仓储门禁，并在设备上复验。
6. 切换单一写入方（cutover）与 `no_room_writer_after_cutover` 正向验收；步骤 4–6 全部未动。

## 5. 复跑

```powershell
cd D:\Raven\rust\raven-parsers
cargo test --locked --features sqlite
cargo clippy --all-targets --all-features --locked -- -D warnings
$env:ANDROID_NDK_HOME = "D:\androidsdk\ndk\28.2.13676358"
cargo ndk -t arm64-v8a --platform 24 -- test --features sqlite --no-run
```
