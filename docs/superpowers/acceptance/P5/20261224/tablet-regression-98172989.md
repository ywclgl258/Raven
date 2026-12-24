# 平板真机回归验收记录（基于 `main` `98172989`）

## 测试环境

- 设备：`25079RPDCC`（`product:turner`），Android API `37`，ABI `arm64-v8a`
- 连接：`adb-XCZPV8IVCYEUJJ8D-r5yLYE._adb-tls-connect._tcp`（无线 ADB）
- 目标包名：`com.raven.app.debug` / `com.raven.app.debug.test`（未触碰正式包 `com.raven.app`，未清数据）
- 构建命令：`.\gradlew.bat "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" "-Praven.rustSqlite=true" :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon`
  - 结果：`BUILD SUCCESSFUL in 2m 14s`（含 `release` `arm64-v8a/libraven_parsers.so` 重建 `1m 13s`，已纳入本轮 EH `op 373/384/393` 原始 HTML 解析改动）
- 安装：`adb install -r` 覆盖安装 `app-debug.apk` 与 `app-debug-androidTest.apk`，均返回 `Success`

## 实测结果（18 / 18 通过）

| 测试类 | Runner | 结果 | 耗时 |
|---|---|---|---|
| `com.raven.app.RoomRustWriteComparisonAndroidTest` | `com.raven.app.debug.test` | `OK (7 tests)` | `0.488s` |
| `com.raven.app.RustTransportAndroidTest` | `com.raven.app.debug.test` | `OK (3 tests)` | `0.981s` |
| `com.raven.app.SiteCatalogUpdateAndroidTest`（`-e ravenUpdatePackages /data/user/0/com.raven.app.debug/files/raven-update`） | `com.raven.app.debug.test` | `OK (1 test)` | `1.351s` |
| `com.raven.app.RustDeviceContractTest` | `com.raven.app.debug.test` | `OK (5 tests)` | `0.367s` |
| `com.raven.app.core.media.download.file.AudioFileDownloadSourceStreamingAndroidTest` | `com.raven.app.core.media.test`（设备已安装） | `OK (2 tests)` | `0.048s` |

## `files/diagnostics/raven.log` 关键日志

```text
12-24 09:52:36.039 INFO  RavenDiagnostics: diagnostics installed version=1.1.15-debug (56)
12-24 09:52:36.044 INFO  RavenApplication: onCreate begin
12-24 09:52:36.076 INFO  RavenApplication: Koin ready
12-24 09:52:36.120 INFO  CoreDatabaseModule: Cutover schema bootstrap: up_to_date
12-24 09:52:36.121 INFO  CoreDatabaseModule: Cutover maintenance: SWITCHED resumed=true
12-24 09:52:36.124 INFO  CoreDatabaseModule: Cutover: Rust owns schema, reads and writes exclusively; Room never opened
12-24 09:52:36.155 INFO  RavenApplication: Preference import: UpToDate; using Rust preference store
```

## 边界说明

- 本次未重装 `com.raven.app.core.media.test` 与 `com.raven.app.core.database.test`（`core/media` 与 `core/database` 自上轮未改动）；`CutoverBootstrapAndroidTest` 未在本轮重复打入 `.so` 重跑。
- 仍未新增针对 EH `op 373/384/393` 的独立真机 `androidTest` 用例（其 armed 原始 HTML 契约已在主机端 `:sites:comic:nativeRegression` `ran=326 failed=0` 验收）。
