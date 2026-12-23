# P4 步骤 5：偏好迁移设计（2026-12-23 首刀）

对应计划第 137 行（71 固定键 + 2 动态站点键，一次性可重入导入，验后持久化，Keystore 原位）。

## 1. 起点：71 键清单

`prefs-71-keys.tsv`（本目录）从 `SettingsKeys.kt` 程序化生成：71 个 `val X = *PreferencesKey(KEY_Y)`，
类型分布 boolean=31、string=21、int=10、float=5、long=2、stringSet=2。
动态站点键 2 类前缀：`site_language_<site>`（string）、`site_explore_filter_<site>`（string），站点数不固定（39 站）。

不迁的例外（保持 DataStore 原位）：

- `applied_backup_restore_id`（internal `APPLIED_RESTORE_ID`）：恢复完成标记，属恢复流程自身状态；
- `KEY_LEGACY_PORTABLE_SETTINGS`（`legacy_portable_settings`）：旧格式兼容载荷，迁移本身要读它，不迁移它。

## 1.1 71 键清单 ≠ DataStore 全集（TSV 不是迁移白名单）

用同一 DataStore 快照枚举出的额外键（`datastore/` 目录 grep `*PreferencesKey("…")`，排除 `SettingsKeys.kt`）：

| key | 类型 | 读写方 | 序列化 |
|---|---|---|---|
| `favorites_group_mode` | string | `DownloadSettingsStore.kt:31`（写）/ `SettingsSnapshot.kt:67`（读，默认 "NONE"） | 明文 |
| `discovery_scope` | string | `DiscoverySettings.kt:87` | kotlinx `Json { encodeDefaults=true }` 编码 `DiscoveryScope(siteId, kind)` |
| `discovery_interest` | string | `DiscoverySettings.kt:88` | kotlinx JSON 编码 `DiscoveryInterest(scope, sectionId, tag, enabled)` |

三键必须纳入迁移面（否则丢收藏分组与发现偏好）；`discovery_*` 的 value 迁移按「字符串原样搬运」（value 列存 DataStore 文本），读取方仍是现有 `DiscoverySettings` 的 kotlinx 解码。

### 往返测试（已加，真机通过）

`RoomRustWriteComparisonAndroidTest#non_portable_datastore_keys_roundtrip_with_non_default_values`（真机 `OK (5 tests)`，2026-12-23）：`favorites_group_mode="SITE"`（非默认）、`discovery_scope={siteId=nhentai, kind=COMIC}`、`discovery_interest={sectionId="section-7", tag={slug:"elf", label:"精灵"}, enabled=false}` 写入独立 DataStore 文件，重开文件后逐字段断言非默认值保留（含 `encodeDefaults=true` 语义）。

## 2. 存储格式（Rust 侧一张表，不引入第二格式）

新表 `preference_values`（追加到 schema v20 之后作为 v21，纯新增、不改既有列，满足「破坏性重建禁止」）：

```sql
CREATE TABLE preference_values (
  scope  TEXT NOT NULL,          -- 'global' 或站点值（动态站点键的 scope=siteId.value）
  key    TEXT NOT NULL,          -- 固定键名 / 'site_language_'+'site_explore_filter_' 动态键全名
  type   TEXT NOT NULL,          -- 'string'|'boolean'|'int'|'float'|'long'|'stringset'
  value  TEXT NOT NULL,          -- stringSet 存 JSON 数组；其余存 DataStore 的字符串化值
  updated_at INTEGER NOT NULL,
  PRIMARY KEY(scope, key)
);
```

- stringSet 的 value 用现有 `RavenTypeConverters.fromStringList/encodeToString` 同款 JSON（`["a","b"]`），解码复用 `decodeTagRefList` 之外的 `stringListSerializer` 路径。
- 动态站点键不炸平成 71+2×39 行的独立 schema 列，而是 `(scope=siteId.value, key='site_language_…')` 一行一键，与 DataStore 键名 1:1。
- 读写入口仍是 Rust 连接层（op 560/561/562，见 §3）；DataStore 文件保留只读副本直到步骤 6 回退演练通过后才删除。

## 3. JNI 面（三个操作号，全部走既有 `RustParsers.request` 帧协议）

