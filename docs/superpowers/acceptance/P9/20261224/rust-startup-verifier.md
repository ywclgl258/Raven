# P9 启动期原生核心显式校验门禁验收

## 改动范围

- 新增 `core/common/src/main/kotlin/com/raven/app/core/common/RustCoreStartupVerifier.kt`：
  - 定义 `FailureReason`（`MISSING_OR_UNLOADABLE_LIBRARY` / `ABI_OR_LINK_ERROR` / `PROTOCOL_VERSION_MISMATCH`）与 `RustCoreStartupException`。
  - `RustCoreStartupVerifier.requireReady(requirePlugins, requireSqlite, ...)`：两个开关均关闭时直接跳过；任一开关开启时先加载 `libraven_parsers` 并校验协议版本与 `RustParsers.CONTRACT_VERSION` 一致，任一失败立即抛 `RustCoreStartupException`（含明确原因与诊断文案），拒绝静默回退旧业务；通过时记录 `RustCoreStartup: Rust native contract version <v> verified`。
- `app/src/main/kotlin/com/raven/app/RavenApplication.kt`：`onCreate()` 替换 `if (BuildConfig.RUST_PLUGINS) RustParsers.load()` 为 `RustCoreStartupVerifier.requireReady(requirePlugins = BuildConfig.RUST_PLUGINS, requireSqlite = BuildConfig.RUST_SQLITE)`。
- 新增 `core/common/src/test/kotlin/com/raven/app/core/common/RustCoreStartupVerifierTest.kt`（6 条单元测试：双开关关闭跳过、缺库/加载失败抛 `MISSING_OR_UNLOADABLE_LIBRARY`、加载/版本查询 `UnsatisfiedLinkError` 抛 `ABI_OR_LINK_ERROR`、协议版本为空或不匹配抛 `PROTOCOL_VERSION_MISMATCH`、合法开关通过、真实宿主库通过门禁）。

## 验证结果

- `:core:common:test :core:common:nativeRegression`：`ran=82 skipped=4 ignored=0 failed=0`（全部 6 项新增测试含真实宿主库测试通过）。
- `scripts/check-redlines.ps1`：`Raven static redlines passed.`。
- 全量 Rust Debug / androidTest 构建（`-Praven.rustPlugins=true -Praven.testInstalledBase=true -Praven.rustSqlite=true`）：`BUILD SUCCESSFUL in 2m 40s`。
- 平板真机复验（`25079RPDCC`，API 37 `arm64-v8a`，仅覆盖安装 `com.raven.app.debug`）：
  - **18 / 18 全通过**（36s）：`RoomRustWriteComparisonAndroidTest` `OK (7 tests)`（`0.484s`）、`RustTransportAndroidTest` `OK (3 tests)`（`0.982s`）、`SiteCatalogUpdateAndroidTest` `OK (1 test)`（`1.251s`）、`RustDeviceContractTest` `OK (5 tests)`（`0.388s`）、`AudioFileDownloadSourceStreamingAndroidTest` `OK (2 tests)`（`0.048s`）。
  - `files/diagnostics/raven.log` 实拍：
    - `12-24 10:30:23.592 INFO  RavenApplication: onCreate begin`
    - `12-24 10:30:23.594 INFO  RustCoreStartup: Rust native contract version 2 verified`
    - `12-24 10:30:23.623 INFO  RavenApplication: Koin ready`
    - `12-24 10:30:23.672 INFO  CoreDatabaseModule: Cutover: Rust owns schema, reads and writes exclusively; Room never opened`
