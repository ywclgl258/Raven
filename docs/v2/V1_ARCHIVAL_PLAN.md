# Raven v1 旧模块归档与切换清单（V1_ARCHIVAL_PLAN）

> 历史基线为 `refactor/kmp-rust-v2` 的 `74654441`，现已合入 `main`。
> **状态**：Phase 0–4、WP-5.1、WP-5.2 与 WP-5.3（除真机安装审批外）已全部就绪；**尚未**从 `settings.gradle.kts` 移除 v1 模块。\
> **原因**：`:app` 当前默认入口仍保留 v1 `MainActivity` / `PlayerActivity` / `RavenPlaybackService` / `SiteAuthActivity`、`LegacyMedia3OfflineBridge`、`AppDiGraphTest` 以及 `SiteManifest.kt` 唯一站点权威清单，需在用户完成真机验收并授权默认壳切换后再批量下线退役模块。

---

## 1. 21 个 v1 模块去留分类矩阵

### A. 保留的 Android 平台壳与兼容桥（5 个）

| v1 模块 | 保留职责 | v2 关系 |
|---|---|---|
| `:app` | `com.raven.app` 官方包名、签名校验（`validateReleaseSigning`）、`RavenApplication`、`MainActivity`、`AndroidRavenV2Runtime`、`RavenV2AndroidHost`、`AndroidMedia3PlayerPort`、`LegacyDataStoreImporter`、`SiteAuthActivity`、Baseline Profile | Android 唯一宿主壳 |
| `:feature:widget` | `RavenWidget` Glance 桌面小组件 | 原生保留，无需迁移 |
| `:core:media`（收窄保留） | `DownloadCaches`、`LegacyMedia3OfflineBridge`、`ProxyLoopbackDataSourceFactory`、`RavenPlaybackService` | 仅保留 Media3 回环代理与只读旧离线桥 |
| `:core:security`（收窄保留） | `AndroidKeyStoreVaultCipher`（别名 `raven_session_vault_aes256_v1`）、`VaultCipher` | 由 `VaultCipherOsVaultPort` 委托 |
| `:core:model`（暂留 SSOT） | `SiteManifest.kt` / `SiteModels.kt`（供 `check-redlines.ps1` 与 `canary_40_sites_contract.rs` 校验） | 待下沉共享 JSON 清单后再归档 |

### B. 已被 v2 完全取代、待默认壳切换后归档（16 个）

| v1 模块组 | 模块清单 | v2 替代物 | 状态 |
|---|---|---|---|
| **站点插件（5 个）** | `:sites:video`, `:sites:comic`, `:sites:gallery`, `:sites:audio`, `:sites:novel` | `rust/plugins/*`（**40/40** 线上站点 `.wasm`，已通过 `canary_40_sites_contract`） | ✅ 替代就绪 |
| **设计系统（1 个）** | `:core:designsystem` | `:shared:designsystem`（HarmonyOS v5.0 + 48 `RavenIcons` + AGSL/SkSL 光学材质） | ✅ 替代就绪 |
| **业务 UI（5 个）** | `:feature:browse`, `:feature:reader`, `:feature:library`, `:feature:player`, `:feature:settings` | `:shared:feature-{browse,reader,library,player,settings}` + `:shared:ui-shell` | ✅ 替代就绪 |
| **核心基建（4 个）** | `:core:database`, `:core:network`, `:core:site-spi`, `:core:common` | `raven-db` / `raven-net` / `raven-plugin-host` / `raven-crypto` / `raven-media-utils` / `raven-download` / `raven-media-proxy` | ✅ 替代就绪 |
| **旧版 Canary（1 个）** | `:tools:site-canary` | `rust/crates/raven-plugin-host/tests/canary_40_sites_contract.rs` | ✅ 替代就绪 |

---

## 2. 切换默认壳与归档执行顺序（需用户明确授权）

1. **真机安装审批与回归**：在设备开启“USB 安装”后重跑：
   ```powershell
   .\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.raven.app.v2.V2UpgradeCompatibilityAndroidTest,com.raven.app.RavenApkVerificationAndroidTest" --no-daemon
   ```
   确认全部用例绿灯（9 站 `AndroidKeyStoreVaultCipher` + AAD 隔离、`LegacyDataStoreImporter` 幂等导入、FTS4 中文搜索、PIN v2 主/访客、`RVNBK02`、`PRIVATE → SHARED` SHA-256 迁移与回环代理）。
2. **授权切换默认入口**：将 `MainActivityContent.kt` 中 `shouldUseV2Shell(intent)` 默认值切为 `true`（保留临时回退开关一个观察周期），并将 `SiteAuthActivity` / `PlayerActivity` PiP 路径与 `RavenV2AndroidHost` 联调收口。
3. **版本递增与官方发版验签**：经用户授权更新根目录 `release.properties`（严格递增 `versionCode` 与更新 `versionName`），执行：
   ```powershell
   .\gradlew.bat :app:validateReleaseSigning :app:assembleRelease --no-daemon
   ```
   并按 [AGENTS.md](../../AGENTS.md) §3.6 执行 `apksigner` v1/v2/v3 双范围验签与官网/VPS 更新通道同步。
4. **分批归档 v1 模块**（观察周期稳定后）：
   - 第一批：移除 `:sites:*` 与 `:tools:site-canary`（先将 40 站清单 JSON 固化为 `rust/` 与 `scripts/check-redlines.ps1` 共享真源）。
   - 第二批：移除 `:feature:{browse,reader,library,player,settings}` 与 `:core:designsystem`。
   - 第三批：移除 `:core:{database,network,site-spi,common}`，保留精简版 `:core:media`（只读 `LegacyMedia3OfflineBridge` + `RavenPlaybackService`）与 `:core:security`（`AndroidKeyStoreVaultCipher`）。
5. **归档后总门禁**：运行 `.\scripts\verify-v2.ps1 -Full` 全绿后再合并回主分支。
