# Raven v2 进度板与实测基线（STATUS）

> **当前分支**：`refactor/kmp-rust-v2`（基于 `main` HEAD `6b960bd0`）  
> **规则**：任何工具开始 WP 时改为 `IN_PROGRESS`，完成后改为 `DONE` 并填入实测证据。

---

## 1. 实测二进制产物体积基线（Release）

| 产物 | P0 基线 | P1 收口 | **P2.1（WIT v1.0 + Host Kit）** |
|---|---:|---:|---:|
| `shared/core-bridge/build/generated/wasm/sample_echo.wasm` | 49.63 KB | 49.63 KB | **91.18 KB**（远低于 150 KB 预算） |
| `shared/core-bridge/build/native/desktop/win32-x86-64/raven_core.dll` | 23.16 MB | 20.46 MB | **22.71 MB** (`23,250.50 KB`) |
| `shared/core-bridge/build/native/android/jniLibs/arm64-v8a/libraven_core.so` | 30.62 MB | 18.42 MB | 待下次 `-Full` 刷新 |
| `shared/core-bridge/build/native/android/jniLibs/armeabi-v7a/libraven_core.so` | 21.89 MB | 11.64 MB | 待下次 `-Full` 刷新 |
| `shared/core-bridge/build/native/android/jniLibs/x86_64/libraven_core.so` | 33.02 MB | 21.40 MB | 待下次 `-Full` 刷新 |

---

## 2. 工作包状态表