> 2026-12-23 已实现：`live.rs` ops 560/561/562 + `NativeSqliteConnection` 的 `readPreferences/writePreference/importPreferences` 与 `NativePreferenceValue/NativePreferenceImport`；op 562 在事务前拒绝重复 `(scope,key)`，事务内逐行校验 `affected==1`（`RAISE(IGNORE)`/静默漏写即整批回滚并报错，不虚报成功、不误写完成标记）。JVM 测试 `NativeSqliteConnectionTest#preference_import_is_atomic_and_round_trips` 与 `#preference_import_rejects_duplicates_and_ignored_rows`（`:core:database:nativeRegression` ran=198 failed=0）。

| op | 输入 | 输出 |
|---|---|---|
| 560 `prefs.read` | `(scope, key)` 或 `(scope=null)` 全量 | 帧数组 `key,type,value,updated_at`；空结果返回 `flag=0` 文本 |
| 561 `prefs.write` | `(scope, key, type, value)` 单行 UPSERT | `flag=1` |
| 562 `prefs.import` | 批量帧 `(scope,key,type,value,updated_at)` | 成功行数；`require(success==total)`，否则整体回滚 |

复用连接层既有设施：事务（`Tx`）、`prepare_cached` 语句缓存、TEMP 触发器发布 `["preference_values"]` 变更通知（`takeCommittedChanges()`）。

## 4. 一次性可重入导入语义

- 成功标记复用现有模式：导入完成后写 `preference_values(scope='global', key='prefs_import_state', type='string', value=DataStore 文件内容 SHA-256)`。
- 重入规则：开始导入前先读 `prefs_import_state`；若与当前 `raven_settings.preferences_pb` 摘要一致则跳过（幂等）；不一致则整批重导（562 整体回滚保证无半态）。
- 「持久化校验成功才标记完成」：561 写 state 必须在 562 成功返回且重读抽验（≥5 键抽样比对 DataStore 值）之后。

## 5. Keystore 原位

- 迁移仅触 DataStore 明文偏好；`SessionVault` 与 WebDAV 凭据（EncryptedSharedPreferences/Keystore）不进 `preference_values`，密钥与密文不动。

## 6. 验收口径（对应计划 133/140 行）

- `import_is_idempotent_and_atomic`：同摘要二跑 0 写入；中间断言失败后表内无部分行。
- `prefs_read_write_roundtrip`：六类型各 1 键往返相等，stringSet 保序。
- `dynamic_site_keys_scope_isolated`：两个 siteId 同名动态键互不覆盖。
- `legacy_room_writer_is_detected_when_jvm_writes_are_forbidden`（已有，真机通过）继续作为 cutover 负例；cutover 完成后补 `no_room_writer_after_cutover` 正向验收（0 次 JVM 写尝试 + 重启可读）。

## 7. 本轮完成 / 未动

- 已做：71 键清单证据（`prefs-71-keys.tsv`）+ DataStore 全集枚举（`favorites_group_mode`、`discovery_scope`、`discovery_interest` 三键纳入迁移面）、表结构、op 面、导入语义、验收口径设计（本文档）、三键非默认值往返真机测试（`OK (5 tests)`）。
- 已做（后续提交）：Rust op 560..562（`live.rs`）与连接层偏好读写；Kotlin `NativeSqliteConnection.readPreferences/writePreference/importPreferences`；JVM 测试覆盖六类型读回、按 key 过滤、import 原子回滚（CHECK 失败整批撤销）、scope 隔离与 upsert。
- 未动：生产 `PreferenceStore` 调用点接线、旧 `SettingsDataStore` 只读回退开关、真机迁移演练。

## 8. 2026-12-23 增量：建表定案与 SHA-256 幂等导入

### 8.1 `preference_values` 建表（不 bump Room schema）

定案：**不加 Room schema v21**（会连带 schema 导出 JSON、备份版本校验、`NativeSchemaMigration` step 表与多份测试基线）。改为由 Rust 连接层在**首次偏好访问**时幂等建表：

