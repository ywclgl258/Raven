# Raven v2 架构边界、依赖拓扑与覆盖升级契约

> 配合阅读：[README.md](README.md) · [ROADMAP_AND_HANDOFF.md](ROADMAP_AND_HANDOFF.md) · [WIT_AND_FFI_SPEC.md](WIT_AND_FFI_SPEC.md)  
> 本文档定义**硬性职责边界**：任何新 Crate、新模块、新 Port 或跨层依赖若违反下述 DAG 或禁令，视为架构越界。

---

## 1. 四层职责归属矩阵

| 层次 | 唯一负责人 | 必须承担 | 严禁承担 |
|---|---|---|---|
| **Rust 核心 (`rust/`)** | `raven-*` Workspace | SQLite (`raven.db`) 全量读写与迁移、FTS4/5、无痕写守卫、私密空间屏障、`BackupCodec`/`BackupMerger`、LAN Sync v2、`raven-net`（连接池/DNS/限速/Cookie/RedirectCache/WebDAV）、下载引擎、本地 HTTP 流代理、图片容器校验/条带反混淆/CBZ 防炸弹导入/重复本扫描、Wasmtime 插件宿主机与签名验证 | UI 状态、Compose 组件、Android Activity/Service、Windows Win32/WebView2 窗口细节 |
| **KMP 共享层 (`shared/`)** | `core-bridge` / `designsystem` / `feature-*` | UniFFI 绑定封装（仅限 `core-bridge`）、领域 UI 模型与 MVI `StateFlow` ViewModel、HarmonyOS v5.0 设计系统（`:shared:designsystem` 已落地全部深浅 Token、`harmonyos_sans_sc.ttf` 零重复构建期同步、G2 圆角、多设备断点与动效；`WP-3.1` 续接组件/`RavenIcons`/SKSL-AGSL 光学材质）、34 个 `@Serializable RavenRoute`、Coil 3 KMP 展示层、平台 Port 接口定义 | 直接操作 SQLite/OkHttp/共享首选项文件、直接 `import uniffi.*`（`core-bridge` 外禁止）、直接调用 Android `Context` 或 Windows API（仅 `expect/actual` 或 Port 实现允许） |
| **Android 壳 (`:app` / `apps/androidApp`)** | 原生平台适配 | `com.raven.app` 入口与官方签名、`Media3/ExoPlayer` + `TextureView` + PiP + `RavenPlaybackService`、下载 `ForegroundService` 保活、`SiteAuthActivity`（WebView 7 状态机）、Glance 小组件、`AndroidKeyStoreVaultCipher`（实现 `OsVaultPort`）、`LegacyDataStoreImporter`、`LegacyMedia3OfflineBridge` | 业务逻辑、站点解析逻辑、重复实现下载调度/加密算法/备份合并 |
| **Windows 壳 (`apps/windowsApp`)** | 桌面平台适配 | `libmpv` (`mpv-2.dll`) 视频播放（实现 `VideoPlayerPort`）、无边框沉浸式标题栏、多窗口与置顶小窗、键鼠快捷键/Hover/右键菜单、拖拽导入本地库、WebView2 隔离认证窗（实现 `AuthBrowserPort`）、Windows DPAPI（实现 `OsVaultPort`）、`jpackage` MSI 打包与桌面更新安装 | 业务逻辑、独立数据库或独立缓存引擎 |

---

## 2. 十条硬禁令（架构门禁）

