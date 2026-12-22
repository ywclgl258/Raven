# P4 步骤 5：偏好迁移设计（2026-12-23 首刀）

对应计划第 137 行（71 固定键 + 2 动态站点键，一次性可重入导入，验后持久化，Keystore 原位）。

## 1. 起点：71 键清单

`prefs-71-keys.tsv`（本目录）从 `SettingsKeys.kt` 程序化生成：71 个 `val X = *PreferencesKey(KEY_Y)`，
类型分布 boolean=31、string=21、int=10、float=5、long=2、stringSet=2。
动态站点键 2 类前缀：`site_language_<site>`（string）、`site_explore_filter_<site>`（string），站点数不固定（39 站）。

不迁的例外（保持 DataStore 原位）：

- `applied_backup_restore_id`（internal `APPLIED_RESTORE_ID`）：恢复完成标记，属恢复流程自身状态；
- `KEY_LEGACY_PORTABLE_SETTINGS`（`legacy_portable_settings`）：旧格式兼容载荷，迁移本身要读它，不迁移它。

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

- 已做：71 键清单证据（`prefs-71-keys.tsv`，含类型与常量名）、表结构、op 面、导入语义、验收口径设计（本文档）。
- 未动（后续提交）：v21 schema 追加、`preference_values` 建表与触发器安装（走 op 507 迁移计划）、Rust `prefs.rs` 与 op 560..562、Kotlin `PreferenceStore` 接线、DataStore 摘要计算、JVM/设备测试。