- `connection.rs`：`PREFERENCE_VALUES_DDL`（`CREATE TABLE IF NOT EXISTS preference_values (scope, key, type, value, updated_at, PRIMARY KEY(scope, key))`）与 `Connection::ensure_preference_values()`（执行 DDL 后调 `install_dirty_tracking`，使新表获得 TEMP 脏表触发器）；
- `live.rs`：op 560 `prefs.read` / 561 `prefs.write` / 562 `prefs.import` 在拿到连接锁后先调 `ensure_preference_values()` 再执行；
- 纯新增、不改既有列（遵守「禁止破坏性重建」）；Room 校验只比对实体表，额外表被忽略；`empty_database_has_no_schema` 仍成立（`open` 本身不建表，只在偏好访问时建）。

### 8.2 `SettingsPreferenceImport`（`core/database/.../datastore/SettingsPreferenceImport.kt`）

- 输入：`DataStore<Preferences>`（或 `Preferences` 快照）+ `raven_settings.preferences_pb` 文件；摘要 = 文件字节 SHA-256（文件不存在时为空字节摘要）。
- 幂等：先读 `preference_values(scope='global', key='prefs_import_state')`；值等于摘要 → 返回 `UpToDate`，不写任何行（含 state）。
- 映射：Boolean/Int/Long/Float/String/Set<String> → `boolean/int/long/float/string/stringset`（stringset 用 `SettingsSerialization.encodeStringSet`，排序 JSON 数组）；动态键前缀 `site_language_` / `site_explore_filter_` → `scope=<site>`，键名为全名；其余 `scope='global'`。
- 不迁：`applied_backup_restore_id`、`legacy_portable_settings`（留在 DataStore）。`Double` 值（当前无此键）**显式报错**而非静默丢弃。
- 顺序：`importPreferences`（op 562 原子）→ 校验 ≥5 个抽样键（≤5 全量）读回 type/value 与写入一致 → 才写 `prefs_import_state` 完成标记；校验失败不写标记。
- 同步重导是 upsert 快照，不做 delete-and-replace（旧快照中有、新快照中没有的行保持原样）。

### 8.3 过程中发现并修复的真实缺陷：UPSERT 更新路径下脏表触发器报 UNIQUE

- 现象：`SettingsPreferenceImportTest` 第二次导入（`theme_mode` 由 `DARK`→`LIGHT`，走 `ON CONFLICT(scope,key) DO UPDATE`）失败：`UNIQUE constraint failed: raven_dirty_tables.name`。
- 根因（SQLite 3.49 复现 + 3.55 bundled）：触发器体内的 `INSERT OR IGNORE` 在外层语句是 UPSERT 时不会抑制冲突（AFTER UPDATE 触发器连续两次插同一 `name`），而 INSERT 触发器连续触发不会报错。普通 `UPDATE` 也不会报。
- 修复：`install_dirty_tracking` 的触发器改为 `INSERT INTO raven_dirty_tables (name) SELECT '<table>' WHERE NOT EXISTS (SELECT 1 FROM raven_dirty_tables WHERE name = '<table>')`，无冲突可解。
- 回归：Rust `connection::tests::dirty_tracking_survives_repeated_upsert_updates_in_one_transaction`（先 `INSERT OR IGNORE` 版会失败）；Kotlin 上即 `SettingsPreferenceImportTest#import_maps_types_and_scopes_is_idempotent_and_writes_the_marker_last` 的第二次导入。
- **op 561（`prefs_write`）同样要求 `affected == 1`**：原先 `Ok(_)` 一律回报成功，若 BEFORE INSERT 触发器 `RAISE(IGNORE)`（`affected=0`）会虚报完成标记已写。现 `Ok(1)` 才成功，其余返回 `preference row not written <scope>:<key> (affected N)`；回归 `SettingsPreferenceImportTest#ignored_marker_write_is_reported_and_leaves_no_import_marker`（建 `BEFORE INSERT ... WHEN NEW.key='prefs_import_state' ... RAISE(IGNORE)`，断言抛错且 state 读回为空）。

### 8.4 测试与验证（最后一次编辑后）

| 检查 | 结果 |
|---|---|
| `cargo test --locked --all-features` | 394 单测（新增回归）+ 6 集成通过 |
| `cargo clippy --all-targets --all-features --locked -- -D warnings` | 干净 |
| `./gradlew.bat -I tools/plugin-bench/native-tests.init.gradle :core:database:nativeRegression --no-daemon` | `ran=201 skipped=0 ignored=0 failed=0`（198 + 新 3 项） |
| `scripts/check-redlines.ps1` / `scripts/audit-stats.ps1 -Verify` | 通过（JVM `@Test` 3,537 / 654 文件，README/ONBOARDING 已同步） |