1. **禁止高频碎 FFI**：禁止在 `LazyColumn` item 绑定、手势拖动或每帧动画中同步调用 UniFFI；列表加载、筛选、批量操作走粗粒度异步接口，UI 刷新靠 `DbInvalidationEvent` / 批量进度回调。
2. **禁止 WASM 直连系统资源**：`WasiCtx` 固定零权限（无 preopens / env / stdio / sockets）；站点插件只能通过 `raven:host/*` 发起受白名单和 `HostPacer` 约束的请求。
3. **禁止 `uniffi.*` 泄漏**：只有 `:shared:core-bridge` 允许引用 `uniffi.raven_core.*`；其余 `shared/*` 与 `apps/*` 一律面向 `commonMain` 门面与模型编程。
4. **禁止破坏 `raven.db` Schema v1–v20**：既有 35 张表名、主键、外键、索引及 FTS4 触发器必须原样保留；新结构只能通过 `user_version >= 21` 增量迁移添加。
5. **禁止绕过 HarmonyOS v5.0 基础组件与 Token**：严禁出现旧版 `#FF4D58`、`#FF8DB4`、`#09090B`、硬编码 `Color(0x...)`、裸 Material 3 交互控件（`Button`/`OutlinedButton`/`TextButton`/`OutlinedTextField`/`TextField`/`AlertDialog`）、静态 `RavenColors.*` / `RavenLightColors.*` 引用或套娃 `AlertDialog`；统一消费 `:shared:designsystem` 的 `RavenTheme`、`RavenResponsiveContainer` 与规范化组件（由 `scripts/check-redlines.ps1` 与 `RavenDesignSystemV5RulesTest` 强制阻断）。
6. **禁止碰触发版红线**：严禁修改 `release.properties`、生成替代 Release Keystore、放宽 `:app:validateReleaseSigning` 或脱离 Gradle 手工重签 APK。
7. **禁止阻塞网络与每请求建客户端**：`raven-net` 全局复用单连接池与异步协程/Tokio 限速；严禁在拦截器中 `sleep` 阻塞线程。
8. **禁止吞异常与无保护并发**：Rust 错误统一经 `thiserror` 向上传递（禁止生产代码对外部输入 `.unwrap()`）；Kotlin 禁止空 `catch` 或吞掉 `CancellationException`。
9. **禁止凭据外泄**：Cookie / Bearer JWT / WebDAV 凭据只能保存在 `OsVaultPort` 保护的密文槽，严禁附加到媒体 CDN、图片床、更新器请求或备份明文载荷中。
10. **禁止未经授权的分发与推送**：未经用户明确指令，严禁 `git push`、打 Tag、创建/修改 GitHub Release 或发布到 VPS 更新通道。

---

## 3. Rust 10-Crate Cargo Workspace 目标 DAG

> 当前 Phase 0 已落地标粗的 5 个 crate + `plugins/sample-echo`；其余按 [ROADMAP_AND_HANDOFF.md](ROADMAP_AND_HANDOFF.md) Phase 1 顺序补齐。

```mermaid
flowchart TD
    FFI["**raven-ffi** (cdylib + rlib · UniFFI 0.33)"]
    BIND["**tools/uniffi-bindgen** (CLI)"]
    PROXY["raven-media-proxy (127.0.0.1 流代理 + 4级缓存)"]
    DL["raven-download (统一四类下载引擎 + 离线清理)"]
    PLUG["**raven-plugin-host** (Wasmtime 51 + WASI p2 零权限)"]
    NET["raven-net (reqwest/hyper + rustls + HostPacer + WebDAV)"]
    DB["**raven-db** (rusqlite bundled · v20 35表 + FTS4 + 无痕守卫)"]
    CRYPTO["raven-crypto (RVNBK02 + LAN Sync v2 + PinKdf + OsVault)"]
    UTILS["raven-media-utils (容器校验 + JM反混淆 + CBZ + 去重)"]
    MODEL["**raven-model** (共享 DTO + CoreError)"]

    FFI --> PROXY & DL & PLUG & NET & DB & CRYPTO & UTILS & MODEL
    PROXY --> DL & NET & PLUG & CRYPTO & MODEL
    DL --> DB & NET & UTILS & PLUG & MODEL
    PLUG --> NET & CRYPTO & MODEL
    NET --> CRYPTO & MODEL
    DB --> CRYPTO & MODEL
    CRYPTO --> MODEL
    UTILS --> MODEL
    BIND -.生成绑定.-> FFI
```

