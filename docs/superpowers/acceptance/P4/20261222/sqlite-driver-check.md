# P4 步骤 2：Rust SQLite 驱动与 v20 一次性测试库核对（2026-12-22）

范围：计划第 133 行——「在一次性测试库验证 Rust SQLite 驱动及构建选项。按现有 v20 的 35 个实体逐一
核对表、列、默认值、索引、约束、FTS4、分词器、触发器、内置片单、排序、空值、长整数和历史版本升级。
验证各 ABI，记录 SQLite 链接方式与兼容性。保持既有数据语义，禁止破坏性重建。」

本轮只做到「驱动可行性 + v20 schema 逐实体核对」，**没有**动生产库、没有把 SQLite 链接进 app。

## 1. 驱动与链接方式

| 项 | 值 |
|---|---|
| crate | `rusqlite = "=0.44.0"`（`features = ["bundled"]`，optional），`rust/raven-parsers/Cargo.toml` 的 `[dependencies]`；feature `sqlite = ["dep:rusqlite"]` |
| 底层 | `libsqlite3-sys 0.41.0`（bundled 静态编译 SQLite **3.55.0**，`cc` 调 MSVC 1944） |
| 当前链接位置 | **仅启用 `sqlite` feature 时**（host 测试与 `--features sqlite` 构建）：`cargo test --locked --features sqlite`；默认构建与 release `libraven_parsers.so` 不链接 SQLite（体积不变） |
| 宿主机 | `x86_64-pc-windows-msvc`，`sqlite=3.55.0 / rusqlite=3.55.0` |
| Android 交叉 | `cargo ndk -t arm64-v8a --platform 24 -- test --features sqlite --no-run` 成功（NDK 28.2.13676358）；只构建不运行 |
| 当前 ABI 面 | `app/build.gradle.kts` `abiFilters = ["arm64-v8a"]`；其它 ABI 属 P9「多 ABI」 |
| 编译选项（相关） | `ENABLE_FTS3`、`ENABLE_FTS3_PARENTHESIS`、`ENABLE_FTS5`、`ENABLE_RTREE`、`ENABLE_STAT4`、`ENABLE_LOAD_EXTENSION`、`DEFAULT_FOREIGN_KEYS`、`DEFAULT_WAL_SYNCHRONOUS=2`、`DEFAULT_SYNCHRONOUS=2`、`DEFAULT_PAGE_SIZE=4096`、`THREADSAFE=1` |
| 测试文件 | `rust/raven-parsers/tests/sqlite_v20_schema.rs`（6 项集成）与 `rust/raven-parsers/src/database/sqlite_schema_tests.rs`（2 项单测），均按 `feature = "sqlite"` 门控，全部 `:memory:`，不打开任何应用库 |

兼容性提示（下一步接生产前必须定）：

- **FTS 语法**：bundled 开了 `ENABLE_FTS3_PARENTHESIS`（括号视为 FTS 语法），Android 系统 SQLite 默认不带；
  迁移后 FTS 查询串里的括号/运算符语义需与现有 Room 查询逐条比对，或改用同一套构建选项。
- **扩展加载**：bundled 开着 `ENABLE_LOAD_EXTENSION`；Rust 侧连接后必须立即
  `sqlite3_enable_load_extension(db, 0)`（或关联关闭），不允许加载扩展。
- **外键默认**：bundled 编译期 `DEFAULT_FOREIGN_KEYS`（默认开），Android 系统 SQLite 默认关、Room 靠
  `PRAGMA foreign_keys=ON`。Rust 每次建连接显式设置，不依赖编译默认。
- **同步/日志**：bundled `DEFAULT_WAL_SYNCHRONOUS=2` / `DEFAULT_SYNCHRONOUS=2`；与现有 Room 行为一致前要显式 PRAGMA。
- **随机性**：`ENABLE_API_ARMOR`、`ENABLE_COLUMN_METADATA`、`ENABLE_DBSTAT_VTAB` 等随 bundled 带来，无副作用。

## 2. v20 一次性测试库核对结果（设备无关：6 个集成测试 + 2 个单测全部通过）