### 8.5 2026-12-23 续：生产调用点接线（专用 Rust 偏好库，绝不碰 live Room 库）

- **修正**：第一版把迁移指向 live `raven.db`，违反 P4 计划第 135 行「禁止 Room 和另一套 SQLite 同时写同一个库」。改为独立库 `raven_preferences.db`（`RavenApplication.preferencesDatabaseName` 由 `raven.db` 推导 `raven_preferences.db`），Room 对 `raven.db` 仍保持独占直到 cutover。
- **Rust 侧护栏**：`live.rs` 的 `open()` 在打开非空路径前扫描文件是否含 Room 标记 `room_master_table`（流式窗口扫描），命中即 `fail("refusing to open a Room-owned database through the Rust connection layer")`，任何误接指向 Room 文件的路径都会被拒、不产生写入。`SettingsPreferenceImport`/op 560..562 一律经此入口。
- `SettingsDataStore.preferencesFile(context)`：暴露 `raven_settings.preferences_pb` 路径（与 `createDataStore` 同一文件，`produceFile` 复用）。
- `SettingsPreferenceMigration.migrate(databaseFile, preferencesFile, dataStore)`：打开（首次创建）专用偏好库并执行幂等导入，返回 `PreferenceImportOutcome`。
- 生产调用：`RavenApplication.onCreate` 的 IO 作用域内 `if (BuildConfig.RUST_SQLITE)` 才跑（release 与未开 `raven.rustSqlite` 的构建完全不触碰该路径），`suspendRunCatching` 包裹、失败仅记日志不阻塞启动。
- 回归：
  - Rust `database::live::tests::opening_a_room_database_is_refused`（含 `room_master_table` 的文件被拒 `flag=0`；无标记文件可开）；
  - Kotlin `SettingsPreferenceImportTest#migrate_creates_the_preferences_database_and_is_idempotent`（首跑 `Imported(2)`、重跑 `UpToDate`、重开读回）；
  - Kotlin `SettingsPreferenceImportTest#live_room_database_is_refused_and_left_byte_identical`（Room 标记库拒开、目录内文件逐字节不变、消息含 `Room-owned`）。
- 验证：`cargo test --all-features` 395+6、clippy 干净；`:app:compileDebugKotlin` 通过；`nativeRegression` `ran=203 failed=0`；`check-redlines`、`audit-stats -Verify` 通过（JVM `@Test` 3,539 / 654 文件）。

### 8.6 2026-12-23 续：读取方切换底座（`SqlitePreferenceDataStore`）

- Rust op 563 `prefs.delete`（`live.rs::prefs_delete`，返回 `(flag, affected)`；删不存在键不算错）；op 560 在 `scope` 为空时改为跨 scope 读全部（键名为全名、天然唯一），`database.rs` 分发扩到 `550..=563`。
- `NativeSqliteConnection.deletePreference(scope,key)`（op 563）、`readPreferences("")` 语义写入 KDoc。
- `SqlitePreferenceDataStore(connection, clock)`：实现 `DataStore<Preferences>` 直接读写 `preference_values`（op 560/561/563），`SettingsDataStore` 可原样接入而无需改读路径代码；未知 type 行读时跳过。
- **原子性修正**：`updateData` 的写/删改为单事务 op 564 `prefs.apply`（`live.rs::prefs_apply`：批量 upsert + 期望删除，逐行 `affected==1`，任一行失败整批回滚；重复键与空 scope/key 预检拒绝；`database.rs` 分发扩到 `550..=564`）。`NativeSqliteConnection.applyPreferences(upserts, deletes)`（`NativePreferenceDelete`）；`SqlitePreferenceDataStore.updateData` 仅在 op 564 成功后才 `state.value = updated`，失败时表与 Flow 都保持旧状态。
- 抽共享工具：`preferenceScopeFor(name)`、`PREFERENCES_GLOBAL_SCOPE`、`encodePreferenceValue(name,value)`（导入与适配器共用，避免两份映射）。
- 测试：`SqlitePreferenceDataStoreTest`（3 项）——六类型 + 站点 scope 往返、重开同快照、改键/删键影响行与 `updated_at`；未知 type 行跳过读；`failed_delete_rolls_back_the_whole_batch_and_keeps_the_flow_unchanged`（`BEFORE DELETE ... RAISE(IGNORE)` 使删除 affected=0 → 抛 `not deleted`，同批 upsert 回滚、Flow 与表都保持旧值）。
- 验证：`cargo test --all-features` 395+6、clippy 干净；`nativeRegression` `ran=206 failed=0`；`check-redlines`、`audit-stats -Verify` 通过（JVM `@Test` 3,542 / 655 文件）。