| Crate | 状态 | 允许依赖的内部 Crate | 核心职责与 v1 对照源 |
|---|---|---|---|
| `raven-model` | ✅ DONE | 无 | 共享域模型、错误枚举、站点描述符 DTO（对照 `:core:model`） |
| `raven-crypto` | ✅ DONE (WP-1.1) | `raven-model` | `RVNBK02`（Argon2id + AES-256-GCM 36B AAD 头）、`RVNBK01`/`R34VBK01` 兼容解码、`PinKdf`/单调时钟防爆破、`LanSyncCrypto`/J-PAKE、`OsVaultCipher` 回调 trait（对照 `:core:security`） |
| `raven-db` | ✅ DONE (WP-1.2) | `raven-model`, `raven-crypto` | `raven.db` v20 全量 35 表兼容与迁移、`app_settings`（v21）、FTS4、`IncognitoGuard`、`PrivateLibraryAccess`、`BackupMerger`、`DbInvalidationEvent`（对照 `:core:database`） |
| `raven-net` | ✅ DONE (WP-1.3) | `raven-model`, `raven-crypto` | `reqwest`/`hyper` + `rustls`（内嵌 ISRG Root X1）、IPv4 优先 DNS、系统代理、`HostPacer`、`SiteCookieJar`、`authEpoch`、`MediaRedirectCache`（256 条 LRU）、WebDAV 客户端（对照 `:core:network`） |
| `raven-media-utils` | ✅ DONE (WP-1.4) | `raven-model` | 图片容器完整性校验（JPEG/PNG/GIF/WebP/AVIF）、JM 条带反混淆、防 Zip-Slip/Zip-Bomb CBZ 导入导出、两阶段 SHA-256 重复本扫描（对照 `:core:media/reader` 与 `storage`） |
| `raven-plugin-host` | ✅ DONE (WP-2.1) | `raven-model`, `raven-net`, `raven-crypto` | Wasmtime 51 Component Host（32 位走 `pulley32`）、零权限 WASI p2、`raven:host/kit`、磁盘编译缓存、Ed25519 `wasm/v2/index.json` 验签 |
| `raven-download` | ✅ DONE (WP-1.5) | `raven-model`, `raven-db`, `raven-net`, `raven-media-utils`, `raven-plugin-host` | 视频/图集/音声/小说统一队列、`Retry-After`、`DeletionGenerationGuard` 防僵尸复活、双存储根与 SHA-256 迁移、`OfflineAutoCleanup`（保护 `pinnedKeep`） |
| `raven-media-proxy` | ✅ DONE (WP-1.5) | `raven-model`, `raven-download`, `raven-net`, `raven-plugin-host`, `raven-crypto` | 绑定 `127.0.0.1:<随机端口>` + 256-bit 会话 Token；负责 4 级缓存、Header/Referer 注入、协议解包（如 `RouPngProtocol`）、403/410 直链自动刷新 |
| `raven-ffi` | ✅ DONE (WP-1.6) | 全部核心 Crate | `cdylib` (`raven_core.dll` / `libraven_core.so`) + UniFFI 0.33 导出（`async_runtime = "tokio"` + `spawn_blocking`） |
| `tools/uniffi-bindgen` | ✅ DONE (P0) | `uniffi` CLI | 锁定版本生成 Kotlin 绑定至 `shared/core-bridge/build/generated/uniffi/kotlin` |

---

## 4. 六个平台 Port 接口（按需引入，拒绝空壳提前设计）