| WP | 名称 | 状态 | 负责人 / 工具 | 验证证据 / 备注 |
|---|---|---|---|---|
| **WP-0** | P0 垂直切片（Rust + SQLite + Wasmtime + UniFFI + CMP + Win） | `DONE` | AGY | `cargo test` 5/5；`build-rust-core.ps1 -Android` EXIT 0；`RavenCoreBridgeTest` PASS；`:app:compileDebugKotlin` PASS |
| **WP-0.5** | 工程底座加固（release 裁剪、HarmonyOS Token、Gradle DSL、`OsVaultPort`、`verify-v2.ps1`、`docs/v2/*`） | `DONE` | AGY | `.\scripts\verify-v2.ps1 -Full` EXIT 0（823.3s）：Rust Build PASS、Rust Tests PASS (1.4s)、KMP/CMP & `RavenCoreBridgeTest` PASS (37.5s)、`:app:compileDebugKotlin` PASS (24.9s) |
| **WP-0.6** | `:shared:designsystem` HarmonyOS v5.0 底座接入（深浅 Token、零重复同步 `harmonyos_sans_sc.ttf` + `HarmonyOS-Sans-LICENSE.txt`、G2 圆角、多设备断点、动效、`RavenTheme`、对比度契约单测） | `DONE` | AGY | `.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（256.9s）：`cargo test` 5/5、`:shared:designsystem:desktopTest` PASS（WCAG AA/禁用色/圆角/间隔/断点/动效/字阶/未修改字体与许可字节数校验）、Android & Desktop 全目标编译 PASS；`:app:compileDebugKotlin` PASS (25s) |
| **WP-0.7** | 全项目 HarmonyOS v5.0 强制标准与基础框架组件（`RavenFocusAndTouchModifiers` / `RavenButtons` / `RavenTextField` / `RavenSurfaceCard` / `RavenResponsiveContainer` + `check-redlines.ps1` v2 扩展 + `RavenDesignSystemV5RulesTest` + `verify-v2.ps1` 前置门禁 + `AGENTS.md` 固化） | `DONE` | AGY | `.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（44.4s）：`check-redlines.ps1` PASS (4.7s，v1+v2 零违规，baseline 未改)、`cargo test` 5/5 PASS (1.2s)、`RavenDesignSystemV5ContractTest` + `RavenDesignSystemV5RulesTest` + `RavenCoreBridgeTest` + Android/Desktop 全目标编译 PASS (38.6s) |
| **WP-1.1** | `raven-crypto`（`RVNBK02` + `OsVault` + `PinKdf` + LAN Sync v2） | `DONE` | AGY | `cargo test -p raven-crypto` **7/7 PASS**（2.33s）：实测通过 BouncyCastle 1.87 真实黄金样本（`RVNBK02` / `RVNBK01` / `PinKdf` v1&v2 / J-PAKE `NIST_3072` 全部 6 个 ZKP）+ ECDH/GZIP 有界解压 + Ed25519 验签 + `OsVaultCipher` AAD 隔离 |
| **WP-1.2** | `raven-db`（v20 35 表兼容 + v21 `app_settings` + FTS4 + 无痕守卫） | `DONE` | AGY (Group A) | `cargo test -p raven-db` **12/12 PASS**（0.54s）：精确对齐 `20.json` 全部 **35 表 / 47 索引 / 14 源表 42 条 FTS4 触发器** + `watch-later` 系统片单保护 + v20→v21 单事务无损增量升级 + 拒收 `<20`/`>21` + 无痕守卫与 `bypass_incognito` + `PrivateLibraryAccess` RAII `RestoreScopeGuard` + 类型化 `app_settings` + `BackupMerger` 单事务合并与 `backup_restore_journal` + `DbInvalidationEvent` 广播 + 500/30/20k 上限裁剪 |
| **WP-1.3** | `raven-net`（`reqwest`/`rustls` + `HostPacer` + `CookieJar` + WebDAV） | `DONE` | AGY (Group A) | `cargo test -p raven-net` **9/9 PASS**（2 unit + 7 mock TCP 集成，0.29s）：`reqwest 0.12` + `rustls`（`ring 0.17.14`，无 `aws-lc-rs`，内嵌 `ISRG Root X1`）+ `Ipv4FirstResolver` + 8 Profile 连接池 + 跨主机凭据剥离 + 异步 `HostPacer`（`Retry-After` 秒数与 HTTP-date）+ `SiteCookieJar`（`h`/`d` 编码 parity、`OsVaultCipher` 落盘、`auth_epoch` 三点过时校验）+ `MediaRedirectCache`（256 LRU、30min TTL、403/404/410 失效回源）+ 隔离 `WebDavClient`（`PROPFIND`/GET/PUT/412 Conflict） |
| **WP-1.4** | `raven-media-utils`（容器校验 + JM 反混淆 + CBZ + 重复本扫描） | `DONE` | AGY (Group A) | `cargo test -p raven-media-utils` **19/19 PASS**（0.02s）：JPEG/PNG/GIF/WebP/BMP/AVIF/HEIF 零全量解码容器校验（24 MiB 上限）+ `JmcomicStripMath` 1:1 条带反混淆（12 MP 解码前预算守卫）+ `natural_cmp` + CBZ/ZIP 防 Zip-Slip 与防 Zip-Bomb（10k/2k/50MiB/1GiB 流式实测）+ 两阶段只读 `DuplicateScanner`（单元素桶零哈希跳过、前后 size/mtime 稳定性核对、整本 SHA-256） |
| **WP-1.5** | `raven-download` + `raven-media-proxy` | `DONE` | AGY | `cargo test` **76/76 PASS**（新增 `raven-download` **7/7** + `raven-media-proxy` **20/20** [12 unit + 8 mock 集成]）；`.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（34.3s）。已实现：错误分类与 `Retry-After`（3 次/`1s→2s→4s`/30s/7d/TLS 区分）、`DeletionGenerationGuard` 防复活栅栏、双存储根 `migrate_private_to_shared`（SHA-256/`complete` 最后写/不删源文件/`.`nomedia）、`OfflineAutoCleanup`（三规则/`pinned_keep` 免疫/`source_root` 透传）、四类队列（网络门禁不覆盖手动暂停/图集定向修复/音声小说清单续传）；`127.0.0.1:0` + 256-bit 常量时间 Token 代理、4 级隔离缓存（离线零回源/512MiB/64MiB/32MiB+2MiB HLS VOD `#EXT-X-ENDLIST` 租约归零删前缀）、PNG 解包（8MiB 探测/64MiB 硬上限/Range 切片；注：压缩 `roUd` 块待 WP-1.6/4.4 接入 `flate2`）、403/410 单次自动刷链重试 |
| **WP-1.6** | `raven-ffi` + `core-bridge` P1 门面 & 黄金测试 | `DONE` | AGY | **Phase 1 全部收口**。`verify-v2.ps1 -Full` 构建全量 Windows/WASM/Android 3 ABI `.so` PASS；`verify-v2.ps1 -SkipRustBuild` EXIT 0（42s）：`check-redlines.ps1` PASS、`cargo test` **76/76 PASS（零警告）**、`:shared:core-bridge:desktopTest` **5/5 PASS**（含真实 Windows DPAPI 双向加解密 & AAD 隔离、BouncyCastle `RVNBK02` 黄金样本、PIN v2、FTS4 CJK、`dbInvalidations` 失效流、PNG 校验与回环代理 200/403）、`:app:compileDebugKotlin` PASS (24s)；另补齐 `raven-media-proxy` 的 `flate2` 压缩 `roUd` 有界解压。下一顺位：**Phase 2 / WP-2.1** |
| **WP-2.1** | WIT v1.0 & Host Kit & 磁盘缓存 & Ed25519 验签 | `DONE` | AGY | `.\scripts\build-rust-core.ps1` EXIT 0（`sample_echo.wasm` **91.18 KB** < 150 KB，`raven_core.dll` **22.71 MB**）；`.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（43.8s）：`check-redlines.ps1` PASS、`cargo test` **78/78 PASS**（`raven-plugin-host` **4/4**，`.cwasm` 暖加载实测 **3.688 ms** < 5 ms）、`:shared:core-bridge:desktopTest` **5/5 PASS**。已冻结 `raven:plugin@1.0.0`（`types`/`host-kit`/`host-http`/`host-session`/`core`/`sources`/`auth`/`media`），启用 Wasmtime fuel 限流 + 零能力 WASI p2 + 域白名单 + 共享账号桶隔离 + Ed25519 `wasm/v2/index.json` 验签 |
| **WP-2.2** | 共享解析引擎 & WASM 编译签发 CLI | `DONE` | AGY | `cargo test` **82/82 PASS**（新增 `raven-shared-engine` **3/3** + `plugin-pack` **1/1**）；`raven-shared-kit` `wasm32-wasip2` `cargo check` PASS；真实 `plugin-pack build --strict-size` 端到端产出 `sample-echo v1.0.0`（91.18 KB）与 `wasm/v2/index.json`；`.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（46.7s）。已交付 WordPress 写真、漫画/JM 条带与双语合并、视频时长/清晰度/Base62 提流共享引擎 + `WitHostKit` 适配器 + `keygen`/`build`/`verify` CLI |
| **WP-2.3** | 试点 5 站 `.wasm`（`hanime1`, `ehentai`, `jmcomic`, `asmr100`, `linovelib`） | `DONE` | AGY | **Phase 2 全部完成**。`plugin-pack --strict-size` 零警告 5/5 PASS（稳定版 `wasm32-wasip2` 含 ~91 KB WASI p2 基线，未跑 `wasm-opt`，目标调整为 `256 KB` / 硬上限 `512 KB`）：`linovelib` **131.18 KB**（gz 48.69 KB）、`jmcomic` **162.30 KB**（gz 62.31 KB）、`hanime1` **167.54 KB**（gz 63.89 KB）、`ehentai` **174.50 KB**（gz 65.32 KB）、`asmr100` **246.58 KB**（gz 99.78 KB）。`pilot_5_sites_equivalence` **PASS**（修复 `shared-engine` JM 余数偏移）；`.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（66.8s，Rust **83/83 PASS** + KMP/CMP 全绿）。下一顺位：**Phase 3 / WP-3.1** |
| **WP-3.1** | `:shared:designsystem` 组件、`RavenIcons` 与 AGSL/SKSL 光学材质 | `DONE` | AGY | `.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（60.3s）：`check-redlines.ps1` PASS (4.5s，零违规，baseline 未改)、Rust **83/83 PASS** (9.3s)、KMP/CMP 全目标编译 & 单测 PASS (46.4s)。`:shared:designsystem:desktopTest` **17/17 PASS**（`V5ContractTest` 6/6 + `V5RulesTest` 7/7 + `Wp31Test` 4/4）：新增 **48 个** `24f×24f` `RavenIcons` 矢量图标（零 `material-icons` 依赖）、Android API 33+ AGSL ↔ Windows Skiko SkSL 共享着色器与 `PlatformOpticalRenderer`（Skiko 实测编译通过并产出 `RenderEffect`）、8 个 HarmonyOS v5.0 规范化无状态组件族（含 `RavenNavigationScaffold` 四断点自适应、`RavenModalDialog`/`RavenBottomSheet`、`RavenMediaPosterCard`、`RavenSettingsControls`）。下一顺位：并行 Group B（**WP-3.2** + **WP-3.3**） |
| **WP-3.2** | `:shared:feature-browse` + `:shared:feature-reader` | `DONE` | AGY (Group B) | `.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（50.3s）；`check-redlines.ps1` PASS；`BrowseFeatureTest` **4/4 PASS**（Coil 3 `<siteId>|<url>` 分区、Fetcher+JM 后处理、切站/搜索/分页去重/收藏/重试）+ `ReaderFeatureTest` **6/6 PASS**（4 模式、`SPREAD` 合封/宽图独占/偏移、`LTR`/`RTL` 键盘翻页、缩放 `1f..4f`、滤镜矩阵、切章）。下一顺位：**WP-3.4** |
| **WP-3.3** | `:shared:feature-library` + `:shared:feature-settings` | `DONE` | AGY (Group B) | `.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（50.3s）；`check-redlines.ps1` PASS；新增 `FileSystemPort`；`LibraryFeatureTest` **4/4 PASS**（真实 `RavenCoreBridge`、FTS4、`dbInvalidations` 刷新、`watch-later` 保护、智能片单、下载 `pinnedKeep`/自动清理、统计 `tabular()`）+ `SettingsFeatureTest` **4/4 PASS**（真实 `WindowsDpapiVaultPort`、类型化设置、无痕开关、PIN v2 防明文留存、`RVNBK02` 备份往返、WebDAV Vault、LAN Sync v2 状态机、`PRIVATE→SHARED` SHA-256 迁移）。下一顺位：**WP-3.4** |
| **WP-3.4** | Windows MVP 桌面壳（标题栏/键鼠/拖放/WebView2/DPAPI） | `DONE` | AGY | **Phase 3 全部完成**。`.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（53.7s）：`check-redlines.ps1` PASS (4.9s，零违规)、Rust **83/83 PASS** (9.0s)、KMP/CMP 全目标编译 & `desktopTest` **40/40 PASS** + `:apps:windowsApp:test` **5/5 PASS** (`WindowsMvpShellTest`：7 态认证 FSM、隔离临时 `UserDataFolder` 退出清场、真实 CBZ/MP4 拖放入库、键鼠/老板键、DPAPI 金库+本地流代理+WASM 加载闭环)。新增 `AuthBrowserPort`、`RavenV2Shell`、`WindowsTitleBar`、`WindowsWebView2AuthPort`、`WindowsFileSystemPort`、`WindowsDropAndShortcuts`、`DesktopRuntime`。下一顺位：**Phase 4（WP-4.1 `libmpv` 播放 + 并行 35 站 WASM）** |
| **WP-4.1** | `VideoPlayerPort` + `:shared:feature-player` + Windows `libmpv` | `DONE` | AGY | `.\scripts\verify-v2.ps1 -SkipRustBuild` EXIT 0（54.8s）：`check-redlines.ps1` PASS (4.7s，零违规)、Rust **83/83 PASS** (9.1s)、KMP/CMP 全目标编译 & `desktopTest` **43/43 PASS**（新增 `PlayerFeatureTest` **3/3 PASS**）+ `:apps:windowsApp:test` **7/7 PASS**（新增 `WindowsLibMpvPlayerTest` **2/2 PASS**）。已交付 `VideoPlayerPort`、`:shared:feature-player`（代理注册/释放、倍速/音量放大 `100..200%`、3 步 A-B 循环、片头片尾跳过、ASS/SRT 偏移与缩放、Clear 光学浮层 HUD、永不自动全屏）、Windows `libmpv` JNA 后端（D3D11VA、HWND `wid`、缺失 `mpv-2.dll` 优雅回退）与独立置顶小窗 `WindowsDetachedPlayerWindow`。下一顺位：并行 Group C（**WP-4.2 / WP-4.3 / WP-4.4** 剩余 35 站 `.wasm`） |
| **WP-4.2** | 剩余 11 写真 + 1 小说 `.wasm` | `TODO` | — | 可与 WP-4.3/4.4 并行 |
| **WP-4.3** | 剩余 10 漫画/连载 `.wasm` | `TODO` | — | 可与 WP-4.2/4.4 并行 |
| **WP-4.4** | 剩余 13 视频/番剧 `.wasm` | `TODO` | — | 可与 WP-4.2/4.3 并行 |
| **WP-4.5** | Windows MSI 打包 + 更新通道 + 40 站 Canary | `TODO` | — | 依赖 WP-4.1–4.4 |
| **WP-5.1** | Android 壳切换 + `LegacyDataStoreImporter` + `OsVaultPort` | `TODO` | — | 依赖 WP-1.6/3.2/3.3/4.1 |
| **WP-5.2** | Media3 切代理 + `LegacyMedia3OfflineBridge` + PiP/Glance | `TODO` | — | 依赖 WP-5.1 |
| **WP-5.3** | 真机覆盖升级回归 + `apksigner` v1/v2/v3 验签 | `TODO` | — | 依赖 WP-5.2 |
| **WP-5.4** | 归档 v1 旧模块 + 红线检查 + 全量门禁 | `TODO` | — | 依赖 WP-5.3 |

---

## 3. 工作区注意事项与已知待办

- **工作区干净度**：当前 `refactor/kmp-rust-v2` 的 `git status -sb` 仅包含本次 Phase 0 / 0.5 文件（`release.properties` 未修改）；接手工具仍须先跑 `git status -sb`，禁止 `git add -A`。
- **后续体积优化候选**：
  - 当前 `raven-plugin-host` 默认编入 Cranelift + Pulley + WASI；WP-2.1 时可评估 Android `arm64-v8a` 是否按需裁剪 `wasmtime` 可选调试/符号表 feature（`wasmtime` 默认开启 `debug-builtins` / `coredump` / `profiling` 等）。
  - 当前 `uniffi-bindgen` 运行模式为 `cargo run`（debug 编译）；仅在本地工具链使用，不进入安装包。
- **Android 打包接线备注**：
  - `shared/core-bridge/build/native/android/jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libraven_core.so` 已按 ABI 产出；WP-5.1 时将此目录挂入 Android app 的 `sourceSets.main.jniLibs`（或通过 Gradle 任务复制）。