数据来源：`core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json`，按
`setupQueries`（`room_master_table`）→ 各实体 `createSql`（`${TABLE_NAME}` 替换）→ 各实体 `indices[].createSql` 建库。

| 核对项 | 结果 | 证据（测试名） |
|---|---|---|
| 实体/表 | 35 个实体全部建出，列名与顺序逐一等于导出 `fields` | `v20_schema_creates_all_thirty_five_entities…` |
| 列约束 | 非 FTS 表 34 个：`PRAGMA table_info.notnull` 与导出 `notNull` 逐一相等 | 同上 |
| 默认值 | 14 个实体共 **38** 处 `DEFAULT`，`PRAGMA table_info.dflt_value` 逐字相等 | 同上 |
| 索引 | **47** 个 `indices[].createSql` 全部在 `sqlite_master` 存在（DESC 25 个、复合 26 个、唯一索引 0 个） | 同上 |
| 外键 | `shelf_items → shelves(id)`（1 列，CASCADE）；`favorite_folder_items → favorite_folders(id)`（1 列）+ `favorites(site_id,kind,target_id)`（3 列）；`PRAGMA foreign_keys=ON` 后缺失父行被拒 | `foreign_keys_are_enforced_when_enabled` |
| CHECK | v20 无 `CHECK(...)` 约束（此前 grep 命中的 `CHECK` 是 `last_checked_at` 子串，已核实） | 结构扫描 |
| FTS4 | `library_search_fts` 按导出 `USING FTS4(..., tokenize=…)` 建成；直接插一行后 `MATCH 'overlord'` 命中 1、`MATCH 'berserk'` 命中 0（分词器按导出原样使用，未打印）。注意：直接插 FTS 表**不能**证明真实写入路径，见下一行 | `fts4_table_accepts_rows_and_matches_with_the_exported_tokenizer` |
| 触发器 | 导出 JSON 的 `createSql` 不含 `TRIGGER`，但真实库在 `RavenDatabaseSeed.onCreate` 调 `LibrarySearchIndex.installTriggers` 安装 42 条触发器（14 源表 × 增/改/删；Rust op 50 command 12 生成，Kotlin fallback 同 SQL）。本轮把 `database::run(50, [12])` 的 42 条真实 DDL 装入一次性库，`sqlite_master` 得 42 个 `library_search_sync_*`，再用源表 `favorites` 做 INSERT（`MATCH '海贼王'` 命中 1、source=favorites）→ UPDATE 标题（旧词 0、`火影忍者` 命中 1）→ DELETE（命中 0） | `database::sqlite_schema_tests::install_batch_triggers_keep_the_fts_index_in_sync` |
| 长整数 | `watch_progress.position_ms = i64::MAX`、`duration_ms = i64::MIN` 往返精确 | `long_integers_and_binary_collation_round_trip` |
| 排序/空值 | 默认 BINARY 排序：`'' < 'A' < 'a' < 'b' < '中' < '😀'`（UTF-8 字节/码点序）；NULL 与空串由 schema `NOT NULL`/可空前缀区分，测试用空串覆盖 | 同上 |
| 内置片单 | 导出 JSON 不含种子数据（内置片单在 Kotlin 迁移/初始化代码里），本轮未在 Rust 核对 | —— |
| 历史升级 | ① `1.json`…`20.json` 共 20 份解析并声明 `database.version == 文件名`。② 一次性库从 `1.json` 建 v1，**迁移前**插入一条旧数据 `favorites(mangacopy, SERIAL_COMIC, t-legacy, 进击的巨人, added_at=42)`；按 op 507 `schema::plan(n, n+1)` 逐级执行 **1→20（19 次升级；op 507 的 0→20 只是新库种子单句，不参与本路径）**，8→11 附带触发器/FTS 维护批。结果与新鲜 v20 建库逐项比对一致：表集合、索引集合、每表列名/类型/NOT NULL/默认值（列按名比较；`media_tag_cache.authors_json` 是 `ALTER TABLE ADD COLUMN` 追加在末尾的列序差异，Room 按集合比较）。③ 迁移后旧行仍在且字段未变（site/kind/title=进击的巨人/added_at=42 恰好 1 行）；8..11 的 FTS 回填把旧行建进索引（`MATCH '进击的巨人'` 恰好 1 条、`source=favorites`）；42 个触发器在位；再 INSERT 新行 `海贼王` 命中 1，UPDATE 旧行标题为 `火影忍者` 后旧词 0/新词 1，DELETE 后 0。④ 真机上的 `MigrationTestHelper` 仍由现有 androidTest 负责 | `exported_history_schemas_declare_their_versions`、`database::sqlite_schema_tests::step_migrations_from_v1_to_v20_match_the_fresh_v20_schema` |
| 驱动自报 | `SELECT sqlite_version()` 非空；`PRAGMA compile_options` 含 `ENABLE_FTS3`/`ENABLE_FTS3_PARENTHESIS` | `bundled_driver_reports_its_sqlite_version_and_fts_support` |