| Port 接口 | 所在位置 | 引入 WP | Android 实现 | Windows 实现 |
|---|---|---|---|---|
| `OsVaultPort` | `:shared:core-bridge` | ✅ DONE (WP-1.6/5.1) | `AndroidKeyStoreVaultCipher`（Alias `raven_session_vault_aes256_v1`） | DPAPI 保护主密钥 + AES-256-GCM |
| `FileSystemPort` | `:shared:core-bridge` | ✅ DONE (WP-3.3/5.1) | SAF / `FileProvider` / 共享存储权限 | Win32 文件选择器 / 拖放 / 资源管理器定位 |
| `AuthBrowserPort` | `:shared:core-bridge` | ✅ DONE (WP-3.4/5.1) | `SiteAuthActivity`（`FLAG_SECURE` 隔离 WebView 7 状态机） | WebView2 独立临时 `UserDataFolder`（退出清空） |
| `VideoPlayerPort` | `:shared:core-bridge` | ✅ DONE (WP-4.1/5.2) | Media3 / ExoPlayer + `TextureView` + PiP + `LoudnessEnhancer` | `libmpv` (`mpv-2.dll`) 独立/嵌入播放窗 |
| `NotificationPort` | `:shared:core-bridge` | 保留原生 (WP-5.2) | 系统通知 / 下载 `ForegroundService` / `RavenPlaybackService` | 系统托盘气泡 / 任务栏进度 |
| `AppUpdaterPort` | `:shared:core-bridge` | ✅ DONE (WP-4.5/5.3) | `RavenUpdater` + `AndroidApkSignatureVerifier`（v1/v2/v3） | SHA-256 校验 MSI/ZIP 桌面更新器 |

---

## 5. Android 直接覆盖升级零损耗兼容矩阵

| 遗留资产 | v1 位置与格式 | v2 接管机制 | 验收红线 |
|---|---|---|---|
| **数据库 `raven.db`** | `getDatabasePath("raven.db")`，Room Schema v20，35 表 + FTS4 触发器 | Rust `raven-db`（`SQLITE_ENABLE_FTS4` & `FTS5`）原位打开；`< 20` 补跑迁移至 20，`>= 21` 仅增量建 `app_settings` 等新表 | 升级前后行数、主键、收藏、历史、片单、FTS 搜索结果 100% 一致 |
| **偏好 `raven_settings.preferences_pb`** | `files/datastore/raven_settings.preferences_pb`（71 固定键 + 2 动态站点键前缀 `site_language_*` / `site_explore_filter_*`） | Android 冷启动幂等运行 `LegacyDataStoreImporter`，检查 `app_settings` 无 `migrated_from_datastore_v1` 标记时单事务导入并保留原 `.pb` 文件 | 二次启动幂等跳过；无痕态与默认站、筛选偏好完整保留 |
| **凭证 / WebDAV / PIN** | `raven_session_vault_v1`、`raven_webdav_vault_v1`、`PrivacyLockStore`（AndroidKeyStore `raven_session_vault_aes256_v1`） | **原密文格式与 AAD 零改动继承**；Rust `raven-crypto` 经 `OsVaultPort` 读写同一组键与 AAD | 升级后 9 站登录态、WebDAV 密码、主 PIN 与访客/诱饵 PIN 零丢失、免重登 |
| **加密备份** | `RVNBK02`（Argon2id + AES-256-GCM 36B 头作 AAD）、历史 `RVNBK01` / `R34VBK01` | Rust `raven-crypto` + `raven-db` 字节级复刻线格式与 `BackupMerger` 合并规则 | v1 导出备份可被 v2（Android 与 Windows）导入，反之亦然 |
| **双存储根 & 离线库** | `PRIVATE`（`filesDir`）、`SHARED`（`/storage/emulated/0/Raven`）+ Media3 `SimpleCache` | 图集/音声/小说/`local-library` 路径原样复用；旧 Media3 视频走 Android 只读 `LegacyMedia3OfflineBridge` 照常播放和删除 | 升级后已有离线漫画、视频、本地导入本子均可正常打开与清理 |
| **包名与官方签名** | `com.raven.app` + [release.properties](../../release.properties)（SHA-256 `1F940737...52F3A`） | 保持 `:app:validateReleaseSigning` 与 `apksigner` v1+v2+v3 双范围验签门禁 | `versionCode` 严格递增，覆盖安装零 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` |