### 8.7 2026-12-23 续：读路径接入（`SwitchablePreferencesDataStore` + 启动切换）

- `SwitchablePreferencesDataStore(legacyStore, startGated)`：实现 `DataStore<Preferences>`。**门控**：`startGated = true`（原生库带 `sqlite` 特性）时，`data`/`updateData` 都先 `ready.await()`，在 `activate(next)` 或 `activateFallback()` 之前任何读写都等待——没有消费者能在导入期间读到旧设置，也没有写入能落进旧 DataStore 后在切换时丢失。`startGated = false`（release / 无 sqlite）立即使用旧 DataStore。
- `CoreDatabaseModule`：`DataStore<Preferences>` 单例改为 `SwitchablePreferencesDataStore(legacy, startGated = rustSqlite)`，`rustSqlite` 由能力探测（`NativeSqliteConnection.openInMemory()` 成功与否）决定；`SettingsDataStore` 等消费方代码不变。
- `activateSqlitePreferenceStore(router, databaseFile, preferencesFile)`：打开专用偏好库（`raven_preferences.db`，绝不为 `raven.db`）→ **直接读 `router.legacyStore`**（不经过 router，避免与门控互等）做幂等导入 → 成功（`Imported`/`UpToDate`）则 `router.activate(SqlitePreferenceDataStore(connection))` 并保留连接；**打开或导入失败时关闭连接并 `router.activateFallback()`**（释放门控回旧 DataStore）再抛出。
- `RavenApplication`：`BuildConfig.RUST_SQLITE` 下把 `activateSqlitePreferenceStore` 作为独立的第一个 IO `launch`（在其它启动任务之前），`suspendRunCatching` 失败仅记日志；`SettingsPreferenceMigration` 已由该函数取代（删除）。
- 测试：`SwitchablePreferencesDataStoreTest`（3 项）——旧 DataStore 上读/写 → 导入 → `activate` 后读 SQLite、写入只进 SQLite 不进旧 DataStore；`activateSqlitePreferenceStore` 首跑 `Imported(2)` + 重开（新 router）`UpToDate` 并读到 SQLite 中的最新值；`gated_router_blocks_reads_and_writes_until_selection_then_uses_the_sqlite_store`（门控下并发 `first()`/`updateData` 均挂起、旧库不变，激活后写入落到 SQLite、最终读回 LIGHT 且旧库仍 DARK）。`SettingsPreferenceImportTest` 改为直接验证文件库幂等与 Room 库拒开（`NativeSqliteConnection.open` 抛 `Room-owned`、字节不变）。
- 验证：`:core:database:nativeRegression` `ran=209 failed=0`；`:app:compileDebugKotlin`、`detekt` 通过；`check-redlines`、`audit-stats -Verify` 通过（JVM `@Test` 3,545 / 656 文件）。

### 8.8 仍未做（步骤 5 剩余）

- 真机迁移演练（重复导入、升级路径、重启后读回）——平板离线。2026-12-23 本地模拟器 `RavenAudit34` 启动过滤日志为 `RavenApplication: Preference import: UpToDate; using Rust preference store`，`RoomRustWriteComparisonAndroidTest#non_portable_datastore_keys_roundtrip_with_non_default_values` 通过（见 [P4/20261223/emulator-evidence.md](../20261223/emulator-evidence.md)）；重复导入/升级路径演练仍待平板。
- 回退开关的显式用户开关/降级路径（当前为「Rust 不可用或失败 → 旧 DataStore 回退」）。