## 3. 没做 / 下一步

1. **没有**默认启用 `sqlite` feature——release `libraven_parsers.so` 仍不链接 SQLite；接入 JNI/cutover 时
   再开启并量测各 ABI 体积与启动开销。
2. **没有**在设备上运行 Rust SQLite（bundled 3.55.0 vs Android 系统 SQLite 的差异只在 host 观察）。
3. **历史升级**：Rust 侧已能在一次性库把 v1 逐级迁移到 v20，验证旧记录保留与 FTS 回填/触发器同步（见上）；但迁移里的**内置片单/种子数据**与设备上 `MigrationTestHelper` 的 Room 校验未由 Rust 覆盖。
4. **没有**核对「内置片单」种子数据与 `Migrations` 里写入的默认行。
5. 步骤 3 仅完成连接层首刀 + 取消（interrupt）与提交后变更列表（[connection-layer.md](connection-layer.md)）；语句缓存限量、JNI 暴露、与 Room 对照、cutover 未做。

## 4. 复跑命令

```powershell
cd D:\Raven\rust\raven-parsers
cargo test --locked --features sqlite --test sqlite_v20_schema -- --nocapture
cargo test --locked --features sqlite --lib sqlite_schema_tests -- --nocapture
# Android arm64 交叉编译检查（只构建，不运行）：
$env:ANDROID_NDK_HOME = "D:\androidsdk\ndk\28.2.13676358"
cargo ndk -t arm64-v8a --platform 24 -- test --features sqlite --no-run
```

## 6. 设备 SQLite 对照（2026-12-22）

真机 `25079RPDCC`（API 37）新增 `PlatformSqliteProbeAndroidTest#platformSqliteReportsVersionAndMatchesBundledSemantics`，原始输出 `device-platform-sqlite-20261222.txt`：

- Android 平台 SQLite：`sqlite_version() = 3.50.6`；bundled（rusqlite 0.44.0 / libsqlite3-sys 0.41.0）为 `3.55.0`。
- 一致：`FTS4` 可用（`MATCH 'overlord'` → 1，`'berserk'` → 0）；默认 BINARY 排序 `'' < 'A' < 'a' < 'b' < '中' < '😀'`。
- 默认不同：平台 `PRAGMA foreign_keys = 0`、`journal_mode = persist`（未开 WAL）；bundled 由连接层显式 `foreign_keys = ON`、文件库 `WAL`。
- 平台 `PRAGMA compile_options` 查询本身成功但返回 **0 行**（`options=0`，不是异常被吞；探针已去掉 `runCatching`，失败会直接令用例 FAIL）。bundled 的编译选项已在 §1：FTS3 / FTS3_PARENTHESIS / FTS5 / RTree / LOAD_EXTENSION / DEFAULT_FOREIGN_KEYS 等。
- bundled 驱动的 arm64 真机直接运行：`cargo ndk -t arm64-v8a --platform 24 -- test --features sqlite --no-run` 生成的 `sqlite_v20_schema-*` 推到 `/data/local/tmp/raven-sqlite-probe`，执行 `--exact bundled_driver_reports_its_sqlite_version_and_fts_support --nocapture` → `1 passed`，`sqlite=3.55.0 rusqlite=3.55.0`，编译选项与 host 一致；原始输出 `device-bundled-sqlite-20261222.txt`。
