# P9 构建矩阵盘点、边界扫描与平板真机复验（2026-12-24）

## 1. 边界扫描结果（`tools/plugin-bench/check-rust-boundary.ps1`）

- `-SelfTest`：`boundary_detects_hidden_execution PASSED`，`覆盖分母检查通过`。
- 当前生产源码（21 模块，2226 个文件）扫描结果：
  - 边界违规合计 **416 条**，已登记平台桥 **16 条**：
    - `kotlin_fallback`: 159（P9，较本轮迁移前 `158` 增加 1 条，系 `DlsiteDetailParser` 新增 `nativeParse ?: fallbackParse` 过渡回退）
    - `room_write`: 131（P4）
    - `kotlin_preparse`: 65（P5，因各站点与 `DlsiteDetailParser` 在 P9 切换默认前仍保留 Kotlin 回退分支）
    - `java_network`: 31（P3）
    - `native_load_fallback`: 14（P9）
    - `prefs_store`: 8（P4）
    - `service_retry`: 8（P6）

## 2. P9 构建矩阵验证

| 组合 | 命令 | 结果 |
|---|---|---|
| 默认 Debug（不传实验开关：`RUST_PLUGINS=false`, `RUST_SQLITE=false`） | `.\gradlew.bat :app:assembleDebug --no-daemon` | `BUILD SUCCESSFUL` |
| 全量 Rust Debug + androidTest（`RUST_PLUGINS=true`, `RUST_SQLITE=true`, `testInstalledBase=true`） | `.\gradlew.bat "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" "-Praven.rustSqlite=true" :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon` | `BUILD SUCCESSFUL in 2m 11s`（含 `release` `arm64-v8a/libraven_parsers.so` `1m 14s`，已纳入 `op 375/307/726`） |

## 3. 平板真机复验（`25079RPDCC`，API 37 `arm64-v8a`）

- 仅覆盖安装 `com.raven.app.debug` 与 `com.raven.app.debug.test`（未触碰正式包 `com.raven.app`，未清数据），`adb install -r` 均返回 `Success`。
- **18 / 18 全通过**（总耗时 36s）：
  - `com.raven.app.RoomRustWriteComparisonAndroidTest` → `OK (7 tests)`（`0.542s`）
  - `com.raven.app.RustTransportAndroidTest` → `OK (3 tests)`（`0.983s`）
  - `com.raven.app.SiteCatalogUpdateAndroidTest`（`ravenUpdatePackages`） → `OK (1 test)`（`1.332s`）
  - `com.raven.app.RustDeviceContractTest` → `OK (5 tests)`（`0.43s`）
  - `com.raven.app.core.media.download.file.AudioFileDownloadSourceStreamingAndroidTest`（`com.raven.app.core.media.test`） → `OK (2 tests)`（`0.044s`）
- `files/diagnostics/raven.log`：
  - `12-24 10:15:36.917 INFO  CoreDatabaseModule: Cutover schema bootstrap: up_to_date`
  - `12-24 10:15:36.918 INFO  CoreDatabaseModule: Cutover maintenance: SWITCHED resumed=true`
  - `12-24 10:15:36.922 INFO  CoreDatabaseModule: Cutover: Rust owns schema, reads and writes exclusively; Room never opened`
  - `12-24 10:15:36.955 INFO  RavenApplication: Preference import: UpToDate; using Rust preference store`
